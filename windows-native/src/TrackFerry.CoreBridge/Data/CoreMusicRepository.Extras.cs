using System.Net.Http;
using System.Text.Json;
using TrackFerry.CoreBridge.Lyrics;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Data;

/// <summary>
/// 歌词多候选选源、自定义非音乐放行词白名单与通用歌单导入导出接口。
/// </summary>
public sealed partial class CoreMusicRepository
{
    private static string ExtractApiErr(string body, string fallback)
    {
        if (string.IsNullOrWhiteSpace(body)) return fallback;
        try
        {
            using var doc = JsonDocument.Parse(body);
            if (doc.RootElement.ValueKind == JsonValueKind.Object)
            {
                var msg = GetStr(doc.RootElement, "message") ?? GetStr(doc.RootElement, "error");
                if (!string.IsNullOrWhiteSpace(msg)) return msg;
            }
        }
        catch { }
        return fallback;
    }

    public async Task<LyricCandidatesBundle> GetLyricsCandidatesAsync(string trackId, string? query = null, CancellationToken ct = default)
    {
        if (IsSandboxMode) return new LyricCandidatesBundle("", "auto", query ?? "", Array.Empty<LyricCandidateItem>());
        var qPart = string.IsNullOrWhiteSpace(query) ? "" : $"q={Uri.EscapeDataString(query.Trim())}";
        string path;
        if (long.TryParse(trackId, out _))
        {
            path = $"/api/client/v1/tracks/{Uri.EscapeDataString(trackId)}/lyrics/candidates" + (qPart.Length > 0 ? $"?{qPart}" : "");
        }
        else
        {
            var key = trackId.StartsWith("online:", StringComparison.OrdinalIgnoreCase) ? trackId[7..] : trackId;
            path = $"/api/client/v1/online/lyrics/candidates?key={Uri.EscapeDataString(key)}" + (qPart.Length > 0 ? $"&{qPart}" : "");
        }
        using var doc = await GetClientV1Async(path, ct).ConfigureAwait(false);
        if (doc is null || doc.RootElement.ValueKind != JsonValueKind.Object)
        {
            return new LyricCandidatesBundle("", "auto", query ?? "", Array.Empty<LyricCandidateItem>());
        }
        var root = doc.RootElement;
        var list = new List<LyricCandidateItem>();
        if (root.TryGetProperty("candidates", out var arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (var it in arr.EnumerateArray())
            {
                list.Add(new LyricCandidateItem(
                    Id: GetStr(it, "id") ?? "",
                    Origin: GetStr(it, "origin") ?? "online",
                    Source: GetStr(it, "source") ?? "",
                    OriginPlatform: GetStr(it, "origin_platform") ?? "",
                    SourceLabel: GetStr(it, "source_label") ?? "",
                    Title: GetStr(it, "title") ?? "",
                    Artist: GetStr(it, "artist") ?? "",
                    Album: GetStr(it, "album") ?? "",
                    DurationMs: GetLong(it, "duration_ms"),
                    Format: GetStr(it, "format") ?? "plain",
                    FormatLabel: GetStr(it, "format_label") ?? "纯文本",
                    HasTranslation: GetBool(it, "has_translation"),
                    LineCount: GetInt(it, "line_count"),
                    Preview: GetStr(it, "preview") ?? "",
                    Lyrics: GetStr(it, "lyrics") ?? "",
                    Selected: GetBool(it, "selected")));
            }
        }
        return new LyricCandidatesBundle(
            Mode: GetStr(root, "mode") ?? "",
            Selected: GetStr(root, "selected") ?? "auto",
            Query: GetStr(root, "query") ?? query ?? "",
            Candidates: list);
    }

    public async Task<LyricDocument?> SaveLyricsChoiceAsync(string trackId, string mode, LyricCandidateItem? candidate = null, CancellationToken ct = default)
    {
        if (IsSandboxMode) return null;
        string path;
        object payload;
        if (long.TryParse(trackId, out _))
        {
            path = $"/api/client/v1/tracks/{Uri.EscapeDataString(trackId)}/lyrics/choice";
            payload = new
            {
                mode,
                candidate_id = candidate?.Id ?? "",
                source = candidate?.Source ?? "",
                source_label = candidate?.SourceLabel ?? "",
                lyrics = candidate?.Lyrics ?? "",
            };
        }
        else
        {
            var key = trackId.StartsWith("online:", StringComparison.OrdinalIgnoreCase) ? trackId[7..] : trackId;
            path = "/api/client/v1/online/lyrics/choice";
            payload = new
            {
                key,
                source = candidate?.Source ?? "",
                lyrics = candidate?.Lyrics ?? "",
            };
        }
        var (ok, body) = await SendClientV1Async(HttpMethod.Put, path, payload, ct).ConfigureAwait(false);
        if (!ok || string.IsNullOrWhiteSpace(body)) return null;
        try
        {
            using var doc = JsonDocument.Parse(body);
            var lrc = GetStr(doc.RootElement, "lyrics") ?? "";
            var offset = GetInt(doc.RootElement, "offset_ms");
            return string.IsNullOrWhiteSpace(lrc)
                ? new LyricDocument(trackId, true, false, offset, Array.Empty<LyricLine>())
                : LrcParser.Parse(trackId, lrc, null, offset, false);
        }
        catch
        {
            return null;
        }
    }

    public async Task<NonMusicWordsState?> GetNonMusicWordsAsync(CancellationToken ct = default)
    {
        if (IsSandboxMode) return null;
        using var doc = await GetClientV1Async("/api/intent/non-music", ct).ConfigureAwait(false);
        return doc is null ? null : ParseNonMusicWords(doc.RootElement);
    }

    public async Task<(bool Ok, NonMusicWordsState? State, string Error)> SaveNonMusicWordsAsync(IReadOnlyList<string> words, CancellationToken ct = default)
    {
        if (IsSandboxMode) return (false, null, "演示模式不支持保存");
        var (ok, body) = await SendClientV1Async(HttpMethod.Put, "/api/intent/non-music", new { words }, ct).ConfigureAwait(false);
        if (!ok) return (false, null, ExtractApiErr(body, "保存放行词失败"));
        try
        {
            using var doc = JsonDocument.Parse(body);
            if (ParseNonMusicWords(doc.RootElement) is { } state) return (true, state, "");
        }
        catch (JsonException) { }
        return (false, null, "服务端未返回有效的放行词列表");
    }

    public async Task<IntentExplainState?> ExplainIntentAsync(string text, CancellationToken ct = default)
    {
        if (IsSandboxMode) return null;
        var (ok, body) = await SendClientV1Async(HttpMethod.Post, "/api/intent", new { text }, ct).ConfigureAwait(false);
        if (!ok || string.IsNullOrWhiteSpace(body)) return null;
        try
        {
            using var doc = JsonDocument.Parse(body);
            var r = doc.RootElement;
            return new IntentExplainState(
                Why: GetStr(r, "why") ?? "",
                Word: GetStr(r, "word") ?? "",
                Title: GetStr(r, "title") ?? "",
                Artist: GetStr(r, "artist") ?? "");
        }
        catch
        {
            return null;
        }
    }

    private static NonMusicWordsState? ParseNonMusicWords(JsonElement root)
    {
        if (root.ValueKind != JsonValueKind.Object || !root.TryGetProperty("custom", out var custom) ||
            custom.ValueKind != JsonValueKind.Array) return null;

        static List<string> ReadStrings(JsonElement parent, string name)
        {
            var res = new List<string>();
            if (parent.TryGetProperty(name, out var arr) && arr.ValueKind == JsonValueKind.Array)
            {
                foreach (var x in arr.EnumerateArray())
                {
                    if (x.ValueKind == JsonValueKind.String)
                    {
                        var s = x.GetString();
                        if (!string.IsNullOrWhiteSpace(s)) res.Add(s);
                    }
                }
            }
            return res;
        }
        var max = GetInt(root, "max");
        if (max <= 0) max = 200;
        return new NonMusicWordsState(ReadStrings(root, "builtin"), ReadStrings(root, "custom"), max);
    }

    public async Task<(bool Ok, PlaylistImportPreview? Preview, string Error)> PreviewPlaylistImportAsync(
        string? filename,
        string content,
        string? playlistName = null,
        CancellationToken ct = default)
    {
        if (IsSandboxMode) return (false, null, "演示模式不支持导入");
        var (ok, body) = await SendClientV1Async(
            HttpMethod.Post,
            "/api/client/v1/playlists/import/preview",
            new { filename = filename ?? "", content, playlist_name = playlistName ?? "" },
            ct).ConfigureAwait(false);
        if (!ok) return (false, null, ExtractApiErr(body, "解析歌单失败"));
        try
        {
            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            var lists = new List<PlaylistImportPreviewList>();
            if (root.TryGetProperty("playlists", out var pArr) && pArr.ValueKind == JsonValueKind.Array)
            {
                foreach (var pl in pArr.EnumerateArray())
                {
                    var items = new List<PlaylistImportPreviewItem>();
                    if (pl.TryGetProperty("items", out var iArr) && iArr.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var it in iArr.EnumerateArray())
                        {
                            items.Add(new PlaylistImportPreviewItem(
                                Index: GetInt(it, "index"),
                                RawTitle: GetStr(it, "raw_title") ?? "",
                                RawArtist: GetStr(it, "raw_artist") ?? "",
                                RawAlbum: GetStr(it, "raw_album") ?? "",
                                DurationMs: GetLong(it, "duration_ms"),
                                Status: GetStr(it, "status") ?? "",
                                MatchLevel: GetStr(it, "match_level") ?? "",
                                TrackId: GetLong(it, "track_id"),
                                MatchedTitle: GetStr(it, "matched_title") ?? "",
                                MatchedArtist: GetStr(it, "matched_artist") ?? "",
                                MatchedAlbum: GetStr(it, "matched_album") ?? "",
                                MatchedFormat: GetStr(it, "matched_format") ?? "",
                                OnlineKey: GetStr(it, "online_key") ?? ""));
                        }
                    }
                    var st = pl.TryGetProperty("stats", out var stEl) && stEl.ValueKind == JsonValueKind.Object ? stEl : default;
                    lists.Add(new PlaylistImportPreviewList(
                        Name: GetStr(pl, "name") ?? "",
                        IsFavorites: GetBool(pl, "is_favorites"),
                        ExistingId: GetStr(pl, "existing_id") ?? "",
                        ExistingCount: GetInt(pl, "existing_count"),
                        Total: st.ValueKind == JsonValueKind.Object ? GetInt(st, "total") : items.Count,
                        MatchedLibrary: st.ValueKind == JsonValueKind.Object ? GetInt(st, "matched_library") : 0,
                        MatchedOnline: st.ValueKind == JsonValueKind.Object ? GetInt(st, "matched_online") : 0,
                        FallbackName: st.ValueKind == JsonValueKind.Object ? GetInt(st, "fallback_name") : 0,
                        Unmatched: st.ValueKind == JsonValueKind.Object ? GetInt(st, "unmatched") : 0,
                        Items: items,
                        ExistingHash: GetStr(pl, "existing_hash") ?? ""));
                }
            }
            return (true, new PlaylistImportPreview(GetStr(root, "detected_format") ?? "text", lists), "");
        }
        catch (Exception ex)
        {
            return (false, null, ex.Message);
        }
    }

    public async Task<(bool Ok, PlaylistImportCommitResult? Result, string Error)> CommitPlaylistImportAsync(
        string conflict,
        bool includeFallback,
        IReadOnlyList<PlaylistImportCommitList> playlists,
        CancellationToken ct = default)
    {
        if (IsSandboxMode) return (false, null, "演示模式不支持导入");
        var payload = new
        {
            conflict,
            include_fallback = includeFallback,
            playlists = playlists.Select(p => new
            {
                name = p.Name,
                is_favorites = p.IsFavorites,
                expected_id = p.ExpectedId ?? "",
                expected_hash = p.ExpectedHash ?? "",
                items = p.Items.Select(it => new
                {
                    track_id = it.TrackId,
                    online_key = it.OnlineKey,
                    title = it.Title,
                    artist = it.Artist,
                    album = it.Album,
                    duration_ms = it.DurationMs,
                    skip = it.Skip,
                }).ToList(),
            }).ToList(),
        };
        var (ok, body) = await SendClientV1Async(HttpMethod.Post, "/api/client/v1/playlists/import/commit", payload, ct).ConfigureAwait(false);
        if (!ok) return (false, null, ExtractApiErr(body, "导入歌单失败"));
        try
        {
            using var doc = JsonDocument.Parse(body);
            var outList = new List<PlaylistImportedSummary>();
            if (doc.RootElement.TryGetProperty("imported", out var arr) && arr.ValueKind == JsonValueKind.Array)
            {
                foreach (var o in arr.EnumerateArray())
                {
                    outList.Add(new PlaylistImportedSummary(
                        Id: GetStr(o, "id") ?? "",
                        Name: GetStr(o, "name") ?? "",
                        Action: GetStr(o, "action") ?? "",
                        Added: GetInt(o, "added"),
                        Skipped: GetInt(o, "skipped"),
                        Total: GetInt(o, "total"),
                        Warning: GetStr(o, "warning") ?? ""));
                }
            }
            return (true, new PlaylistImportCommitResult(outList), "");
        }
        catch (Exception ex)
        {
            return (false, null, ex.Message);
        }
    }

    public async Task<(bool Ok, string Content, string Error)> ExportPlaylistTextAsync(string guid, string format = "m3u8", CancellationToken ct = default)
    {
        if (IsSandboxMode) return (false, "", "演示模式不支持导出");
        var path = $"/api/client/v1/playlists/{Uri.EscapeDataString(guid)}/export?format={Uri.EscapeDataString(format)}";
        var (ok, body) = await SendClientV1Async(HttpMethod.Get, path, null, ct).ConfigureAwait(false);
        return ok ? (true, body, "") : (false, "", ExtractApiErr(body, "导出歌单失败"));
    }
}
