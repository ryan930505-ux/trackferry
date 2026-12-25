using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.State;

/// <summary>曲目和说明属于同一次选榜，切榜后整份丢弃。</summary>
public sealed record ChartBoard(IReadOnlyList<TrackItem> Tracks, ListAboutModel? About)
{
    public static async Task<ChartBoard?> ReadAsync(Task<IReadOnlyList<TrackItem>> tracksTask,
        Task<ListAboutModel?> aboutTask, Func<bool> isCurrent, Func<Task<IReadOnlyList<TrackItem>>>? sandbox = null)
    {
        var tracks = await tracksTask;
        if (!isCurrent()) return null;
        ListAboutModel? about;
        try { about = await aboutTask; }
        catch { about = null; }
        if (!isCurrent()) return null;
        if (tracks.Count == 0 && sandbox is not null)
        {
            tracks = await sandbox();
            if (!isCurrent()) return null;
        }
        return new(tracks, about);
    }
}
