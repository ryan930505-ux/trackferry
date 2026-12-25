using TrackFerry.Desktop.Controls;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class BrandAnimationTests
{
    [Theory]
    [InlineData("kitten", 520)]
    [InlineData("ferry", 520)]
    [InlineData("vinyl", 280)]
    [InlineData("cassette", 280)]
    [InlineData("glass_note", 360)]
    [InlineData("headphones", 360)]
    [InlineData("soundwave", 180)]
    public void AtlasCyclesInReadingOrderAndStopsAtRest(string preset, int step)
    {
        Assert.Equal(new[] { 0, 1, 2, 3, 0 }, Enumerable.Range(0, 5)
            .Select(i => BrandAnimation.FrameAt(preset, i * step, true, false)));
        Assert.Equal(0, BrandAnimation.FrameAt(preset, step, false, false));
    }

    [Fact]
    public void OnlyKoiDartsWhenSeeking()
    {
        Assert.Equal(2, BrandAnimation.FrameAt("koi", 900, true, true));
        Assert.Equal(0, BrandAnimation.FrameAt("custom", 900, true, true));
        Assert.Equal(0, BrandAnimation.FrameAt("unknown", 900, true, true));
    }
}
