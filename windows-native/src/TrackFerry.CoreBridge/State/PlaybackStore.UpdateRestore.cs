using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.State;

public sealed record PlaybackUpdateState(
    IReadOnlyList<TrackItem> Tracks,
    int Index,
    string? PlaylistId,
    bool AllLibrary,
    string? TrackId,
    bool Playing,
    double Position,
    PlaybackMode Mode,
    ulong ShuffleSeed);

public sealed partial class PlaybackStore
{
    public async Task<PlaybackUpdateState> CaptureForUpdateAsync(string orderPath)
    {
        var showRemote = ActiveOutputTarget.Kind != OutputTargetKind.LocalDesktop && _savedLocalQueue is not null;
        var library = showRemote ? _savedLibraryQueue : _libraryQueue;
        var index = showRemote
            ? (library is null ? _savedLocalQueueIndex : _savedLibraryIndex)
            : (library is null ? CurrentQueueIndex : _libraryIndex);
        IReadOnlyList<TrackItem> tracks = library is null ? (showRemote ? _savedLocalQueue! : _queue.ToList()) : [];
        var state = new PlaybackUpdateState(tracks, index, ActivePlaylistId, library is not null,
            (showRemote ? _savedLocalTrack : CurrentTrack)?.Id, showRemote ? _savedLocalPlaying : IsPlaying,
            showRemote ? _audioEngine.ReadClockSnapshot().PositionSeconds : DisplayedPositionSeconds,
            PlaybackMode, showRemote ? _savedShuffleSeed : _shuffleSeed);
        if (library is not null)
        {
            await Task.Run(() =>
            {
                Directory.CreateDirectory(Path.GetDirectoryName(orderPath)!);
                var temp = orderPath + ".new";
                File.Delete(temp);
                library.SaveOrder(temp);
                File.Move(temp, orderPath, overwrite: true);
            });
        }
        return state;
    }

    /// <summary>
    /// 同步截取本机待播会话快照（最多保留围绕当前曲目的 maxTracks 首），用于正常退出后冷启动恢复关闭前那首歌与进度。
    /// </summary>
    public PlaybackUpdateState? CaptureSessionSnapshot(int maxTracks = 300)
    {
        var showRemote = ActiveOutputTarget.Kind != OutputTargetKind.LocalDesktop && _savedLocalQueue is not null;
        var currentTrack = showRemote ? _savedLocalTrack : CurrentTrack;
        IReadOnlyList<TrackItem>? sourceList = showRemote ? _savedLocalQueue : _queue;
        if (currentTrack is null && (sourceList is null || sourceList.Count == 0)) return null;

        var rawList = sourceList is { Count: > 0 } ? sourceList.ToList() : new List<TrackItem>();
        var rawIndex = showRemote ? _savedLocalQueueIndex : CurrentQueueIndex;

        if (currentTrack is not null)
        {
            if (rawIndex < 0 || rawIndex >= rawList.Count || rawList[rawIndex].Id != currentTrack.Id)
            {
                var found = rawList.FindIndex(t => t.Id == currentTrack.Id);
                if (found >= 0) rawIndex = found;
                else
                {
                    rawList.Insert(0, currentTrack);
                    rawIndex = 0;
                }
            }
        }
        if (rawList.Count == 0) return null;
        rawIndex = Math.Clamp(rawIndex, 0, rawList.Count - 1);

        var cap = Math.Max(1, maxTracks);
        var start = 0;
        if (rawList.Count > cap)
        {
            start = Math.Clamp(rawIndex - 30, 0, rawList.Count - cap);
            rawList = rawList.Skip(start).Take(cap).ToList();
            rawIndex -= start;
        }

        var pos = showRemote ? _audioEngine.ReadClockSnapshot().PositionSeconds : DisplayedPositionSeconds;
        if (double.IsNaN(pos) || double.IsInfinity(pos) || pos < 0) pos = 0;

        return new PlaybackUpdateState(
            Tracks: rawList,
            Index: rawIndex,
            PlaylistId: ActivePlaylistId,
            AllLibrary: false,
            TrackId: rawList[rawIndex].Id,
            Playing: false,
            Position: pos,
            Mode: PlaybackMode,
            ShuffleSeed: showRemote ? _savedShuffleSeed : _shuffleSeed);
    }

    public async Task RestoreAfterUpdateAsync(PlaybackUpdateState state, string? savedOrder = null, CancellationToken ct = default)
    {
        PlaybackMode = state.Mode;
        var position = TimeSpan.FromSeconds(Math.Max(0, state.Position));
        if (!state.AllLibrary)
        {
            if (state.Tracks.Count == 0) return;
            var requested = state.Tracks[QueueRules.Start(state.Tracks.Count, state.Index)];
            var sameTrack = requested.CanPlay && requested.Id == state.TrackId;
            if (state.Playing)
                await PlayQueueAsync(state.Tracks, state.Index, state.PlaylistId, sameTrack ? position : null, ct).ConfigureAwait(false);
            else
            {
                await PrepareQueueAsync(state.Tracks, state.Index, state.PlaylistId, ct).ConfigureAwait(false);
                await RunOnUiAsync(() =>
                {
                    if (sameTrack && CurrentTrack?.Id == state.TrackId) PositionSeconds = Math.Min(position.TotalSeconds, DurationSeconds);
                });
            }
            return;
        }
        if (_repository is not CoreMusicRepository repository) return;
        var library = await repository.OpenLibraryPlaybackQueueAsync(ct, savedOrder).ConfigureAwait(false);
        if (library is null) return;
        var applied = false;
        try
        {
            var selected = await Task.Run(() => library.Select(Math.Max(0, state.Index), QueuePageSize, 1, true, null), ct).ConfigureAwait(false);
            if (selected is null) return;
            if (state.TrackId != selected.Track.Id) position = TimeSpan.Zero;
            var request = Interlocked.Increment(ref _queueRequest);
            await RunOnUiAsync(() =>
            {
                if (_disposed || request != Volatile.Read(ref _queueRequest)) return;
                CloseLibraryQueue();
                _libraryQueue = library;
                _libraryIndex = selected.Index;
                _shuffleSeed = state.ShuffleSeed;
                ActivePlaylistId = state.PlaylistId;
                ApplyLibraryPage(selected.Page);
                CurrentTrack = selected.Track;
                DurationSeconds = Math.Max(1, selected.Track.Duration.TotalSeconds);
                PositionSeconds = Math.Min(position.TotalSeconds, DurationSeconds);
                _engineStopped = true;
                CurrentTrackChanged?.Invoke(this, CurrentTrack);
                applied = true;
            }).ConfigureAwait(false);
            if (applied && state.Playing)
                await PlayLibrarySelectionAsync(library, selected, request, position, ct).ConfigureAwait(false);
        }
        finally
        {
            if (!applied) library.Dispose();
        }
    }
}
