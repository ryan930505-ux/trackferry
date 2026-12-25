using System.Net;
using System.Net.Http.Headers;
using System.Text.Json;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;

namespace TrackFerry.CoreBridge.Data;

// 歌曲的 MV
public sealed partial class HttpTrackFerryApiClient
{
    /// <summary>哪些歌有 MV。旧服务端没有这个接口，当作一首都没有。</summary>
    public async Task<MvListAnswer> GetMvListAsync(string tag, CancellationToken ct = default)
    {
        var (request, sent) = CreateRequest(HttpMethod.Get, Url("/api/client/v1/mv"));
        using (request)
        {
            if (tag.Length > 0) request.Headers.TryAddWithoutValidation("If-None-Match", tag);
            using var response = await _http.SendAsync(request, ct);
            CheckTokenRejection(response, sent);
            if (response.StatusCode == HttpStatusCode.NotFound) return new("", []);
            if (response.StatusCode != HttpStatusCode.OK) return new(tag, null);
            using var document = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct));
            if (document.RootElement.ValueKind != JsonValueKind.Object ||
                !document.RootElement.TryGetProperty("tracks", out var tracks) || tracks.ValueKind != JsonValueKind.Array) return new(tag, null);
            return new(response.Headers.ETag?.ToString() ?? "", tracks.EnumerateArray().Select(x => x.ToString()).ToHashSet(StringComparer.Ordinal));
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
                return items.EnumerateArray().Where(x => x.ValueKind == JsonValueKind.Object).Select(x => new MvItem(
                    GetLong(x, "id"), GetString(x, "name") ?? "", GetString(x, "container") ?? "",
                    GetString(x, "video") ?? "", GetString(x, "audio") ?? "",
                    GetInt(x, "width"), GetInt(x, "height"), GetLong(x, "duration_ms"), GetLong(x, "size"), GetBool(x, "auto"))).ToList();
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
