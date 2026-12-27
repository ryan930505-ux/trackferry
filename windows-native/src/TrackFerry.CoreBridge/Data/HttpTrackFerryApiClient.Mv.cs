using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;

namespace TrackFerry.CoreBridge.Data;

// 歌曲的 MV
public sealed partial class HttpTrackFerryApiClient
{
    private bool? _mvAdminSupported;
    private DateTimeOffset _mvAdminCheckedAt = DateTimeOffset.MinValue;

    /// <summary>测试里可以换成本地时钟。</summary>
    internal Func<DateTimeOffset> UtcNow { get; set; } = () => DateTimeOffset.UtcNow;

    /// <summary>当前服务端是否支持 MV 管理接口；null 表示还没问过。</summary>
    public bool? MvAdminSupported => _mvAdminSupported;

    private static readonly TimeSpan MvAdminRecheck = TimeSpan.FromMinutes(5);

    private void SetMvAdminSupported(bool supported, DateTimeOffset? checkedAt = null)
    {
        _mvAdminSupported = supported;
        _mvAdminCheckedAt = supported ? DateTimeOffset.MinValue : checkedAt ?? UtcNow();
    }

    private static bool IsZeroMvTag(string tag) => tag is "0" or "\"0\"" or "W/\"0\"";

    /// <summary>哪些歌有 MV。旧服务端没有这个接口，当作一首都没有。</summary>
    public async Task<MvListAnswer> GetMvListAsync(string tag, CancellationToken ct = default, bool canAdmin = false)
    {
        var started = UtcNow();
        var recheck = canAdmin && _mvAdminSupported == false && started - _mvAdminCheckedAt >= MvAdminRecheck;
        var (request, sent) = CreateRequest(HttpMethod.Get, Url("/api/client/v1/mv"));
        using (request)
        {
            if (tag.Length > 0 && !(canAdmin && !IsZeroMvTag(tag) && (_mvAdminSupported is null || recheck)))
                request.Headers.TryAddWithoutValidation("If-None-Match", tag);
            using var response = await _http.SendAsync(request, ct);
            CheckTokenRejection(response, sent);
            if (response.StatusCode == HttpStatusCode.NotFound)
            {
                SetMvAdminSupported(false, started);
                return new("", [], false, false);
            }
            if (response.StatusCode != HttpStatusCode.OK) return new(tag, null, AdminSupported: _mvAdminSupported);
            using var document = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct));
            if (document.RootElement.ValueKind != JsonValueKind.Object ||
                !document.RootElement.TryGetProperty("tracks", out var tracks) || tracks.ValueKind != JsonValueKind.Array) return new(tag, null);
            var ids = tracks.EnumerateArray().Select(x => x.ToString()).ToHashSet(StringComparer.Ordinal);
            var rev = GetString(document.RootElement, "rev");
            var nextTag = response.Headers.ETag?.ToString() ?? "";
            var hasRev = !string.IsNullOrEmpty(rev) && rev != "0";
            var hasVideos = ids.Count > 0;
            // 纯听模式查不了视频池。空清单不代表没有视频，切回管理员时要能重查。
            if (!canAdmin && ids.Count == 0 && hasRev) nextTag = "";
            if (canAdmin && (recheck || _mvAdminSupported != false && (ids.Count == 0 && hasRev || ids.Count > 0 && _mvAdminSupported is null)))
            {
                if (recheck) _mvAdminCheckedAt = started;
                var (poolStatus, poolDoc, _) = await SendMvAdminAsync(HttpMethod.Get, "/api/client/v1/mv/pool", null, ct);
                using (poolDoc)
                {
                    if (poolStatus == HttpStatusCode.NotFound)
                        SetMvAdminSupported(false, started);
                    else if (poolStatus == HttpStatusCode.OK && poolDoc is not null)
                    {
                        SetMvAdminSupported(true);
                        if (ids.Count == 0) hasVideos = GetInt(poolDoc.RootElement, "total") > 0;
                    }
                    else if (ids.Count == 0)
                        nextTag = "";
                }
            }
            return new(nextTag, ids, hasVideos, _mvAdminSupported);
        }
    }

    public async Task<IReadOnlyList<MvItem>> GetMvItemsAsync(string track, CancellationToken ct = default)
    {
        try
        {
            var (request, sent) = CreateRequest(HttpMethod.Get, Url($"/api/client/v1/mv/{Uri.EscapeDataString(track)}"));
            using (request)
            {
                using var response = await _http.SendAsync(request, ct);
                CheckTokenRejection(response, sent);
                if (response.StatusCode == HttpStatusCode.NotFound) return [];
                if (response.StatusCode == HttpStatusCode.Unauthorized) throw new MvException(MvTrouble.SignedOut);
                response.EnsureSuccessStatusCode();
                using var document = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct));
                if (document.RootElement.ValueKind != JsonValueKind.Object ||
                    !document.RootElement.TryGetProperty("items", out var items) || items.ValueKind != JsonValueKind.Array) return [];
                return ReadMvItems(document.RootElement, "items");
            }
        }
        catch (Exception error) when (error is HttpRequestException or JsonException or TaskCanceledException)
        {
            throw new MvException(MvTrouble.Offline);
        }
    }

    /// <summary>视频原文件，边放边取。令牌只放请求头；这条连接不经过诊断日志，也没有总时长限制。</summary>
    public MvFile OpenMvFile(string track, long video) => new(async (from, tag, ct) =>
    {
        var (request, sent) = CreateRequest(HttpMethod.Get, Url($"/api/client/v1/mv/{Uri.EscapeDataString(track)}/stream?v={video}"));
        using (request)
        {
            request.Headers.Range = new RangeHeaderValue(from, null);
            if (tag.Length > 0) request.Headers.TryAddWithoutValidation("If-Range", tag);
            var response = await _sseHttp.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
            CheckTokenRejection(response, sent);
            return response;
        }
    });

    /// <summary>管理 MV 的接口：读文件夹、保存文件夹、按文件名找视频、指定/不要/恢复自动。旧服务端没有这些接口。</summary>
    public async Task<MvFoldersAnswer> GetMvFoldersAsync(CancellationToken ct = default)
    {
        var (status, doc, error) = await SendMvAdminAsync(HttpMethod.Get, "/api/client/v1/mv/folders", null, ct);
        using (doc)
        {
            if (status == HttpStatusCode.NotFound)
            {
                SetMvAdminSupported(false);
                return MvFoldersAnswer.Unsupported;
            }
            if (doc is null) return new(null, true, error);
            SetMvAdminSupported(true);
            return new(ReadMvFolders(doc.RootElement), true, "");
        }
    }

    public async Task<(bool Ok, MvFoldersState? State, string Error)> SaveMvFoldersAsync(IReadOnlyList<string> folders, CancellationToken ct = default)
    {
        var (status, doc, error) = await SendMvAdminAsync(HttpMethod.Put, "/api/client/v1/mv/folders", new { folders }, ct);
        using (doc)
        {
            if (doc is null || status != HttpStatusCode.OK) return (false, null, error);
            SetMvAdminSupported(true);
            return (true, ReadMvFolders(doc.RootElement), "");
        }
    }

    public async Task<(IReadOnlyList<MvItem> Items, int Total, string Error)> GetMvPoolAsync(string q, CancellationToken ct = default)
    {
        var query = q.Length == 0 ? "" : "?q=" + Uri.EscapeDataString(q);
        var (status, doc, error) = await SendMvAdminAsync(HttpMethod.Get, "/api/client/v1/mv/pool" + query, null, ct);
        using (doc)
        {
            if (status == HttpStatusCode.NotFound) SetMvAdminSupported(false);
            if (doc is null || status != HttpStatusCode.OK) return ([], 0, error);
            SetMvAdminSupported(true);
            return (ReadMvItems(doc.RootElement, "items"), GetInt(doc.RootElement, "total"), "");
        }
    }

    /// <summary>video 是视频编号；0 是不要 MV，null 恢复自动。</summary>
    public async Task<(bool Ok, IReadOnlyList<MvItem> Items, string Error)> SetMvAsync(string track, long? video, CancellationToken ct = default)
    {
        var (status, doc, error) = await SendMvAdminAsync(HttpMethod.Put, $"/api/client/v1/mv/{Uri.EscapeDataString(track)}", new { video }, ct);
        using (doc)
        {
            if (doc is null || status != HttpStatusCode.OK) return (false, [], error);
            return (true, ReadMvItems(doc.RootElement, "items"), "");
        }
    }

    private async Task<(HttpStatusCode Status, JsonDocument? Doc, string Error)> SendMvAdminAsync(
        HttpMethod method, string path, object? payload, CancellationToken ct)
    {
        try
        {
            var (request, sent) = CreateRequest(method, Url(path));
            using (request)
            {
                if (payload is not null)
                    request.Content = new StringContent(JsonSerializer.Serialize(payload), Encoding.UTF8, "application/json");
                using var response = await _http.SendAsync(request, ct);
                CheckTokenRejection(response, sent);
                var text = await response.Content.ReadAsStringAsync(ct);
                CheckMode(response, text);
                JsonDocument? doc = null;
                if (!string.IsNullOrWhiteSpace(text))
                {
                    try { doc = JsonDocument.Parse(text); } catch { }
                }
                if (response.IsSuccessStatusCode) return (response.StatusCode, doc, "");
                var message = doc is not null
                    ? GetString(doc.RootElement, "message") ?? GetString(doc.RootElement, "error")
                    : null;
                doc?.Dispose();
                return (response.StatusCode, null, string.IsNullOrWhiteSpace(message)
                    ? $"服务器返回 {(int)response.StatusCode}"
                    : message);
            }
        }
        catch (Exception error) when (error is HttpRequestException or TaskCanceledException or JsonException)
        {
            return (0, null, "连不上 TrackFerry，请检查网络后重试。");
        }
    }

    private static IReadOnlyList<MvItem> ReadMvItems(JsonElement root, string property)
    {
        if (root.ValueKind != JsonValueKind.Object ||
            !root.TryGetProperty(property, out var items) || items.ValueKind != JsonValueKind.Array) return [];
        return items.EnumerateArray().Where(x => x.ValueKind == JsonValueKind.Object).Select(x => new MvItem(
            GetLong(x, "id"), GetString(x, "name") ?? "", GetString(x, "container") ?? "",
            GetString(x, "video") ?? "", GetString(x, "audio") ?? "",
            GetInt(x, "width"), GetInt(x, "height"), GetLong(x, "duration_ms"), GetLong(x, "size"), GetBool(x, "auto"))).ToList();
    }

    private static MvFoldersState ReadMvFolders(JsonElement root)
    {
        static IReadOnlyList<MvFolderInfo> Folders(JsonElement parent, string property)
        {
            var list = new List<MvFolderInfo>();
            if (parent.ValueKind == JsonValueKind.Object &&
                parent.TryGetProperty(property, out var rows) && rows.ValueKind == JsonValueKind.Array)
                foreach (var row in rows.EnumerateArray())
                    if (row.ValueKind == JsonValueKind.Object)
                        list.Add(new MvFolderInfo(
                            GetString(row, "dir") ?? "",
                            GetInt(row, "videos"),
                            GetString(row, "error") ?? "",
                            GetBool(row, "deploy")));
            return list;
        }
        var covered = new List<string>();
        if (root.ValueKind == JsonValueKind.Object &&
            root.TryGetProperty("covered", out var coveredRows) && coveredRows.ValueKind == JsonValueKind.Array)
            foreach (var row in coveredRows.EnumerateArray())
                if (row.ValueKind == JsonValueKind.String && row.GetString() is { Length: > 0 } dir)
                    covered.Add(dir);
        return new MvFoldersState(
            Folders(root, "folders"), Folders(root, "auto"), covered,
            root.ValueKind == JsonValueKind.Object && GetBool(root, "scanning"));
    }

    /// <summary>
    /// 一台音箱、电视或投屏现在放着哪首。只问看 MV 用得上的几样，队列再长也不整份读。
    /// 问不到时抛出 <see cref="MvFarException"/>。
    /// </summary>
    public async Task<MvFarReading> ReadMvFarAsync(OutputTarget target, CancellationToken ct = default)
    {
        var id = Uri.EscapeDataString(target.Id);
        if (target.Kind != OutputTargetKind.XiaoAiSpeaker)
        {
            using var answer = await AskFarAsync($"/api/client/v1/outputs/{id}/snapshot?relay=1", ct);
            if (answer is null || !answer.RootElement.TryGetProperty("playback", out var p) || p.ValueKind != JsonValueKind.Object) return MvFarReading.Nothing;
            var phase = GetString(p, "phase") ?? "";
            if (phase is "" or "idle" or "ended" or "error") return MvFarReading.Nothing;
            var track = p.TryGetProperty("current", out var current) && current.ValueKind == JsonValueKind.Object ? GetLong(current, "id") : 0;
            return new(true, phase is "playing" or "buffering", track > 0 ? track.ToString() : "", GetString(p, "entry") ?? "")
            {
                Revision = GetString(p, "revision") ?? "", Index = GetInt(p, "index"), Count = GetInt(p, "count"),
            };
        }

        using var state = await AskFarAsync($"/api/devices/{id}/control", ct);
        var on = state is not null && GetString(state.RootElement, "state") == "playing";
        using var handoff = await AskFarAsync($"/api/devices/{id}/handoff?relay=1", ct);
        // 不是 TrackFerry 放的歌：在放就是换了别的，没在放就是没有了
        if (handoff is null) return on ? new(true, true, "", "") : MvFarReading.Nothing;
        var root = handoff.RootElement;
        var at = GetInt(root, "index");
        var song = root.TryGetProperty("tracks", out var tracks) && tracks.ValueKind == JsonValueKind.Array && at >= 0 && at < tracks.GetArrayLength()
            ? GetLong(tracks[at], "id") : 0;
        return new(true, on, song > 0 ? song.ToString() : "", GetLong(root, "run_id").ToString());
    }

    /// <summary>null 是它说没有在放；网络不通、读不到状态则抛出。</summary>
    private async Task<JsonDocument?> AskFarAsync(string path, CancellationToken ct)
    {
        if (!AllowsRequest(path)) return null;
        try
        {
            var (request, sent) = CreateRequest(HttpMethod.Get, Url(path));
            using (request)
            {
                using var response = await _http.SendAsync(request, ct);
                CheckTokenRejection(response, sent);
                var text = await response.Content.ReadAsStringAsync(ct);
                CheckMode(response, text);
                if (response.IsSuccessStatusCode) return JsonDocument.Parse(text);
                if (response.StatusCode is HttpStatusCode.NotFound or HttpStatusCode.Forbidden) return null;
                using var error = JsonDocument.Parse(text);
                if (response.StatusCode == HttpStatusCode.Conflict && GetString(error.RootElement, "error") != "stale_clock") return null;
                throw new MvFarException(GetString(error.RootElement, "message") ?? "没有回应");
            }
        }
        catch (Exception error) when (error is HttpRequestException or JsonException or InvalidOperationException or TaskCanceledException)
        {
            throw new MvFarException("没有回应");
        }
    }

    public async Task PauseMvFarAsync(OutputTarget target, MvFarReading now, CancellationToken ct = default) =>
        MustDo(target.Kind != OutputTargetKind.XiaoAiSpeaker
            ? await TvQueueCommandAsync(target.Id, "pause", now.Index, now.Revision, now.Entry, ct)
            : await SendJsonAsync(HttpMethod.Post, $"/api/devices/{Uri.EscapeDataString(target.Id)}/handoff/pause",
                new { run_id = long.Parse(now.Entry) }, "", ct));

    /// <param name="action">play 或 next</param>
    public async Task PressMvFarAsync(OutputTarget target, string action, MvFarReading now, CancellationToken ct = default) =>
        MustDo(target.Kind != OutputTargetKind.XiaoAiSpeaker
            ? await TvQueueCommandAsync(target.Id, action, now.Index, now.Revision, now.Entry, ct)
            : await SendSpeakerControlAsync(target.Id, action, null, ct));

    private static void MustDo(ApiActionResult result)
    {
        if (!result.Ok) throw new MvFarException(string.IsNullOrWhiteSpace(result.Message) ? "没有回应" : result.Message);
    }
}
