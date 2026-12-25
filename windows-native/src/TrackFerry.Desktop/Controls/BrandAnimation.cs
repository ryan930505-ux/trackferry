namespace TrackFerry.Desktop.Controls;

internal static class BrandAnimation
{
    // 锦鲤四格是不同表情，只有另外七套是连续动作。
    internal static int FrameAt(string preset, long elapsedMs, bool moving, bool seeking)
    {
        if (!moving) return 0;
        if (preset == "koi") return seeking ? 2 : elapsedMs % 11000 >= 10300 ? 3 : 0;
        var step = preset switch
        {
            "kitten" or "ferry" => 520,
            "vinyl" or "cassette" => 280,
            "headphones" or "glass_note" => 360,
            "soundwave" => 180,
            _ => 0,
        };
        return step > 0 ? (int)(elapsedMs / step % 4) : 0;
    }
}
