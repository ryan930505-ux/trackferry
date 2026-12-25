namespace TrackFerry.CoreBridge.Mv;

/// <summary>一首歌的一个视频，字段同客户端接口的 MV。</summary>
public sealed record MvItem(
    long Id, string Name, string Container, string Video, string Audio,
    int Width, int Height, long DurationMs, long Size, bool Auto);

public enum MvFit { Yes, Try, No }

public enum MvPart { None, Picture, Sound, Box }

/// <summary>能不能放；放不了时是哪一样、那一样叫什么。</summary>
public readonly record struct MvVerdict(MvFit Fit, MvPart Part = MvPart.None, string What = "");

/// <summary>
/// 这台电脑认得哪些格式：能放、放不了、说不准（null）。
/// 参数是哪一样，以及服务端给的写法，如 hevc、ac3、mkv。
/// </summary>
public delegate bool? MvAbility(MvPart part, string key);

/// <summary>放不放得了、选哪一个、怎么说。与网页 web/src/mv.ts 一致，说不准的先放放看。</summary>
public static class MvRules
{
    private static readonly Dictionary<string, string> Pictures = new(StringComparer.Ordinal)
    {
        ["h264"] = "H.264", ["hevc"] = "HEVC（H.265）", ["av1"] = "AV1", ["vp9"] = "VP9", ["vp8"] = "VP8", ["mpeg4"] = "MPEG-4",
    };

    private static readonly Dictionary<string, string> Sounds = new(StringComparer.Ordinal)
    {
        ["aac"] = "AAC", ["mp3"] = "MP3", ["opus"] = "Opus", ["vorbis"] = "Vorbis", ["flac"] = "FLAC",
        ["ac3"] = "AC3", ["eac3"] = "E-AC3", ["dts"] = "DTS", ["truehd"] = "TrueHD",
    };

    public static string PictureName(string key) => Pictures.GetValueOrDefault(key, "");
    public static string SoundName(string key) => Sounds.GetValueOrDefault(key, "");

    /// <summary>开始之前就要判断：声音解不了时，系统照样出画面，既没声音也不报错。</summary>
    public static MvVerdict Verdict(MvItem item, MvAbility can)
    {
        var picture = PictureName(item.Video);
        var sound = SoundName(item.Audio);
        var sees = picture.Length > 0 ? can(MvPart.Picture, item.Video) : null;
        var hears = sound.Length > 0 ? can(MvPart.Sound, item.Audio) : null;
        if (sees == false) return new(MvFit.No, MvPart.Picture, picture);
        if (hears == false) return new(MvFit.No, MvPart.Sound, sound);
        var opens = item.Container.Length > 0 ? can(MvPart.Box, item.Container) : null;
        if (opens == false) return new(MvFit.No, MvPart.Box, item.Container.ToUpperInvariant());
        return new(sees == true && (hears == true || item.Audio.Length == 0) && opens == true ? MvFit.Yes : MvFit.Try);
    }

    /// <summary>先选放得了的，再选清晰的；一样时听服务端的，它把默认的排在第一个。</summary>
    public static MvItem? Choose(IReadOnlyList<MvItem> items, MvAbility can) => items
        .Select(item => (item, Verdict(item, can).Fit))
        .Where(x => x.Fit != MvFit.No)
        .OrderBy(x => x.Fit)
        .ThenByDescending(x => (long)x.item.Width * x.item.Height)
        .Select(x => x.item)
        .FirstOrDefault();

    public static string WhyNot(MvVerdict verdict) => verdict switch
    {
        { Fit: MvFit.No, Part: MvPart.Sound } => $"这个 MV 的声音是 {verdict.What} 格式，这台电脑只能放出画面，放不出声音。",
        { Fit: MvFit.No, Part: MvPart.Picture } => $"这个 MV 的画面是 {verdict.What} 格式，这台电脑放不了。{Extension(verdict.What)}",
        { Fit: MvFit.No, Part: MvPart.Box } => $"这个 MV 是 {verdict.What} 文件，这台电脑打不开。",
        _ => "这台电脑解不开这个 MV，文件也可能不完整。",
    };

    private static string Extension(string what) =>
        what == Pictures["hevc"] || what == Pictures["av1"] ? "在微软应用商店装上对应的视频扩展后就能放。" : "";

    /// <summary>清晰度的叫法。电影画幅上下裁过，按宽来算；竖屏的反过来。</summary>
    public static string Sharpness(int width, int height)
    {
        int @long = Math.Max(width, height), @short = Math.Min(width, height);
        if (@short <= 0) return "";
        if (@long >= 3800) return "4K";
        foreach (var (edge, name) in new[] { (2500, 1440), (1900, 1080), (1270, 720) })
            if (@long >= edge || @short >= name) return $"{name}p";
        return $"{@short}p";
    }

    /// <summary>换一个视频时，每个后面跟的说明。</summary>
    public static string Facts(MvItem item) => string.Join(" · ", new[]
    {
        Sharpness(item.Width, item.Height), item.Container.ToUpperInvariant(), item.DurationMs > 0 ? Clock(item.DurationMs / 1000.0) : "",
    }.Where(x => x.Length > 0));

    public static string Clock(double seconds)
    {
        var t = TimeSpan.FromSeconds(double.IsFinite(seconds) ? Math.Max(0, seconds) : 0);
        return t.TotalHours >= 1 ? $"{(int)t.TotalHours}:{t.Minutes:00}:{t.Seconds:00}" : $"{t.Minutes}:{t.Seconds:00}";
    }
}
