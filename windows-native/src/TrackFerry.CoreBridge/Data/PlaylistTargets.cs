using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Data;

/// <summary>加入歌单和新建歌单使用同一组可选位置。管理权只影响删歌等操作。</summary>
public readonly record struct PlaylistTargets(bool Local, bool Server)
{
    public static async Task<PlaylistTargets> ForAsync(IMusicRepository repository, IReadOnlyList<TrackItem> tracks)
    {
        if (tracks.Count == 0 || tracks.Any(t => !t.CanPlay)) return default;
        if (!tracks.Any(t => t.IsOnlineSource)) return new(true, true);
        return new(true, repository is CoreMusicRepository core && await core.CanAcquireForPlaylistAsync().ConfigureAwait(false));
    }

    public bool CanCreateAt(string source) => source == "local" ? Local : Server;
    public bool CanAdd(PlaylistItem list) => !list.IsReadOnly && CanCreateAt(list.SourceKind);

    public Task<ApiActionResult> AddAsync(ITrackFerryApiClient client, TrackItem track, PlaylistItem list)
    {
        if (!track.CanPlay || !CanAdd(list)) return Task.FromResult(new ApiActionResult(false, "当前无法加入这张歌单"));
        return client.AddTrackToServerPlaylistsAsync([list.Id], track);
    }
}

/// <summary>一次选歌弹窗内，建好歌单后即使加歌失败，重试也沿用同一张。</summary>
public sealed class PlaylistCreations
{
    private readonly Dictionary<(string Source, string Name), PlaylistItem> _created = new();

    public async Task<PlaylistItem> GetOrCreateAsync(string source, string name, Func<Task<PlaylistItem>> create)
    {
        if (_created.TryGetValue((source, name), out var list)) return list;
        return _created[(source, name)] = await create();
    }
}
