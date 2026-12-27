using System.Net;
using System.Net.Sockets;
using System.Text;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using Xunit;

namespace TrackFerry.Desktop.Tests;

/// <summary>管理员管理 MV：旧服务端不显示、deploy 文件夹规则、在线歌不出菜单、保存后刷新。</summary>
public sealed class MvAdminTests : IDisposable
{
    private readonly HttpListener _listener = new();
    private readonly string _url;
    private int _status = 404;
    private string _body = """{"error":"not_found","message":"没有这个接口"}""";
    private Func<HttpListenerRequest, (int Status, string Body, string? ETag)>? _route;

    public MvAdminTests()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        _url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        _listener.Prefixes.Add(_url + "/");
        _listener.Start();
        _ = Task.Run(async () =>
        {
            while (_listener.IsListening)
            {
                HttpListenerContext context;
                try { context = await _listener.GetContextAsync(); } catch { return; }
                var (status, body, etag) = _route is not null
                    ? _route(context.Request)
                    : (_status, _body, null);
                if (!string.IsNullOrEmpty(etag)) context.Response.Headers["ETag"] = etag;
                context.Response.StatusCode = status;
                if (body.Length > 0) context.Response.OutputStream.Write(Encoding.UTF8.GetBytes(body));
                context.Response.Close();
            }
        });
    }

    public void Dispose() => _listener.Close();

    private static TrackItem Song(string id, string sourceTag = "曲库") =>
        new(id, "灯塔", "", "雾港乐队", "", "专辑", TimeSpan.FromSeconds(60), "", 0, 0, 0, null, 0, 0, false, false, false, sourceTag, "");

    [Fact]
    public async Task OldServerWithoutMvFolderEndpointIsUnsupported()
    {
        using var api = new HttpTrackFerryApiClient(_url, "device-token");
        var old = await api.GetMvFoldersAsync();
        Assert.False(old.Supported);
        Assert.Null(old.State);

        _status = 200;
        _body = """{"folders":[{"dir":"/clips","videos":2}],"auto":[{"dir":"/music","videos":1,"error":"missing"}],"scanning":true}""";
        var current = await api.GetMvFoldersAsync();
        Assert.True(current.Supported);
        Assert.True(current.State!.Scanning);
        Assert.Equal(new MvFolderInfo("/clips", 2), Assert.Single(current.State.Folders));
        Assert.Equal("missing", Assert.Single(current.State.Auto).Error);
    }

    [Fact]
    public async Task DeployFolderIsParsedAndFormattedLikeWeb()
    {
        _status = 200;
        _body = """{"folders":[{"dir":"/install-mv","videos":3,"deploy":true},{"dir":"/extra","videos":1}],"auto":[{"dir":"/music","videos":2}]}""";
        using var api = new HttpTrackFerryApiClient(_url, "device-token");
        var answer = await api.GetMvFoldersAsync();
        Assert.True(answer.Supported);
        Assert.Equal(2, answer.State!.Folders.Count);
        Assert.Equal(new MvFolderInfo("/install-mv", 3, "", true), answer.State.Folders[0]);
        Assert.Equal(new MvFolderInfo("/extra", 1, "", false), answer.State.Folders[1]);

        var auto = new[] { new MvFolderInfo("/music", 2) };
        Assert.Equal("这里已经会自动找", MvFolderRules.Status(new MvFolderInfo("/music/sub", 0, "covered", true), auto, false));
        Assert.Equal("这里已经会自动找，可以移除", MvFolderRules.Status(new MvFolderInfo("/music/sub", 0, "covered", false), auto, false));
        Assert.Equal("没有单独扫描", MvFolderRules.Status(new MvFolderInfo("/other/sub", 0, "covered", true), auto, false));
        Assert.Equal("没有单独扫描，可以移除", MvFolderRules.Status(new MvFolderInfo("/other/sub", 0, "covered", false), auto, false));

        Assert.Equal(
            "标着「安装时指定」的目录来自飞牛「应用设置 → MV 文件夹」，改它要去那里；在网页上添加或移除其他文件夹不受影响。",
            MvFolderRules.DeployNote(answer.State.Folders, packaged: true));
        Assert.Equal(
            "标着「安装时指定」的目录来自启动配置（TRACKFERRY_MV_DIR）；在网页上添加或移除其他文件夹不受影响。",
            MvFolderRules.DeployNote(answer.State.Folders, packaged: false));
        Assert.Equal("", MvFolderRules.DeployNote([new MvFolderInfo("/extra", 1)], packaged: true));
    }

    [Fact]
    public async Task OnlineTracksNeverShowManageMenu()
    {
        var index = new MvIndex(_ => Task.FromResult(new MvListAnswer("\"1\"", ["12"], HasVideos: true, AdminSupported: true)));
        await index.RefreshAsync();

        var library = Song("12");
        var otherLibrary = Song("34");
        var onlineByPrefix = Song("online:netease:123", "网易云");
        var onlineByTag = Song("12", "在线");
        var zeroId = Song("0");
        var negId = Song("-5");
        var sandboxId = Song("trk-1");

        Assert.True(index.CanManage(library, canSettings: true));
        Assert.True(index.WantsManageMenu(otherLibrary, canSettings: true));
        Assert.True(index.WantsMenu(otherLibrary, canSettings: true));
        Assert.False(index.CanManage(library, canSettings: false));

        foreach (var bad in new[] { onlineByPrefix, onlineByTag, zeroId, negId, sandboxId })
        {
            Assert.False(index.CanManage(bad, canSettings: true));
            Assert.False(index.WantsManageMenu(bad, canSettings: true));
        }
        Assert.False(index.WantsMenu(onlineByPrefix, canSettings: true));
        Assert.False(index.WantsMenu(zeroId, canSettings: true));
        Assert.False(index.WantsMenu(sandboxId, canSettings: true));
    }

    [Fact]
    public async Task OldServerHidesAdminEntriesUntilServerSwitchesAndClearedFoldersDropAnyVideo()
    {
        var poolHits = 0;
        var hasAdmin = false;
        var tracksJson = "[12]";
        var rev = "r1";
        var poolTotal = 1;
        _route = req =>
        {
            if (req.RawUrl == "/api/client/v1/mv")
            {
                var etag = $"\"{rev}\"";
                if (req.Headers["If-None-Match"] == etag) return (304, "", etag);
                return (200, $$"""{"rev":"{{rev}}","tracks":{{tracksJson}}}""", etag);
            }
            if (req.RawUrl!.StartsWith("/api/client/v1/mv/pool", StringComparison.Ordinal))
            {
                Interlocked.Increment(ref poolHits);
                return hasAdmin
                    ? (200, $$"""{"items":[],"total":{{poolTotal}}}""", null)
                    : (404, """{"error":"not_found"}""", null);
            }
            return (403, """{"error":"local_only","message":"当前使用纯听模式"}""", null);
        };

        var song12 = Song("12");
        var song99 = Song("99");

        // 1.31.0 旧服务端：有 MV 清单，没有管理接口
        using var oldApi = new HttpTrackFerryApiClient(_url, "device-token");
        var index = new MvIndex(tag => oldApi.GetMvListAsync(tag, canAdmin: true));
        await index.RefreshAsync();
        Assert.True(index.Has("12"));
        Assert.False(index.AdminSupported);
        Assert.False(index.CanManage(song12, canSettings: true));
        Assert.False(index.WantsManageMenu(song12, canSettings: true));
        Assert.True(index.WantsMenu(song12, canSettings: true));  // 仍可看 MV
        Assert.False(index.WantsMenu(song99, canSettings: true)); // 不出指定 MV
        await index.RefreshAsync(); // 304，不再重问 pool
        Assert.Equal(1, Volatile.Read(ref poolHits));

        // 切到新服务端：重新判断，管理入口恢复
        hasAdmin = true;
        tracksJson = "[]";
        rev = "e3b0";
        poolTotal = 1;
        using var newApi = new HttpTrackFerryApiClient(_url, "device-token");
        index.Reset();
        var nextIndex = new MvIndex(tag => newApi.GetMvListAsync(tag, canAdmin: true));
        await nextIndex.RefreshAsync();
        Assert.True(nextIndex.AdminSupported);
        Assert.True(nextIndex.AnyVideo);
        Assert.True(nextIndex.WantsManageMenu(song99, canSettings: true));

        // 清光 MV 文件夹后（哪怕 rev 仍非 "0"），AnyVideo 变为假
        poolTotal = 0;
        await nextIndex.RefreshAsync();
        Assert.False(nextIndex.AnyVideo);
        Assert.False(nextIndex.WantsManageMenu(song99, canSettings: true));

        // 管理接口收到 403 local_only 时触发纯听同步事件
        var modeChanged = 0;
        newApi.ExperienceChanged += (_, _) => Interlocked.Increment(ref modeChanged);
        await newApi.GetMvFoldersAsync();
        Assert.Equal(1, Volatile.Read(ref modeChanged));
    }

    [Theory]
    [InlineData("[]")]
    [InlineData("[12]")]
    public async Task SwitchingBackToAdminKeepsAssignMenuWhenRevisionIsUnchanged(string tracks)
    {
        var admin = true;
        var unchanged = 0;
        _route = req =>
        {
            const string tag = "\"r1\"";
            if (req.RawUrl == "/api/client/v1/mv")
            {
                if (req.Headers["If-None-Match"] == tag)
                {
                    Interlocked.Increment(ref unchanged);
                    return (304, "", tag);
                }
                return (200, $$"""{"rev":"r1","tracks":{{tracks}}}""", tag);
            }
            return admin ? (200, """{"items":[],"total":1}""", null) : (403, "{}", null);
        };
        using var api = new HttpTrackFerryApiClient(_url, "device-token");
        var index = new MvIndex(tag => api.GetMvListAsync(tag, canAdmin: admin));
        var song = Song("99");
        await index.RefreshAsync();
        Assert.True(index.WantsManageMenu(song, admin));
        admin = false;
        await index.RefreshAsync();
        Assert.False(index.WantsManageMenu(song, admin));
        admin = true;
        await index.RefreshAsync();
        Assert.True(index.WantsManageMenu(song, admin));
        if (tracks != "[]") Assert.True(Volatile.Read(ref unchanged) > 0);
    }

    [Fact]
    public async Task OldServerAdminSupportIsProbedAgainAfterFiveMinutes()
    {
        var poolHits = 0;
        var hasAdmin = false;
        var tracks = "[12]";
        var rev = "r1";
        _route = req =>
        {
            if (req.RawUrl == "/api/client/v1/mv")
            {
                var etag = $"\"{rev}\"";
                if (req.Headers["If-None-Match"] == etag) return (304, "", etag);
                return (200, $$"""{"rev":"{{rev}}","tracks":{{tracks}}}""", etag);
            }
            if (req.RawUrl!.StartsWith("/api/client/v1/mv/pool", StringComparison.Ordinal))
            {
                Interlocked.Increment(ref poolHits);
                return hasAdmin
                    ? (200, """{"items":[],"total":1}""", null)
                    : (404, """{"error":"not_found"}""", null);
            }
            return (403, """{"error":"local_only","message":"当前使用纯听模式"}""", null);
        };

        var clock = new DateTimeOffset(2026, 1, 1, 0, 0, 0, TimeSpan.Zero);
        using var api = new HttpTrackFerryApiClient(_url, "device-token") { UtcNow = () => clock };
        var index = new MvIndex(tag => api.GetMvListAsync(tag, canAdmin: true), () => clock);
        await index.RefreshAsync();
        Assert.False(index.AdminSupported);
        Assert.Equal(1, Volatile.Read(ref poolHits));

        await index.RefreshAsync();
        Assert.False(index.AdminSupported);
        Assert.Equal(1, Volatile.Read(ref poolHits));

        hasAdmin = true;
        clock += TimeSpan.FromMinutes(5);
        await index.RefreshAsync();
        Assert.True(index.AdminSupported);
        Assert.Equal(2, Volatile.Read(ref poolHits));
        Assert.True(index.WantsManageMenu(Song("12"), canSettings: true));
    }

    [Fact]
    public async Task SavingMvFoldersRefreshesImmediatelyAndAfterScan()
    {
        var refreshes = 0;
        var asked = 0;
        var scanning = new MvFoldersState([new MvFolderInfo("/clips", 0)], [], [], true);
        var done = new MvFoldersState([new MvFolderInfo("/clips", 2)], [], [], false);
        var finished = new TaskCompletionSource<MvFoldersState>(TaskCreationOptions.RunContinuationsAsynchronously);
        var secondRefresh = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        using var watch = new MvFolderWatch(async ct =>
        {
            Interlocked.Increment(ref asked);
            await Task.Yield();
            return new MvFoldersAnswer(done, true, "");
        }, () =>
        {
            if (Interlocked.Increment(ref refreshes) >= 2) secondRefresh.TrySetResult();
        }, [TimeSpan.FromMilliseconds(5)]);
        watch.Updated += state => { if (!state.Scanning) finished.TrySetResult(state); };

        watch.Feed(scanning, saved: true);
        Assert.Equal(1, Volatile.Read(ref refreshes));
        var final = await finished.Task.WaitAsync(TimeSpan.FromSeconds(5));
        await secondRefresh.Task.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.Equal(2, Assert.Single(final.Folders).Videos);
        Assert.Equal(2, Volatile.Read(ref refreshes));
        Assert.False(watch.Waiting);
        Assert.Equal(1, Volatile.Read(ref asked));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task EarlierMatchCannotOverwriteLaterChoice(bool waitingForList)
    {
        var first = new MvItem(1, "一", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, false);
        var old = first with { Id = 2, Name = "二" };
        var host = new FakeMvHost([first], () => Task.FromResult<MvAbility>((_, _) => true));
        var mv = new MvController(host);
        mv.Open(Song("1"));
        var list = new TaskCompletionSource<MvListAnswer>();
        var ability = new TaskCompletionSource<MvAbility>();
        var latest = new MvListAnswer("new", ["1", "2"]);
        var firstRequest = waitingForList;
        var index = new MvIndex(_ => firstRequest ? list.Task : Task.FromResult(latest));
        if (!waitingForList) host.Ability = () => ability.Task;
        var pending = index.ApplySavedAsync("1", [first, old], mv, () => true);

        // 第二次选回正在看的视频，不会重新打开播放器。
        firstRequest = false;
        host.Ability = () => Task.FromResult<MvAbility>((_, _) => true);
        Assert.True(await index.ApplySavedAsync("1", [first], mv, () => true));
        list.SetResult(new MvListAnswer("old", ["1"]));
        ability.SetResult((_, _) => true);
        var accepted = await pending;
        Assert.True(index.Has("2"));
        Assert.Equal(first, Assert.Single(await index.ItemsAsync("1", _ => throw new InvalidOperationException())));
        Assert.Equal(first, Assert.Single(mv.Show!.Items));
        Assert.False(accepted);
    }

    [Fact]
    public async Task MatchingAnotherSongDoesNotDiscardTheFirstChoice()
    {
        var a = new MvItem(1, "一", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, false);
        var b = a with { Id = 2, Name = "二" };
        var mv = new MvController(new FakeMvHost([], () => Task.FromResult<MvAbility>((_, _) => true)));
        var wait = new TaskCompletionSource<MvListAnswer>();
        var answers = new Queue<Task<MvListAnswer>>([wait.Task, Task.FromResult(new MvListAnswer("new", ["1", "2"]))]);
        var index = new MvIndex(_ => answers.Dequeue());
        var pending = index.ApplySavedAsync("1", [a], mv, () => true);
        Assert.True(await index.ApplySavedAsync("2", [b], mv, () => true));
        wait.SetResult(new MvListAnswer("old", ["1"]));
        Assert.True(await pending);
        Assert.True(index.Has("2"));
        Assert.Equal(a, Assert.Single(await index.ItemsAsync("1", _ => throw new InvalidOperationException())));
        Assert.Equal(b, Assert.Single(await index.ItemsAsync("2", _ => throw new InvalidOperationException())));
    }

    [Fact]
    public async Task ApplyItemsAfterPauseAutoPlaysAndIgnoresChangedSong()
    {
        SynchronizationContext.SetSynchronizationContext(null);
        var abilityWait = new TaskCompletionSource<MvAbility>();
        var items = new List<MvItem> { new(1, "一", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, true) };
        var host = new FakeMvHost(items, () => abilityWait.Task);
        var mv = new MvController(host);
        abilityWait.SetResult((_, _) => true);

        mv.Open(Song("1"));
        Assert.True(mv.Playing);
        mv.Pause();
        Assert.False(mv.Playing);

        var replacement = new MvItem(2, "二", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, false);
        items.Clear();
        items.Add(replacement);
        await mv.ApplyItemsAsync([replacement]);
        Assert.Equal(2, mv.Show!.Item!.Id);
        Assert.True(mv.Playing);

        // 等待能力返回期间换了另一首歌：旧回调不覆盖新歌
        abilityWait = new TaskCompletionSource<MvAbility>();
        var pending = mv.ApplyItemsAsync([new MvItem(3, "三", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, false)]);
        mv.Close();
        var secondAbility = new TaskCompletionSource<MvAbility>();
        secondAbility.SetResult((_, _) => true);
        host.Ability = () => secondAbility.Task;
        mv.Open(Song("2"));
        abilityWait.SetResult((_, _) => true);
        await pending;
        Assert.Equal("2", mv.Show!.Track.Id);
        Assert.Equal(2, mv.Show.Item!.Id);

        // 关掉后又打开同一首歌：旧回调也不能改这一次的 MV
        abilityWait = new TaskCompletionSource<MvAbility>();
        host.Ability = () => abilityWait.Task;
        var sameSong = mv.ApplyItemsAsync([new MvItem(4, "四", "mp4", "h264", "aac", 1920, 1080, 90_000, 1000, false)]);
        mv.Close();
        host.Ability = () => Task.FromResult<MvAbility>((_, _) => true);
        mv.Open(Song("1"));
        Assert.Equal("1", mv.Show!.Track.Id);
        Assert.Equal(2, mv.Show.Item!.Id);
        mv.Pause();
        abilityWait.SetResult((_, _) => true);
        await sameSong;
        Assert.Equal("1", mv.Show!.Track.Id);
        Assert.Equal(2, mv.Show.Item!.Id);
        Assert.False(mv.Playing);
    }

    private sealed class FakeMvHost(List<MvItem> items, Func<Task<MvAbility>> ability) : IMvHost
    {
        public Func<Task<MvAbility>> Ability = ability;
        public IMvDeck Deck { get; } = new FakeDeck();
        public Task<IReadOnlyList<MvItem>> ItemsAsync(string track) => Task.FromResult<IReadOnlyList<MvItem>>(items.ToList());
        public Task<MvAbility> AbilityAsync() => Ability();
        public Task<IMvFar?> FarOfAsync(string track) => Task.FromResult<IMvFar?>(null);
        public Task<IMvPlayer> PlayerAsync(TrackItem track, MvItem item, double at, IMvEars ears) => Task.FromResult<IMvPlayer>(new FakePlayer());
        public void Tell(string text) { }

        private sealed class FakeDeck : IMvDeck
        {
            public MvSong? Song() => null;
            public void Pause() { }
            public void Resume() { }
            public void Next() { }
        }

        private sealed class FakePlayer : IMvPlayer
        {
            public bool Playing { get; private set; }
            public bool Waiting => false;
            public double Position => 0;
            public double Duration => 90;
            public double Loaded => 0;
            public void Play() => Playing = true;
            public void Pause() => Playing = false;
            public void Seek(double seconds) { }
            public void Dispose() { }
        }
    }
}
