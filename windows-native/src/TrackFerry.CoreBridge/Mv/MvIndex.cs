using System.Globalization;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>问清单的结果。<c>Tracks</c> 是 null 时说明没变或没问到，保持原样。</summary>
public sealed record MvListAnswer(
    string Tag,
    IReadOnlyCollection<string>? Tracks,
    bool HasVideos = false,
    bool? AdminSupported = null);

/// <summary>
/// 哪些歌有 MV。整份清单一次读回来，之后凭 ETag 问有没有变，不逐首请求。
/// 都在界面线程上用。
/// </summary>
public sealed class MvIndex(Func<string, Task<MvListAnswer>> ask, Func<DateTimeOffset>? now = null)
{
    public static readonly TimeSpan Every = TimeSpan.FromMinutes(5);
    public static readonly TimeSpan AtLeast = TimeSpan.FromSeconds(30);

    private readonly Func<DateTimeOffset> _now = now ?? (() => DateTimeOffset.UtcNow);
    private readonly Dictionary<string, IReadOnlyList<MvItem>> _items = new(StringComparer.Ordinal);
    private HashSet<string> _tracks = new(StringComparer.Ordinal);
    private string _tag = "";
    private DateTimeOffset _asked = DateTimeOffset.MinValue;
    private int _revision; // 换账号或改配后，之前读取的清单和视频不能再写回缓存
    private readonly Dictionary<string, int> _saving = new(StringComparer.Ordinal);
    private bool _anyVideo;
    private bool? _adminSupported;

    public event Action? Changed;

    public bool Has(string? track) => track is not null && _tracks.Contains(track);
    /// <summary>扫到过视频（哪怕一首都没配上），管理员菜单才显示「指定 MV」。</summary>
    public bool AnyVideo => _anyVideo;
    /// <summary>当前服务端是否支持 MV 管理接口（1.31.0 这类旧服务端不支持）。</summary>
    public bool AdminSupported => _adminSupported == true;

    /// <summary>只有曲库里编号为正整数的歌才能指定或更换 MV，在线歌不显示管理项。</summary>
    public static bool CanManageTrack(TrackItem? track) =>
        track is not null && !track.IsOnlineSource &&
        long.TryParse(track.Id, NumberStyles.None, CultureInfo.InvariantCulture, out var id) && id > 0;

    /// <summary>服务端支持管理接口且当前是管理员时，可以对曲库里的歌改配 MV。</summary>
    public bool CanManage(TrackItem? track, bool canSettings) =>
        canSettings && AdminSupported && CanManageTrack(track);

    /// <summary>歌曲右键菜单是否显示「指定 MV / 更换 MV」。</summary>
    public bool WantsManageMenu(TrackItem? track, bool canSettings) =>
        CanManage(track, canSettings) && AnyVideo;

    /// <summary>歌曲右键菜单是否至少有一条 MV 项。</summary>
    public bool WantsMenu(TrackItem? track, bool canSettings) =>
        track is not null && (Has(track.Id) || WantsManageMenu(track, canSettings));

    /// <summary>记录当前服务端是否支持 MV 管理接口（例如设置页读 mv/folders 拿到 200 或 404 时）。</summary>
    public void SetAdminSupported(bool supported)
    {
        if (_adminSupported == supported) return;
        _adminSupported = supported;
        Changed?.Invoke();
    }

    /// <summary>离上次问过了多久才再问；窗口激活时间隔短，平时五分钟一次。</summary>
    public Task RefreshAsync(TimeSpan atLeast) => _now() - _asked < atLeast ? Task.CompletedTask : RefreshAsync();

    public async Task RefreshAsync()
    {
        var revision = _revision;
        _asked = _now();
        // 没有配上的歌、但之前视频池里还有视频时，不带 ETag，避免清光 MV 文件夹后命中空列表的 304 而漏掉重查视频池。
        var sendTag = _tracks.Count == 0 && _anyVideo ? "" : _tag;
        MvListAnswer answer;
        try { answer = await ask(sendTag); }
        catch { return; } // 暂时连不上：保持原样
        if (revision != _revision) return;
        var adminSupported = answer.AdminSupported ?? _adminSupported;
        if (answer.Tracks is null)
        {
            if (_adminSupported == adminSupported) return;
            _adminSupported = adminSupported;
            Changed?.Invoke();
            return;
        }
        _tag = answer.Tag;
        _items.Clear();
        var anyVideo = answer.HasVideos || answer.Tracks.Count > 0;
        if (_tracks.SetEquals(answer.Tracks) && _anyVideo == anyVideo && _adminSupported == adminSupported) return;
        _tracks = new(answer.Tracks, StringComparer.Ordinal);
        _anyVideo = anyVideo;
        _adminSupported = adminSupported;
        Changed?.Invoke();
    }

    /// <summary>换了账号或服务器：上一家的不能留着，正在问的也不算。</summary>
    public void Reset()
    {
        _revision++;
        _saving.Clear();
        _tag = "";
        _asked = DateTimeOffset.MinValue;
        _items.Clear();
        var had = _tracks.Count > 0 || _anyVideo || _adminSupported is not null;
        _tracks = new(StringComparer.Ordinal);
        _anyVideo = false;
        _adminSupported = null;
        if (had) Changed?.Invoke();
    }

    /// <summary>一首歌的视频，清单没变就不重问。</summary>
    public async Task<IReadOnlyList<MvItem>> ItemsAsync(string track, Func<string, Task<IReadOnlyList<MvItem>>> read)
    {
        if (_items.TryGetValue(track, out var known)) return known;
        var revision = _revision;
        var items = await read(track);
        if (revision == _revision && items.Count > 0) _items[track] = items;
        return items;
    }

    /// <summary>这首的视频打不开或断过：下次重新读。</summary>
    public void Forget(string track) => _items.Remove(track);

    /// <summary>刚保存了这首的 MV，把服务端返回的结果记下，省得打开时再问一次。</summary>
    public void Remember(string track, IReadOnlyList<MvItem> items)
    {
        if (items.Count == 0) _items.Remove(track);
        else _items[track] = items;
    }

    /// <summary>保存成功后弹窗就关闭了；刷新清单和检查解码能力期间，同一首歌可能又改配过。</summary>
    public async Task<bool> ApplySavedAsync(string track, IReadOnlyList<MvItem> items, MvController mv, Func<bool> connected)
    {
        var save = _saving[track] = ++_revision;
        bool Latest() => _saving.TryGetValue(track, out var last) && last == save;
        bool Current() => Latest() && connected();
        try
        {
            Forget(track);
            await RefreshAsync();
            if (!Current()) return false;
            Remember(track, items);
            if (mv.Show?.Track.Id == track) await mv.ApplyItemsAsync(items, Current);
            return Current();
        }
        finally
        {
            if (Latest()) _saving.Remove(track);
        }
    }
}
