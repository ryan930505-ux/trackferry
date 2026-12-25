using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Text;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using Xunit;

namespace TrackFerry.Desktop.Tests;

/// <summary>MV 的接口和取流，只连本机的假服务。</summary>
public sealed class MvClientTests : IDisposable
{
    private readonly HttpListener _listener = new();
    private readonly string _url;
    private readonly ConcurrentQueue<(string Method, string Path, string Auth, string Range, string Body)> _asked = new();
    private Action<HttpListenerContext> _answer = _ => { };

    public MvClientTests()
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
                _ = Task.Run(() =>
                {
                    var request = context.Request;
                    using var reader = new StreamReader(request.InputStream);
                    _asked.Enqueue((request.HttpMethod, request.RawUrl!, request.Headers["Authorization"] ?? "", request.Headers["Range"] ?? "", reader.ReadToEnd()));
                    try { _answer(context); } catch { }
                    try { context.Response.Close(); } catch { }
                });
            }
        });
    }

    public void Dispose() => _listener.Close();

    private static void Json(HttpListenerContext context, string body, int status = 200)
    {
        context.Response.StatusCode = status;
        context.Response.OutputStream.Write(Encoding.UTF8.GetBytes(body));
    }

    private HttpTrackFerryApiClient Client(bool home = true) => new(_url, "device-token") { HomeControlAllowed = home };

    [Theory]
    [InlineData(true)]
    [InlineData(false)] // 纯听模式也能看
    public async Task ListIsReadOnceAndThenOnlyAskedForChanges(bool home)
    {
        var tracks = "[12,98]";
        _answer = context =>
        {
            var tag = $"\"{tracks.Length}\"";
            context.Response.Headers["ETag"] = tag;
            if (context.Request.Headers["If-None-Match"] == tag) context.Response.StatusCode = 304;
            else Json(context, $$"""{"rev":"r","tracks":{{tracks}}}""");
        };
        using var api = Client(home);
        var clock = DateTimeOffset.UnixEpoch;
        var index = new MvIndex(tag => api.GetMvListAsync(tag), () => clock);
        var changes = 0;
        index.Changed += () => changes++;
        await index.RefreshAsync();
        Assert.True(index.Has("12") && index.Has("98"));
        Assert.False(index.Has("13") || index.Has("qq:12") || index.Has(null));
        await index.RefreshAsync();
        Assert.Equal(1, changes);
        await index.RefreshAsync(MvIndex.AtLeast); // 刚问过
        Assert.Equal(2, _asked.Count);
        clock += MvIndex.AtLeast;
        tracks = "[]";
        await index.RefreshAsync(MvIndex.AtLeast);
        Assert.False(index.Has("12"));
        Assert.Equal(2, changes);
    }

    [Fact]
    public async Task OldServerShowsNothingAndAnUnreachableOneKeepsWhatWasKnown()
    {
        using var api = Client();
        var index = new MvIndex(tag => api.GetMvListAsync(tag));
        _answer = context => Json(context, """{"error":"not_found","message":"没有这个接口"}""", 404);
        await index.RefreshAsync();
        Assert.False(index.Has("12"));
        _answer = context => Json(context, """{"rev":"r","tracks":[12]}""");
        await index.RefreshAsync();
        Assert.True(index.Has("12"));
        _answer = context => Json(context, "{}", 502);
        await index.RefreshAsync();
        Assert.True(index.Has("12"));
        index.Reset();
        Assert.False(index.Has("12"));
    }

    [Fact]
    public async Task ItemsAreParsedAndAMissingSongHasNone()
    {
        using var api = Client();
        _answer = context => Json(context, """{"items":[{"id":7,"name":"灯塔","container":"mkv","video":"hevc","audio":"ac3","width":1920,"height":1080,"duration_ms":90000,"size":5,"auto":true},{"id":8}]}""");
        var items = await api.GetMvItemsAsync("12");
        Assert.Equal(new MvItem(7, "灯塔", "mkv", "hevc", "ac3", 1920, 1080, 90000, 5, true), items[0]);
        Assert.Equal(("", 0), (items[1].Video, items[1].Width));
        _answer = context => Json(context, """{"error":"no_track"}""", 404);
        Assert.Empty(await api.GetMvItemsAsync("12"));
        _answer = context => Json(context, "{}", 500);
        Assert.Equal(MvTrouble.Offline, (await Assert.ThrowsAsync<MvException>(() => api.GetMvItemsAsync("12"))).Trouble);
    }

    private static byte[] Film(int size)
    {
        var film = new byte[size];
        new Random(1).NextBytes(film);
        return film;
    }

    /// <summary>支持分段的假文件；cut 是这一次传多少字节就断。</summary>
    private static void Serve(HttpListenerContext context, byte[] film, string tag = "\"a\"", int cut = int.MaxValue)
    {
        var from = int.Parse(context.Request.Headers["Range"]!["bytes=".Length..].TrimEnd('-'));
        var same = context.Request.Headers["If-Range"] is not { } asked || asked == tag;
        if (!same) from = 0;
        context.Response.StatusCode = same ? 206 : 200;
        context.Response.Headers["ETag"] = tag;
        context.Response.ContentType = "video/mp4";
        if (same) context.Response.Headers["Content-Range"] = $"bytes {from}-{film.Length - 1}/{film.Length}";
        context.Response.ContentLength64 = film.Length - from;
        context.Response.OutputStream.Write(film, from, Math.Min(cut, film.Length - from));
        if (cut < film.Length - from)
        {
            context.Response.OutputStream.Flush();
            context.Response.Abort();
        }
    }

    [Fact]
    public async Task FileIsReadInPiecesWithTheLoginOnlyInTheHeader()
    {
        var film = Film(MvFile.Block * 3 + 1234);
        _answer = context => Serve(context, film);
        using var api = Client();
        using var file = api.OpenMvFile("12", 7);
        await file.OpenAsync();
        Assert.Equal((film.Length, "video/mp4"), (file.Size, file.ContentType));
        var tail = new byte[5000];
        Assert.Equal(1000, await file.ReadAsync(film.Length - 1000, tail));
        Assert.Equal(film[^1000..], tail[..1000]);
        var all = new byte[film.Length];
        Assert.Equal(film.Length, await file.ReadAsync(0, all));
        Assert.Equal(film, all);
        Assert.Equal(0, await file.ReadAsync(film.Length, tail));
        Assert.All(_asked, x =>
        {
            Assert.Equal("Bearer device-token", x.Auth);
            Assert.Equal("/api/client/v1/mv/12/stream?v=7", x.Path);
            Assert.StartsWith("bytes=", x.Range);
        });
    }

    [Fact]
    public async Task ABrokenConnectionGoesOnFromWhereItWas()
    {
        var film = Film(MvFile.Block * 4);
        var times = 0;
        _answer = context => Serve(context, film, cut: Interlocked.Increment(ref times) <= 2 ? MvFile.Block + 100 : int.MaxValue);
        using var api = Client();
        using var file = Quick(api);
        await file.OpenAsync();
        var all = new byte[film.Length];
        Assert.Equal(film.Length, await file.ReadAsync(0, all));
        Assert.Equal(film, all);
        Assert.True(times > 1);
    }

    private MvFile Quick(HttpTrackFerryApiClient api)
    {
        var http = new HttpClient();
        return new MvFile(async (from, tag, ct) =>
        {
            var request = new HttpRequestMessage(HttpMethod.Get, _url + "/film");
            request.Headers.Range = new(from, null);
            if (tag.Length > 0) request.Headers.TryAddWithoutValidation("If-Range", tag);
            return await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct);
        }) { Pause = TimeSpan.Zero };
    }

    [Theory]
    [InlineData(404, MvTrouble.Gone)]
    [InlineData(401, MvTrouble.SignedOut)]
    [InlineData(500, MvTrouble.Offline)]
    public async Task WhyItWillNotOpenIsKnownBeforePlaying(int status, MvTrouble trouble)
    {
        _answer = context => Json(context, "{}", status);
        using var api = Client();
        using var file = Quick(api);
        Assert.Equal(trouble, (await Assert.ThrowsAsync<MvException>(() => file.OpenAsync())).Trouble);
        Assert.Equal(trouble, file.Trouble);
    }

    [Fact]
    public async Task ADeadServerOrAReplacedFileEndsInsteadOfMixing()
    {
        var film = Film(MvFile.Block * 40);
        _answer = context => Serve(context, film, cut: MvFile.Block);
        using var api = Client();
        using var file = Quick(api);
        await file.OpenAsync();
        _answer = context => Serve(context, film, tag: "\"b\"");
        var error = await Assert.ThrowsAsync<MvException>(() => file.ReadAsync(MvFile.Block * 30, new byte[10]));
        Assert.Equal(MvTrouble.Cut, error.Trouble);
        _answer = context => Json(context, "{}", 503);
        await Assert.ThrowsAsync<MvException>(() => file.ReadAsync(MvFile.Block * 35, new byte[10]));
        Assert.Equal(MvTrouble.Cut, file.Trouble);
    }

    [Fact]
    public async Task ClosingEndsAReadThatIsWaiting()
    {
        var film = Film(MvFile.Block * 2);
        using var never = new ManualResetEventSlim();
        _answer = context =>
        {
            if (context.Request.Headers["Range"] == "bytes=0-") Serve(context, film, cut: MvFile.Block);
            else never.Wait(TimeSpan.FromSeconds(10));
        };
        using var api = Client();
        var file = Quick(api);
        await file.OpenAsync();
        var reading = file.ReadAsync(MvFile.Block, new byte[10]);
        file.Dispose();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => reading.WaitAsync(TimeSpan.FromSeconds(5)));
        never.Set();
    }

    // ---- 音箱、电视现在放着什么

    private static OutputTarget Target(OutputTargetKind kind) => new("d1", "客厅", kind, "", true, true);

    [Fact]
    public async Task TvIsReadShortAndPausedByEntry()
    {
        _answer = context => Json(context, context.Request.HttpMethod == "POST" ? """{"confirmed":true}"""
            : """{"playback":{"phase":"buffering","current":{"id":12},"entry":"e","revision":"r","index":3,"count":9},"items":[]}""");
        using var api = Client();
        var target = Target(OutputTargetKind.AndroidTv);
        var now = await api.ReadMvFarAsync(target);
        Assert.Equal(new MvFarReading(true, true, "12", "e") { Revision = "r", Index = 3, Count = 9 }, now);
        await api.PauseMvFarAsync(target, now);
        var sent = _asked.Last();
        Assert.Equal("/api/client/v1/outputs/d1/commands", sent.Path);
        Assert.Contains("\"action\":\"pause\"", sent.Body);
        Assert.Contains("\"entry\":\"e\"", sent.Body);
        Assert.Contains("\"wait_for_confirmation\":true", sent.Body);
        _answer = context => Json(context, """{"error":"offline"}""", 409);
        Assert.Equal(MvFarReading.Nothing, await api.ReadMvFarAsync(target));
    }

    [Fact]
    public async Task SpeakerIsStoppedByItsRunAndAForeignSongIsAnother()
    {
        var (state, handoff, status) = ("playing", """{"run_id":31,"index":0,"tracks":[{"id":12}],"whole":false}""", 200);
        _answer = context =>
        {
            if (context.Request.HttpMethod == "POST") context.Response.StatusCode = 204;
            else if (context.Request.RawUrl!.EndsWith("/control")) Json(context, $$"""{"state":"{{state}}"}""");
            else Json(context, handoff, status);
        };
        using var api = Client();
        var target = Target(OutputTargetKind.XiaoAiSpeaker);
        var now = await api.ReadMvFarAsync(target);
        Assert.Equal(new MvFarReading(true, true, "12", "31"), now);
        await api.PauseMvFarAsync(target, now);
        Assert.Equal(("/api/devices/d1/handoff/pause", """{"run_id":31}"""), (_asked.Last().Path, _asked.Last().Body));
        state = "paused";
        Assert.False((await api.ReadMvFarAsync(target)).On);
        (state, handoff, status) = ("playing", """{"error":"no_song"}""", 409);
        Assert.NotEqual("31", (await api.ReadMvFarAsync(target)).Entry);
        state = "idle";
        Assert.False((await api.ReadMvFarAsync(target)).There);
        (handoff, status) = ("""{"error":"stale_clock","message":"读不到"}""", 409);
        await Assert.ThrowsAsync<MvFarException>(() => api.ReadMvFarAsync(target));
    }

    [Fact]
    public async Task ListenOnlyModeNeverTouchesADevice()
    {
        using var api = Client(home: false);
        var target = Target(OutputTargetKind.XiaoAiSpeaker);
        var line = new MvFarLine(api, target, () => false);
        Assert.Null(await MvFarLine.FindAsync("12", target, line, true));
        await line.PauseAsync(MvFarReading.Nothing);
        await line.PressAsync("play", MvFarReading.Nothing);
        Assert.Equal(MvFarReading.Nothing, await api.ReadMvFarAsync(target));
        await Assert.ThrowsAsync<MvFarException>(() => api.PressMvFarAsync(target, "play", MvFarReading.Nothing));
        Assert.Empty(_asked);
    }
}
