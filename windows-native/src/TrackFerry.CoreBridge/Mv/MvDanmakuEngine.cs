using System.Text;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.CoreBridge.Mv;

/// <summary>当前窗口尺寸下热评弹幕的行数、速度、行高、顶距与最大宽度。</summary>
public readonly record struct MvDanmakuLayout(
    int Lanes,
    double Speed,
    double RowHeight,
    double RowStep,
    double Top,
    double MaxItemWidth,
    double FontSize,
    bool IsShort)
{
    public double LaneY(int lane) => Top + lane * RowStep;
}

/// <summary>一条正在画面上的弹幕。</summary>
public sealed record MvDanmakuItem(
    int Key,
    TrackComment Comment,
    int Lane,
    double Width,
    double Speed,
    double SpawnedAt,
    double Duration,
    bool ReducedMotion)
{
    public double ExpiresAt => SpawnedAt + Duration;
}

/// <summary>单次时间推进的结果：本拍新出的弹幕和已经走完退场的弹幕编号。</summary>
public readonly record struct MvDanmakuStep(
    IReadOnlyList<MvDanmakuItem> Spawned,
    IReadOnlyList<int> Expired);

/// <summary>
/// MV 横着看时的热评弹幕纯逻辑引擎：行数/速度/顶距换算、同行不重叠排轨、暂停冻结、
/// 关动效降级为原地淡入淡出（7 秒）。与具体 UI 框架无关，便于直接做单元测试。
/// </summary>
public sealed class MvDanmakuEngine
{
    public const double ThreeLaneMinHeight = 560.0;
    public const double ShortMaxHeight = 480.0;
    public const double NormalRowHeight = 34.0;
    public const double NormalRowStep = 42.0;
    public const double NormalTop = 72.0;
    public const double ShortRowHeight = 31.0;
    public const double ShortRowStep = 38.0;
    public const double ShortTop = 62.0;
    public const double ShortIdleTop = 12.0;
    public const double NormalFontSize = 14.5;
    public const double ShortFontSize = 13.5;

    public const double ScreenCrossSeconds = 15.0;
    public const double MinSpeed = 56.0;
    public const double MaxSpeed = 128.0;
    public const double SpawnIntervalSeconds = 3.2;
    public const double LaneGap = 72.0;
    public const double MaxChars = 26.0;
    public const double MaxWidthRatio = 0.62;
    public const double ReducedMotionStaySeconds = 7.0;

    private readonly List<MvDanmakuItem> _active = new();
    private IReadOnlyList<TrackComment> _comments = Array.Empty<TrackComment>();
    private bool _serverEnabled;
    private bool _switchEnabled = true;
    private bool _paused;
    private bool _reducedMotion;
    private double _width;
    private double _height;
    private bool _controlsVisible = true;
    private double _clock;
    private double _sinceLastSpawn = SpawnIntervalSeconds;
    private int _nextSeq;

    public IReadOnlyList<MvDanmakuItem> ActiveItems => _active;
    public double Clock => _clock;
    public bool SwitchEnabled => _switchEnabled;
    public bool ServerEnabled => _serverEnabled;
    public bool Paused => _paused;
    public bool ReducedMotion => _reducedMotion;
    public double ViewportWidth => _width;
    public double ViewportHeight => _height;
    public bool ControlsVisible => _controlsVisible;

    /// <summary>只有用户开关开着、服务端开着、这首歌确实有热评、且画面有尺寸时才显示。</summary>
    public bool ShouldDisplay => _switchEnabled && _serverEnabled && _comments.Count > 0 && _width > 0 && _height > 0;

    public MvDanmakuLayout Layout => ComputeLayout(_width, _height, _controlsVisible);

    public static int ComputeLanes(double height) => height >= ThreeLaneMinHeight ? 3 : 2;

    public static double ComputeSpeed(double width) => Math.Clamp(width / ScreenCrossSeconds, MinSpeed, MaxSpeed);

    public static bool IsShortScreen(double height) => height <= ShortMaxHeight;

    public static double ComputeTop(double height, bool controlsVisible) =>
        IsShortScreen(height) ? (controlsVisible ? ShortTop : ShortIdleTop) : NormalTop;

    public static MvDanmakuLayout ComputeLayout(double width, double height, bool controlsVisible)
    {
        var isShort = IsShortScreen(height);
        var fontSize = isShort ? ShortFontSize : NormalFontSize;
        var maxItemWidth = width > 0 ? Math.Min(MaxChars * fontSize, width * MaxWidthRatio) : 0;
        return new MvDanmakuLayout(
            Lanes: ComputeLanes(height),
            Speed: ComputeSpeed(width),
            RowHeight: isShort ? ShortRowHeight : NormalRowHeight,
            RowStep: isShort ? ShortRowStep : NormalRowStep,
            Top: ComputeTop(height, controlsVisible),
            MaxItemWidth: maxItemWidth,
            FontSize: fontSize,
            IsShort: isShort);
    }

    /// <summary>把热评压成一行弹幕文字：换行和连续空白合并成单个空格。</summary>
    public static string SingleLineText(string content)
    {
        if (string.IsNullOrWhiteSpace(content)) return string.Empty;
        var sb = new StringBuilder(content.Length);
        var pendingSpace = false;
        foreach (var ch in content)
        {
            if (char.IsWhiteSpace(ch))
            {
                if (sb.Length > 0) pendingSpace = true;
            }
            else
            {
                if (pendingSpace)
                {
                    sb.Append(' ');
                    pendingSpace = false;
                }
                sb.Append(ch);
            }
        }
        return sb.ToString();
    }

    /// <summary>按文字和点赞数估算弹幕宽度（纯逻辑测试或未测量时的兜底），不会超过上限。</summary>
    public static double EstimateItemWidth(TrackComment comment, MvDanmakuLayout layout)
    {
        var text = SingleLineText(comment.Content);
        double textW = 0;
        foreach (var rune in text.EnumerateRunes())
        {
            textW += rune.Value > 0xFF ? layout.FontSize : layout.FontSize * 0.56;
        }
        var likesW = comment.Likes > 0 ? 10 + 14 + HotCommentsStore.FormatLikes(comment.Likes).Length * 7.5 : 0;
        var padding = layout.IsShort ? 24.0 : 28.0;
        var raw = Math.Max(layout.RowHeight, textW + likesW + padding);
        return layout.MaxItemWidth > 0 ? Math.Min(raw, layout.MaxItemWidth) : raw;
    }

    /// <summary>点开一条弹幕时，计算展开卡片的水平位置，确保左右不超出画面。</summary>
    public static double ComputeOpenCardX(double anchorX, double viewportWidth, double cardWidth, bool isShort)
    {
        var edge = isShort ? 16.0 : 22.0;
        var maxLeft = Math.Max(edge, viewportWidth - cardWidth - edge);
        return Math.Clamp(anchorX, edge, maxLeft);
    }

    public void SetComments(IReadOnlyList<TrackComment> comments, bool serverEnabled)
    {
        _serverEnabled = serverEnabled;
        _comments = serverEnabled && comments.Count > 0 ? HotCommentsStore.OrderForDisplay(comments) : Array.Empty<TrackComment>();
        Reset();
    }

    public void SetSnapshot(HotCommentsSnapshot? snapshot)
    {
        if (snapshot is null || !snapshot.HasComments)
        {
            _serverEnabled = snapshot?.ServerEnabled ?? false;
            _comments = Array.Empty<TrackComment>();
            Reset();
            return;
        }
        _serverEnabled = true;
        _comments = snapshot.Items;
        Reset();
    }

    public bool SetSwitchEnabled(bool enabled)
    {
        if (_switchEnabled == enabled) return false;
        _switchEnabled = enabled;
        if (!enabled) Reset();
        return true;
    }

    public void SetPaused(bool paused) => _paused = paused;

    /// <summary>切换系统「减弱动画」状态；切换后清空在屏条目按新模式重新出。</summary>
    public bool SetReducedMotion(bool reducedMotion)
    {
        if (_reducedMotion == reducedMotion) return false;
        _reducedMotion = reducedMotion;
        Reset();
        return true;
    }

    /// <summary>
    /// 更新画面尺寸或控件显隐。宽高变了会清空在屏条目重新计算路程（返回 true），但不重置出条间隔；
    /// 只有控件收起/展开时保留在屏条目，只更新行顶距（返回 false）。
    /// </summary>
    public bool SetViewport(double width, double height, bool controlsVisible)
    {
        width = Math.Max(0, width);
        height = Math.Max(0, height);
        var resized = Math.Abs(_width - width) > 1.0 || Math.Abs(_height - height) > 1.0;
        _width = width;
        _height = height;
        _controlsVisible = controlsVisible;
        if (resized)
        {
            _active.Clear();
            return true;
        }
        return false;
    }

    public void Reset()
    {
        _active.Clear();
        _sinceLastSpawn = SpawnIntervalSeconds;
    }

    /// <summary>某条弹幕当前所在的水平 X 坐标（左边缘）。</summary>
    public double PositionX(MvDanmakuItem item)
    {
        if (item.ReducedMotion)
        {
            var edge = Layout.IsShort ? 16.0 : 22.0;
            var raw = _width * (0.08 + 0.30 * item.Lane);
            return Math.Clamp(raw, edge, Math.Max(edge, _width - item.Width - edge));
        }
        var elapsed = Math.Clamp(_clock - item.SpawnedAt, 0, item.Duration);
        return _width - elapsed * item.Speed;
    }

    /// <summary>关动效原地淡入淡出时，当前时刻对应的透明度（0→1→1→0）。</summary>
    public double ReducedMotionOpacity(MvDanmakuItem item)
    {
        if (!item.ReducedMotion || item.Duration <= 0) return 1.0;
        var p = Math.Clamp((_clock - item.SpawnedAt) / item.Duration, 0.0, 1.0);
        if (p < 0.10) return p / 0.10;
        if (p <= 0.88) return 1.0;
        return Math.Max(0.0, (1.0 - p) / 0.12);
    }

    /// <summary>还剩多少秒走完/淡完。</summary>
    public double RemainingSeconds(MvDanmakuItem item) => Math.Max(0.0, item.ExpiresAt - _clock);

    /// <summary>按当前（含可选帧内增量时间）坐标命中检测一条在屏弹幕，用于移动中悬停与单击/触屏点开。</summary>
    public MvDanmakuItem? HitTest(double x, double y, double extraElapsedSeconds = 0)
    {
        if (!ShouldDisplay || _active.Count == 0) return null;
        var layout = Layout;
        var dt = _paused || !double.IsFinite(extraElapsedSeconds) ? 0.0 : Math.Max(0.0, extraElapsedSeconds);
        const double verticalPad = 3.0;

        for (var i = _active.Count - 1; i >= 0; i--)
        {
            var item = _active[i];
            var top = layout.LaneY(item.Lane);
            if (y < top - verticalPad || y > top + layout.RowHeight + verticalPad) continue;

            double left;
            if (item.ReducedMotion)
            {
                if (_clock + dt >= item.ExpiresAt) continue;
                left = PositionX(item);
            }
            else
            {
                var elapsed = _clock + dt - item.SpawnedAt;
                if (elapsed < 0 || elapsed >= item.Duration) continue;
                left = _width - elapsed * item.Speed;
            }

            if (x >= left && x <= left + item.Width) return item;
        }
        return null;
    }

    /// <summary>判断某一行现在能否发新弹幕，保证同行不会追尾重叠且间隔至少 72px。</summary>
    public bool IsLaneFree(int lane)
    {
        MvDanmakuItem? last = null;
        for (var i = _active.Count - 1; i >= 0; i--)
        {
            if (_active[i].Lane == lane)
            {
                last = _active[i];
                break;
            }
        }
        if (last is null) return true;
        if (_reducedMotion) return false;
        var traveled = (_clock - last.SpawnedAt) * last.Speed;
        return traveled >= last.Width + LaneGap;
    }

    /// <summary>
    /// 推进虚拟时钟（秒）。暂停或不应显示时原样不动；
    /// 否则清理已走完的条目，并在满足 3.2 秒节流且有空行时发出新弹幕。
    /// </summary>
    public MvDanmakuStep Step(double deltaSeconds, Func<TrackComment, MvDanmakuLayout, double>? measureWidth = null)
    {
        if (!ShouldDisplay)
        {
            if (_active.Count == 0) return new(Array.Empty<MvDanmakuItem>(), Array.Empty<int>());
            var cleared = _active.Select(x => x.Key).ToList();
            Reset();
            return new(Array.Empty<MvDanmakuItem>(), cleared);
        }

        if (_paused || deltaSeconds < 0 || !double.IsFinite(deltaSeconds))
        {
            return new(Array.Empty<MvDanmakuItem>(), Array.Empty<int>());
        }

        _clock += deltaSeconds;
        _sinceLastSpawn += deltaSeconds;

        List<int>? expired = null;
        for (var i = _active.Count - 1; i >= 0; i--)
        {
            if (_clock >= _active[i].ExpiresAt)
            {
                expired ??= new List<int>();
                expired.Add(_active[i].Key);
                _active.RemoveAt(i);
            }
        }

        List<MvDanmakuItem>? spawned = null;
        if (_sinceLastSpawn >= SpawnIntervalSeconds)
        {
            var layout = Layout;
            var pickedLane = -1;
            for (var offset = 0; offset < layout.Lanes; offset++)
            {
                var candidate = (_nextSeq + offset) % layout.Lanes;
                if (IsLaneFree(candidate))
                {
                    pickedLane = candidate;
                    break;
                }
            }

            if (pickedLane >= 0)
            {
                var comment = _comments[_nextSeq % _comments.Count];
                var measured = measureWidth is not null
                    ? measureWidth(comment, layout)
                    : EstimateItemWidth(comment, layout);
                var width = layout.MaxItemWidth > 0
                    ? Math.Clamp(measured, 1.0, layout.MaxItemWidth)
                    : Math.Max(1.0, measured);
                var duration = _reducedMotion
                    ? ReducedMotionStaySeconds
                    : (_width + width) / layout.Speed;
                var item = new MvDanmakuItem(
                    Key: _nextSeq,
                    Comment: comment,
                    Lane: pickedLane,
                    Width: width,
                    Speed: layout.Speed,
                    SpawnedAt: _clock,
                    Duration: duration,
                    ReducedMotion: _reducedMotion);
                _nextSeq++;
                _sinceLastSpawn = 0;
                _active.Add(item);
                spawned = [item];
            }
        }

        return new MvDanmakuStep(
            spawned ?? (IReadOnlyList<MvDanmakuItem>)Array.Empty<MvDanmakuItem>(),
            expired ?? (IReadOnlyList<int>)Array.Empty<int>());
    }
}
