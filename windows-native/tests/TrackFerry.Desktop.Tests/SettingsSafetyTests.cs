using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using TrackFerry.CoreBridge.Audio;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Native;
using TrackFerry.CoreBridge.State;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class SettingsSafetyTests
{
    private sealed class LocalApi : IDisposable
    {
        private readonly HttpListener _listener = new();
        public HttpTrackFerryApiClient Client { get; }
        public ConcurrentQueue<(string Method, string Path, JsonElement Body)> Requests { get; } = new();

        public ConcurrentQueue<string> Queries { get; } = new();

        public LocalApi(Func<string, (int Status, string Json)> reply)
        {
            using var probe = new TcpListener(IPAddress.Loopback, 0);
            probe.Start();
            var url = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
            probe.Stop();
            _listener.Prefixes.Add(url + "/");
            _listener.Start();
            Client = new HttpTrackFerryApiClient(url);
            _ = ServeAsync(reply);
        }

        private async Task ServeAsync(Func<string, (int Status, string Json)> reply)
        {
            while (_listener.IsListening)
            {
                HttpListenerContext ctx;
                try { ctx = await _listener.GetContextAsync(); }
                catch (Exception) when (!_listener.IsListening) { return; }
                var request = ctx.Request;
                var path = request.Url!.AbsolutePath;
                var body = request.HasEntityBody ? await JsonSerializer.DeserializeAsync<JsonElement>(request.InputStream) : default;
                Requests.Enqueue((request.HttpMethod, path, body));
                Queries.Enqueue(request.Url.Query);
                var (status, json) = reply(path);
                ctx.Response.StatusCode = status;
                ctx.Response.Close(Encoding.UTF8.GetBytes(json), false);
            }
        }

        public void Dispose()
        {
            Client.Dispose();
            _listener.Close();
        }
    }

    [Theory]
    [InlineData(503, "{}")]
    [InlineData(200, "{}")]
    [InlineData(200, """{"config":null}""")]
    [InlineData(200, """{"config":{"chat":{}}}""")]
    [InlineData(200, """{"config":{"devices":[]}}""")]
    [InlineData(200, """{"config":{"chat":{},"devices":[],"prompt":false}}""")]
    public async Task FailedAiReadHasNoEditableConfig(int status, string json)
    {
        using var api = new LocalApi(_ => (status, json));
        var (config, error) = await api.Client.GetAiConfigAsync();
        Assert.Null(config);
        Assert.False(string.IsNullOrWhiteSpace(error));
    }

    [Fact]
    public async Task OlderAiConfigAcceptsNullDevicesAndDefaultsMissingFields()
    {
        using var api = new LocalApi(_ => (200, """{"config":{"chat":{},"devices":null}}"""));
        var (config, error) = await api.Client.GetAiConfigAsync();
        Assert.Empty(error);
        Assert.NotNull(config);
        Assert.Empty(config.Devices!);
        Assert.Equal("responses", config.Provider);
        Assert.Equal("https://api.openai.com/v1", config.BaseUrl);
        Assert.Equal("xiaoai", config.SpeechKind);
        Assert.True(config.WaitCue && config.MusicSkill);
        Assert.Equal(new[] { "请问", "问一下" }, config.Triggers);
        Assert.NotEmpty(config.SystemPrompt);
    }

    [Fact]
    public async Task OlderSettingsUseServerDefaultsWithoutOverridingFalse()
    {
        using var api = new LocalApi(path => (200, path switch
        {
            "/api/acquire" => """{"settings":{"auto_playlist":false}}""",
            "/api/comments/settings" => """{"on":false}""",
            _ => "{}"
        }));
        var snapshot = await api.Client.GetServerSettingsAsync();
        Assert.Equal(new ListeningSettings(true, 1000, true, 6000, 10, false, "01:00", "07:00", true), snapshot.Listening);
        Assert.Equal(new PlayingSettings(true, "library", 3), snapshot.Playing);
        Assert.Equal(new CommentsSettingsModel(false, true), snapshot.Comments);
        Assert.Equal(new AcquireSettingsModel(true, false, true, "", "", "flat", "lossless", "skip", true, true, true, true, false), snapshot.Acquire?.Settings);
    }

    [Fact]
    public async Task IncompleteGroupsStayUnavailableWhileOthersLoad()
    {
        using var api = new LocalApi(path => path switch
        {
            "/api/acquire" => (200, """{"status":{"ready":true}}"""),
            "/api/listening" => (200, """{"idle":1}"""),
            "/api/playing" => (200, """{"single":false,"pool":"favorites","hours":7}"""),
            "/api/comments/settings" => (503, "{}"),
            _ => (200, "{}")
        });
        var snapshot = await api.Client.GetServerSettingsAsync();
        Assert.Null(snapshot.Acquire);
        Assert.Null(snapshot.Listening);
        Assert.Null(snapshot.Comments);
        Assert.Equal(new PlayingSettings(false, "favorites", 7), snapshot.Playing);
    }

    [Fact]
    public async Task FailedGroupRefreshDoesNotTurnNullsIntoDefaultsAndCanRetry()
    {
        var retry = false;
        using var api = new LocalApi(path => (200, path switch
        {
            "/api/playing" => retry ? """{"single":false,"pool":"library","hours":0}""" : """{"single":false,"pool":"library","hours":null}""",
            "/api/comments/settings" => retry ? """{"on":false,"covers":true}""" : """{"on":true,"covers":null}""",
            "/api/listening" => "null",
            "/api/acquire" => """{"settings":{"layout":42}}""",
            _ => "{}"
        }));
        var first = await api.Client.GetServerSettingsAsync();
        Assert.Null(first.Playing);
        Assert.Null(first.Comments);
        Assert.Null(first.Listening);
        Assert.Null(first.Acquire);
        retry = true;
        var second = await api.Client.GetServerSettingsAsync();
        Assert.Equal(new PlayingSettings(false, "library", 0), second.Playing);
        Assert.Equal(new CommentsSettingsModel(false, true), second.Comments);
        Assert.All(api.Requests, request => Assert.Equal("GET", request.Method));
    }

    [Fact]
    public async Task Mp3ChangeSendsOnlyMp3()
    {
        using var api = new LocalApi(_ => (200, "{}"));
        Assert.True((await api.Client.UpdateSpeakerMp3Async("d", false)).Ok);
        var request = Assert.Single(api.Requests);
        Assert.Equal("PATCH", request.Method);
        Assert.False(Assert.Single(request.Body.EnumerateObject()).Value.GetBoolean());
        Assert.True(request.Body.TryGetProperty("mp3", out _));
    }

    [Fact]
    public async Task SandboxDistinguishesOmittedAndEmptyTemplates()
    {
        var client = new SandboxTrackFerryApiClient();
        Task Save(Dictionary<string, string>? templates) => client.SaveWebhookAsync("feishu", "h", "", null,
            null, null, null, null, ["song.started"], id: "h", templates: templates);
        async Task<IReadOnlyDictionary<string, string>> Read() =>
            (await client.GetServerSettingsAsync()).Webhooks.Single(w => w.Id == "h").Templates!;
        await Save(new() { ["song.started"] = "custom" });
        await Save(null);
        Assert.Equal("custom", Assert.Single(await Read()).Value);
        await Save(new());
        Assert.Empty(await Read());
    }

    [Fact]
    public async Task RemovingLastTemplateSendsEmptyObject()
    {
        using var api = new LocalApi(_ => (200, "{}"));
        await api.Client.SaveWebhookAsync("feishu", "h", "", null, null, null, null, null,
            ["song.started"], id: "h", templates: new Dictionary<string, string>());
        var request = Assert.Single(api.Requests);
        Assert.Equal("PUT", request.Method);
        Assert.Empty(request.Body.GetProperty("templates").EnumerateObject());
        Assert.False(request.Body.TryGetProperty("signing_secret", out _));
        Assert.False(request.Body.TryGetProperty("clear_signing_secret", out _));
    }

    [Theory]
    [InlineData("null", "42")]
    [InlineData("false", "42")]
    [InlineData("0", "0")]
    [InlineData("0", "null")]
    [InlineData("0", "[]")]
    public async Task BadNumbersDoNotLosePlayback(string volume, string position)
    {
        using var api = new LocalApi(path => (200, path switch
        {
            "/api/devices/d/control" => $$"""{"phase":"playing","title":"song","volume":{{volume}} }""",
            "/api/devices/d/handoff" => $$"""{"position_ms":{{position}} }""",
            _ => "{}"
        }));
        var playback = await api.Client.GetRemotePlaybackSnapshotAsync(OutputTargetKind.XiaoAiSpeaker, "d");
        Assert.NotNull(playback);
        Assert.True(playback.IsPlaying);
        Assert.Equal("song", playback.Title);
        Assert.Equal(volume == "0" ? 0 : 45, playback.Volume);
        Assert.Equal(long.TryParse(position, out var ms) ? ms : -1, playback.PositionMs);
    }

    /// <summary>音箱放超过两万首的列表：看得到正在放的歌，但手里只有一段，不能当整份接走。</summary>
    [Fact]
    public async Task LongSpeakerListShowsTheSongAndIsNotMoved()
    {
        using var api = new LocalApi(path => path switch
        {
            "/api/devices/d/handoff" => (200, """{"run_id":41,"items":[{"id":10}],"tracks":[{"id":10,"title":"正在放","artist":"歌手","duration_ms":200000}],"index":0,"position_ms":42000,"whole":false}"""),
            "/api/devices/d/queue" => (200, """{"total":20040,"left":0,"wishes":[],"songs":[{"at":10,"id":9,"title":"下一首"}]}"""),
            "/api/devices/d/control" => (200, """{"phase":"playing","volume":30}"""),
            _ => (404, "{}")
        });
        var snapshot = await api.Client.GetRemotePlaybackSnapshotAsync(OutputTargetKind.XiaoAiSpeaker, "d");
        Assert.NotNull(snapshot);
        Assert.Equal("正在放", snapshot.Title);
        Assert.Equal(42000, snapshot.PositionMs);
        Assert.Equal(200000, snapshot.DurationMs);
        Assert.Equal(20040, snapshot.Total);
        Assert.False(snapshot.Whole);
        Assert.Contains("?relay=1", api.Queries);

        using var audio = new SynthFallbackAudioEngine();
        var repository = new SandboxMusicRepository();
        using var store = new PlaybackStore(audio, repository, new NetworkRouteManager(), api.Client);
        var local = store.ActiveOutputTarget;
        var speaker = new OutputTarget("d", "音箱", OutputTargetKind.XiaoAiSpeaker, "", true, false);
        await store.SelectOutputTargetAsync(speaker);
        Assert.Equal("正在放", store.CurrentTrack?.Title);
        foreach (var target in new[] { local, speaker with { Id = "other" } })
        {
            Assert.False(await store.HandoffCurrentToTargetAsync(target));
            Assert.Contains("20,000", store.HandoffRefusal(target));
            Assert.Equal(speaker, store.ActiveOutputTarget);
        }
        Assert.Null(store.HandoffRefusal(speaker));
        Assert.DoesNotContain(api.Requests, request => request.Method == "POST");
    }

    /// <summary>投屏放超过两万首的列表：给的是附近一段，同样不能接走。</summary>
    [Fact]
    public async Task LongCastListIsNotMoved()
    {
        using var api = new LocalApi(path => path == "/api/client/v1/outputs/cast-1/snapshot"
            ? (200, """{"playback":{"phase":"playing","index":0,"count":1,"revision":"r0@5","entry":"e","current":{"title":"正在放"}},"items":[{"id":10,"title":"正在放"}],"whole":false}""")
            : (404, "{}"));
        var snapshot = await api.Client.GetRemotePlaybackSnapshotAsync(OutputTargetKind.DlnaRenderer, "cast-1");
        Assert.Equal("正在放", snapshot?.Title);
        Assert.False(snapshot!.Whole);
    }

    [Fact]
    public async Task MissingTvPositionKeepsLocalClock()
    {
        using var api = new LocalApi(_ => (200, """{"playback":{"title":"song"}}"""));
        var snapshot = await api.Client.GetRemotePlaybackSnapshotAsync(OutputTargetKind.AndroidTv, "tv");
        Assert.Equal(-1, snapshot?.PositionMs);
    }

    [Fact]
    public async Task MissingVolumeKeepsDeviceVolumeAndUpdatesSong()
    {
        using var api = new LocalApi(path => (200, path switch
        {
            "/api/devices" => """{"devices":[{"device_id":"d","presence":"online","mode":"observe","in_account":true,"volume":27}]}""",
            "/api/devices/d/control" => """{"title":"song","phase":"playing","volume":null}""",
            _ => "{}"
        }));
        var speaker = Assert.Single(await api.Client.GetSpeakersAsync());
        Assert.True(speaker.IsPlaying);
        Assert.Equal("song", speaker.CurrentTrackTitle);
        Assert.Equal(27, speaker.Volume);
    }

    [Fact]
    public async Task SpeakerOutOfAccountIsNeitherOnlineNorConnectedAndCanBeDeleted()
    {
        using var api = new LocalApi(path => path == "/api/devices/new" ? (409, """{"error":"in_account","message":"还在账号里"}""") : (200, path == "/api/devices"
            ? """{"devices":[{"device_id":"old","presence":"online","mode":"takeover","in_account":false}]}""" : "{}"));
        var speaker = Assert.Single(await api.Client.GetSpeakersAsync());
        Assert.False(speaker.InAccount);
        Assert.Equal(("offline", "off"), (speaker.Presence, speaker.Mode));
        Assert.DoesNotContain(api.Requests, r => r.Path == "/api/devices/old/control");

        Assert.True((await api.Client.DeleteSpeakerAsync("old")).Ok);
        Assert.Contains(api.Requests, r => r is { Method: "DELETE", Path: "/api/devices/old" });
        var refused = await api.Client.DeleteSpeakerAsync("new");
        Assert.False(refused.Ok);
        Assert.Contains("还在账号里", refused.Message);
    }

    [Theory]
    [InlineData("""{"sync":{"outcome":"ok","count":1},"devices":[]}""", true, "已从小米账号同步")]
    [InlineData("""{"devices":[]}""", true, "已从小米账号同步")]
    [InlineData("""{"sync":{"outcome":"empty"}}""", false, "没有小爱音箱")]
    [InlineData("""{"sync":{"outcome":"relink_required"}}""", false, "登录已失效")]
    [InlineData("""{"sync":{"outcome":"error","error_kind":"network"}}""", false, "连不上小米")]
    [InlineData("""{"sync":{"outcome":"error"}}""", false, "获取音箱列表失败")]
    public async Task SpeakerSyncReportsWhatXiaomiAnswered(string json, bool ok, string message)
    {
        using var api = new LocalApi(_ => (200, json));
        var result = await api.Client.SyncSpeakersFromXiaomiAsync();
        Assert.Equal(ok, result.Ok);
        Assert.Contains(message, result.Message);
    }

    [Fact]
    public async Task LastSpeakerOfAnEmptyAccountCanBeDeleted()
    {
        using var api = new LocalApi(path => (200, path == "/api/devices"
            ? """{"devices":[{"device_id":"last","in_account":true,"deletable":true},{"device_id":"kept","in_account":true},{"device_id":"gone","in_account":false}]}""" : "{}"));
        var speakers = await api.Client.GetSpeakersAsync();
        Assert.Equal(new[] { "last", "gone" }, speakers.Where(s => s.Deletable).Select(s => s.DeviceId));
    }

    [Theory]
    [InlineData("""{"stopped":true}""", true)]
    [InlineData("""{"stopped":false}""", false)]
    [InlineData("{}", false)]
    public async Task StopRequiresServerConfirmation(string json, bool expected)
    {
        using var api = new LocalApi(_ => (200, json));
        Assert.Equal(expected, (await api.Client.StopAlarmAsync(12)).Ok);
    }

    [Fact]
    public async Task DefaultAiConfigCanLoadAndUnchangedDraftNeedsNoWrite()
    {
        using var api = new LocalApi(_ => (200, """
            {"config":{"enabled":false,"chat":{"kind":"chat","url":"","model":""},
             "speech":{"kind":"xiaoai","url":"","model":"","voice":"","style":""},
             "phrase":"问一下","identity":"","prompt":"","fallback":"","wait_cue":true,"music_skill":true,
             "devices":[],"triggers":[]}}
            """));
        var (original, error) = await api.Client.GetAiConfigAsync();
        Assert.NotNull(original);
        Assert.Empty(error);
        var draft = original with { Devices = new List<AiTargetDevice>(), Triggers = new List<string>() };
        Assert.False(draft.HasChangesFrom(original, false, false));
        Assert.True(draft.HasChangesFrom(original, true, false));
        Assert.True(draft.HasChangesFrom(original, false, true));
        Assert.True((draft with { Model = "other" }).HasChangesFrom(original, false, false));
        Assert.True((draft with { Devices = [new("d", false)] }).HasChangesFrom(original, false, false));
        Assert.True((draft with { Triggers = ["请问"] }).HasChangesFrom(original, false, false));
    }

    [Fact]
    public void NonMusicMergeRequiresLoadedListAndPreservesCustomWords()
    {
        Assert.Null(NonMusicWordsState.Merge(null, ["a"]));
        var state = new NonMusicWordsState(["builtin"], ["old"], 200);
        Assert.Equal(["old", "new"], NonMusicWordsState.Merge(state, ["OLD", "new", "builtin", "NEW"]));
        Assert.Equal(["old"], state.Custom);
        Assert.Equal(["new"], NonMusicWordsState.Merge(state with { Custom = [] }, ["new"]));
    }

    [Theory]
    [InlineData("track", """{"track_id":8700}""", "duration", 17)]
    [InlineData("online", """{"source":"a","key":"k","title":"song","extra":1}""", "repeat_count", 7)]
    [InlineData("online", """{"title":"song"}""", "duration", 1)]
    [InlineData("list", """{"list_id":"unavailable"}""", "repeat_count", 20)]
    [InlineData("chart", """{"platform":"a","chart_key":"new"}""", "duration", 59)]
    public async Task MissingAlarmChoiceRoundTripsOriginalSourceAndVolume(string kind, string raw, string endMode, int endValue)
    {
        using var api = new LocalApi(_ => (200, "{}"));
        var original = new AlarmSourceOption(kind, raw, "original");
        var choices = new AlarmSourceOptions();
        var version = choices.BeginLoad();
        Assert.True(choices.Loading);
        choices.Complete(version, [new("online", """{"source":"b","key":"k"}""", "other")], original);
        Assert.False(choices.Loading);
        var selected = choices.Items[choices.SelectedIndex];
        Assert.Equal(original, selected);
        var draft = new AlarmDraftModel("alarm", true, "a", 8, 30, "once", 0, selected.Kind, selected.RefJson,
            selected.Label, false, endMode, endValue, 0, true, "skip", false);
        Assert.True((await api.Client.UpdateAlarmAsync(12, draft)).Ok);
        var body = Assert.Single(api.Requests).Body;
        Assert.Equal(kind, body.GetProperty("source_kind").GetString());
        Assert.Equal(raw, body.GetProperty("source_ref").GetString());
        Assert.Equal(original.Label, body.GetProperty("source_label").GetString());
        Assert.Equal(endMode, body.GetProperty("end_mode").GetString());
        Assert.Equal(endValue, body.GetProperty("end_value").GetInt32());
        Assert.Equal(0, body.GetProperty("volume").GetInt32());
    }

    [Fact]
    public void LateAlarmChoicesCannotReplaceNewEditOrRemoveExtraSourceFields()
    {
        var choices = new AlarmSourceOptions();
        var first = choices.BeginLoad();
        var second = choices.BeginLoad();
        var original = new AlarmSourceOption("online", """{"key":"k","source":"a","title":"song","extra":1}""", "original");
        Assert.False(choices.Complete(first, [], null));
        Assert.True(choices.Loading);
        Assert.True(choices.Complete(second, [new("track", """{"track_id":123}""", "other"),
            new("online", """{"source":"a","key":"k"}""", "changed")], original));
        Assert.False(choices.Complete(first, [], null));
        Assert.Equal(2, choices.Items.Count);
        Assert.Equal(1, choices.SelectedIndex);
        Assert.Equal(original, choices.Items[choices.SelectedIndex]);
        Assert.Equal("track", original.Category);
    }

    [Theory]
    [InlineData(200, """{"ok":true,"state":"cached"}""", true)]
    [InlineData(200, """{"ok":true,"state":"verified"}""", true)]
    [InlineData(200, """{"ok":true,"state":"preparing"}""", false)]
    [InlineData(200, """{"ok":false,"state":"cached"}""", false)]
    [InlineData(200, "{}", false)]
    [InlineData(409, """{"message":"offline"}""", false)]
    public async Task OnlineAlarmNeedsConfirmedSourceBeforeSave(int status, string json, bool ready)
    {
        using var api = new LocalApi(_ => (status, json));
        var selection = new AlarmSongSelection();
        var song = new AlarmSourceOption("online", """{"key":"a:123","source":"a"}""", "song");
        var result = await selection.SelectAsync(song, source => api.Client.PrepareAlarmAsync(source));
        var request = Assert.Single(api.Requests);
        Assert.Equal("POST", request.Method);
        Assert.Equal("/api/alarms/prepare", request.Path);
        Assert.Equal("online", request.Body.GetProperty("source_kind").GetString());
        Assert.Equal(song.RefJson, request.Body.GetProperty("source_ref").GetString());
        Assert.Equal(ready ? song : null, selection.Ready);
        if (status == 409) Assert.Equal("offline", result?.Message);
    }

    [Fact]
    public void AlarmUsesSearchSourceEvenWhenOnlineKeyIsNumeric()
    {
        var track = new TrackItem("8800", "song", "", "artist", "", "album", TimeSpan.Zero, "", 0, 0, 0, null, 0, 0,
            false, false, false, "source", "", SourceKey: "a");
        var local = AlarmSourceOption.FromSong(track, online: false);
        using var library = JsonDocument.Parse(local.RefJson);
        Assert.Equal("track", local.Kind);
        Assert.Equal(8800, library.RootElement.GetProperty("track_id").GetInt64());
        var online = AlarmSourceOption.FromSong(track, online: true);
        using var source = JsonDocument.Parse(online.RefJson);
        Assert.Equal("online", online.Kind);
        Assert.Equal("8800", source.RootElement.GetProperty("key").GetString());
        Assert.Equal("a", source.RootElement.GetProperty("source").GetString());
    }

    [Fact]
    public async Task AlarmSongIgnoresLateSearchAndPreparationAcrossEdits()
    {
        var selection = new AlarmSongSelection();
        var original = new AlarmSourceOption("online", """{"key":"a:1","extra":2}""", "first");
        selection.Reset(original);
        var first = selection.BeginSearch();
        var second = selection.BeginSearch();
        Assert.False(selection.IsCurrent(first));
        Assert.True(selection.IsCurrent(second));
        Assert.Same(original, selection.Ready);
        var pending = new TaskCompletionSource<ApiActionResult>();
        var online = selection.SelectAsync(original, _ => pending.Task);
        Assert.Null(selection.Ready);
        var local = new AlarmSourceOption("track", """{"track_id":8000}""", "second");
        await selection.SelectAsync(local, _ => throw new InvalidOperationException());
        pending.SetResult(new(true, ""));
        Assert.Null(await online);
        Assert.Same(local, selection.Ready);
        var late = new TaskCompletionSource<ApiActionResult>();
        online = selection.SelectAsync(original, _ => late.Task);
        selection.Reset(null);
        late.SetResult(new(true, ""));
        Assert.Null(await online);
        Assert.Null(selection.Ready);
    }

    [Theory]
    [InlineData(1, true)]
    [InlineData(50, true)]
    [InlineData(51, false)]
    public void FounderMarkUsesBoardingNumber(int boarded, bool expected) =>
        Assert.Equal(expected, PartnerRecord.IsFounder(boarded));

    [Fact]
    public async Task RetryAfterFailedAddReusesCreatedPlaylist()
    {
        var adds = 0;
        using var api = new LocalApi(path => path == "/api/lists" ? (200, """{"guid":"new-list"}""")
            : ++adds == 1 ? (503, "{}") : (200, """{"targets":[{"id":"new-list","status":"changed"}]}"""));
        var creations = new PlaylistCreations();
        var song = new TrackItem("101", "song", "", "", "", "", TimeSpan.Zero, "", 0, 0, 0, null, 0, 0, false, false, false, "", "");
        async Task<bool> WriteAsync()
        {
            var list = await creations.GetOrCreateAsync("local", "test", async () =>
                (await api.Client.CreateServerPlaylistAsync("test")).Created!);
            return (await api.Client.AddTracksToPlaylistAsync(list.Id, [song])).Ok;
        }
        Assert.False(await WriteAsync());
        Assert.True(await WriteAsync());
        Assert.Single(api.Requests, r => r.Path == "/api/lists");
        Assert.Equal(2, adds);
    }

    [Fact]
    public void FailedCommentsRetrySameOffsetAndIgnoreReplacedOrClosedRequests()
    {
        var paging = new CommentPaging();
        var page = new CommentPage("a", 1, 20, 60, true, [], 27);
        var failed = page with { Failed = true, FailureReason = "offline" };
        Assert.True(paging.Complete(paging.Begin()!.Value, failed));
        Assert.Equal("offline", paging.Error);
        Assert.Equal(0, paging.Offset);
        Assert.True(paging.Complete(paging.Begin()!.Value, page));
        var more = paging.Begin()!.Value;
        Assert.Null(paging.Begin());
        Assert.True(paging.Complete(more, failed));
        Assert.True(paging.HasMore);
        Assert.Equal(27, paging.Offset);
        var stale = paging.Begin()!.Value;
        paging.Reset();
        var current = paging.Begin()!.Value;
        Assert.False(paging.Complete(stale, page));
        Assert.True(paging.Loading);
        Assert.Equal(0, paging.Offset);
        paging.Reset();
        Assert.False(paging.Complete(current, failed));
        Assert.Null(paging.Error);
    }

    [Fact]
    public async Task RingingAndSnoozedAlarmsHaveDistinctStates()
    {
        using var api = new LocalApi(_ => (200, """
            {"alarms":[{"id":1},{"id":2,"active":{"status":"snoozed"}},{"id":3,"active":{"status":"ringing"}}]}
            """));
        var alarms = await api.Client.GetAlarmsAsync();
        Assert.Equal(3, Assert.Single(alarms, alarm => alarm.IsRinging).Id);
        Assert.Equal(2, Assert.Single(alarms, alarm => alarm.IsSnoozed).Id);
    }

    [Fact]
    public async Task NumericSettingsSurviveChangingOtherOptions()
    {
        using var api = new LocalApi(path => (200, path switch
        {
            "/api/listening" => """{"listen":true,"idle":true,"interval_ms":1750,"idle_ms":6150,"quiet_min":11,"sleep":false,"sleep_from":"01:00","sleep_to":"07:00","together":true}""",
            "/api/playing" => """{"single":true,"pool":"favorites","hours":7}""",
            "/api/acquire" => """{"settings":{"auto_favorite":false,"auto_playlist":false,"auto_scan":false,"place":"","subdir":"","layout":"flat","prefer_quality":"high","duplicate_policy":"skip","embed_tags":false,"embed_cover":false,"embed_lyrics":false,"lrc":false,"save_album_cover":false}}""",
            "/api/comments/settings" => """{"on":false,"covers":false}""",
            _ => "{}"
        }));
        var snapshot = await api.Client.GetServerSettingsAsync();
        Assert.NotNull(snapshot.Acquire);
        Assert.NotNull(snapshot.Comments);
        Assert.NotNull(snapshot.Playing);
        Assert.NotNull(snapshot.Listening);
        await api.Client.SaveListeningSettingsAsync(snapshot.Listening with { Together = false });
        await api.Client.SavePlayingSettingsAsync(snapshot.Playing with { Single = false });
        var writes = api.Requests.Where(r => r.Method == "PUT").ToDictionary(r => r.Path, r => r.Body);
        var listen = writes["/api/listening"];
        Assert.Equal(1750, listen.GetProperty("interval_ms").GetInt32());
        Assert.Equal(6150, listen.GetProperty("idle_ms").GetInt32());
        Assert.Equal(11, listen.GetProperty("quiet_min").GetInt32());
        Assert.Equal(7, writes["/api/playing"].GetProperty("hours").GetInt32());
    }

    [Fact]
    public async Task HushChangeOnlySendsHush()
    {
        using var api = new LocalApi(_ => (200, "{}"));
        Assert.True((await api.Client.UpdateSpeakerHushAsync("d", "wait")).Ok);
        var field = Assert.Single(Assert.Single(api.Requests).Body.EnumerateObject());
        Assert.Equal("hush", field.Name);
        Assert.Equal("wait", field.Value.GetString());
    }

    [Fact]
    public async Task SignatureCanBeClearedExplicitlyWithoutSendingAReplacement()
    {
        using var api = new LocalApi(_ => (200, "{}"));
        await api.Client.SaveWebhookAsync("dingtalk", "h", "", null, null, null, null, null,
            ["song.started"], id: "h", clearSigningSecret: true);
        var body = Assert.Single(api.Requests).Body;
        Assert.True(body.GetProperty("clear_signing_secret").GetBoolean());
        Assert.False(body.TryGetProperty("signing_secret", out _));
        Assert.False(body.TryGetProperty("templates", out _));
    }

    [Fact]
    public async Task TvPasswordOnlySentOnRetryAndRenameFailureIsSeparate()
    {
        var attempts = 0;
        using var api = new LocalApi(path => path != "/api/tv/devices" ? (503, "{}") : ++attempts == 1
            ? (403, """{"error":"tv_password_required","message":"challenge"}""") : (201, """{"id":"tv"}"""));
        var challenge = await api.Client.PairTvByCodeAsync("123456", "alias");
        Assert.False(challenge.Ok);
        Assert.True(challenge.PasswordRequired);
        var once = Guid.NewGuid().ToString();
        var result = await api.Client.PairTvByCodeAsync("123456", "alias", once);
        Assert.True(result.Ok);
        Assert.True(result.RenameFailed);
        Assert.False(result.PasswordRequired);
        Assert.True((await api.Client.PairTvByCodeAsync("654321", "")).Ok);
        var requests = api.Requests.ToArray();
        Assert.Equal(4, requests.Length);
        Assert.False(requests[0].Body.TryGetProperty("password", out _));
        Assert.Equal(once, requests[1].Body.GetProperty("password").GetString());
        Assert.Equal("123456", requests[1].Body.GetProperty("code").GetString());
        Assert.Equal("/api/tv/devices/tv", requests[2].Path);
        Assert.False(requests[2].Body.TryGetProperty("password", out _));
        Assert.False(requests[3].Body.TryGetProperty("password", out _));
    }

    [Theory]
    [InlineData(403, "bad_password")]
    [InlineData(400, "tv_password_required")]
    public async Task OtherTvErrorsDoNotPromptForPassword(int status, string code)
    {
        using var api = new LocalApi(_ => (status, JsonSerializer.Serialize(new { error = code })));
        var result = await api.Client.PairTvByCodeAsync("123456", "");
        Assert.False(result.Ok);
        Assert.False(result.PasswordRequired);
    }
}
