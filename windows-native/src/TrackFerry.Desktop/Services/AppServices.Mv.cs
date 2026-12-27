using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;

namespace TrackFerry.Desktop.Services;

// 看 MV：清单、播放器和按键归谁。规则都在 CoreBridge 的 Mv 目录里，这里只接上 Windows 这一头。
public sealed partial class AppServices
{
    private static readonly TimeSpan FarEvery = TimeSpan.FromSeconds(4);

    private MvPlayer? _mvPlayer;
    private MvAbility _mvAbility = (_, _) => null;
    private bool _mvAbilityAsked;
    private DateTimeOffset _mvFarAsked;
    private bool _windowShown = true;
    private bool _sessionLocked;

    /// <summary>哪些歌有 MV。</summary>
    public MvIndex MvTracks { get; }
    public MvController Mv { get; }

    /// <summary>换了视频播放器，或者没有了。</summary>
    internal event Action<MvPlayer?>? MvPlayerChanged;
    internal MvPlayer? MvScreen => _mvPlayer;

    private (MvIndex, MvController) BuildMv()
    {
        var tracks = new MvIndex(async tag =>
            !IsSandboxMode && LiveApiClient is { } client && IsCurrent(client)
                ? await client.GetMvListAsync(tag, canAdmin: CanSettings)
                : new MvListAnswer("", [], false, false));
        var mv = new MvController(new MvHost(this));
        mv.Changed += () =>
        {
            // 控制器确认这一次打开仍有效后，才把新播放器交给画面。
            if (mv.Player is MvPlayer player && player != _mvPlayer)
            {
                _mvPlayer = player;
                MvPlayerChanged?.Invoke(player);
            }
            ReturnMvOutput();
            if (Mv.Show is not { Phase: MvPhase.Failed } failed) return;
            MvTracks.Forget(failed.Track.Id); // 重试时重新读一遍，文件可能换过
            _ = MvTracks.RefreshAsync(MvIndex.AtLeast);
        };
        return (tracks, mv);
    }

    private void OnUi(Action act)
    {
        if (MainWindow?.DispatcherQueue is not { HasThreadAccess: false } queue) act();
        else queue.TryEnqueue(() => act());
    }

    /// <summary>换服务器、退出登录：停下 MV，上一家的清单也不留。</summary>
    private void LeaveMv() => OnUi(() =>
    {
        Mv.Abandon();
        MvTracks.Reset();
        HotComments.ClearCache();
    });

    private void DisposeMv()
    {
        try { Microsoft.Win32.SystemEvents.SessionSwitch -= OnSessionSwitch; }
        catch { }
        Mv.Abandon();
    }

    /// <summary>主窗口的时钟每次都叫：音量跟着走，歌在别处响了就让开。</summary>
    internal void TickMv()
    {
        Mv.Watch();
        if (_mvPlayer is { } player) player.Volume = PlaybackStore.LocalVolume;
        ReturnMvOutput();
        var now = DateTimeOffset.UtcNow;
        if (Mv.Show is { Phase: MvPhase.On or MvPhase.Failed } && now - _mvFarAsked >= FarEvery)
        {
            _mvFarAsked = now;
            _ = Mv.WatchFarAsync();
        }
        if (_windowShown) _ = MvTracks.RefreshAsync(MvIndex.Every);
    }

    /// <summary>MV 没在放，独占输出就还给歌。</summary>
    private void ReturnMvOutput()
    {
        if (Mv.Show is null or { Phase: MvPhase.Held or MvPhase.Blocked or MvPhase.Failed }) PlaybackStore.ReturnMvOutput();
    }

    /// <summary>主窗口最小化或收进托盘就停下，不转成只放声音。</summary>
    internal void SetWindowShown(bool shown)
    {
        _windowShown = shown;
        Mv.SetVisible(_windowShown && !_sessionLocked);
    }

    private void OnSessionSwitch(object? sender, Microsoft.Win32.SessionSwitchEventArgs args) => OnUi(() =>
    {
        if (args.Reason is Microsoft.Win32.SessionSwitchReason.SessionLock or Microsoft.Win32.SessionSwitchReason.ConsoleDisconnect
            or Microsoft.Win32.SessionSwitchReason.RemoteDisconnect) _sessionLocked = true;
        else if (args.Reason is Microsoft.Win32.SessionSwitchReason.SessionUnlock or Microsoft.Win32.SessionSwitchReason.ConsoleConnect
            or Microsoft.Win32.SessionSwitchReason.RemoteConnect) _sessionLocked = false;
        else return;
        Mv.SetVisible(_windowShown && !_sessionLocked);
    });

    /// <summary>这个视频在这台电脑上能不能放。</summary>
    internal MvVerdict MvVerdictOf(MvItem item) => MvRules.Verdict(item, _mvAbility);

    /// <summary>没播过 MV 时先查一次系统解码能力，避免更换窗口标不出「这台电脑放不了」。</summary>
    internal async Task<MvAbility> EnsureMvAbilityAsync()
    {
        if (_mvAbilityAsked) return _mvAbility;
        var ability = await MvCodecs.AskAsync();
        _mvAbility = ability;
        _mvAbilityAsked = true;
        return ability;
    }

    // 播放键、媒体键、全局快捷键、托盘和小窗口都走下面几个：看 MV 时管 MV，其余时候和原来一样管歌。

    /// <summary>按键现在归 MV 时，到界面线程上去做。</summary>
    private bool MvTakes(Action act)
    {
        if (!Mv.OwnsKeys) return false;
        OnUi(() => { if (Mv.OwnsKeys) act(); });
        return true;
    }

    /// <summary>播放键该画成什么样。</summary>
    public bool ShowsPlaying => Mv.OwnsKeys ? Mv.Playing : PlaybackStore.IsPlaying;

    public Task TogglePlayAsync() => MvTakes(Mv.Toggle) ? Task.CompletedTask : PressSongAsync(!PlaybackStore.IsPlaying);
    public Task PlayAsync() => MvTakes(Mv.Play) ? Task.CompletedTask : PressSongAsync(true);
    public Task PauseAsync() => MvTakes(Mv.Pause) ? Task.CompletedTask : PressSongAsync(false);

    private Task PressSongAsync(bool play)
    {
        if (Mv.Show is null) return SetSongAsync(play);
        OnUi(async () =>
        {
            Mv.SongKey(play);
            if (play && Mv.Show is null) await PlaybackStore.ReturnMvOutput(); // 独占输出先还回来再出声
            try { await SetSongAsync(play); }
            catch (Exception error) { CoreBridge.Diagnostics.DiagLog.W("MV", "按键没能传给歌曲", error); }
        });
        return Task.CompletedTask;
    }

    private Task SetSongAsync(bool play) => PlaybackStore.IsPlaying == play ? Task.CompletedTask : PlaybackStore.TogglePlayPauseAsync();

    public Task NextTrackAsync() => MvTakes(Mv.Skip) ? Task.CompletedTask : ChangeSongAsync(true);
    public Task PreviousTrackAsync() => MvTakes(() => Mv.SeekTo(0)) ? Task.CompletedTask : ChangeSongAsync(false);

    private Task ChangeSongAsync(bool next)
    {
        if (Mv.Show?.Phase == MvPhase.Opening) OnUi(Mv.Abandon);
        return next ? PlaybackStore.NextAsync() : PlaybackStore.PreviousAsync();
    }

    public Task StopPlaybackAsync()
    {
        if (MvTakes(Mv.Stop)) return Task.CompletedTask;
        if (Mv.Show is not null) OnUi(Mv.Stop);
        return PlaybackStore.StopAsync();
    }
    public Task SeekPlaybackAsync(TimeSpan to) => MvTakes(() => Mv.SeekTo(to.TotalSeconds)) ? Task.CompletedTask : PlaybackStore.CommitSeekAsync(to);

    /// <summary>调音量，返回调完的百分比。MV 从本机出声，看它的时候调本机的。</summary>
    public int NudgeVolume(float by)
    {
        if (Mv.OwnsKeys) return (int)Math.Round((PlaybackStore.LocalVolume = Math.Clamp(PlaybackStore.LocalVolume + by, 0f, 1f)) * 100);
        PlaybackStore.SetVolume(PlaybackStore.Volume + by);
        return (int)Math.Round(PlaybackStore.Volume * 100);
    }

    private float _mvVolumeBefore = 0.5f;

    public void ToggleMute()
    {
        var store = PlaybackStore;
        if (!Mv.OwnsKeys || store.ActiveOutputTarget.Kind == OutputTargetKind.LocalDesktop) store.ToggleMute();
        else if (store.LocalVolume > 0.0001f) (_mvVolumeBefore, store.LocalVolume) = (store.LocalVolume, 0f);
        else store.LocalVolume = Math.Max(0.15f, _mvVolumeBefore);
    }

    private sealed class MvHost(AppServices app) : IMvHost
    {
        public IMvDeck Deck => app.PlaybackStore.Mv;

        public Task<IReadOnlyList<MvItem>> ItemsAsync(string track) =>
            app.LiveApiClient is { } client && app.IsCurrent(client)
                ? app.MvTracks.ItemsAsync(track, id => client.GetMvItemsAsync(id))
                : throw new MvException(MvTrouble.Offline);

        public async Task<MvAbility> AbilityAsync()
        {
            var ability = await MvCodecs.AskAsync();
            app._mvAbility = ability;
            app._mvAbilityAsked = true;
            return ability;
        }

        /// <summary>纯听模式和本机都没有远处的设备可停。</summary>
        public Task<IMvFar?> FarOfAsync(string track)
        {
            var target = app.PlaybackStore.ActiveOutputTarget;
            if (!app.CanUseHomeControl || target.Kind == OutputTargetKind.LocalDesktop || app.LiveApiClient is not { } client)
                return Task.FromResult<IMvFar?>(null);
            var store = app.PlaybackStore;
            return MvFarLine.FindAsync(track, target, new MvFarLine(client, target, () => app.CanUseHomeControl),
                wasOn: store.IsPlaying && store.CurrentTrack?.Id == track);
        }

        public async Task<IMvPlayer> PlayerAsync(TrackItem track, MvItem item, double at, IMvEars ears)
        {
            if (app.LiveApiClient is not { } client || app.MainWindow is not { } window) throw new MvException(MvTrouble.Offline);
            await app.PlaybackStore.BorrowOutputForMvAsync();
            var player = await MvPlayer.OpenAsync(client.OpenMvFile(track.Id, item.Id), item, at, ears,
                app.AudioEngine.SelectedDeviceId, () => app.PlaybackStore.LocalVolume, window.DispatcherQueue);
            player.Closing += () =>
            {
                if (!ReferenceEquals(app._mvPlayer, player)) return;
                app._mvPlayer = null;
                app.MvPlayerChanged?.Invoke(null);
            };
            return player;
        }

        public void Tell(string text) => app.MainWindow?.ShowToast(text);
    }
}
