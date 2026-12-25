using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class SandboxRepositoryTests
{
    [Fact]
    public async Task Search_SupportsPinyinInitialsAndOnlineCatalog()
    {
        var repo = new SandboxMusicRepository();
        var byPinyin = await repo.SearchAsync("ydcs");
        Assert.Contains(byPinyin.LocalTracks, t => t.Id == "tf-trk-01");

        var byOnline = await repo.SearchAsync("星海");
        Assert.NotEmpty(byOnline.OnlineTracks);
    }

    [Fact]
    public async Task FaultInjection_ModifiesCoverInstrumentalAndStreamQuality()
    {
        var repo = new SandboxMusicRepository();
        repo.UpdateFaultConfig(new FaultInjectionConfig(
            StripCoverArt: true,
            ForceInstrumentalMode: true,
            SimulateWeakNetworkDowngrade: true,
            PreferOfflineCacheHit: true));

        var tracks = await repo.GetLibraryTracksAsync();
        Assert.All(tracks, t => Assert.Null(t.CoverUri));
        Assert.All(tracks, t => Assert.True(t.IsInstrumental));

        var lyrics = await repo.GetLyricsAsync("tf-trk-01");
        Assert.True(lyrics.IsInstrumental);

        var uri = await repo.ResolveStreamUriAsync(tracks[0], AudioQuality.Original);
        Assert.StartsWith("sandbox-cache://", uri);
        Assert.Contains("Low128", uri);
    }
}
