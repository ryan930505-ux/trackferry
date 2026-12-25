using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>
/// 一台设备现在放着什么。<c>Entry</c> 认得出是不是同一次播放：
/// 电视和投屏是列表里的条目，音箱是播放记录的编号。
/// </summary>
public sealed record MvFarReading(bool There, bool On, string Track, string Entry)
{
    public static readonly MvFarReading Nothing = new(false, false, "", "");
    public string Revision { get; init; } = "";
    public int Index { get; init; }
    public int Count { get; init; }
}

/// <summary>对设备做的几件事，由服务端客户端来办。</summary>
public interface IMvFarLine
{
    Task<MvFarReading> ReadAsync();
    Task PauseAsync(MvFarReading now);
    /// <param name="action">play 或 next</param>
    Task PressAsync(string action, MvFarReading now);
}

/// <summary>选中的音箱、电视或投屏，它正放着 MV 的那首歌。</summary>
public sealed class MvFarDevice(OutputTarget target, MvFarReading seen, IMvFarLine line) : IMvFar
{
    private readonly string _entry = seen.Entry;
    private MvFarReading _latest = seen;

    public string Name => target.Name;

    public Task StopAsync() => line.PauseAsync(_latest);

    public async Task<MvFarState> StateAsync()
    {
        _latest = await line.ReadAsync();
        return !_latest.There ? MvFarState.Gone
            : _latest.Entry != _entry ? MvFarState.Other
            : _latest.On ? MvFarState.Playing : MvFarState.Held;
    }

    // 都在刚问过状态之后叫，用的是最新的列表版本
    public Task ResumeAsync() => line.PressAsync("play", _latest);

    /// <summary>电视和投屏只有一首时，「下一首」会把这首从头再放；是不是只有一首，到这时才看。音箱放完一首自己会接歌。</summary>
    public Task NextAsync() => target.Kind != OutputTargetKind.XiaoAiSpeaker && _latest.Count <= 1
        ? Task.CompletedTask
        : line.PressAsync("next", _latest);
}

/// <summary>经服务端遥控一台设备。纯听模式一律不碰。</summary>
public sealed class MvFarLine(Data.HttpTrackFerryApiClient api, OutputTarget target, Func<bool> allowed) : IMvFarLine
{
    private static readonly MvFarReading NotOurs = new(true, false, "", "\0");

    public Task<MvFarReading> ReadAsync() => allowed() ? api.ReadMvFarAsync(target) : Task.FromResult(NotOurs);
    public Task PauseAsync(MvFarReading now) => allowed() ? api.PauseMvFarAsync(target, now) : Task.CompletedTask;
    public Task PressAsync(string action, MvFarReading now) => allowed() ? api.PressMvFarAsync(target, action, now) : Task.CompletedTask;

    /// <summary>选中的设备正在放这首时才管它；放的是别的歌、停着或没在放，都不动。</summary>
    /// <param name="wasOn">界面上最后看到它在放这首；问不到时靠这个决定要不要拦下 MV。</param>
    public static async Task<IMvFar?> FindAsync(string track, OutputTarget target, IMvFarLine line, bool wasOn)
    {
        MvFarReading now;
        try { now = await line.ReadAsync(); }
        catch (MvFarException error)
        {
            if (!wasOn) return null;
            throw new MvFarException($"{target.Name}上可能还在放这首歌，但问不到它的状态：{error.Message.TrimEnd('。')}。两边一起响会很乱，所以 MV 先不放。");
        }
        return now.There && now.On && now.Track == track ? new MvFarDevice(target, now, line) : null;
    }
}
