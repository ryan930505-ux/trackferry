using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using TrackFerry.CoreBridge.State;

namespace TrackFerry.Desktop.Services;

public sealed partial class AppServices
{
    private sealed record PersistedPlaybackSession(string Scope, PlaybackUpdateState Playback);

    private static string PlaybackSessionDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "TrackFerry",
        "playback-sessions");

    private readonly object _sessionSaveGate = new();
    private CancellationTokenSource? _sessionSaveCts;
    private bool _restoringPlaybackSession;

    private string CurrentPlaybackScopeId
    {
        get
        {
            if (IsSandboxMode) return "sandbox";
            var userId = CurrentMe.User.Id;
            if (userId <= 0) return "";
            var serverId = !string.IsNullOrWhiteSpace(CurrentMe.ServerId)
                ? CurrentMe.ServerId
                : (RouteManager.CurrentConfig?.ServerId ?? "");
            if (string.IsNullOrWhiteSpace(serverId)) return "";
            return $"{serverId}:{userId}";
        }
    }

    private static string PlaybackSessionPathFor(string scope)
    {
        var hash = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(scope))).ToLowerInvariant();
        return Path.Combine(PlaybackSessionDir, $"{hash}.json");
    }

    internal void SchedulePlaybackSessionSave()
    {
        if (_restoringPlaybackSession || IsExiting) return;
        CancellationToken token;
        lock (_sessionSaveGate)
        {
            _sessionSaveCts?.Cancel();
            _sessionSaveCts?.Dispose();
            _sessionSaveCts = new CancellationTokenSource();
            token = _sessionSaveCts.Token;
        }
        _ = Task.Run(async () =>
        {
            try
            {
                await Task.Delay(1200, token).ConfigureAwait(false);
                SavePlaybackSessionNow();
            }
            catch (OperationCanceledException) { }
        }, token);
    }

    internal void SavePlaybackSessionNow()
    {
        if (_restoringPlaybackSession) return;
        try
        {
            var scope = CurrentPlaybackScopeId;
            if (string.IsNullOrWhiteSpace(scope)) return;
            var path = PlaybackSessionPathFor(scope);
            var snap = PlaybackStore.CaptureSessionSnapshot();
            if (snap is null || snap.Tracks.Count == 0)
            {
                lock (_sessionSaveGate)
                {
                    if (File.Exists(path)) File.Delete(path);
                }
                return;
            }

            var dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            var tmp = path + ".tmp";
            var json = JsonSerializer.Serialize(new PersistedPlaybackSession(scope, snap));
            lock (_sessionSaveGate)
            {
                File.WriteAllText(tmp, json);
                File.Move(tmp, path, overwrite: true);
            }
        }
        catch { }
    }

    internal async Task RestorePlaybackSessionAsync()
    {
        if (PlaybackStore.CurrentTrack is not null) return;
        var scope = CurrentPlaybackScopeId;
        if (string.IsNullOrWhiteSpace(scope)) return;

        PersistedPlaybackSession? saved = null;
        try
        {
            var path = PlaybackSessionPathFor(scope);
            if (!File.Exists(path)) return;
            var raw = await File.ReadAllTextAsync(path).ConfigureAwait(false);
            saved = JsonSerializer.Deserialize<PersistedPlaybackSession>(raw);
        }
        catch { return; }

        if (saved is null || !string.Equals(saved.Scope, scope, StringComparison.Ordinal) || saved.Playback.Tracks.Count == 0) return;
        if (!string.Equals(CurrentPlaybackScopeId, scope, StringComparison.Ordinal)) return;

        _restoringPlaybackSession = true;
        try
        {
            await PlaybackStore.RestoreAfterUpdateAsync(saved.Playback with { Playing = false }).ConfigureAwait(false);
        }
        catch { }
        finally
        {
            _restoringPlaybackSession = false;
        }
    }
}
