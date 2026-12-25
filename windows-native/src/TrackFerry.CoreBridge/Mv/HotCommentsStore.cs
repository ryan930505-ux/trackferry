using System.Globalization;
using System.Text;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>一首歌的热评快照：已经按短评优先排好，并记住服务端有没有打开热评。</summary>
public sealed record HotCommentsSnapshot(
    string Key,
    bool ServerEnabled,
    int TotalCount,
    IReadOnlyList<TrackComment> Items)
{
    public bool HasComments => ServerEnabled && Items.Count > 0;

    public static HotCommentsSnapshot Empty(string key, bool serverEnabled = false) =>
        new(key, serverEnabled, 0, Array.Empty<TrackComment>());
}

/// <summary>
/// 播放页气泡与 MV 弹幕共用的热评状态：同一个开关、同一份按歌缓存的数据。
/// 与界面无关，放到 CoreBridge 方便多处复用和单元测试。
/// </summary>
public sealed class HotCommentsStore
{
    /// <summary>少于等于这个字数的热评一眼能看完，排在前面先出（对齐网页 Comments.tsx）。</summary>
    public const int ShortGlyphLimit = 120;
    private const int MaxCachedSongs = 64;

    private readonly object _gate = new();
    private readonly Dictionary<string, HotCommentsSnapshot> _cache = new(StringComparer.Ordinal);
    private readonly Queue<string> _order = new();
    private readonly Dictionary<string, Task<HotCommentsSnapshot>> _inFlight = new(StringComparer.Ordinal);
    private int _epoch;
    private bool _enabled;

    public HotCommentsStore(bool initialEnabled = true)
    {
        _enabled = initialEnabled;
    }

    /// <summary>热评气泡与 MV 弹幕共用的开关；默认开启。</summary>
    public bool Enabled
    {
        get => _enabled;
        set
        {
            if (_enabled == value) return;
            _enabled = value;
            EnabledChanged?.Invoke(value);
        }
    }

    public event Action<bool>? EnabledChanged;

    /// <summary>缓存被清空（如服务端热评开关变更、换服），正在显示的页面应按新设置重读。</summary>
    public event Action? CacheCleared;

    public bool Toggle()
    {
        Enabled = !Enabled;
        return Enabled;
    }

    /// <summary>按歌曲生成缓存键：在线歌用在线键，本地曲库用「歌名 + 歌手」（对齐网页 keyOf）。</summary>
    public static string KeyFor(TrackItem track)
    {
        if (track.IsOnlineSource || !long.TryParse(track.Id, out _))
        {
            if (!string.IsNullOrWhiteSpace(track.Id)) return track.Id.Trim();
        }
        return $"{track.Title.Trim()}\u0001{track.ArtistName.Trim()}";
    }

    /// <summary>统计非空白字符个数（Unicode 标量值），与网页 glyphs 保持一致。</summary>
    public static int CountGlyphs(string text)
    {
        if (string.IsNullOrEmpty(text)) return 0;
        var count = 0;
        foreach (var rune in text.EnumerateRunes())
        {
            if (!Rune.IsWhiteSpace(rune)) count++;
        }
        return count;
    }

    /// <summary>短热评排前面、长热评排后面，各自保留原顺序。</summary>
    public static IReadOnlyList<TrackComment> OrderForDisplay(IReadOnlyList<TrackComment> items)
    {
        if (items.Count <= 1) return items;
        var ordered = new List<TrackComment>(items.Count);
        foreach (var item in items)
        {
            if (CountGlyphs(item.Content) <= ShortGlyphLimit) ordered.Add(item);
        }
        foreach (var item in items)
        {
            if (CountGlyphs(item.Content) > ShortGlyphLimit) ordered.Add(item);
        }
        return ordered;
    }

    /// <summary>格式化点赞数：13万、3.2万、1,234。</summary>
    public static string FormatLikes(int likes)
    {
        if (likes >= 100_000_000) return $"{likes / 100_000_000.0:0.#}亿";
        if (likes >= 10_000) return likes >= 100_000
            ? $"{Math.Round(likes / 10_000.0):0}万"
            : $"{likes / 10_000.0:0.#}万";
        return likes.ToString("N0", CultureInfo.InvariantCulture);
    }

    public bool TryGetCached(TrackItem track, out HotCommentsSnapshot snapshot)
    {
        var key = KeyFor(track);
        lock (_gate)
        {
            return _cache.TryGetValue(key, out snapshot!);
        }
    }

    /// <summary>切换服务端、退出登录或热评设置变更后清空缓存；用户开关本身保留。</summary>
    public void ClearCache()
    {
        lock (_gate)
        {
            _epoch++;
            _cache.Clear();
            _order.Clear();
            _inFlight.Clear();
        }
        CacheCleared?.Invoke();
    }

    /// <summary>
    /// 读取一首歌的第一页热评；同一首歌已在缓存里直接复用，同时在请求的也合并成一次。
    /// 服务端关闭热评或没有热评时返回 HasComments=false 的空快照。
    /// </summary>
    public async Task<HotCommentsSnapshot> LoadAsync(IMusicRepository repository, TrackItem track, CancellationToken ct = default)
    {
        var key = KeyFor(track);
        Task<HotCommentsSnapshot> task;
        lock (_gate)
        {
            if (_cache.TryGetValue(key, out var cached)) return cached;
            if (!_inFlight.TryGetValue(key, out task!))
            {
                var epoch = _epoch;
                task = FetchAndCacheAsync(repository, track, key, epoch);
                if (!task.IsCompleted) _inFlight[key] = task;
            }
        }
        return await task.WaitAsync(ct).ConfigureAwait(false);
    }

    private async Task<HotCommentsSnapshot> FetchAndCacheAsync(IMusicRepository repository, TrackItem track, string key, int epoch)
    {
        try
        {
            var page = await repository.GetCommentsAsync(track.Id, track.Title, track.ArtistName, "hot", 0, CancellationToken.None).ConfigureAwait(false);
            if (page.Failed)
            {
                return HotCommentsSnapshot.Empty(key, serverEnabled: false);
            }
            var snapshot = page.Enabled && page.Items.Count > 0
                ? new HotCommentsSnapshot(
                    key,
                    ServerEnabled: true,
                    TotalCount: page.TotalCount > 0 ? page.TotalCount : page.Items.Count,
                    Items: OrderForDisplay(page.Items))
                : HotCommentsSnapshot.Empty(key, serverEnabled: page.Enabled);

            lock (_gate)
            {
                if (_epoch == epoch)
                {
                    if (!_cache.ContainsKey(key))
                    {
                        _order.Enqueue(key);
                        while (_order.Count > MaxCachedSongs)
                        {
                            var oldest = _order.Dequeue();
                            _cache.Remove(oldest);
                        }
                    }
                    _cache[key] = snapshot;
                }
            }
            return snapshot;
        }
        catch
        {
            // 网络暂时出错不写进缓存，下次打开还能重试
            return HotCommentsSnapshot.Empty(key, serverEnabled: false);
        }
        finally
        {
            lock (_gate)
            {
                if (_epoch == epoch)
                {
                    _inFlight.Remove(key);
                }
            }
        }
    }
}
