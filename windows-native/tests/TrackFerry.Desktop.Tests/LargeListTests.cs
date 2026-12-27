using System.Net;
using System.Net.Sockets;
using System.Text.Json;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Diagnostics;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.ViewModels;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class LargeListTests
{
    private static TrackItem Song(int id) => new(id.ToString(), $"虚构歌曲{id:D5}", "", "虚构歌手", "", "虚构专辑",
        TimeSpan.FromMinutes(3), "flac", 0, 0, 0, null, 0, 0, false, false, false, "曲库", "");

    [Fact]
    public async Task LateFavoritesCannotReplaceAllSongsAfterSwitchingTabs()
    {
        var requests = new LibraryPageRequests();
        var favorites = new TaskCompletionSource<IReadOnlyList<TrackItem>>(TaskCreationOptions.RunContinuationsAsynchronously);
        IReadOnlyList<TrackItem> displayed = [];
        var old = requests.Begin();
        var pending = requests.BindAsync(favorites.Task, rows => displayed = rows);

        var current = requests.Begin();
        await requests.BindAsync(Task.FromResult<IReadOnlyList<TrackItem>>([Song(1), Song(2)]), rows => displayed = rows);
        favorites.SetResult([Song(2)]);
        await pending;

        Assert.Equal(new[] { "1", "2" }, displayed.Select(song => song.Id));
        Assert.False(requests.IsCurrent(old));
        Assert.True(requests.IsCurrent(current));
    }

    [Fact]
    public async Task ReplacingSongsNotifiesOnceAndKeepsOrder()
    {
        var view = new LibraryViewModel();
        var changes = 0;
        view.DisplayedTracks.CollectionChanged += (_, _) => changes++;
        await view.LoadExplicitTracks(Enumerable.Range(1, 50000).Select(Song).ToList());
        Assert.Equal(1, changes);
        Assert.Equal(50000, view.DisplayedTracks.Count);
        Assert.Equal("50000", view.DisplayedTracks[^1].Id);
        view.SetFilter("歌曲4999");
        Assert.Equal(2, changes);
        Assert.Equal(Enumerable.Range(49990, 10).Select(Song), view.DisplayedTracks);
        await view.AppendTracks([Song(50001)]);
        view.SetFilter("");
        Assert.Equal("50001", view.DisplayedTracks[^1].Id);
    }

    [Fact]
    public async Task SortingKeepsLatestFilterAndCannotOverwriteNextList()
    {
        var view = new LibraryViewModel();
        await view.LoadExplicitTracks(Enumerable.Range(1, 50000).Reverse().Select(Song).ToList());
        var notifications = 0;
        view.DisplayedTracks.CollectionChanged += (_, _) => notifications++;
        var sort = view.ToggleSort(TrackSortColumn.Title);
        view.SetFilter("歌曲4999");
        await sort;
        Assert.Equal(2, notifications);
        Assert.Equal(Enumerable.Range(49990, 10).Select(Song), view.DisplayedTracks);
        view.SetFilter("");
        var reverse = view.ToggleSort(TrackSortColumn.Title);
        await view.LoadExplicitTracks([Song(2), Song(3), Song(1)]);
        await reverse;
        Assert.Equal(new[] { "3", "2", "1" }, view.DisplayedTracks.Select(t => t.Id));
        await view.AppendTracks([Song(4)]);
        Assert.Equal("4", view.DisplayedTracks[0].Id);
    }

    [Fact]
    public void TreeKeepsAncestorsAndSiblingOrderAcrossSearchAndCollapse()
    {
        var nodes = Enumerable.Range(0, 30000).Select(i => new FolderNodeItem(
            $"c{i}", i == 0 ? "" : i <= 5000 ? "c0" : $"c{i % 5000 + 1}",
            $"虚构目录{i}", "", "", "", null, [], 1, 1, 0, 0, false, false)).ToList();
        var index = new FolderTreeIndex(new FolderTreePayload(true, true, "c0", false, nodes, []));
        HashSet<string> expanded = ["c0"];
        Assert.Equal(5001, index.Rows("", expanded, out _).Count);
        var all = index.Rows("虚构", expanded, out var hits);
        Assert.Equal(30000, hits);
        Assert.Equal(30000, all.Count);
        Assert.Equal("c29999", all[^1].Node.Id);
        // 单个结果的筛选不应每次都给三万个目录重建索引。
        var before = GC.GetAllocatedBytesForCurrentThread();
        var match = index.Rows("目录29999", expanded, out hits);
        Assert.True(GC.GetAllocatedBytesForCurrentThread() - before < 512 * 1024);
        Assert.Equal(1, hits);
        Assert.Equal(new[] { "c0", "c5000", "c29999" }, match.Select(r => r.Node.Id));
        Assert.Equal(new[] { 0, 1, 2 }, match.Select(r => r.Depth));
        Assert.Single(index.Rows("目录5000", expanded, out _), r => !r.HasKids);
        expanded.Clear();
        expanded.Add("c5000");
        index.AddPath("c29999", expanded, includeSelf: false);
        Assert.Equal("c29999", index.Rows("", expanded, out _)[^1].Node.Id);
        Assert.DoesNotContain("c29999", expanded);
    }

    private sealed class UiContext : SynchronizationContext
    {
        public int Calls;
        public override void Post(SendOrPostCallback d, object? state)
        {
            Interlocked.Increment(ref Calls);
            base.Post(d, state);
        }
    }

    [Fact]
    public async Task FolderResponseDoesNotRequireUiThread()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        using var api = new HttpTrackFerryApiClient(url);
        using var repo = new CoreMusicRepository(AppContext.BaseDirectory, "示例设备", new NetworkRouteManager());
        repo.AttachApiClient(api);
        var context = new UiContext();
        var previous = SynchronizationContext.Current;
        Task<FolderDetailPayload?> request;
        try
        {
            SynchronizationContext.SetSynchronizationContext(context);
            request = repo.GetFolderDetailAsync("r");
        }
        finally { SynchronizationContext.SetSynchronizationContext(previous); }
        var http = await listener.GetContextAsync().WaitAsync(TimeSpan.FromSeconds(5));
        var data = JsonSerializer.SerializeToUtf8Bytes(new
        {
            folder = new { id = "r", name = "虚构目录", direct_tracks = 50000, total_tracks = 50000 },
            tracks = Enumerable.Range(1, 50000).Select(id => new { id, title = "虚构歌曲" + id, duration_ms = 180000 }),
            resume = new { track_id = 49999, position_ms = 30000 },
        });
        http.Response.Close(data, false);
        var result = await request;
        Assert.NotNull(result);
        Assert.Equal(50000, result.Tracks.Count);
        Assert.Equal("50000", result.Tracks[^1].Id);
        Assert.Equal(2500, result.Tracks.Sum(t => t.Duration.TotalHours), 5);
        Assert.Equal(49998, result.IndexFor(result.Resume));
        Assert.Equal(0, context.Calls);
    }

    [Fact]
    public async Task ClearingBeforePageResetPreventsStaleBackgroundSortFromOverwriting()
    {
        var view = new LibraryViewModel();
        await view.LoadExplicitTracks(Enumerable.Range(1, 50000).Reverse().Select(Song).ToList());
        var staleSort = view.ToggleSort(TrackSortColumn.Title);
        view.Clear();
        await staleSort;
        Assert.Empty(view.DisplayedTracks);
    }

    [Fact]
    public async Task BackgroundSortExceptionLogsAndKeepsCurrentTracks()
    {
        DiagLog.Clear();
        var view = new LibraryViewModel();
        var tracks = Enumerable.Range(1, 5000).Select(Song).ToList();
        tracks[^1] = null!;
        await view.LoadExplicitTracks(tracks);
        Assert.Equal(5000, view.DisplayedTracks.Count);

        await view.ToggleSort(TrackSortColumn.Title);
        Assert.Equal(5000, view.DisplayedTracks.Count);
        Assert.Equal(TrackSortColumn.Default, view.SortColumn);
        Assert.Contains(DiagLog.Snapshot(), e => e.Level == DiagLevel.Warn && e.Message.Contains("排序"));

        // 已选中排序列时加载新列表若后台排序抛错，应回退保留原序列表，不能停在空白。
        await view.LoadExplicitTracks(Enumerable.Range(1, 10).Select(Song).ToList());
        await view.ToggleSort(TrackSortColumn.Title);
        Assert.Equal(TrackSortColumn.Title, view.SortColumn);
        await view.LoadExplicitTracks(tracks);
        Assert.Equal(5000, view.DisplayedTracks.Count);
    }

    [Fact]
    public void TreeIgnoresBlankParentAndRootIdsWithoutInfiniteRecursion()
    {
        var nodes = new List<FolderNodeItem>
        {
            new("", "", "空根", "", "", "", null, [], 0, 0, 0, 0, false, false),
            new("a", "", "顶层", "", "", "", null, [], 1, 1, 0, 0, false, false),
        };
        var index = new FolderTreeIndex(new FolderTreePayload(true, true, "", false, nodes, []));
        var rows = index.Rows("", [""], out var hits);
        Assert.Empty(rows);
        Assert.Equal(0, hits);
    }
}
