namespace TrackFerry.CoreBridge.Models;

public sealed record LyricCandidateItem(
    string Id,
    string Origin,
    string Source,
    string OriginPlatform,
    string SourceLabel,
    string Title,
    string Artist,
    string Album,
    long DurationMs,
    string Format,
    string FormatLabel,
    bool HasTranslation,
    int LineCount,
    string Preview,
    string Lyrics,
    bool Selected);

public sealed record LyricCandidatesBundle(
    string Mode,
    string Selected,
    string Query,
    IReadOnlyList<LyricCandidateItem> Candidates);

public sealed record NonMusicWordsState(
    IReadOnlyList<string> Builtin,
    IReadOnlyList<string> Custom,
    int Max)
{
    public static List<string>? Merge(NonMusicWordsState? loaded, IEnumerable<string> incoming)
    {
        if (loaded is null) return null;
        var merged = loaded.Custom.ToList();
        var seen = new HashSet<string>(loaded.Builtin.Concat(loaded.Custom), StringComparer.OrdinalIgnoreCase);
        foreach (var word in incoming)
            if (seen.Add(word)) merged.Add(word);
        return merged;
    }
}

public sealed record IntentExplainState(
    string Why,
    string Word,
    string Title,
    string Artist);

public sealed record PlaylistImportPreviewItem(
    int Index,
    string RawTitle,
    string RawArtist,
    string RawAlbum,
    long DurationMs,
    string Status,
    string MatchLevel,
    long TrackId,
    string MatchedTitle,
    string MatchedArtist,
    string MatchedAlbum,
    string MatchedFormat,
    string OnlineKey);

public sealed record PlaylistImportPreviewList(
    string Name,
    bool IsFavorites,
    string ExistingId,
    int ExistingCount,
    int Total,
    int MatchedLibrary,
    int MatchedOnline,
    int FallbackName,
    int Unmatched,
    IReadOnlyList<PlaylistImportPreviewItem> Items,
    string ExistingHash = "");

public sealed record PlaylistImportPreview(
    string DetectedFormat,
    IReadOnlyList<PlaylistImportPreviewList> Playlists);

public sealed record PlaylistImportCommitItem(
    long TrackId,
    string OnlineKey,
    string Title,
    string Artist,
    string Album,
    long DurationMs,
    bool Skip);

public sealed record PlaylistImportCommitList(
    string Name,
    bool IsFavorites,
    IReadOnlyList<PlaylistImportCommitItem> Items,
    string? ExpectedId = null,
    string? ExpectedHash = null);

public sealed record PlaylistImportedSummary(
    string Id,
    string Name,
    string Action,
    int Added,
    int Skipped,
    int Total,
    string Warning);

public sealed record PlaylistImportCommitResult(
    IReadOnlyList<PlaylistImportedSummary> Imported);
