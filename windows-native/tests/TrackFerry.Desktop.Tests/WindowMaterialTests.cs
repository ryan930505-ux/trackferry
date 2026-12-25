using TrackFerry.Desktop.Services;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class WindowMaterialTests
{
    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("unknown")]
    [InlineData("99")]
    public void FreshAndLegacyPreferencesUseAcrylic(string? saved)
    {
        Assert.Equal(WindowBackdropPreference.Acrylic, WindowMaterial.Default);
        Assert.Equal(WindowBackdropPreference.Acrylic, WindowMaterial.FromPreference(saved));
    }

    [Theory]
    [InlineData("Acrylic", WindowBackdropPreference.Acrylic)]
    [InlineData("mica", WindowBackdropPreference.Mica)]
    [InlineData("Solid", WindowBackdropPreference.Solid)]
    public void ExplicitSelectionSurvivesReload(string saved, WindowBackdropPreference expected)
    {
        Assert.Equal(expected, WindowMaterial.FromPreference(saved));
    }

    [Theory]
    [InlineData(1)]
    [InlineData(1.25)]
    [InlineData(1.5)]
    [InlineData(1.75)]
    [InlineData(2)]
    public void StrokeEdgesFallOnPhysicalPixels(double scale)
    {
        foreach (var width in new[] { 1, 1.25, 1.5, 2 })
        {
            var stroke = WindowMaterial.Stroke(width, scale);
            var center = WindowMaterial.LineCenter(53.25, stroke, scale);
            foreach (var edge in new[] { center - stroke / 2, center + stroke / 2 })
                Assert.Equal(Math.Round(edge * scale), edge * scale, 6);
        }
    }

    [Fact]
    public void StagePreservesEveryAvailableSelection()
    {
        foreach (var group in new[] { StageStyles.Scenes, StageStyles.Waves, StageStyles.Covers, StageStyles.Lyrics })
        {
            Assert.Equal(group.Length, group.Select(option => option.Id).Distinct().Count());
            foreach (var option in group) Assert.Equal(option.Id, StageStyles.Resolve(group, option.Id));
        }
        Assert.Equal("cover", StageStyles.Resolve(StageStyles.Covers, "orbit"));
        Assert.Equal("classic", StageStyles.Resolve(StageStyles.Lyrics, "cards"));
        Assert.Equal("print", StageStyles.Resolve(StageStyles.Covers, "print"));
        Assert.Equal("glass", StageStyles.Resolve(StageStyles.Covers, "glass"));
        Assert.Equal("left", StageStyles.Resolve(StageStyles.Lyrics, "left"));
    }

    [Fact]
    public void SweepUsesWholeTextElementsWhenSeekingAcrossWrappedLyrics()
    {
        const string line = "清晨 e\u0301 🌊\n水面和月光";
        var starts = System.Globalization.StringInfo.ParseCombiningCharacters(line);
        var stops = StageStyles.SweepStops(line);
        Assert.Equal(0, StageStyles.HighlightLength(stops, 0));
        Assert.Equal(line.Length, StageStyles.HighlightLength(stops, 1));
        foreach (var progress in new[] { 0.15, 0.6, 0.9, 0.3, 0.01 })
            Assert.Contains(StageStyles.HighlightLength(stops, progress), starts.Append(line.Length));
        Assert.Equal(0, StageStyles.HighlightLength(StageStyles.SweepStops(""), 1));
        Assert.Equal(0, StageStyles.HighlightLength(stops, double.NaN));
    }

    [Theory]
    [InlineData("[00:01.000]<00:01.000>纸<00:01.400>船<00:01.800>漂<00:02.200>远\n[00:02.600]下句",
        "999=|1000=|1010=纸|1399=纸|1400=纸|1410=纸船|1900=纸船漂|2590=纸船漂远|2600=纸船漂远|1500=纸船")]
    [InlineData("[00:01.000]<00:01.000>Hey<00:01.500> <00:02.000>小<00:02.400>鱼🐟<00:02.800>\n[00:04.000]下句",
        "1100=H|1490=Hey|1900=Hey|2100=Hey 小|2450=Hey 小鱼|2700=Hey 小鱼🐟|3500=Hey 小鱼🐟")]
    public void SweepLightsTheWordBeingSung(string raw, string probes)
    {
        var doc = TrackFerry.CoreBridge.Lyrics.LrcParser.Parse("id", raw);
        var line = doc.Lines[0];
        var stops = StageStyles.SweepStops(line.Text);
        foreach (var probe in probes.Split('|').Select(value => value.Split('=')))
        {
            var progress = TrackFerry.CoreBridge.Lyrics.LrcParser.ComputeLineProgress(
                line, TimeSpan.FromMilliseconds(int.Parse(probe[0])), doc.OffsetMs);
            Assert.Equal(probe[1], line.Text[..StageStyles.HighlightLength(stops, progress)]);
        }
    }
}
