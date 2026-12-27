using System.Globalization;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>一个 MV 文件夹。Error：missing 找不到、denied 没权限、empty 是空的、covered 已经会自动找或包含在别的里面。Deploy 表示安装或启动配置里指定的目录。</summary>
public sealed record MvFolderInfo(string Dir, int Videos, string Error = "", bool Deploy = false);

/// <summary>「MV 文件夹」和不用添加、自动会找的音乐文件夹。</summary>
public sealed record MvFoldersState(
    IReadOnlyList<MvFolderInfo> Folders,
    IReadOnlyList<MvFolderInfo> Auto,
    IReadOnlyList<string> Covered,
    bool Scanning);

/// <summary>读「MV 文件夹」的结果。Supported 为 false 表示旧服务端没有这个接口，设置页不显示这一项。</summary>
public sealed record MvFoldersAnswer(MvFoldersState? State, bool Supported, string Error)
{
    public static MvFoldersAnswer Unsupported { get; } = new(null, false, "");
}

/// <summary>「MV 文件夹」的文案和小规则，与网页 web/src/components/MVFoldersCard.tsx、web/src/mv.ts 一致。</summary>
public static class MvFolderRules
{
    public static bool Inside(string dir, string parent)
    {
        static string Slash(string value) => value.TrimEnd('/') + "/";
        return Slash(dir).StartsWith(Slash(parent), StringComparison.Ordinal);
    }

    public static string Last(string dir)
    {
        var parts = dir.Split('/', StringSplitOptions.RemoveEmptyEntries);
        return parts.Length > 0 ? parts[^1] : dir;
    }

    public static string Trouble(string error) => error switch
    {
        "missing" => "现在找不到",
        "denied" => "没有读取权限",
        "empty" => "是空的",
        _ => error,
    };

    public static string Status(MvFolderInfo folder, IReadOnlyList<MvFolderInfo> auto, bool scanning)
    {
        if (folder.Error == "covered")
            return auto.Any(a => Inside(folder.Dir, a.Dir))
                ? (folder.Deploy ? "这里已经会自动找" : "这里已经会自动找，可以移除")
                : (folder.Deploy ? "没有单独扫描" : "没有单独扫描，可以移除");
        if (folder.Error.Length > 0) return Trouble(folder.Error);
        if (scanning && folder.Videos == 0) return "正在找视频…";
        return $"{folder.Videos.ToString("N0", CultureInfo.InvariantCulture)} 个视频";
    }

    /// <summary>有安装时指定的 MV 文件夹时，底部补一句说明来源，与网页逐字一致。</summary>
    public static string DeployNote(IEnumerable<MvFolderInfo> folders, bool packaged) =>
        folders.Any(f => f.Deploy)
            ? packaged
                ? "标着「安装时指定」的目录来自飞牛「应用设置 → MV 文件夹」，改它要去那里；在网页上添加或移除其他文件夹不受影响。"
                : "标着「安装时指定」的目录来自启动配置（TRACKFERRY_MV_DIR）；在网页上添加或移除其他文件夹不受影响。"
            : "";

    /// <summary>要加的目录没有单独保存时，按各自的原因说。</summary>
    public static string CoveredWhy(string dir, IReadOnlyList<string> auto, IReadOnlyList<string> before, IReadOnlyList<string> after)
    {
        var last = Last(dir);
        if (auto.Any(d => Inside(dir, d))) return $"「{last}」在音乐文件夹里，已经会自动找，不用加。";
        var holder = after.FirstOrDefault(d => Inside(dir, d));
        if (holder is null) return $"「{last}」没有保存。";
        if (Inside(holder, dir)) return $"「{last}」已经添加过了。";
        return before.Any(d => Inside(d, dir) && Inside(dir, d))
            ? $"原来的「{last}」已包含在「{Last(holder)}」里。"
            : $"「{last}」已经包含在「{Last(holder)}」里，不用加。";
    }

    public static string SaveNote(IReadOnlyList<string> covered, IReadOnlyList<string> auto, IReadOnlyList<string> before, IReadOnlyList<string> after, string added)
    {
        var twice = added.Length > 0 && before.Any(d => Inside(d, added) && Inside(added, d));
        IReadOnlyList<string> shown = covered.Count > 0 || !twice
            ? covered
            : added.Length > 0 ? new[] { added } : Array.Empty<string>();
        return string.Concat(shown.Select(d => CoveredWhy(d, auto, before, after)));
    }

    /// <summary>自动找的音乐文件夹读不到时的那句话；error 用 missing 或 denied。</summary>
    public static string ReadNote(IEnumerable<MvFolderInfo> auto, string error, bool packaged)
    {
        var those = auto.Where(f => f.Error == error).Select(f => $"「{f.Dir}」").ToList();
        if (those.Count == 0) return "";
        var tail = packaged
            ? "到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。"
            : error == "missing"
                ? "在 compose.yaml 的 volumes 里把音乐文件夹只读挂到这个路径，再执行 docker compose up -d。"
                : "在 NAS 上给它读取权限。";
        return string.Join("、", those) + "读不到，里面的 MV 找不出来。" + tail;
    }
}

/// <summary>
/// 保存 MV 文件夹后按退避间隔再取，直到扫完；扫完、出错或关闭页面就停。
/// 保存时先叫刷新一次，去掉的 MV 标能马上消失；扫描中视频数变了也叫刷新。
/// </summary>
public sealed class MvFolderWatch : IDisposable
{
    private readonly Func<CancellationToken, Task<MvFoldersAnswer>> _fetch;
    private readonly Action _onRefresh;
    private readonly TimeSpan[] _waits;
    private CancellationTokenSource? _cts;
    private int _gen;
    private int _prevCount;
    private bool _waiting;

    public MvFolderWatch(
        Func<CancellationToken, Task<MvFoldersAnswer>> fetch,
        Action onRefresh,
        IReadOnlyList<TimeSpan>? waits = null)
    {
        _fetch = fetch;
        _onRefresh = onRefresh;
        _waits = waits?.ToArray() ?? new[]
        {
            TimeSpan.FromSeconds(1), TimeSpan.FromSeconds(1), TimeSpan.FromSeconds(1.5),
            TimeSpan.FromSeconds(2), TimeSpan.FromSeconds(3), TimeSpan.FromSeconds(5),
        };
    }

    public bool Waiting => _waiting;

    public event Action<MvFoldersState>? Updated;
    public event Action<string>? Failed;

    private static int CountOf(MvFoldersState state) =>
        state.Folders.Sum(f => f.Videos) + state.Auto.Sum(f => f.Videos);

    public void Feed(MvFoldersState state, bool saved = false)
    {
        Stop();
        _prevCount = CountOf(state);
        if (!state.Scanning)
        {
            if (saved) _onRefresh();
            return;
        }
        _waiting = true;
        if (saved) _onRefresh();
        var gen = _gen;
        var cts = new CancellationTokenSource();
        _cts = cts;
        _ = PollAsync(gen, cts.Token);
    }

    public void Stop()
    {
        _gen++;
        _waiting = false;
        _cts?.Cancel();
        _cts?.Dispose();
        _cts = null;
    }

    public void Dispose() => Stop();

    private async Task PollAsync(int gen, CancellationToken ct)
    {
        try
        {
            for (var step = 0; ; step++)
            {
                await Task.Delay(_waits[Math.Min(step, _waits.Length - 1)], ct);
                if (gen != _gen) return;
                var answer = await _fetch(ct);
                if (gen != _gen) return;
                if (!answer.Supported || answer.State is null)
                {
                    _waiting = false;
                    Failed?.Invoke(answer.Error.Length > 0 ? answer.Error : "暂时读不到 MV 文件夹。");
                    return;
                }
                var state = answer.State;
                var count = CountOf(state);
                var grew = count != _prevCount;
                _prevCount = count;
                if (!state.Scanning) _waiting = false;
                Updated?.Invoke(state);
                if (state.Scanning)
                {
                    if (grew) _onRefresh();
                    continue;
                }
                _onRefresh();
                return;
            }
        }
        catch (OperationCanceledException) { }
    }
}
