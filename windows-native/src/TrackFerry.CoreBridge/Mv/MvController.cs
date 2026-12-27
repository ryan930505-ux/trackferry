using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Mv;

public enum MvPhase
{
    /// <summary>问信息、看能不能放；歌还没停</summary>
    Opening,
    /// <summary>等音箱或电视停下</summary>
    Hushing,
    /// <summary>没停下来，MV 不出声</summary>
    Held,
    On,
    /// <summary>放不了，歌接着放</summary>
    Blocked,
    /// <summary>中途断了</summary>
    Failed,
}

public enum MvTrouble
{
    None,
    /// <summary>文件不在了</summary>
    Gone,
    /// <summary>连不上服务端</summary>
    Offline,
    /// <summary>放到一半断开</summary>
    Cut,
    /// <summary>登录失效</summary>
    SignedOut,
    /// <summary>解不开</summary>
    Undecodable,
}

public sealed record MvShow(TrackItem Track, MvPhase Phase = MvPhase.Opening)
{
    public string Why { get; init; } = "";
    /// <summary>正在请它停下的那台设备</summary>
    public string Far { get; init; } = "";
    public IReadOnlyList<MvItem> Items { get; init; } = [];
    public MvItem? Item { get; init; }
    /// <summary>已经有画面了</summary>
    public bool Seen { get; init; }
}

/// <summary>MV 自己的播放器，与放歌的那个互不相干；换视频或关掉就释放，不重复用。</summary>
public interface IMvPlayer : IDisposable
{
    /// <summary>用户要它放着，不管这会儿是不是在等数据。</summary>
    bool Playing { get; }
    bool Waiting { get; }
    double Position { get; }
    double Duration { get; }
    double Loaded { get; }
    void Play();
    void Pause();
    void Seek(double seconds);
}

/// <summary>播放器要说的事。都在界面线程上、建好播放器以后才会来。</summary>
public interface IMvEars
{
    void Changed();
    void FirstFrame();
    /// <summary>拆开文件后才发现有一样解不了。</summary>
    void Unplayable(MvVerdict verdict);
    void Ended();
    void Failed(MvTrouble trouble);
}

/// <summary>读视频信息或打开视频没成。</summary>
public sealed class MvException(MvTrouble trouble, string message = "") : Exception(message)
{
    public MvTrouble Trouble { get; } = trouble;
}

/// <summary>看 MV 要向外面借的东西。</summary>
public interface IMvHost
{
    IMvDeck Deck { get; }
    /// <summary>这首歌的视频；读不到时抛出 <see cref="MvException"/>。</summary>
    Task<IReadOnlyList<MvItem>> ItemsAsync(string track);
    /// <summary>问系统认得哪些格式。</summary>
    Task<MvAbility> AbilityAsync();
    /// <summary>选中的那台设备正在放这首时才有；没问到又说不准时抛出 <see cref="MvFarException"/>。</summary>
    Task<IMvFar?> FarOfAsync(string track);
    /// <summary>建好播放器，从 <paramref name="at"/> 秒开始，先不放；打不开时抛出 <see cref="MvException"/>。</summary>
    Task<IMvPlayer> PlayerAsync(TrackItem track, MvItem item, double at, IMvEars ears);
    void Tell(string text);
}

/// <summary>
/// 看 MV：现在看的是哪个、放到哪里。整个应用只有一份，都在界面线程上用。
/// 放不放得了先问清楚再停歌，所以放不了的时候歌根本不会断。
/// </summary>
public sealed class MvController(IMvHost host)
{
    private enum Exit { Back, End, Away }

    private MvShow? _show;
    private MvLeave? _leave;
    private MvLeave? _leaving;  // 上一次关掉的，那台设备可能还没接着放
    private MvLeave? _carried;  // 拦下来的上一次，等这次接过去
    private IMvPlayer? _player;
    private int _run;         // 每次重来、换片或关掉加一，等回来的旧结果对不上就不算
    private bool _wants;      // 用户要它放：请歌停下的途中按了暂停、锁屏或定时到点，都会改它
    private bool _visible = true;
    private bool _farHeld;
    private bool _farAsking;
    private double _at;
    private string? _before;  // 打开时本机队列里是哪首；歌还没停之前换了，就是别处送来了新的

    public event Action? Changed;

    public MvShow? Show => _show;
    public IMvPlayer? Player => _player;
    public bool Visible => _visible;
    public bool Playing => _player?.Playing ?? (_show?.Phase == MvPhase.Hushing && _wants);
    public bool Waiting => _player?.Waiting ?? _show?.Phase is MvPhase.Opening or MvPhase.Hushing;
    public double Position => _player?.Position ?? _at;
    public double Duration => _player is { Duration: > 0 } player ? player.Duration : (_show?.Item?.DurationMs ?? 0) / 1000.0;
    public double Loaded => _player?.Loaded ?? 0;

    /// <summary>播放、暂停和媒体键现在归 MV；还没打开、放不了、断开，或窗口看不见时归歌曲。</summary>
    public bool OwnsKeys => _visible && _show?.Phase is MvPhase.On or MvPhase.Hushing;

    public void Open(TrackItem track)
    {
        if (_show is not null) return;
        _show = new MvShow(track);
        _at = 0;
        _wants = true;
        _ = StartAsync(0);
    }

    /// <summary>问清楚有哪些视频、放哪一个，再停歌、开始放。</summary>
    private async Task StartAsync(double at)
    {
        var run = ++_run;
        DropPlayer();
        if (_leaving?.Recall() == true) // 刚关掉就重开，或放不了时又换了一个：上一次的「接着放」作废
        {
            _carried = _leaving;
            _leaving = null;
        }
        _at = at;
        if (_leave is null) _before = host.Deck.Song()?.Key;
        Patch(s => s with { Phase = MvPhase.Opening, Why = "", Far = "", Seen = false });
        try
        {
            var track = _show!.Track;
            var kept = _show.Item;
            var items = await host.ItemsAsync(track.Id);
            if (run != _run) return;
            if (items.Count == 0)
            {
                Fail("这首歌的 MV 已经不在了。");
                return;
            }
            var can = await host.AbilityAsync();
            if (run != _run) return;
            var item = items.FirstOrDefault(x => x.Id == kept?.Id) is { } same && MvRules.Verdict(same, can).Fit != MvFit.No
                ? same : MvRules.Choose(items, can);
            Patch(s => s with { Items = items, Item = item });
            if (item is null)
            {
                Block(MvRules.WhyNot(MvRules.Verdict(items[0], can)));
                return;
            }
            if (item.Id != kept?.Id) _at = 0;
            if (!await HushAsync(run, track)) return;
            var player = await host.PlayerAsync(track, item, _at, new Ears(this, run));
            if (run == _run) Watch(); // 等播放器时可能已经切歌，赶在下一次定时检查前让开
            if (run != _run)
            {
                player.Dispose();
                return;
            }
            _player = player;
            Patch(s => s with { Phase = MvPhase.On });
            if (_wants && _visible) player.Play();
        }
        catch (Exception error)
        {
            if (run != _run) return;
            if (error is MvException { Trouble: MvTrouble.Undecodable }) Undecodable();
            else if (error is MvException known) Fail(Say(known));
            else
            {
                Diagnostics.DiagLog.E("MV", "打开 MV 失败", error);
                Fail("MV 没能打开。");
            }
        }
        Changed?.Invoke();
    }

    /// <summary>每次都重新问一次音箱，不用上回的状态。返回 false 就不往下放。</summary>
    private async Task<bool> HushAsync(int run, TrackItem track)
    {
        if (_leaving is { } last)
        {
            await last.Settled; // 上一次的「接着放」已经发出去了，等它生效再问，才停得住
            if (run != _run) return false;
            _leaving = null;
        }
        IMvFar? far = null;
        MvFarException? trouble = null;
        if (_carried is null)
        {
            try { far = await host.FarOfAsync(track.Id); }
            catch (MvFarException error) { trouble = error; }
        }
        if (run != _run) return false;
        if (NewSong())
        {
            Close(Exit.Away);
            return false;
        }
        if (_leave is null || _leave.Over)
        {
            if (trouble is null)
            {
                _leave = new MvLeave(track.Id, host.Deck, far, host.Tell, _carried);
                _carried = null;
            }
        }
        else if (trouble is null) _leave.Renew(far);
        if (trouble is not null)
        {
            Hold(trouble.Message);
            return false;
        }
        _farHeld = false;
        if (_leave!.Far is not { } asked || _leave.Hushed) return true;
        Patch(s => s with { Phase = MvPhase.Hushing, Far = asked.Name });
        try { await _leave.HushAsync(); }
        catch (Exception error)
        {
            if (run != _run) return false;
            var other = false;
            try { other = await asked.StateAsync() == MvFarState.Other; }
            catch { /* 问不到，就按没停下来说 */ }
            if (run != _run) return false;
            if (other) // 它自己换了别的歌，不用停，MV 让开
            {
                Close(Exit.Away);
                return false;
            }
            var why = (error is MvFarException ? error.Message : "没有回应").TrimEnd('。');
            Hold($"{asked.Name}没有停下来：{why}。两边一起响会很乱，所以 MV 先不放。");
            return false;
        }
        return run == _run;
    }

    public void Retry()
    {
        if (_show?.Phase is not (MvPhase.Held or MvPhase.Failed)) return;
        Want(true);
        _ = StartAsync(_at);
    }

    /// <summary>换成另一个视频，从头放。</summary>
    public void Swap(MvItem item)
    {
        if (_show is null || item.Id == _show.Item?.Id && _show.Phase == MvPhase.On) return;
        Want(true);
        Patch(s => s with { Item = item });
        _ = StartAsync(0);
    }

    /// <summary>管理员改了这首歌的 MV：用新的列表接着放；不要了或空了就关掉。</summary>
    public async Task ApplyItemsAsync(IReadOnlyList<MvItem> items, Func<bool>? currentSave = null)
    {
        if (_show is not { } before) return;
        if (items.Count == 0)
        {
            Close(Exit.Back);
            return;
        }
        var trackId = before.Track.Id;
        var run = _run;
        var can = await host.AbilityAsync();
        if (run != _run || _show is null || _show.Track.Id != trackId || currentSave?.Invoke() == false) return;
        var current = _show.Item;
        var same = current is not null ? items.FirstOrDefault(x => x.Id == current.Id) : null;
        var next = same is not null && MvRules.Verdict(same, can).Fit != MvFit.No ? same : MvRules.Choose(items, can);
        if (next is not null && next.Id == current?.Id && _show.Phase == MvPhase.On)
        {
            Patch(s => s with { Items = items });
            return;
        }
        if (next is null)
        {
            Patch(s => s with { Items = items, Item = null });
            Block(MvRules.WhyNot(MvRules.Verdict(items[0], can)));
            return;
        }
        Want(true);
        Patch(s => s with { Items = items, Item = next });
        _ = StartAsync(0);
    }

    /// <summary>停止键取消尚未完成的打开。已经在看时仍当暂停，不让原来的歌接着响。</summary>
    public void Stop()
    {
        if (_show?.Phase is MvPhase.Opening or MvPhase.Hushing) Abandon();
        else if (OwnsKeys) Pause();
        else SongKey(play: false);
    }

    public void Toggle()
    {
        if (Playing) Pause(); else Play();
    }

    public void Play()
    {
        if (!OwnsKeys) return;
        Want(true);
        _player?.Play();
        Changed?.Invoke();
    }

    public void Pause()
    {
        if (!OwnsKeys) return;
        Want(false);
        _player?.Pause();
        Changed?.Invoke();
    }

    /// <summary>不是用户按的停：锁屏、休眠或收起窗口。退出后歌照样接着放。</summary>
    public void Halt()
    {
        if (_show is null) return;
        _wants = false;
        _player?.Pause();
        Changed?.Invoke();
    }

    /// <summary>MV 断开、没放成或窗口看不见时，播放、暂停键归歌曲，但 MV 也要知道按了什么：按了播放就让开，按了暂停退出后就不再响。</summary>
    public void SongKey(bool play)
    {
        if (_show is null || OwnsKeys || _leave is not { Over: false } leave) return;
        if (play) Close(Exit.Away);
        else leave.Rest = true;
    }

    /// <summary>用户自己按的播放或暂停，以最后一次为准。</summary>
    private void Want(bool play)
    {
        _wants = play;
        if (_leave is not null) _leave.Rest = !play;
    }

    public void SeekTo(double seconds)
    {
        if (_player is not { } player) return;
        var total = Duration;
        player.Seek(Math.Clamp(seconds, 0, total > 0 ? total : double.MaxValue));
        Changed?.Invoke();
    }

    public void Jump(double by) => SeekTo(Position + by);

    /// <summary>「下一首」：关掉 MV，放下一首。</summary>
    public void Skip()
    {
        if (!OwnsKeys) return;
        if (_leave is { } waiting) waiting.Rest = false; // 自己按的下一首，前面暂停过也照放
        if (_leave is not { Over: false } leave) Close(Exit.Away);
        else if (leave.Far is not null || host.Deck.Song() is not { Count: > 1 }) Close(Exit.End);
        else
        {
            Close(Exit.Away);
            host.Deck.Next();
        }
    }

    /// <summary>中途关掉。</summary>
    public void Close() => Close(Exit.Back);

    /// <summary>退出登录、换服务器、换使用模式或关掉应用：停下，歌也不自己响。</summary>
    public void Abandon()
    {
        _leaving?.Recall();
        _leaving = null;
        Close(Exit.Away);
    }

    /// <summary>睡眠定时到了：一起停，关掉以后歌也不再响。</summary>
    public void Sleep()
    {
        if (_show is null) return;
        _wants = false;
        _player?.Pause();
        (_leave ?? _carried)?.Drop();
        _carried = null;
        Changed?.Invoke();
    }

    /// <summary>锁屏、休眠或收起窗口就停下，不转成只放声音；回来以后由用户自己接着放。</summary>
    public void SetVisible(bool visible)
    {
        if (_visible == visible) return;
        _visible = visible;
        if (!visible) Halt();
        else if (_show is not null) Changed?.Invoke();
    }

    /// <summary>歌在本机响了，MV 就让开。常叫，很便宜。</summary>
    public void Watch()
    {
        if (_show is not { Phase: not MvPhase.Blocked }) return;
        if (_leave is null ? NewSong() : host.Deck.Song()?.On == true) Close(Exit.Away);
    }

    /// <summary>歌还没请它停，本机却放起了另一首。打开前就在放的那首不算。</summary>
    private bool NewSong() => _leave is null && host.Deck.Song() is { On: true } song && song.Key != _before;

    /// <summary>别处又放起这首，或直接换成另一首，MV 也让开。几秒叫一次。</summary>
    public async Task WatchFarAsync()
    {
        if (_farAsking || _show?.Phase is not (MvPhase.On or MvPhase.Failed) || _leave is not { Over: false, Hushed: true, Far: { } far }) return;
        var run = _run;
        _farAsking = true;
        try
        {
            var state = await far.StateAsync();
            if (run != _run) return;
            if (state == MvFarState.Held) _farHeld = true;
            else if (state == MvFarState.Other || state == MvFarState.Playing && _farHeld) Close(Exit.Away);
        }
        catch { /* 这次没问到，下次再问 */ }
        finally { _farAsking = false; }
    }

    private void Close(Exit how)
    {
        if (_show is null) return;
        _run++;
        var leave = TakeLeave();
        DropPlayer(); // 先放开声音，再让歌接着放
        _show = null;
        _at = 0;
        switch (how)
        {
            case Exit.Back: leave?.Back(); _leaving = leave ?? _leaving; break;
            case Exit.End: leave?.Done(); _leaving = leave ?? _leaving; break;
            default: leave?.Drop(); break;
        }
        Changed?.Invoke();
    }

    private MvLeave? TakeLeave()
    {
        var leave = _leave ?? _carried;
        _leave = _carried = null;
        return leave;
    }

    private void DropPlayer()
    {
        var player = _player;
        _player = null;
        player?.Dispose();
    }

    private void Hold(string why) => Patch(s => s with { Phase = MvPhase.Held, Why = why });

    private void Fail(string why)
    {
        _run++; // 还在路上的结果不算了
        if (_player is { } player) _at = player.Position;
        DropPlayer();
        Patch(s => s with { Phase = MvPhase.Failed, Why = why });
    }

    /// <summary>放不了：说清原因，歌接着放。</summary>
    private void Block(string why)
    {
        _run++;
        DropPlayer();
        var leave = TakeLeave();
        _leaving = leave ?? _leaving;
        leave?.Back(); // 先接上歌再说明，界面才知道歌有没有在放
        Patch(s => s with { Phase = MvPhase.Blocked, Why = why, Seen = false });
    }

    private void Undecodable() => Block(MvRules.WhyNot(new MvVerdict(MvFit.Try)));

    private static string Say(MvException error) => error.Trouble switch
    {
        MvTrouble.Gone => "这个 MV 的文件不在了，可能被移走或删除。",
        MvTrouble.Cut => "MV 放到一半断开了。",
        MvTrouble.SignedOut => "登录失效了，请重新登录。",
        _ => error.Message.Length > 0 ? error.Message : "连不上 TrackFerry，MV 停在这里了。",
    };

    private void Patch(Func<MvShow, MvShow> change)
    {
        if (_show is null) return;
        _show = change(_show);
        Changed?.Invoke();
    }

    private sealed class Ears(MvController mv, int run) : IMvEars
    {
        private bool Mine => run == mv._run && mv._show is not null;
        public void Changed() { if (Mine) mv.Changed?.Invoke(); }
        public void FirstFrame() { if (Mine) mv.Patch(s => s with { Seen = true }); }
        public void Unplayable(MvVerdict verdict) { if (Mine) mv.Block(MvRules.WhyNot(verdict)); }
        public void Ended() { if (Mine) mv.Close(Exit.End); }

        public void Failed(MvTrouble trouble)
        {
            if (!Mine) return;
            if (trouble == MvTrouble.Undecodable) mv.Undecodable();
            else mv.Fail(Say(new MvException(trouble)));
        }
    }
}
