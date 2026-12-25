using System.Runtime.InteropServices.WindowsRuntime;
using Microsoft.UI.Dispatching;
using TrackFerry.CoreBridge.Diagnostics;
using TrackFerry.CoreBridge.Mv;
using Windows.Devices.Enumeration;
using Windows.Foundation;
using Windows.Media.Core;
using Windows.Media.Playback;
using Windows.Storage.Streams;

namespace TrackFerry.Desktop.Services;

/// <summary>
/// 放 MV 的系统播放器，一个视频一个，关掉就释放。与放歌的引擎互不相干，也不碰系统媒体卡片。
/// 除了系统回调，其余都在界面线程上用。
/// </summary>
internal sealed class MvPlayer : IMvPlayer
{
    private readonly DispatcherQueue _ui;
    private readonly MvFile _file;
    private readonly MvItem _what;
    private readonly IMvEars _ears;
    private readonly MediaSource _source;
    private readonly MediaPlaybackItem _item;
    private readonly double _start;
    private bool _wants;
    private bool _opened;   // 拆开并确认声音画面都解得了，才真正开始放
    private bool _seen;
    private bool _closed;
    private double? _target; // 正在跳去的位置，跳到之前以它为准，连按几次不会算错

    /// <summary>给画面用。</summary>
    public MediaPlayer Media { get; } = new();

    /// <summary>要释放了，画面先松手。</summary>
    public event Action? Closing;

    private MvPlayer(MvFile file, MvItem what, double at, IMvEars ears, DeviceInformation? device, float volume, DispatcherQueue ui)
    {
        (_ui, _file, _what, _ears, _start) = (ui, file, what, ears, at);
        _source = MediaSource.CreateFromStream(new MvStream(file, () => Post(ReadFailed)), Kind(what.Container, file.ContentType));
        _item = new MediaPlaybackItem(_source);
        Media.CommandManager.IsEnabled = false;
        Media.SystemMediaTransportControls.IsEnabled = false; // 系统媒体卡片始终只有一张，由放歌那边管
        Media.AutoPlay = false;
        Media.AudioCategory = MediaPlayerAudioCategory.Movie;
        Media.Volume = volume;
        if (device is not null)
        {
            try { Media.AudioDevice = device; }
            catch (Exception error) { DiagLog.W("MV", "没能用选定的输出设备，改用系统默认的", error); }
        }
        Media.MediaOpened += OnOpened;
        Media.MediaEnded += OnEnded;
        Media.MediaFailed += OnFailed;
        Media.PlaybackSession.PlaybackStateChanged += OnMoved;
        Media.PlaybackSession.PositionChanged += OnMoved;
        Media.PlaybackSession.NaturalVideoSizeChanged += OnMoved;
        Media.PlaybackSession.SeekCompleted += OnSeeked;
        Media.Source = _item;
    }

    public static async Task<MvPlayer> OpenAsync(MvFile file, MvItem what, double at, IMvEars ears, string? device, Func<float> volume, DispatcherQueue ui)
    {
        try
        {
            await file.OpenAsync();
            return new MvPlayer(file, what, at, ears, await OutputAsync(device), volume(), ui);
        }
        catch
        {
            file.Dispose();
            throw;
        }
    }

    /// <summary>放歌选的是哪个声卡，MV 就从哪个出声；找不到时用系统默认的。</summary>
    private static async Task<DeviceInformation?> OutputAsync(string? id)
    {
        if (id is null || !id.StartsWith("{0.", StringComparison.Ordinal)) return null;
        try { return await DeviceInformation.CreateFromIdAsync($@"\\?\SWD#MMDEVAPI#{id}#{{e6327cad-dcec-4949-ae8a-991e976a79d2}}"); }
        catch (Exception error)
        {
            DiagLog.W("MV", "找不到选定的输出设备，改用系统默认的", error);
            return null;
        }
    }

    private static string Kind(string container, string told) => container switch
    {
        "mp4" => "video/mp4",
        "mov" => "video/quicktime",
        "mkv" => "video/x-matroska",
        "webm" => "video/webm",
        "avi" => "video/avi",
        "ts" => "video/vnd.dlna.mpeg-tts",
        "mpeg" => "video/mpeg",
        "wmv" => "video/x-ms-wmv",
        _ => told,
    };

    public bool Playing => _wants;
    public bool Waiting => !_closed && (!_opened || _target is not null || _wants && Media.PlaybackSession.PlaybackState is
        MediaPlaybackState.None or MediaPlaybackState.Opening or MediaPlaybackState.Buffering);
    public double Position => _closed ? _start : _target ?? (_opened ? Media.PlaybackSession.Position.TotalSeconds : _start);
    public double Duration => _closed ? 0 : Media.PlaybackSession.NaturalDuration.TotalSeconds;

    public double Loaded
    {
        get
        {
            if (_closed || !_opened) return 0;
            var at = Media.PlaybackSession.Position;
            foreach (var range in Media.PlaybackSession.GetBufferedRanges())
                if (range.Start <= at && range.End >= at) return range.End.TotalSeconds;
            return at.TotalSeconds;
        }
    }

    public float Volume
    {
        set { if (!_closed && Math.Abs(Media.Volume - value) > 0.001) Media.Volume = value; }
    }

    public void Play()
    {
        if (_closed) return;
        _wants = true;
        if (_opened) Media.Play();
    }

    public void Pause()
    {
        _wants = false;
        if (!_closed) Media.Pause();
    }

    public void Seek(double seconds)
    {
        if (_closed) return;
        _target = seconds;
        if (_opened) Media.PlaybackSession.Position = TimeSpan.FromSeconds(seconds);
    }

    private void Post(Action act) => _ui.TryEnqueue(() => { if (!_closed) act(); });

    private void OnOpened(MediaPlayer sender, object args) => Post(() =>
    {
        if (Undecodable() is { } verdict)
        {
            _ears.Unplayable(verdict);
            return;
        }
        _opened = true;
        var at = _target ?? _start;
        _target = null;
        if (at > 0) Seek(at);
        if (_wants) Media.Play();
        _ears.Changed();
    });

    /// <summary>
    /// 声音解不了时系统照样放画面，也不报错，所以开始之前逐条问过。
    /// 有几条声音时，用第一条解得了的。
    /// </summary>
    private MvVerdict? Undecodable()
    {
        try
        {
            var pictures = _item.VideoTracks;
            if (pictures.Count == 0 || pictures.All(x => Fails(x.SupportInfo.DecoderStatus)))
                return Missing(MvPart.Picture, MvRules.PictureName(_what.Video));
            var sounds = _item.AudioTracks;
            if (sounds.Count == 0) return _what.Audio.Length > 0 ? Missing(MvPart.Sound, MvRules.SoundName(_what.Audio)) : null;
            for (var i = 0; i < sounds.Count; i++)
            {
                if (Fails(sounds[i].SupportInfo.DecoderStatus)) continue;
                if (sounds.SelectedIndex != i) sounds.SelectedIndex = i;
                return null;
            }
            return Missing(MvPart.Sound, MvRules.SoundName(_what.Audio));
        }
        catch (Exception error)
        {
            DiagLog.W("MV", "没能问到解码情况，先放放看", error);
            return null;
        }
    }

    private static bool Fails(MediaDecoderStatus status) => status is MediaDecoderStatus.UnsupportedSubtype or MediaDecoderStatus.UnsupportedEncoderProperties;

    private static MvVerdict Missing(MvPart part, string what) => what.Length > 0 ? new(MvFit.No, part, what) : new(MvFit.Try);

    private void OnMoved(MediaPlaybackSession sender, object args) => Post(() =>
    {
        if (!_seen && _opened && sender.PlaybackState == MediaPlaybackState.Playing && sender.NaturalVideoWidth > 0
            && sender.Position.TotalSeconds > (_target ?? 0))
        {
            _seen = true;
            _ears.FirstFrame();
        }
        _ears.Changed();
    });

    private void OnSeeked(MediaPlaybackSession sender, object args) => Post(() =>
    {
        _target = null;
        _ears.Changed();
    });

    private void OnEnded(MediaPlayer sender, object args) => Post(_ears.Ended);

    private void OnFailed(MediaPlayer sender, MediaPlayerFailedEventArgs args)
    {
        var (error, code) = (args.Error, args.ExtendedErrorCode?.HResult ?? 0);
        Post(() =>
        {
            DiagLog.W("MV", $"播放器报错 {error} 0x{code:X8}，取流 {_file.Trouble}");
            _ears.Failed(_file.Trouble != MvTrouble.None ? _file.Trouble : MvTrouble.Undecodable);
        });
    }

    /// <summary>取流断了，不等播放器自己发现。</summary>
    private void ReadFailed() => _ears.Failed(_file.Trouble != MvTrouble.None ? _file.Trouble : MvTrouble.Cut);

    public void Dispose()
    {
        if (_closed) return;
        _closed = true;
        Media.MediaOpened -= OnOpened;
        Media.MediaEnded -= OnEnded;
        Media.MediaFailed -= OnFailed;
        Media.PlaybackSession.PlaybackStateChanged -= OnMoved;
        Media.PlaybackSession.PositionChanged -= OnMoved;
        Media.PlaybackSession.NaturalVideoSizeChanged -= OnMoved;
        Media.PlaybackSession.SeekCompleted -= OnSeeked;
        Media.Pause();
        Closing?.Invoke();
        _file.Dispose(); // 先断开取流，播放器才不会等着数据收不了尾
        Media.Source = null;
        Media.Dispose();
        _source.Dispose();
    }
}

/// <summary>把带登录的分段读取交给系统播放器。每次读都用当时的位置，边读边拖也不会串。</summary>
internal sealed partial class MvStream(MvFile file, Action failed) : IRandomAccessStream
{
    private long _at;

    public bool CanRead => true;
    public bool CanWrite => false;
    public ulong Position => (ulong)Interlocked.Read(ref _at);
    public ulong Size { get => (ulong)file.Size; set => throw new NotSupportedException(); }

    public void Seek(ulong position) => Interlocked.Exchange(ref _at, (long)position);

    public IInputStream GetInputStreamAt(ulong position)
    {
        var view = new MvStream(file, failed);
        view.Seek(position);
        return view;
    }

    public IRandomAccessStream CloneStream() => new MvStream(file, failed);

    public IAsyncOperationWithProgress<IBuffer, uint> ReadAsync(IBuffer buffer, uint count, InputStreamOptions options)
    {
        long from;
        int want;
        do // 取位置和往前推是一步，同时来两次读也各读各的
        {
            from = Interlocked.Read(ref _at);
            want = (int)Math.Max(0, Math.Min(Math.Min(count, buffer.Capacity), file.Size - from));
        } while (Interlocked.CompareExchange(ref _at, from + want, from) != from);
        return AsyncInfo.Run<IBuffer, uint>(async (ct, progress) =>
        {
            var bytes = System.Buffers.ArrayPool<byte>.Shared.Rent(Math.Max(1, want));
            try
            {
                var got = want == 0 ? 0 : await file.ReadAsync(from, bytes.AsMemory(0, want), ct).ConfigureAwait(false);
                if (got > 0) bytes.CopyTo(0, buffer, 0, got);
                buffer.Length = (uint)got;
                return buffer;
            }
            catch (Exception error) when (error is not OperationCanceledException)
            {
                failed();
                throw;
            }
            finally { System.Buffers.ArrayPool<byte>.Shared.Return(bytes); }
        });
    }

    public IOutputStream GetOutputStreamAt(ulong position) => throw new NotSupportedException();
    public IAsyncOperationWithProgress<uint, uint> WriteAsync(IBuffer buffer) => throw new NotSupportedException();
    public IAsyncOperation<bool> FlushAsync() => throw new NotSupportedException();
    public void Dispose() { } // 文件由播放器一起收
}

/// <summary>这台电脑装了哪些解码器。HEVC、AV1、AC3 这些要另装或看系统版本，开始放之前就得知道。</summary>
internal static class MvCodecs
{
    // 系统查得到就是能放；查不到时，本来就该自带的说不准，要另外装的才算放不了
    private static readonly (MvPart Part, string Key, string Subtype, bool Extra)[] Known =
    [
        (MvPart.Picture, "h264", CodecSubtypes.VideoFormatH264, false),
        (MvPart.Picture, "hevc", CodecSubtypes.VideoFormatHevc, true),
        (MvPart.Picture, "av1", "{31305641-0000-0010-8000-00AA00389B71}", true),
        (MvPart.Picture, "vp9", CodecSubtypes.VideoFormatVP90, false),
        (MvPart.Picture, "vp8", CodecSubtypes.VideoFormatVP80, false),
        (MvPart.Picture, "mpeg4", CodecSubtypes.VideoFormatMP4V, false),
        (MvPart.Sound, "aac", CodecSubtypes.AudioFormatAac, false),
        (MvPart.Sound, "mp3", CodecSubtypes.AudioFormatMP3, false),
        (MvPart.Sound, "opus", CodecSubtypes.AudioFormatOpus, false),
        (MvPart.Sound, "flac", CodecSubtypes.AudioFormatFlac, false),
        (MvPart.Sound, "ac3", CodecSubtypes.AudioFormatDolbyAC3, true),
        (MvPart.Sound, "eac3", CodecSubtypes.AudioFormatDolbyDDPlus, true),
        (MvPart.Sound, "dts", CodecSubtypes.AudioFormatDts, true),
    ];

    public static async Task<MvAbility> AskAsync()
    {
        var found = new Dictionary<(MvPart, string), bool?>();
        try
        {
            var query = new CodecQuery();
            foreach (var (part, key, subtype, extra) in Known)
            {
                var kind = part == MvPart.Picture ? CodecKind.Video : CodecKind.Audio;
                var have = await query.FindAllAsync(kind, CodecCategory.Decoder, subtype);
                found[(part, key)] = have.Count > 0 ? true : extra ? false : null;
            }
        }
        catch (Exception error) { DiagLog.W("MV", "查不到解码器，先放放看", error); }
        foreach (var box in new[] { "mp4", "mov", "mkv", "avi", "ts", "wmv" }) found[(MvPart.Box, box)] = true;
        found[(MvPart.Box, "flv")] = false;
        return (part, key) => found.GetValueOrDefault((part, key));
    }
}
