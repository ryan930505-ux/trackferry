using TrackFerry.CoreBridge.Audio;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;

namespace TrackFerry.CoreBridge.State;

// 看 MV 时本机的歌怎么停、怎么接。界面正看着音箱或电视时，本机可能还在后台放，一样要停。
public sealed partial class PlaybackStore
{
    private MvDeck? _mvDeck;
    private volatile bool _mvHolds;  // 歌还在加载就打开了 MV：加载好以后也不出声
    private (string? Device, bool AutoRate)? _mvBorrowed; // 独占输出先让给 MV，记着原来怎么设的
    private Task _mvOutput = Task.CompletedTask;

    /// <summary>本机放歌的播放器，给 MV 用。</summary>
    public IMvDeck Mv => _mvDeck ??= new MvDeck(this);

    private bool ViewingLocal => ActiveOutputTarget.Kind == OutputTargetKind.LocalDesktop;

    /// <summary>本机音量；看着别的设备时，界面上的音量是那台设备的。</summary>
    public float LocalVolume
    {
        get => ViewingLocal ? Volume : _savedVolume;
        set
        {
            if (ViewingLocal)
            {
                SetVolume(value);
                return;
            }
            _savedVolume = Math.Clamp(value, 0f, 1f);
            _audioEngine.SetVolume(_savedVolume);
        }
    }

    /// <summary>独占输出不放开，MV 就没有声音。先借成共享的，看完由 <see cref="ReturnMvOutput"/> 还回去。</summary>
    public Task BorrowOutputForMvAsync()
    {
        if (_mvBorrowed is null && _audioEngine.OutputMode == WasapiOutputMode.ExclusiveBitPerfect)
        {
            var (device, auto) = (_audioEngine.SelectedDeviceId, _audioEngine.AutoSampleRateSwitch);
            _mvBorrowed = (device, auto);
            _mvOutput = SetMvOutputAsync(_mvOutput, device, WasapiOutputMode.Shared, auto);
        }
        return _mvOutput;
    }

    public Task ReturnMvOutput()
    {
        if (_mvBorrowed is not { } was) return _mvOutput;
        _mvBorrowed = null;
        _mvOutput = SetMvOutputAsync(_mvOutput, was.Device, WasapiOutputMode.ExclusiveBitPerfect, was.AutoRate);
        return _mvOutput;
    }

    private async Task SetMvOutputAsync(Task before, string? device, WasapiOutputMode mode, bool auto)
    {
        await before.ConfigureAwait(false);
        try
        {
            if (await _audioEngine.ConfigureOutputAsync(device, mode, auto).ConfigureAwait(false)) return;
            await Task.Delay(500).ConfigureAwait(false); // MV 刚关，声卡可能还没放开
            if (!await _audioEngine.ConfigureOutputAsync(device, mode, auto).ConfigureAwait(false))
                Diagnostics.DiagLog.W("MV", $"输出方式没能换成 {mode}");
        }
        catch (Exception error) { Diagnostics.DiagLog.W("MV", "切换输出方式失败", error); }
    }

    private sealed class MvDeck(PlaybackStore store) : IMvDeck
    {
        private bool _resuming;
        private int _turn; // 等输出还回来时又打开了 MV，前一次的接着放就不算

        public MvSong? Song()
        {
            var local = store.ViewingLocal;
            var track = local ? store.CurrentTrack : store._savedLocalTrack;
            if (track is null) return null;
            var count = local ? store.QueueTotalCount
                : store._savedLibraryQueue is not null ? store._savedLibraryCount : store._savedLocalQueue?.Count ?? 0;
            var on = _resuming || (local ? store.IsPlaying : store._savedLocalPlaying);
            return new($"{Volatile.Read(ref store._playRequestGeneration)}:{track.Id}", track.Id, on, count);
        }

        public void Pause()
        {
            _turn++;
            _resuming = false;
            store._mvHolds = true;
            if (store.ViewingLocal)
            {
                if (store.IsPlaying) _ = store.TogglePlayPauseAsync();
                return;
            }
            store._savedLocalPlaying = false;
            _ = store._audioEngine.PauseAsync();
        }

        public void Resume() => _ = AfterOutputAsync(async () =>
        {
            store._mvHolds = false;
            if (store.ViewingLocal)
            {
                if (!store.IsPlaying) await store.TogglePlayPauseAsync();
                return;
            }
            store._savedLocalPlaying = true;
            await store._audioEngine.PlayAsync();
        });

        public void Next() => _ = AfterOutputAsync(() =>
        {
            store._mvHolds = false;
            return store.ViewingLocal ? store.NextAsync() : store.AdvanceBackgroundAsync(isManual: true, CancellationToken.None);
        });

        /// <summary>独占输出还回来以后再出声；这之前也算在放，免得又被别处当成停着。</summary>
        private async Task AfterOutputAsync(Func<Task> act)
        {
            store.ReturnMvOutput();
            var turn = ++_turn;
            _resuming = true;
            Task? done = null;
            try
            {
                await store._mvOutput;
                if (turn != _turn) return;
                done = act();
            }
            catch (Exception error) { Diagnostics.DiagLog.W("MV", "接着放歌失败", error); }
            finally { if (turn == _turn) _resuming = false; }
            try { if (done is not null) await done; }
            catch (Exception error) { Diagnostics.DiagLog.W("MV", "接着放歌失败", error); }
        }
    }
}
