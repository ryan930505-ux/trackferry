namespace TrackFerry.CoreBridge.Models;

public sealed record FolderNodeItem(
    string Id,
    string ParentId,
    string Name,
    string Source,
    string SourceName,
    string RelPath,
    string? CoverUri,
    IReadOnlyList<string> PreviewCoverUris,
    int DirectTracks,
    int TotalTracks,
    int ChildCount,
    long AddedMs,
    bool RandomExcluded,
    bool InheritedExcluded);

public sealed record FolderBreadcrumbItem(string Id, string Name);

public sealed record FolderTreePayload(
    bool Enabled,
    bool Available,
    string RootId,
    bool MultiSource,
    IReadOnlyList<FolderNodeItem> Nodes,
    IReadOnlyList<string> MissingSources);

public sealed record FolderListeningPolicy(
    bool Ordered,
    bool Remember,
    bool ByTitle);

public sealed record FolderResumeInfo(
    string Ref,
    string TrackId,
    string Title,
    long PositionMs,
    int Index,
    bool Recursive = false);

public sealed record FolderDetailPayload(
    FolderNodeItem Folder,
    IReadOnlyList<FolderBreadcrumbItem> Breadcrumbs,
    IReadOnlyList<FolderNodeItem> Children,
    IReadOnlyList<TrackItem> Tracks,
    string ListId,
    FolderListeningPolicy Listening,
    bool RandomExcluded,
    FolderBreadcrumbItem? InheritedFrom,
    FolderResumeInfo? Resume,
    string PlaybackId = "",
    ListAboutModel? About = null)
{
    public int IndexFor(FolderResumeInfo? saved)
    {
        if (saved == null) return Tracks.Count == 0 ? -1 : 0;
        if (string.IsNullOrWhiteSpace(saved.TrackId)) return -1;
        for (var i = 0; i < Tracks.Count; i++)
            if (Tracks[i].Id == saved.TrackId) return i;
        return -1;
    }
}
