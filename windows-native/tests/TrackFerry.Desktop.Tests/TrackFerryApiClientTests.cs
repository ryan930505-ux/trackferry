using System.Net;
using System.Net.Sockets;
using System.Text;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class TrackFerryApiClientTests
{
    [Fact]
    public async Task BatchPlaylist_PreservesOrderAndShowsPartialFailureInListeningMode()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        using var api = new HttpTrackFerryApiClient(url) { HomeControlAllowed = false };
        TrackItem Song(string id) => new(id, "模拟歌曲", "", "歌手", "", "专辑", TimeSpan.Zero, "", 0, 0, 0, null, 0, 0, false, false, false, "曲库", "");
        var request = api.AddTracksToPlaylistAsync("local:1", [Song("3"), Song("2"), Song("3")]);
        var context = await listener.GetContextAsync().WaitAsync(TimeSpan.FromSeconds(5));
        using var body = await System.Text.Json.JsonDocument.ParseAsync(context.Request.InputStream);
        var data = Encoding.UTF8.GetBytes("""{"targets":[{"id":"local:1","status":"failed","message":"新增 1 首，1 首未加入"}]}""");
        context.Response.Close(data, false);
        Assert.Equal("/api/lists/playlist-writes/batch", context.Request.Url?.AbsolutePath);
        Assert.Equal(new[] {3,2}, body.RootElement.GetProperty("songs").EnumerateArray().Select(x => x.GetProperty("track_id").GetInt32()));
        var result = await request;
        Assert.False(result.Ok);
        Assert.Contains("新增 1 首", result.Message);
        Assert.False((await api.AddTracksToPlaylistAsync("local:1", Enumerable.Repeat(Song("3"), 2001).ToList())).Ok);
        Assert.False((await api.AcquireTracksAsync([Song("demo:1")])).Ok);
        api.HomeControlAllowed = true;
        var acquisition = api.AcquireTracksAsync(Enumerable.Range(1, 51).Select(i => Song($"demo:{i}")).ToList());
        foreach (var count in new[] { 50, 1 })
        {
            var req = await listener.GetContextAsync().WaitAsync(TimeSpan.FromSeconds(5));
            Assert.Equal("/api/acquire/tasks", req.Request.Url?.AbsolutePath);
            using var json = await System.Text.Json.JsonDocument.ParseAsync(req.Request.InputStream);
            Assert.Equal(count, json.RootElement.GetProperty("songs").GetArrayLength());
            req.Response.StatusCode = count == 1 ? 409 : 202;
            req.Response.Close(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(new { tasks = Enumerable.Repeat(new { status = "queued" }, count) }), false);
        }
        var partial = await acquisition;
        Assert.False(partial.Ok);
        Assert.Contains("已确认 50 首", partial.Message);
    }

    [Fact]
    public async Task MusicFolders_BrowseAddAndRemove()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        var calls = new List<string>();
        var library = """{"folder_main_dir":"/music","folder":{"path":"/music"},"folder_extra":[{"name":"现场","dir":"/music-live","readable":false,"error":"missing"}]}""";
        _ = Task.Run(async () =>
        {
            while (listener.IsListening)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync(); } catch { return; }
                var path = ctx.Request.RawUrl!;
                using var reader = new StreamReader(ctx.Request.InputStream);
                var body = await reader.ReadToEndAsync();
                if (path.Contains("/folder/")) lock (calls) calls.Add($"{ctx.Request.HttpMethod} {path} {body}".Trim());
                if (body.Contains("/etc")) ctx.Response.StatusCode = 400;
                var json = path == "/api/library" ? library
                    : path.Contains("/browse") ? """{"dir":"/music live","parent":"","authorized":[],"dirs":[{"name":"A","path":"/music live/A"}]}"""
                    : body.Contains("/etc") ? """{"error":"bad_dir","message":"系统目录里不放音乐"}""" : "{}";
                ctx.Response.Close(Encoding.UTF8.GetBytes(json), false);
            }
        });
        using var api = new HttpTrackFerryApiClient(url);

        var state = (await api.GetServerSettingsAsync()).MusicFolders;
        Assert.Equal("/music", state!.Main);
        Assert.Equal("现在找不到，歌先留着", Assert.Single(state.Extras).Trouble);
        var (at, _) = await api.BrowseMusicFoldersAsync("/music live");
        Assert.Equal("/music live/A", Assert.Single(at!.Dirs).Path);
        Assert.True((await api.AddMusicFolderAsync("/music live")).Ok);
        Assert.Equal("系统目录里不放音乐", (await api.AddMusicFolderAsync("/etc")).Message);
        Assert.True((await api.RemoveMusicFolderAsync("现场 1")).Ok);
        Assert.Equal(new[]
        {
            "GET /api/library/folder/browse?dir=%2Fmusic%20live",
            "POST /api/library/folder/extra {\"dir\":\"/music live\"}",
            "POST /api/library/folder/extra {\"dir\":\"/etc\"}",
            "DELETE /api/library/folder/extra/%E7%8E%B0%E5%9C%BA%201"
        }, calls);

        library = """{"use":{"folder":true}}"""; // 旧服务端没有这一项
        Assert.Null((await api.GetServerSettingsAsync()).MusicFolders);
    }

    [Fact]
    public async Task ServerAnswers_KeepSourceOutcomeAndTranslatedTitle()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        var ready = "false";
        string? prefer = null, asked = null;
        _ = Task.Run(async () =>
        {
            while (listener.IsListening)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync(); } catch { return; }
                if (ctx.Request.HttpMethod == "PUT") using (var reader = new StreamReader(ctx.Request.InputStream)) prefer = ctx.Request.Url!.AbsolutePath + await reader.ReadToEndAsync();
                var json = Uri.UnescapeDataString(ctx.Request.Url!.AbsolutePath) switch
                {
                    "/api/acquire" => "{\"status\":{\"ready\":" + ready + "}}",
                    "/api/commands" => """
                        {"commands":[
                        {"id":5,"device_id":"d1","query":"播放夜航船","upstream_ms":1000,"seen_ms":2000,"stage":"taken_over","route":{"decision":"online","source":"netease","title":"Night Ferry","artist":"灯塔","ms":300,"layers":[{"name":"netease","state":"hit","ms":90,"candidates":[{"title":"Night Ferry (Live)","artist":"灯塔","detail":"版本不对"},{"title":"Night Ferry","also":"夜航船","artist":"灯塔"}]}]}},
                        {"id":6,"device_id":"d1","query":"播放别的歌","upstream_ms":900,"seen_ms":950,"stage":"observed","route":{"decision":"online","title":"别的歌","ms":10}}]}
                        """,
                    "/api/takeover/runs" when (asked ??= ctx.Request.Url!.Query) is not null => """
                        {"runs":[
                        {"id":7,"kind":"command","command_id":5,"started_ms":2100,"finished_ms":3000,"outcome":"failed"},
                        {"id":8,"kind":"push","device_id":"d1","started_ms":500,"finished_ms":900,"outcome":"dispatched","song":{"track_id":0,"title":"外部节目"}},
                        {"id":9,"kind":"push","device_id":"d1","started_ms":400,"finished_ms":600,"outcome":"confirmed","song":{"track_id":0,"title":"夜航船","online":"name:夜航船","list":"歌单“夜航”","auto":true}}]}
                        """,
                    "/api/lists/chart:qq:hot" => """{"entries":[{"ref":"on:qq:1","state":"online","by_name":true,"key":"name:夜航船","source":"qq","title":"夜航船","artist":"灯塔"}]}""",
                    _ => "{}",
                };
                ctx.Response.Close(Encoding.UTF8.GetBytes(json), false);
            }
        });
        using var api = new HttpTrackFerryApiClient(url) { HomeControlAllowed = true };
        Assert.False(await api.IsAcquireReadyAsync());
        ready = "true";
        Assert.True(await api.IsAcquireReadyAsync());
        api.HomeControlAllowed = false;
        Assert.False(await api.IsAcquireReadyAsync());
        api.HomeControlAllowed = true;

        Assert.True((await api.SetNeteasePreferVipAsync(false)).Ok);
        Assert.Equal("""/api/sources/netease/prefer{"prefer_vip":false}""", prefer);

        var read = await api.GetRecentFlowsAsync();
        Assert.Equal((true, true), (read.Runs, read.Said));
        var flows = read.Items.ToDictionary(f => f.Id);
        Assert.Equal("播放失败", flows["5"].Outcome);
        Assert.Contains("Night Ferry（夜航船） · 灯塔", flows["5"].Stages[^1].Detail);
        Assert.Equal("仅观察记录", flows["6"].Outcome);
        var heard = flows["5"].Progress!;
        Assert.Equal((1000, 300, true, false), (heard.HeardMs, heard.LookupMs, heard.Taking, heard.Landed));
        Assert.True(flows["5"].Stages[^1].Asked);
        Assert.False(flows["6"].Progress!.Taking);
        Assert.True(flows["run-9"].Progress is { Pushed: true, Landed: true, Decided: true });
        Assert.Equal("online", flows["6"].MatchedSource);
        Assert.Equal("link", flows["run-8"].MatchedSource);
        Assert.Equal("已下发，待确认", flows["run-8"].Outcome);
        Assert.Equal("online", flows["run-9"].MatchedSource);
        Assert.Equal(("推送到音箱", "歌单“夜航”", true), (flows["run-8"].From, flows["run-9"].ListName, flows["run-9"].Auto));
        Assert.Equal(2000, flows["5"].Timestamp.ToUnixTimeMilliseconds());
        Assert.Equal([("5", true), ("run-8", false), ("run-9", false)], (await api.GetSpeakerSongsAsync("d1"))!.Select(f => (f.Id, f.Cut)));
        Assert.DoesNotContain(flows.Values, f => f.Cut); // 口令读到了，不用再靠接管记录断开
        Assert.Equal("?limit=120&keep_requests=1", asked);
        Assert.Equal("外部音频", SourceNames.DisplayName("link"));
        Assert.Equal("在线音源", SourceNames.DisplayName("online"));

        var named = Assert.Single(await api.GetChartTracksAsync("qq", "hot"));
        Assert.True(named.IsByName);
        Assert.True(named.IsOnlineSource);
        Assert.Equal("按歌名找", named.SourceTag);
        Assert.Equal("", named.EffectiveSourceKey);
        Assert.Equal("Night Ferry（夜航船）", (named with { Title = "Night Ferry", Also = "夜航船" }).DisplayTitle);
        listener.Stop();
    }

    [Fact]
    public async Task LiveStream_TellsEveryConnectionAndSetsTheClock()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        var ahead = TimeSpan.FromMinutes(10);
        var connections = 0;
        _ = Task.Run(async () =>
        {
            while (listener.IsListening)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync(); }
                catch { break; }
                var path = ctx.Request.Url!.AbsolutePath;
                if (path == "/api/client/v1/live")
                {
                    var now = (DateTimeOffset.UtcNow + ahead).ToUnixTimeMilliseconds();
                    var hello = "event: hello\ndata: {\"now_ms\":" + now + ",\"flows\":[{\"id\":3,\"kind\":\"push\",\"device_id\":\"d1\",\"said\":\"夜航船\",\"seen_ms\":" + now + "}]}\n\n";
                    await ctx.Response.OutputStream.WriteAsync(Encoding.UTF8.GetBytes(hello));
                    await ctx.Response.OutputStream.FlushAsync();
                    if (++connections == 1) ctx.Response.Close(); // 第一次断开，第二次留着
                    continue;
                }
                if (path != "/api/route/try") ctx.Response.StatusCode = 500;
                ctx.Response.Close(Encoding.UTF8.GetBytes("""{"route":{"decision":"native"}}"""), false);
            }
        });
        using var api = new HttpTrackFerryApiClient(url) { HomeControlAllowed = true };
        var heard = new List<string>();
        var twice = new TaskCompletionSource();
        api.LiveConnected += (_, _) => { lock (heard) heard.Add("connected"); };
        api.LiveFlowReceived += (_, flow) => { lock (heard) { heard.Add(flow.Id); if (heard.Count(id => id == "live-3") == 2) twice.TrySetResult(); } };
        await api.StartLiveStreamAsync();
        await twice.Task.WaitAsync(TimeSpan.FromSeconds(15));
        lock (heard) Assert.Equal(["connected", "live-3", "connected", "live-3"], heard);
        var tried = await api.SimulateVoiceCommandAsync("", "播放夜航船");
        Assert.InRange((tried.Timestamp - DateTimeOffset.Now - ahead).TotalSeconds, -20, 20);
        Assert.Null(await api.GetSpeakerSongsAsync("d1")); // 没读到，不是没有
        api.StopLiveStream();
        listener.Stop();
    }

    /// <summary>只连本机的假服务：按路径回答，/live 先送 hello，再送 push 里的每一条。</summary>
    private sealed class FlowServer : IDisposable
    {
        private readonly HttpListener _listener = new();
        private readonly System.Threading.Channels.Channel<string> _push = System.Threading.Channels.Channel.CreateUnbounded<string>();
        public readonly System.Collections.Concurrent.ConcurrentDictionary<string, string> Answers = new();
        public string Url { get; }

        public FlowServer(string hello = """{"flows":[]}""")
        {
            using var probe = new TcpListener(IPAddress.Loopback, 0);
            probe.Start();
            Url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
            probe.Stop();
            _listener.Prefixes.Add(Url + "/");
            _listener.Start();
            _push.Writer.TryWrite("event: hello\ndata: " + hello + "\n\n");
            _ = Task.Run(async () =>
            {
                while (_listener.IsListening)
                {
                    HttpListenerContext ctx;
                    try { ctx = await _listener.GetContextAsync(); } catch { return; }
                    var path = ctx.Request.Url!.AbsolutePath;
                    if (path == "/api/client/v1/live")
                    {
                        _ = Task.Run(async () =>
                        {
                            await foreach (var message in _push.Reader.ReadAllAsync())
                            {
                                await ctx.Response.OutputStream.WriteAsync(Encoding.UTF8.GetBytes(message));
                                await ctx.Response.OutputStream.FlushAsync();
                            }
                        });
                        continue;
                    }
                    if (!Answers.TryGetValue(path, out var json)) ctx.Response.StatusCode = 500;
                    ctx.Response.Close(Encoding.UTF8.GetBytes(json ?? "{}"), false);
                }
            });
        }

        public void Push(string flow) => _push.Writer.TryWrite("event: flow\ndata: " + flow + "\n\n");
        public void Dispose() { _push.Writer.TryComplete(); _listener.Close(); }
    }

    /// <summary>照页面的做法把实时消息并进记录，等到 until 成立。</summary>
    private static async Task Hear(HttpTrackFerryApiClient api, FlowHistory history, Func<FlowHistory, bool> until, Action act)
    {
        var there = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        void On(object? sender, CommandFlowRecord flow) { lock (history) { history.Merge(flow); if (until(history)) there.TrySetResult(); } }
        api.LiveFlowReceived += On;
        act();
        await there.Task.WaitAsync(TimeSpan.FromSeconds(15));
        api.LiveFlowReceived -= On;
    }

    [Fact]
    public async Task Flows_ReadingHistoryAfterReconnectingKeepsTheRowsInPlace()
    {
        using var server = new FlowServer("""{"flows":[{"id":1,"kind":"command","command_id":5,"device_id":"d1","said":"放歌单夜航","seen_ms":2000,"updated_ms":2400,"run":{"id":7,"started_ms":2100,"outcome":"running"}},{"id":2,"kind":"push","device_id":"d1","said":"歌2","auto":true,"seen_ms":3000,"updated_ms":3100,"run":{"id":8,"started_ms":3000,"outcome":"running","song":{"track_id":2,"title":"歌2","list":"歌单“夜航”","auto":true}}}]}""");
        const string runs = """{"runs":[{"id":8,"kind":"push","device_id":"d1","started_ms":3000,"finished_ms":3500,"outcome":"confirmed","song":{"track_id":2,"title":"歌2","list":"歌单“夜航”","auto":true}},{"id":7,"kind":"command","command_id":5,"device_id":"d1","started_ms":2100,"finished_ms":2500,"outcome":"confirmed","song":{"track_id":1,"title":"歌1"}}]}""";
        using var api = new HttpTrackFerryApiClient(server.Url) { HomeControlAllowed = true };
        var history = new FlowHistory();
        await Hear(api, history, h => h.Items.Count == 2, () => _ = api.StartLiveStreamAsync());
        Assert.Equal(["+5", "5"], FlowRow.Gather(history.Items).Select(row => row.Key));
        Assert.All(history.Items, flow => Assert.Equal("正在接管", flow.Outcome));

        // 口令已经排到读取范围之外，只剩接管记录
        server.Answers["/api/commands"] = """{"commands":[]}""";
        server.Answers["/api/takeover/runs"] = runs;
        history.Reload(await api.GetRecentFlowsAsync());
        Assert.Equal(["+5", "5"], FlowRow.Gather(history.Items).Select(row => row.Key));
        Assert.Equal([("run-8", "已确认播放"), ("5", "已确认播放")], history.Items.Select(flow => (flow.Id, flow.Outcome)));
        Assert.Equal("放歌单夜航", history.Items[1].SpokenText);

        // 两边都读到，还是一条，带着接管结果
        server.Answers["/api/commands"] = """{"commands":[{"id":5,"device_id":"d1","query":"放歌单夜航","seen_ms":2000,"stage":"taken_over","route":{"decision":"local","source":"library","title":"歌1","ms":50}}]}""";
        var read = await api.GetRecentFlowsAsync();
        Assert.Equal(["run-8", "5"], read.Items.Select(flow => flow.Id));
        Assert.True(read.Items[1].Progress is { Landed: true, Open: false });
        api.StopLiveStream();
    }

    [Fact]
    public async Task Flows_HistoryTellsWhatHasEndedFromWhatIsStillUnderWay()
    {
        using var server = new FlowServer();
        server.Answers["/api/takeover/runs"] = """{"runs":[{"id":1,"kind":"command","command_id":1,"started_ms":1000,"finished_ms":0,"outcome":"running","steps":[{"step":"mute","at_ms":80,"ok":true}]},{"id":2,"kind":"command","command_id":2,"started_ms":1000,"finished_ms":1500,"outcome":"confirmed","steps":[{"step":"confirmed","at_ms":500,"ok":true},{"step":"ended","at_ms":9000,"ok":true}]}]}""";
        server.Answers["/api/commands"] = """
            {"commands":[
            {"id":1,"seen_ms":900,"stage":"taken_over","route":{"decision":"local","title":"歌"}},
            {"id":2,"seen_ms":900,"stage":"taken_over","route":{"decision":"local","title":"歌"}},
            {"id":3,"seen_ms":900,"stage":"observed","route":null},
            {"id":4,"seen_ms":900,"stage":"observed","route":{"decision":"local","title":"歌","preview":false}},
            {"id":5,"seen_ms":900,"stage":"observed","route":{"decision":"local","title":"歌","preview":true}},
            {"id":6,"seen_ms":900,"stage":"native","route":{"decision":"local","title":"歌"}},
            {"id":7,"seen_ms":900,"stage":"observed","route":{"decision":"native"}}]}
            """;
        using var api = new HttpTrackFerryApiClient(server.Url) { HomeControlAllowed = true };
        var read = await api.GetRecentFlowsAsync();
        Assert.Equal([true, false, false, false, false, false, false], read.Items.Select(flow => flow.Progress!.Open));
        // 还没定下来的（3、4）不知道是什么时候的情况，不能拿去盖掉实时消息；没有人接管的（5、6、7）不会再变
        Assert.Equal([1080, 10_000, 0, 0, long.MaxValue, long.MaxValue, long.MaxValue], read.Items.Select(flow => flow.AtMs));

        server.Answers.TryRemove("/api/takeover/runs", out _);
        read = await api.GetRecentFlowsAsync();
        Assert.Equal((false, true), (read.Runs, read.Said));
    }

    [Fact]
    public async Task Flows_TryingALineShowsOnceAndOthersCanSeeIt()
    {
        const string route = """{"decision":"online","source":"netease","title":"夜航船","artist":"灯塔","ms":120,"layers":[{"name":"library","state":"skipped"},{"name":"netease","state":"hit","ms":90}]}""";
        using var server = new FlowServer("""{"flows":[{"id":1,"kind":"try","said":"别的设备试的","seen_ms":9000,"done":true,"route":""" + route + "}]}");
        server.Answers["/api/route/try"] = "{\"route\":" + route + "}";
        server.Answers["/api/commands"] = """{"commands":[]}""";
        server.Answers["/api/takeover/runs"] = """{"runs":[]}""";
        using var api = new HttpTrackFerryApiClient(server.Url) { HomeControlAllowed = true };
        var history = new FlowHistory();
        await Hear(api, history, h => h.Items.Count == 1, () => _ = api.StartLiveStreamAsync());
        Assert.Equal(("live-1", "试一句", "", "别的设备试的"), (history.Items[0].Id, history.Items[0].DeviceName, history.Items[0].DeviceId, history.Items[0].SpokenText));

        await Hear(api, history, h => h.Items[0].Progress is { Open: false } && h.Items[0].Id == "live-2", () =>
        {
            server.Push("""{"id":2,"kind":"try","said":"播放夜航船","seen_ms":9500,"layers":{"netease":{"name":"netease","state":"asking"}}}""");
            server.Push("""{"id":2,"kind":"try","said":"播放夜航船","seen_ms":9500,"route":""" + route + "}");
            server.Push("""{"id":2,"kind":"try","said":"播放夜航船","seen_ms":9500,"done":true,"route":""" + route + "}");
        });
        var tried = await api.SimulateVoiceCommandAsync("", "播放夜航船");
        lock (history) Assert.False(history.MergeTry(tried, api.IsSandbox));
        Assert.Equal(["live-2", "live-1"], history.Items.Select(flow => flow.Id));
        // 从哪边来都是一个样子
        var live = history.Items[0];
        Assert.Equal((tried.IntentSummary, tried.Outcome, tried.DeviceName, tried.MatchedSource, tried.MatchedTitle, tried.TotalMs), (live.IntentSummary, live.Outcome, live.DeviceName, live.MatchedSource, live.MatchedTitle, live.TotalMs));
        Assert.Equal(tried.Stages, live.Stages);
        Assert.Equal(tried.Progress, live.Progress);

        // 离开流转页再回来，试过的还在
        Assert.Equal(["live-1", "live-2"], (await api.GetRecentFlowsAsync()).Items.Select(flow => flow.Id));

        server.Answers.TryRemove("/api/route/try", out _);
        var failed = await api.SimulateVoiceCommandAsync("", "播放潮声");
        lock (history) Assert.True(history.MergeTry(failed, api.IsSandbox)); // 没送到，由本机说明
        Assert.Equal("播放潮声", history.Items.Single(flow => flow.Id.StartsWith("try-", StringComparison.Ordinal)).SpokenText);
        api.StopLiveStream();
    }

    [Fact]
    public async Task Flows_SandboxTryShowsOnce()
    {
        using var api = new SandboxTrackFerryApiClient();
        var history = new FlowHistory();
        api.LiveFlowReceived += (_, flow) => history.Merge(flow);
        history.MergeTry(await api.SimulateVoiceCommandAsync("", "播放夜航船"), api.IsSandbox);
        Assert.Equal("播放夜航船", Assert.Single(history.Items).SpokenText);
    }

    [Fact]
    public void FlowHistory_ReplacesTheEntryThatHadNoRunYet()
    {
        var history = new FlowHistory();
        var early = new CommandFlowRecord("live-3", "demo", "示例音箱", "示例歌", "", "takeover", "library", "示例歌", "", "正在接管", 0,
            DateTimeOffset.UnixEpoch, [new FlowStageNode("live", "播放", "arrived", 0, "")]);
        history.Merge(early);
        history.Merge(early with { Id = "run-9", Replaces = "live-3" });
        Assert.Equal("run-9", Assert.Single(history.Items).Id);
    }

    [Fact]
    public void FlowHistory_LongListsDoNotPushOutRequests()
    {
        var history = new FlowHistory();
        var asked = new CommandFlowRecord("5", "demo", "示例音箱", "播放夜渡潮声", "", "takeover", "library", "夜渡潮声", "", "已确认播放", 0,
            DateTimeOffset.UnixEpoch, [new FlowStageNode("live", "播放", "arrived", 0, "")]);
        history.Merge(asked);
        for (var n = 1; n <= 600; n++)
            history.Merge(asked with { Id = $"run-{n}", Auto = true, Timestamp = asked.Timestamp.AddMinutes(n) });
        Assert.Equal(501, history.Items.Count);
        Assert.Equal("run-600", history.Items[0].Id);
        Assert.Equal("5", history.Items[^1].Id);
    }

    [Fact]
    public void FlowHistory_MergesRepeatedSnapshotsWithoutCollapsingSeparatePlays()
    {
        var history = new FlowHistory();
        var record = new CommandFlowRecord("live-8", "demo", "示例音箱", "示例歌", "", "takeover",
            "library", "示例歌", "示例歌手", "正在接管", 0, DateTimeOffset.UnixEpoch,
            [new FlowStageNode("live", "播放", "arrived", 0, "等待音箱")]);
        Assert.True(history.Merge(record));
        for (var tick = 0; tick < 100; tick++)
            Assert.False(history.Merge(record with { Stages = record.Stages.ToList() }));
        var confirmed = record with { Outcome = SourceNames.Outcome("confirmed", true), TotalMs = 523 };
        Assert.True(history.Merge(confirmed));
        Assert.False(history.Merge(record, historical: true));
        Assert.Equal("已确认播放", Assert.Single(history.Items).Outcome);
        Assert.True(history.Merge(record with { Id = "live-9", Timestamp = record.Timestamp.AddMinutes(1) }));
        Assert.Equal(new[] { "live-9", "live-8" }, history.Items.Select(item => item.Id));
        Assert.Equal("进行中", SourceNames.Outcome("unknown", false));
    }

    [Fact]
    public async Task MediaFolder_PersistsAndClearLeavesUnrelatedFilesAlone()
    {
        using var temp = new TemporaryFolder();
        var config = Path.Combine(temp.Path, "config");
        var destination = Path.Combine(temp.Path, "media");
        using (var repo = new CoreMusicRepository(config, "test", new NetworkRouteManager()))
        {
            repo.SetMediaFolder(destination);
            Assert.Equal(Path.Combine(destination, "TrackFerry", "stream-cache"), repo.StreamCacheDirectory);
            await File.WriteAllTextAsync(Path.Combine(repo.StreamCacheDirectory, "notes.txt"), "保留");
            await File.WriteAllBytesAsync(Path.Combine(repo.StreamCacheDirectory, new string('a', 24) + ".audio"), new byte[2048]);
        }
        using var restored = new CoreMusicRepository(config, "test", new NetworkRouteManager());
        Assert.Equal(Path.Combine(destination, "TrackFerry"), restored.MediaRoot);
        Assert.Equal(2048, (await restored.GetCachePoolStatusAsync()).UsedBytes);
        await restored.ClearCachePoolAsync();
        Assert.Equal(0, (await restored.GetCachePoolStatusAsync()).UsedBytes);
        Assert.True(File.Exists(Path.Combine(restored.StreamCacheDirectory, "notes.txt")));
        restored.SetMediaFolder(null);
        Assert.Equal(config, restored.MediaRoot);
    }

    private sealed class TemporaryFolder : IDisposable
    {
        public string Path { get; } = Directory.CreateTempSubdirectory("tf-media-").FullName;
        public void Dispose() => Directory.Delete(Path, recursive: true);
    }

    [Fact]
    public async Task SpeakerTakeoverAndLiveFlow_ShouldEmitRealtimeRecord()
    {
        using var api = new SandboxTrackFerryApiClient();
        CommandFlowRecord? received = null;
        api.LiveFlowReceived += (_, r) => received = r;

        var speakers = await api.GetSpeakersAsync();
        Assert.NotEmpty(speakers);

        var modeRes = await api.UpdateSpeakerModeAsync(speakers[0].DeviceId, "observe");
        Assert.True(modeRes.Ok);

        var testRes = await api.TestSpeakerTakeoverAsync(speakers[0].DeviceId);
        Assert.True(testRes.Ok);
        Assert.NotNull(received);
        Assert.Equal(speakers[0].DeviceId, received!.DeviceId);
    }

    [Fact]
    public async Task AlarmsAndAiMode_ShouldSupportFullCrudAndDemoQuery()
    {
        using var api = new SandboxTrackFerryApiClient();
        var initialAlarms = await api.GetAlarmsAsync();
        var createRes = await api.CreateAlarmAsync("测试晨间唤醒", "spk-living", 8, 15, "cn_workday", "我的收藏", 42);
        Assert.True(createRes.Ok);

        var updatedAlarms = await api.GetAlarmsAsync();
        Assert.Equal(initialAlarms.Count + 1, updatedAlarms.Count);

        var aiAsk = await api.AskAiDemoAsync("无损音频值得听吗？", "客厅 Sound Pro");
        Assert.True(aiAsk.Ok);
        var history = await api.GetAiHistoryAsync();
        Assert.Contains(history, h => h.Question.Contains("无损音频"));
    }

    [Fact]
    public async Task TvCastMissingAndServerSettings_ShouldPersistChanges()
    {
        using var api = new SandboxTrackFerryApiClient();
        var pairRes = await api.PairTvByCodeAsync("884210", "书房电视");
        Assert.True(pairRes.Ok);
        var tvs = await api.GetTvDevicesAsync();
        Assert.Contains(tvs, t => t.Name == "书房电视");

        var missingBefore = await api.GetMissingTracksAsync();
        Assert.NotEmpty(missingBefore);
        var acqRes = await api.AcquireTrackToLibraryAsync(missingBefore[0].Title, missingBefore[0].Artist);
        Assert.True(acqRes.Ok);

        var saveRes = await api.SaveGeneralSettingsAsync("http://192.168.1.99:18561", 16, true, false);
        Assert.True(saveRes.Ok);
        var snap = await api.GetServerSettingsAsync();
        Assert.Equal("http://192.168.1.99:18561", snap.PublicBaseUrl);
        Assert.Equal(16, snap.CacheLimitGb);
        Assert.False(snap.HomeAssistantEnabled);
    }

    [Fact]
    public async Task HttpApiClient_ShouldMatchRealGoServerRoutesAndMethods()
    {
        var recorded = new List<(string Method, string Path, string Body)>();
        var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        var port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        var serverTask = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested)
            {
                System.Net.Sockets.TcpClient client;
                try { client = await listener.AcceptTcpClientAsync(cts.Token); }
                catch { break; }

                using (client)
                using (var stream = client.GetStream())
                using (var reader = new StreamReader(stream, System.Text.Encoding.UTF8, leaveOpen: true))
                {
                    var reqLine = await reader.ReadLineAsync();
                    if (string.IsNullOrWhiteSpace(reqLine)) continue;
                    var parts = reqLine.Split(' ');
                    var method = parts[0];
                    var path = parts[1];
                    int contentLen = 0;
                    string? line;
                    while (!string.IsNullOrEmpty(line = await reader.ReadLineAsync()))
                    {
                        if (line.StartsWith("Content-Length:", StringComparison.OrdinalIgnoreCase))
                        {
                            int.TryParse(line["Content-Length:".Length..].Trim(), out contentLen);
                        }
                    }
                    var bodyChars = new char[contentLen];
                    if (contentLen > 0) await reader.ReadBlockAsync(bodyChars, 0, contentLen);
                    var body = new string(bodyChars);
                    lock (recorded) recorded.Add((method, path, body));

                    var respBody = (method, path) switch
                    {
                        ("GET", "/api/alarms") => "{\"alarms\":[{\"id\":7,\"name\":\"早起\",\"enabled\":false,\"device_id\":\"d1\",\"hour\":7,\"minute\":30,\"repeat_kind\":\"cn_workday\",\"weekdays_mask\":62}]}",
                        ("GET", "/api/session") => "{\"authenticated\":true,\"setup_required\":false,\"build\":{\"version\":\"v1.20.0\",\"commit\":\"abc1234\"}}",
                        ("GET", "/api/library/missing") => "{\"songs\":[{\"title\":\"青石巷\",\"artist\":\"林渡\",\"plays\":3,\"last_ms\":1700000000000,\"owned\":false}]}",
                        ("GET", "/api/ai-mode") => "{\"stream_ready\":true,\"config\":{\"enabled\":true,\"phrase\":\"问渡口\",\"triggers\":[\"请问\"],\"identity\":\"助手\",\"prompt\":\"简洁\",\"wait_cue\":true,\"music_skill\":true,\"chat\":{\"kind\":\"chat\",\"url\":\"https://api.deepseek.com/v1\",\"model\":\"deepseek-chat\",\"has_key\":true},\"speech\":{\"kind\":\"xiaoai\",\"url\":\"\",\"model\":\"\",\"voice\":\"\",\"style\":\"\"},\"fallback\":\"xiaoai\",\"devices\":[{\"id\":\"d1\",\"continuous\":true}]}}",
                        ("POST", "/api/ai-mode/test") => "{\"text\":\"黑胶底噪源于机械摩擦。\",\"ms\":420}",
                        ("POST", "/api/home/token") => "{\"token\":\"real_server_ha_token_999\"}",
                        ("GET", "/api/tv/devices") => "{\"devices\":[{\"id\":\"tv1\",\"name\":\"客厅电视\",\"paired_at\":\"2026-12-10\"}]}",
                        ("GET", "/api/tv/outputs") => "{\"devices\":[{\"id\":\"tv1\",\"online\":true,\"playback\":{\"phase\":\"playing\",\"volume\":66,\"mode\":\"shuffle\",\"current\":{\"title\":\"夜渡潮声\",\"artist\":\"林渡\"}}}]}",
                        ("GET", "/api/client/v1/outputs") => "{\"tvs\":[{\"id\":\"tv1\",\"type\":\"tv\",\"kind\":\"tv\",\"name\":\"客厅电视\",\"online\":true,\"playing\":true,\"current_title\":\"夜渡潮声\",\"current_artist\":\"林渡\"},{\"id\":\"cast-1\",\"type\":\"tv\",\"kind\":\"dlna\",\"name\":\"客厅功放\",\"online\":true}]}",
                        ("GET", "/api/client/v1/outputs/tv1/snapshot") => "{\"playback\":{\"phase\":\"playing\",\"volume\":66,\"mode\":\"shuffle\",\"current\":{\"title\":\"夜渡潮声\",\"artist\":\"林渡\"}},\"items\":[]}",
                        ("GET", "/api/client/v1/outputs/tv-1/snapshot") => "{\"playback\":{\"phase\":\"playing\",\"position_ms\":12000,\"duration_ms\":180000,\"volume\":66,\"index\":0,\"revision\":\"rev-1\",\"entry\":\"entry-1\",\"current\":{\"title\":\"夜渡潮声\",\"artist\":\"林渡\"}},\"items\":[{\"id\":1,\"title\":\"夜渡潮声\",\"artist\":\"林渡\",\"duration_ms\":180000}]}",
                        ("POST", "/api/client/v1/outputs/tv-1/commands") => "{\"confirmed\":true}",
                        ("POST", "/api/tv/devices") => "{\"id\":\"tv2\",\"name\":\"Android TV\"}",
                        ("GET", var p) when p.StartsWith("/api/logs") => "{\"entries\":[{\"seq\":1,\"time\":\"12:00:00\",\"level\":\"info\",\"topic\":\"api\",\"message\":\"ok\"}]}",
                        ("GET", "/api/config/export") => "{\"version\":1,\"settings\":{}}",
                        ("POST", "/api/config/import?dry_run=1") => "{\"dry_run\":true,\"applied_settings\":5,\"applied_devices\":[\"d1\"],\"skipped_devices\":[],\"imported_alarms\":[],\"has_credentials\":false}",
                        ("GET", "/api/public-url") => "{\"url\":\"http://10.0.0.8:18561\",\"config\":\"http://10.0.0.8:18561\",\"ok\":true}",
                        ("GET", "/api/home") => "{\"enabled\":true,\"has_token\":true,\"connected\":2}",
                        ("GET", "/api/storage") => "{\"data\":{\"dir\":\"/data\"},\"limit_mb\":-1,\"used_bytes\":1048576,\"songs\":{\"on\":false,\"bytes\":0,\"songs\":0},\"parts\":[]}",
                        _ => "{\"ok\":true}"
                    };
                    var respBytes = System.Text.Encoding.UTF8.GetBytes(respBody);
                    var header = $"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {respBytes.Length}\r\nConnection: close\r\n\r\n";
                    var headerBytes = System.Text.Encoding.ASCII.GetBytes(header);
                    await stream.WriteAsync(headerBytes);
                    await stream.WriteAsync(respBytes);
                }
            }
        });

        using var api = new HttpTrackFerryApiClient($"http://127.0.0.1:{port}", bearerToken: "tok-member");
        Assert.True((await api.LoginAsync("secret")).Ok);
        Assert.True((await api.UpdateSpeakerHushAsync("spk1", "normal")).Ok);
        Assert.True((await api.UpdateSpeakerMp3Async("spk1", true)).Ok);
        Assert.True((await api.TestSpeakerTakeoverAsync("spk1")).Ok);
        Assert.True((await api.SendSpeakerControlAsync("spk1", "prev")).Ok);

        // A9: session build object + missing songs[] + tv outputs merge + alias rename
        var sess = await api.GetSessionAsync();
        Assert.Equal("v1.20.0 (abc1234)", sess.BuildVersion);
        var missing = await api.GetMissingTracksAsync();
        Assert.Single(missing);
        Assert.Equal("青石巷", missing[0].Title);
        var tvs = await api.GetTvDevicesAsync();
        Assert.Single(tvs);
        Assert.True(tvs[0].Online);
        Assert.Equal("playing", tvs[0].Phase);
        Assert.Equal("夜渡潮声", tvs[0].CurrentTitle);
        Assert.Equal(66, tvs[0].Volume);
        Assert.True((await api.PairTvByCodeAsync("123456", "书房投影")).Ok);
        var remoteSnapshot = await api.GetRemotePlaybackSnapshotAsync(OutputTargetKind.AndroidTv, "tv-1");
        Assert.NotNull(remoteSnapshot);
        Assert.Equal("夜渡潮声", remoteSnapshot!.Title);
        Assert.True((await api.SendTvCommandAsync("tv-1", "pause")).Ok);

        // A6: AI config unpack + save + test with chat object
        var (aiCfg, _) = await api.GetAiConfigAsync();
        Assert.NotNull(aiCfg);
        Assert.True(aiCfg.Enabled);
        Assert.Equal("问渡口", aiCfg.TriggerPhrase);
        Assert.Equal(new[] { "请问" }, aiCfg.Triggers);
        Assert.Equal("chat", aiCfg.Provider);
        Assert.Equal("deepseek-chat", aiCfg.Model);
        Assert.True((await api.SaveAiConfigAsync(aiCfg, "sk-test")).Ok);
        var aiTest = await api.AskAiDemoAsync("你好", "客厅", aiCfg);
        Assert.True(aiTest.Ok);
        Assert.Contains("黑胶底噪", aiTest.Message);

        // A1 / A2 / A3 / A4 / A8
        var haTok = await api.GenerateHomeAssistantTokenAsync();
        Assert.True(haTok.Ok);
        Assert.Equal("real_server_ha_token_999", haTok.Token);
        var logs = await api.GetLogsAsync("info", null, "ok");
        Assert.Single(logs);
        var exp = await api.ExportConfigBackupAsync();
        Assert.True(exp.Ok);
        var imp = await api.ImportConfigBackupAsync(exp.Json, dryRun: true);
        Assert.True(imp.Ok);
        Assert.Equal(5, imp.Report!.AppliedSettings);

        var snap = await api.GetServerSettingsAsync();
        Assert.Equal("http://10.0.0.8:18561", snap.PublicBaseUrl);
        Assert.Equal(-1, snap.CacheLimitMb);
        Assert.Equal(2, snap.HomeAssistantConnected);
        Assert.Empty(snap.LibrarySources); // 绝不回退沙盒假数据

        var snooze = await api.SnoozeAlarmAsync(7);
        Assert.Contains("5 分钟", snooze.Message);
        Assert.True((await api.AcquireTrackToLibraryAsync("夜渡潮声", "林渡舟")).Ok);
        Assert.True((await api.CreateAlarmAsync("晨起", "d1", 7, 0, "cn_workday", "收藏", 35)).Ok);
        Assert.True((await api.ToggleAlarmAsync(7, true)).Ok);
        Assert.True((await api.CheckUpdateAsync()).Ok);
        var unconfirmed = await api.GetClientMeAsync();
        Assert.False(unconfirmed.User.IsAdmin);
        Assert.False(unconfirmed.Can.Settings);
        Assert.False((await api.SaveAccountAsync(0, "bad login", "", "temporary")).Ok);
        Assert.True((await api.SaveAccountAsync(0, "test-member", "测试成员", "test-only-pass")).Ok);
        Assert.True((await api.SetMemberAlarmsAsync(3, new[] { "room1", "room2" })).Ok);
        Assert.True((await api.SetListManagersAsync("list-1", new long[] { 2, 3 })).Ok);
        Assert.True((await api.SetMemberDisabledAsync(3, true)).Ok);
        Assert.True((await api.DeleteMemberAsync(3)).Ok);

        cts.Cancel();
        listener.Stop();
        await Task.WhenAny(serverTask, Task.Delay(300));

        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/login");
        Assert.Contains(recorded, r => r.Method == "PATCH" && r.Path == "/api/devices/spk1" && r.Body.Contains("\"hush\""));
        Assert.Contains(recorded, r => r.Method == "PATCH" && r.Path == "/api/devices/spk1" && r.Body.Contains("\"mp3\""));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/devices/spk1/takeover-test" && r.Body.Contains("\"tone\""));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/devices/spk1/control" && r.Body.Contains("\"previous\""));
        Assert.Contains(recorded, r => r.Method == "GET" && r.Path == "/api/client/v1/outputs");
        Assert.Contains(recorded, r => r.Method == "GET" && r.Path == "/api/client/v1/outputs/tv1/snapshot");
        Assert.Contains(recorded, r => r.Method == "PUT" && r.Path == "/api/ai-mode" &&
            System.Text.Json.JsonDocument.Parse(r.Body).RootElement.GetProperty("phrase").GetString() == "问渡口" &&
            System.Text.Json.JsonDocument.Parse(r.Body).RootElement.GetProperty("triggers")[0].GetString() == "请问" &&
            System.Text.Json.JsonDocument.Parse(r.Body).RootElement.GetProperty("chat").GetProperty("kind").GetString() == "chat" &&
            System.Text.Json.JsonDocument.Parse(r.Body).RootElement.GetProperty("chat").GetProperty("key").GetString() == "sk-test");
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/ai-mode/test" && r.Body.Contains("\"chat\"") && r.Body.Contains("\"text\""));
        Assert.Contains(recorded, r => r.Method == "PUT" && r.Path == "/api/tv/devices/tv2" &&
            System.Text.Json.JsonDocument.Parse(r.Body).RootElement.GetProperty("name").GetString() == "书房投影");
        Assert.Contains(recorded, r => r.Method == "GET" && r.Path == "/api/client/v1/outputs/tv-1/snapshot");
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/client/v1/outputs/tv-1/commands" &&
            r.Body.Contains("\"wait_for_confirmation\":true"));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/home/token");
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/acquire/tasks" && r.Body.Contains("\"songs\""));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/alarms" && r.Body.Contains("\"weekdays_mask\":62"));
        Assert.Contains(recorded, r => r.Method == "PUT" && r.Path == "/api/alarms/7" && r.Body.Contains("\"enabled\":true"));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/update");
        Assert.Single(recorded, request => request.Method == "POST" && request.Path == "/api/users");
        Assert.Contains(recorded, request => request.Path == "/api/users/3/alarm-devices" && request.Body.Contains("\"device_ids\""));
        Assert.Contains(recorded, request => request.Path == "/api/lists/list-1/managers" && request.Body.Contains("\"user_ids\":[2,3]"));
        Assert.Contains(recorded, request => request.Method == "PATCH" && request.Path == "/api/users/3" && request.Body.Contains("\"disabled\":true"));
        Assert.Contains(recorded, request => request.Method == "DELETE" && request.Path == "/api/users/3");
    }

    [Fact]
    public async Task CoreMusicRepository_ShouldAlignClientV1SyncOutputsHandoffCommentsSearchAndFavorites()
    {
        var recorded = new List<(string Method, string Path, string Body)>();
        var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        var port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(10));
        var serverTask = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested)
            {
                System.Net.Sockets.TcpClient client;
                try { client = await listener.AcceptTcpClientAsync(cts.Token); }
                catch { break; }

                using (client)
                using (var stream = client.GetStream())
                using (var reader = new StreamReader(stream, System.Text.Encoding.UTF8, leaveOpen: true))
                {
                    var reqLine = await reader.ReadLineAsync();
                    if (string.IsNullOrWhiteSpace(reqLine)) continue;
                    var parts = reqLine.Split(' ');
                    var method = parts[0];
                    var path = parts[1];
                    int contentLen = 0;
                    string? line;
                    while (!string.IsNullOrEmpty(line = await reader.ReadLineAsync()))
                    {
                        if (line.StartsWith("Content-Length:", StringComparison.OrdinalIgnoreCase))
                        {
                            int.TryParse(line["Content-Length:".Length..].Trim(), out contentLen);
                        }
                    }
                    var bodyChars = new char[contentLen];
                    if (contentLen > 0) await reader.ReadBlockAsync(bodyChars, 0, contentLen);
                    var body = new string(bodyChars);
                    lock (recorded) recorded.Add((method, path, body));

                    var respBody = (method, path) switch
                    {
                        ("GET", "/api/client/v1/ping") => "{\"server_id\":\"srv-1\",\"name\":\"Mock\",\"version\":\"1.20.0\",\"protocol_version\":1}",
                        ("GET", var pathValue) when pathValue.StartsWith("/api/client/v1/library/sync?since=0&") && (!pathValue.Contains("cursor=") || pathValue.Split('&').Contains("cursor=0")) => """{"version":2,"full_sync":true,"has_more":true,"next_cursor":1,"tracks":[{"id":1,"title":"第一首","artist":"林渡","album":"集","duration_ms":180000,"favorite":true}],"albums":[{"id":"a1","name":"集","artist":"林渡"}],"artists":[{"name":"林渡"}]}""",
                        ("GET", var pathValue) when pathValue.StartsWith("/api/client/v1/library/sync?since=0&") && pathValue.Split('&').Contains("cursor=1") => """{"version":2,"full_sync":true,"has_more":false,"next_cursor":0,"tracks":[{"id":2,"title":"第二首","artist":"林渡","album":"集","duration_ms":200000,"favorite":false}]}""",
                        ("GET", "/api/client/v1/outputs") => "{\"speakers\":[{\"id\":\"spk-1\",\"name\":\"客厅音箱\",\"kind\":\"oh2p\",\"online\":true}],\"tvs\":[{\"id\":\"tv-1\",\"name\":\"客厅电视\",\"kind\":\"tv\",\"online\":true}]}",
                        ("GET", var p) when p.StartsWith("/api/client/v1/comments?") => "{\"on\":true,\"total\":25,\"more\":true,\"items\":[{\"id\":99,\"user\":\"渡客\",\"text\":\"太好听了\",\"likes\":88,\"at\":1700000000000}]}",
                        ("GET", var p) when p.StartsWith("/api/client/v1/search?") => """{"tracks":[],"albums":[{"id":"a1","name":"叶惠美","artist":"周杰伦"}],"artists":[{"name":"周杰伦"}]}""",
                        ("GET", var p) when p.StartsWith("/api/library/online?") => """{"songs":[{"key":"netease:123","source":"netease","title":"晴天","artist":"周杰伦","duration_ms":269000}],"sources":[]}""",
                        ("POST", "/api/client/v1/handoff") when body.Contains("\"target_id\":\"unconfirmed\"") => "{\"command\":{\"state\":\"pending\"}}",
                        ("POST", "/api/client/v1/handoff") => "{\"confirmed\":true}",
                        ("DELETE", "/api/client/v1/favorites") => "{\"favorite\":false}",
                        ("GET", "/api/client/v1/favorites?from=0&limit=200") => """{"total":3,"tracks":[{"id":2}],"entries":[{"track":{"id":2}},{"key":"demo:3","state":"online"}]}""",
                        ("GET", "/api/client/v1/favorites?from=2&limit=200") => """{"total":3,"entries":[{"track":{"id":4}}]}""",
                        ("GET", "/api/client/v1/playlists/pl-guid-1") => """{"tracks":[{"id":2}],"entries":[{"track":{"id":2}},{"key":"demo:3","state":"online"},{"state":"missing"},{"track":{"id":2}}],"resume":{"index":3,"position_ms":42000}}""",
                        ("GET", "/api/client/v1/playlists?source=all") => """{"playlists":[{"guid":"pl-guid-1","name":"深夜","trackCount":12,"local":true},{"guid":"feiniu~demo","from":"示例音乐","name":"航线","trackCount":0}]}""",
                        ("GET", "/api/client/v1/playlists?source=local") => """{"playlists":[],"sources":[{"id":"local","name":"本地","can_create":true},{"id":"navidrome","name":"示例曲库","can_create":true},{"id":"folder","name":"只读"}]}""",
                        ("GET", "/api/client/v1/folders/tree?summary=1") => """{"enabled":true,"available":true}""",
                        ("GET", var p) when p.StartsWith("/api/client/v1/folders/") && p.Contains("only=direct") =>
                            """{"folder":{"id":"fld:files:root"},"tracks":[{"id":2,"title":"乙"}],"playback_id":"libfolder:fld:files:root"}""",
                        ("GET", var p) when p.StartsWith("/api/client/v1/folders/") && p.Contains("only=recursive") =>
                            """{"folder":{"id":"fld:files:root"},"tracks":[{"id":2,"title":"乙"},{"id":1,"title":"甲"}],"list_id":"libfolder:fld:files:root","playback_id":"libfolder:fld:files:root:recursive","listening":{"ordered":true,"remember":true},"resume":{"recursive":true,"track_id":1,"index":0,"position_ms":3100}}""",
                        ("GET", "/api/here?source=library_random") => """{"songs":[{"id":2,"title":"晚风"},{"id":1,"title":"微光"}]}""",
                        ("GET", var pathValue) when pathValue.StartsWith("/api/lists/chart") => """{"entries":[{"state":"online","key":"subsonic-test:disc:7/track+2","title":"潮汐来信","source":"subsonic-test"},{"state":"online","key":"name:示例歌\t示例歌手","title":"示例歌","by_name":true}]}""",
                        _ => "{\"ok\":true}"
                    };
                    var respBytes = System.Text.Encoding.UTF8.GetBytes(respBody);
                    var header = $"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {respBytes.Length}\r\nConnection: close\r\n\r\n";
                    await stream.WriteAsync(System.Text.Encoding.ASCII.GetBytes(header));
                    await stream.WriteAsync(respBytes);
                }
            }
        });

        var testDataDir = Path.Combine(Path.GetTempPath(), "tf-win-api-test-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(testDataDir);
        var baseUrl = $"http://127.0.0.1:{port}";
        var router = new NetworkRouteManager();
        using var repo = new CoreMusicRepository(testDataDir, "test-pc", router);
        repo.ConfigureServer(new ServerEndpointConfig("srv-1", "Mock", baseUrl, "", "tok-1"));
        await router.EvaluateRouteAsync(forceWan: false);

        using var folderClient = new HttpTrackFerryApiClient(baseUrl, bearerToken: "tok-1");
        repo.AttachApiClient(folderClient);
        var summary = await repo.GetFoldersTreeAsync(summary: true);
        Assert.True(summary.Enabled && summary.Available);
        Assert.Empty(summary.Nodes);
        var direct = await repo.GetFolderDetailAsync("fld:files:root", recursive: false);
        Assert.NotNull(direct);
        Assert.Equal("2", Assert.Single(direct.Tracks).Id);
        Assert.Equal("libfolder:fld:files:root", direct.PlaybackId);
        var folder = await repo.GetFolderDetailAsync("fld:files:root", recursive: true);
        Assert.NotNull(folder);
        Assert.True(folder.Listening.Ordered);
        Assert.True(folder.Resume?.Recursive);
        Assert.Equal("libfolder:fld:files:root:recursive", folder.PlaybackId);
        Assert.Equal(1, folder.IndexFor(folder.Resume));
        Assert.Equal(-1, folder.IndexFor(folder.Resume! with { TrackId = "missing" }));

        // P9: 两页分页同步合并
        var tracks = await repo.GetLibraryTracksAsync();
        Assert.Equal(2, tracks.Count);
        Assert.Equal(2, repo.SyncVersion);
        Assert.Equal(new[] { "1", "2" }, tracks.Select(track => track.Id).Order());
        // P2: outputs 解析 { speakers, tvs }
        var outputs = await repo.GetOutputTargetsAsync();
        Assert.Contains(outputs, o => o.Id == "spk-1" && o.Kind == OutputTargetKind.XiaoAiSpeaker);
        Assert.Contains(outputs, o => o.Id == "tv-1" && o.Kind == OutputTargetKind.AndroidTv);
        // P3: handoff 含 target_type 与 items
        Assert.True(await repo.HandoffToRemoteAsync(OutputTargetKind.AndroidTv, "tv-1", tracks, 0, TimeSpan.FromSeconds(15)));
        Assert.False(await repo.HandoffToRemoteAsync(OutputTargetKind.AndroidTv, "unconfirmed", tracks, 0, TimeSpan.Zero));
        // P4: comments 读 items[] 且传 tab=new；在线曲目传 title/artist 且去掉 online: 前缀
        var cmt = await repo.GetCommentsAsync("1", "第一首", "林渡", "new", 0);
        Assert.True(cmt.HasMore);
        Assert.Single(cmt.Items);
        Assert.Equal("太好听了", cmt.Items[0].Content);
        var onlineCmt = await repo.GetCommentsAsync("online:netease:123", "晴天", "周杰伦", "hot", 0);
        Assert.Single(onlineCmt.Items);
        // P5: 已收藏曲目取消收藏发 DELETE
        var favAfter = await repo.ToggleFavoriteAsync("1");
        Assert.False(favAfter);
        // 曲库和在线搜索结果一起展示
        var srch = await repo.SearchAsync("晴天");
        Assert.Single(srch.OnlineTracks);
        Assert.Single(srch.Albums);
        Assert.Single(srch.Artists);
        // P7: playlists 读 guid 和 trackCount
        var pls = await repo.GetPlaylistsAsync();
        Assert.Equal(2, pls.Count);
        Assert.Equal("feiniu", pls[1].SourceKind);
        var destinations = await repo.GetPlaylistDestinationsAsync();
        Assert.Equal(new[] { "local", "navidrome" }, destinations.Select(entry => entry.Id));
        Assert.Equal(new[] { "2", "1" }, (await repo.GetRandomLibraryTracksAsync()).Select(track => track.Id));
        using var chartClient = new HttpTrackFerryApiClient(baseUrl);
        var chart = await chartClient.GetChartTracksAsync("kuwo", "hot");
        Assert.Equal(new[] { "subsonic-test:disc:7/track+2", "name:示例歌\t示例歌手" }, chart.Select(track => track.Id));
        Assert.All(chart, track => Assert.True(track.IsOnlineSource));
        Assert.True(await repo.HandoffToRemoteAsync(OutputTargetKind.XiaoAiSpeaker, "spk-1", chart, 0, TimeSpan.Zero));
        Assert.Equal("pl-guid-1", pls[0].Id);
        Assert.Equal(12, pls[0].DisplayTrackCount);
        var favorites = await repo.GetFavoriteTracksAsync();
        Assert.Equal(new[] { "2", "demo:3", "4" }, favorites.Select(track => track.Id));
        Assert.All(favorites, track => Assert.True(track.IsFavorite));
        Assert.Equal("音质未知", favorites[1].QualityBadge);
        var detail = await repo.GetPlaylistDetailAsync(pls[0].Id);
        Assert.Equal(4, detail.Tracks.Count);
        Assert.Equal("demo:3", detail.Tracks[1].Id);
        Assert.True(detail.Tracks[2].IsMissing);
        Assert.Equal(3, detail.Index);
        Assert.Equal(TimeSpan.FromSeconds(42), detail.Position);

        cts.Cancel();
        listener.Stop();
        await Task.WhenAny(serverTask, Task.Delay(300));

        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/client/v1/handoff" && r.Body.Contains("\"target_type\":\"tv\"") && r.Body.Contains("\"items\""));
        Assert.Contains(recorded, request => request.Method == "POST" && request.Path == "/api/client/v1/handoff" &&
            System.Text.Json.JsonDocument.Parse(request.Body).RootElement.GetProperty("items")[0].TryGetProperty("online", out var key)
            && key.GetString() == "subsonic-test:disc:7/track+2");
        Assert.Contains(recorded, r => r.Method == "DELETE" && r.Path == "/api/client/v1/favorites");
        Assert.Contains(recorded, r => r.Method == "GET" && r.Path.Contains("/api/client/v1/comments?") && r.Path.Contains("tab=new"));
        Assert.Contains(recorded, r => r.Method == "GET"
            && r.Path.Contains("/api/client/v1/comments?")
            && r.Path.Contains("title=%E6%99%B4%E5%A4%A9")
            && r.Path.Contains("artist=%E5%91%A8%E6%9D%B0%E4%BC%A6")
            && r.Path.Contains("online=netease%3A123")
            && !r.Path.Contains("online=online%3A"));
    }

    [Fact]
    public async Task StereoPairsApi_RoundTripAndSandboxWorks()
    {
        using var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        var port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();
        var baseUrl = $"http://127.0.0.1:{port}";
        var recorded = new List<(string Method, string Path, string Body)>();

        using var listener = new HttpListener();
        listener.Prefixes.Add(baseUrl + "/");
        listener.Start();

        var cts = new CancellationTokenSource();
        var serverTask = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync(); }
                catch { break; }

                var method = ctx.Request.HttpMethod;
                var path = ctx.Request.RawUrl ?? "/";
                using var reader = new StreamReader(ctx.Request.InputStream, Encoding.UTF8);
                var body = await reader.ReadToEndAsync();
                recorded.Add((method, path, body));

                var status = 200;
                var json = "{}";
                if (method == "GET" && path == "/api/stereo")
                {
                    json = """{"pairs":[{"id":"sp-1","name":"客厅立体声","lead_device_id":"d1","peer_device_id":"d2","play_api":"url","play_api_method":"player_play_url","verified":true,"lead_name":"客厅左","peer_name":"客厅右","lead_hardware":"LX06","peer_hardware":"LX06","lead_mode":"takeover","peer_mode":"takeover","lead_online":true,"peer_online":true}],"stream_ready":true}""";
                }
                else if (method == "POST" && path == "/api/stereo")
                {
                    json = """{"pair":{"id":"sp-1","name":"客厅立体声","lead_device_id":"d1","peer_device_id":"d2","play_api":"music_type","play_api_method":"player_play_music (MUSIC)","verified":true,"lead_name":"客厅左","peer_name":"客厅右","lead_hardware":"LX06","peer_hardware":"LX06","lead_mode":"takeover","peer_mode":"takeover","lead_online":true,"peer_online":true}}""";
                }
                else if (method == "POST" && path == "/api/stereo/test")
                {
                    status = 202;
                    json = """{"id":77,"device_id":"d1","device_name":"客厅左","outcome":"running","detail":"","steps":[{"step":"play","ok":true,"detail":"player_play_url"}]}""";
                }
                else if (method == "GET" && path.StartsWith("/api/takeover/runs"))
                {
                    json = """{"runs":[{"id":77,"device_id":"d1","device_name":"客厅左","outcome":"confirmed","detail":"","steps":[{"step":"play","ok":true,"detail":"player_play_url"},{"step":"fetched","ok":true,"detail":"已取流"}]}],"stream_ready":true}""";
                }
                else if (method == "DELETE" && path == "/api/stereo/sp-1")
                {
                    json = """{"ok":true}""";
                }

                var bytes = Encoding.UTF8.GetBytes(json);
                ctx.Response.StatusCode = status;
                ctx.Response.ContentType = "application/json; charset=utf-8";
                ctx.Response.ContentLength64 = bytes.Length;
                await ctx.Response.OutputStream.WriteAsync(bytes);
                ctx.Response.Close();
            }
        });

        using var client = new HttpTrackFerryApiClient(baseUrl);
        var overview = await client.GetStereoPairsAsync();
        Assert.True(overview.StreamReady);
        Assert.Single(overview.Pairs);
        Assert.Equal("sp-1", overview.Pairs[0].Id);
        Assert.Equal("url", overview.Pairs[0].PlayApi);
        Assert.True(overview.Pairs[0].Verified);

        var (testOk, testRun, _) = await client.TestStereoPairAsync("d1", "d2", "url", "stereo_tone");
        Assert.True(testOk);
        Assert.NotNull(testRun);
        Assert.Equal(77, testRun!.Id);
        Assert.Equal("running", testRun.Outcome);

        var (runs, runsReady) = await client.GetTakeoverRunsAsync(30);
        Assert.True(runsReady);
        Assert.Single(runs);
        Assert.Equal("confirmed", runs[0].Outcome);
        Assert.Equal(2, runs[0].Steps.Count);

        var (saveOk, savedPair, _) = await client.SaveStereoPairAsync(
            new StereoPairDraftModel("sp-1", "客厅立体声", "d1", "d2", "music_type", true));
        Assert.True(saveOk);
        Assert.Equal("music_type", savedPair!.PlayApi);

        var delRes = await client.DeleteStereoPairAsync("sp-1");
        Assert.True(delRes.Ok);

        cts.Cancel();
        listener.Stop();
        await Task.WhenAny(serverTask, Task.Delay(300));

        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/stereo/test" && r.Body.Contains("\"play_api\":\"url\"") && r.Body.Contains("\"source\":\"stereo_tone\""));
        Assert.Contains(recorded, r => r.Method == "POST" && r.Path == "/api/stereo" && r.Body.Contains("\"verified\":true"));
        Assert.Contains(recorded, r => r.Method == "DELETE" && r.Path == "/api/stereo/sp-1");

        using var sandbox = new SandboxTrackFerryApiClient();
        var speakers = await sandbox.GetSpeakersAsync();
        Assert.True(speakers.Count >= 2);
        var sbTest = await sandbox.TestStereoPairAsync(speakers[0].DeviceId, speakers[1].DeviceId, "url", "stereo_tone");
        Assert.True(sbTest.Ok);
        var sbSave = await sandbox.SaveStereoPairAsync(new StereoPairDraftModel(null, "客厅测试", speakers[0].DeviceId, speakers[1].DeviceId, "url", true));
        Assert.True(sbSave.Ok);
        Assert.Single((await sandbox.GetStereoPairsAsync()).Pairs);
        Assert.True((await sandbox.DeleteStereoPairAsync(sbSave.Pair!.Id)).Ok);
        Assert.Empty((await sandbox.GetStereoPairsAsync()).Pairs);
    }

    [Fact]
    public async Task HttpClient_UpdateBaseUrlSwitchesEndpointAndPreservesBearerToken()
    {
        static int FreePort()
        {
            using var l = new TcpListener(IPAddress.Loopback, 0);
            l.Start();
            var p = ((IPEndPoint)l.LocalEndpoint).Port;
            l.Stop();
            return p;
        }
        var p1 = FreePort();
        var p2 = FreePort();
        var u1 = $"http://127.0.0.1:{p1}";
        var u2 = $"http://127.0.0.1:{p2}";
        string? authOnNew = null;

        using var l2 = new HttpListener();
        l2.Prefixes.Add(u2 + "/");
        l2.Start();
        var cts = new CancellationTokenSource();
        var srv2 = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested)
            {
                HttpListenerContext ctx;
                try { ctx = await l2.GetContextAsync(); }
                catch { break; }
                authOnNew = ctx.Request.Headers["Authorization"];
                var bytes = Encoding.UTF8.GetBytes("""{"pairs":[],"stream_ready":true}""");
                ctx.Response.StatusCode = 200;
                ctx.Response.ContentType = "application/json";
                ctx.Response.ContentLength64 = bytes.Length;
                await ctx.Response.OutputStream.WriteAsync(bytes);
                ctx.Response.Close();
            }
        });

        using var client = new HttpTrackFerryApiClient(u1, bearerToken: "tok-secret");
        Assert.False(client.UpdateBaseUrl(u1));
        Assert.True(client.UpdateBaseUrl(u2));
        Assert.Equal(u2, client.BaseUrl);
        var ov = await client.GetStereoPairsAsync();
        Assert.True(ov.StreamReady);
        Assert.Equal("Bearer tok-secret", authOnNew);

        cts.Cancel();
        l2.Stop();
        await Task.WhenAny(srv2, Task.Delay(300));
    }

    [Fact]
    public async Task HttpClient_GetBrandAllowedInLocalOnlyModeAndResolvesUrls()
    {
        using var l = new TcpListener(IPAddress.Loopback, 0);
        l.Start();
        var port = ((IPEndPoint)l.LocalEndpoint).Port;
        l.Stop();
        var url = $"http://127.0.0.1:{port}";

        using var listener = new HttpListener();
        listener.Prefixes.Add(url + "/");
        listener.Start();
        var cts = new CancellationTokenSource();
        var server = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync(); }
                catch { break; }
                var bytes = Encoding.UTF8.GetBytes("""{"preset":"custom","custom":true,"version":42,"image_url":"/api/brand/image?v=42","mark_url":"/api/brand/mark?v=42"}""");
                ctx.Response.StatusCode = 200;
                ctx.Response.ContentType = "application/json";
                ctx.Response.ContentLength64 = bytes.Length;
                await ctx.Response.OutputStream.WriteAsync(bytes);
                ctx.Response.Close();
            }
        });

        using var client = new HttpTrackFerryApiClient(url, bearerToken: "tok");
        client.HomeControlAllowed = false; // 纯听模式也必须允许读取界面形象
        var brand = await client.GetBrandAsync();
        Assert.NotNull(brand);
        Assert.Equal("custom", brand!.Preset);
        Assert.True(brand.Custom);
        Assert.Equal(42, brand.Version);
        Assert.Equal($"{url}/api/brand/image?v=42", brand.ImageUrl);
        Assert.Equal($"{url}/api/brand/mark?v=42", brand.MarkUrl);

        cts.Cancel();
        listener.Stop();
        await Task.WhenAny(server, Task.Delay(300));
    }
}
