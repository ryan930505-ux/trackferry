namespace TrackFerry.CoreBridge.Mv;

/// <summary>本机队列里眼前这首。<c>Key</c> 换了就说明中间放过别的。</summary>
public sealed record MvSong(string Key, string Track, bool On, int Count);

/// <summary>本机放歌的播放器，不管界面正看着哪台设备。</summary>
public interface IMvDeck
{
    MvSong? Song();
    void Pause();
    void Resume();
    void Next();
}

public enum MvFarState
{
    /// <summary>还停在这首</summary>
    Held,
    /// <summary>又响了</summary>
    Playing,
    /// <summary>已经不在了</summary>
    Gone,
    /// <summary>换了别的歌</summary>
    Other,
}

/// <summary>正在音箱、电视或投屏上放着的同一首歌。做不到时抛出 <see cref="MvFarException"/>，内容能直接给人看。</summary>
public interface IMvFar
{
    string Name { get; }
    /// <summary>停下来，确认停了才算成。</summary>
    Task StopAsync();
    /// <summary>现去问一次。</summary>
    Task<MvFarState> StateAsync();
    Task ResumeAsync();
    /// <summary>放下一首；只有这一首时不动它。</summary>
    Task NextAsync();
}

public sealed class MvFarException(string message) : Exception(message);

/// <summary>
/// 让正在放的歌给 MV 让出声音，并记住怎么回去；与网页 web/src/mv.ts 的 leave 对应。
/// 建出来时本机的歌就停了。都在界面线程上用。
/// </summary>
public sealed class MvLeave
{
    private readonly string _track;
    private readonly IMvDeck _deck;
    private readonly Action<string> _tell;
    private readonly MvSong? _song;
    private readonly bool _was;
    private readonly bool _mine;
    private readonly bool _farMine;
    private Task? _quiet; // 没请它停过，就不用管它
    private Going? _going; // 关掉以后还没发出的「接着放」或「下一首」
    private bool _deckDone; // 本机的歌上次关掉时已经接好

    private sealed class Going { public bool Sent, Recalled; }

    /// <param name="carry">上一次关掉后还没来得及接着放的那次：接过它请停的设备，最后关掉时再还回去。</param>
    public MvLeave(string track, IMvDeck deck, IMvFar? far, Action<string> tell, MvLeave? carry = null)
    {
        if (carry is not null) (far, _quiet) = (carry.Far, carry._quiet);
        _farMine = carry is null || carry._track == track;
        _track = track;
        _deck = deck;
        _tell = tell;
        Far = far;
        _song = deck.Song();
        _was = _song?.On == true;
        _mine = _song is not null && _song.Track == track;
        if (_was) deck.Pause();
    }

    public IMvFar? Far { get; private set; }
    public bool Over { get; private set; }
    /// <summary>用户最后一次按的是暂停：退出后歌也停着，看完不放下一首。</summary>
    public bool Rest { get; set; }
    /// <summary>眼前这首就是 MV 的歌。</summary>
    public bool Mine => _mine;
    /// <summary>关掉以后要对那台设备做的已经做完，不会抛出。</summary>
    public Task Settled { get; private set; } = Task.CompletedTask;
    /// <summary>别处的歌已经确认停下。</summary>
    public bool Hushed => _quiet is { IsCompletedSuccessfully: true };

    /// <summary>请别处的歌停下，确认停稳了才返回；失败了可以再叫一次。</summary>
    public async Task HushAsync()
    {
        if (Far is not { } far) return;
        var asked = _quiet ??= far.StopAsync();
        try { await asked; }
        catch
        {
            if (ReferenceEquals(_quiet, asked)) _quiet = null;
            throw;
        }
    }

    /// <summary>重试前刚问到的状态：又在放这首就得重新请它停；没在放而我们也没停过它，就不再管它。</summary>
    public void Renew(IMvFar? now)
    {
        if (now is not null)
        {
            Far = now;
            _quiet = null;
        }
        else if (!Hushed)
        {
            Far = null;
            _quiet = null;
        }
    }

    /// <summary>中途关掉：回到原来的歌和秒数。</summary>
    public void Back()
    {
        if (!Finish() || Rest) return;
        ResumeDeck();
        Settled = FarGoesAsync(far => far.ResumeAsync());
    }

    /// <summary>完整看完：眼前就是这首的放下一首，从别处点开的回到原来的歌；原来停着的都不动。</summary>
    public void Done()
    {
        if (!Finish() || Rest) return;
        if (Far is not null && _quiet is not null)
        {
            Settled = FarGoesAsync(far => _farMine ? far.NextAsync() : far.ResumeAsync());
            if (!_mine) ResumeDeck();
        }
        else if (!_mine) ResumeDeck();
        else if (_was && !_deckDone && Same() && _deck.Song()!.Count > 1) _deck.Next(); // 只有这一首时没有下一首，就停在这里
    }

    /// <summary>什么都不接：歌已经在别处响了，或睡眠定时到了。</summary>
    public void Drop() => Finish();

    /// <summary>又打开了 MV：还没发出的「接着放」作废。返回 false 说明没有，或已经发出去了。</summary>
    public bool Recall()
    {
        if (_going is not { Sent: false } going) return false;
        going.Recalled = true;
        _going = null;
        _deckDone = true;
        Over = false;
        return true;
    }

    private bool Finish()
    {
        if (Over) return false;
        return Over = true;
    }

    /// <summary>停的时候是哪首，现在还是哪首、还停着，才动它。</summary>
    private bool Same() => _deck.Song() is { On: false } now && now.Key == _song?.Key;

    private void ResumeDeck()
    {
        if (_was && !_deckDone && Same()) _deck.Resume();
    }

    private async Task FarGoesAsync(Func<IMvFar, Task> go)
    {
        if (Far is not { } far || _quiet is not { } asked) return;
        var going = _going = new Going();
        try { await asked; }
        catch // 没停下来，就还是它自己在放
        {
            going.Sent = true;
            return;
        }
        try
        {
            var state = await far.StateAsync();
            if (going.Recalled) return;
            going.Sent = true;
            switch (state)
            {
                case MvFarState.Gone:
                    _tell($"{far.Name}上的歌已经停了，要听就重新点一次");
                    return;
                case MvFarState.Other:
                    return;
            }
            await go(far); // 刚停下就关掉时，问到的可能还是「在放」，照样接
        }
        catch (Exception error)
        {
            if (going.Recalled) return;
            going.Sent = true;
            _tell($"{far.Name}没能接着放：{(error is MvFarException ? error.Message : "没有回应")}");
        }
    }
}
