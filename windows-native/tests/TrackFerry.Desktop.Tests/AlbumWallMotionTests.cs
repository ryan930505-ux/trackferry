using TrackFerry.Desktop.Controls;
using Xunit;

namespace TrackFerry.Desktop.Tests;

public sealed class AlbumWallMotionTests
{
    [Theory]
    [InlineData(60, 1)]
    [InlineData(60, 1.25)]
    [InlineData(120, 1.5)]
    [InlineData(144, 1.75)]
    [InlineData(240, 2)]
    public void DriftStaysStrictlyOnTiltedRailWithoutVerticalJitter(int hz, double scale)
    {
        const double period = 1260;
        var motion = new AlbumWallMotion();
        var start = Screen(motion, period, true, scale);
        var (sin, cos) = Math.SinCos(AlbumWallMotion.Tilt * Math.PI / 180);
        for (var frame = 1; frame <= hz * 10; frame++)
        {
            motion.Advance(1.0 / hz);
            var distance = 30.0 * frame / hz * scale;
            foreach (var reverse in new[] { false, true })
            {
                var (localX, localY) = motion.Offset(period, reverse, scale);
                // 行内垂直偏移必须严格为 0，杜绝沿斜轨滑动时出现锯齿状上下抖动。
                Assert.Equal(0, localY, 12);
                var (x, y) = Project(localX, localY, scale);
                var normalDrift = y * cos - x * sin;
                Assert.Equal(0, normalDrift, 8);
                Assert.InRange(Math.Abs(x - (reverse ? start.X + distance : -distance)), 0, 1e-6);
            }
        }
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void CrossingTheSeamStaysContinuousWithoutJump(bool reverse)
    {
        const double period = 1263.2;
        const double scale = 1.25;
        var motion = new AlbumWallMotion();
        var (width, height) = Project(period, 0, scale);
        var previous = Screen(motion, period, reverse, scale);
        var direction = reverse ? 1 : -1;
        for (var i = 0; i < 60 * 50; i++)
        {
            motion.Advance(1.0 / 60);
            var next = Screen(motion, period, reverse, scale);
            var dx = (next.X - previous.X) * direction;
            var dy = (next.Y - previous.Y) * direction;
            if (dx < -width / 2)
            {
                Assert.InRange(Math.Abs(dx + width - 0.5 * scale), 0, 1e-6);
                Assert.InRange(Math.Abs(dy + height - 0.5 * scale * Math.Tan(AlbumWallMotion.Tilt * Math.PI / 180)), 0, 1e-6);
                return;
            }
            previous = next;
        }
        Assert.Fail("没有经过循环接缝");
    }

    [Fact]
    public void StallDoesNotCauseAFastForward()
    {
        var motion = new AlbumWallMotion();
        motion.Advance(4);
        var (x, _) = Screen(motion, 1260, false, 1);
        Assert.InRange(-x, 1, 2.001);
    }

    private static (double X, double Y) Screen(AlbumWallMotion motion, double period, bool reverse, double scale)
    {
        var (x, y) = motion.Offset(period, reverse, scale);
        return Project(x, y, scale);
    }

    private static (double X, double Y) Project(double x, double y, double scale)
    {
        var (sin, cos) = Math.SinCos(AlbumWallMotion.Tilt * Math.PI / 180);
        var zoom = AlbumWallMotion.Zoom * scale;
        return ((x * cos - y * sin) * zoom, (x * sin + y * cos) * zoom);
    }
}
