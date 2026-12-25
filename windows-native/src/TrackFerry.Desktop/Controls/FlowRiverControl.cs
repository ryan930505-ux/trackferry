using System.Diagnostics;
using System.Numerics;
using Microsoft.Graphics.Canvas;
using Microsoft.Graphics.Canvas.Geometry;
using Microsoft.Graphics.Canvas.UI;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Design;
using TrackFerry.Desktop.Services;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace TrackFerry.Desktop.Controls;

/// <summary>
/// 流转页的连线（对应网页 River.tsx）：耳朵 → TrackFerry → 各家来源 → 接管 → 音箱。
/// 线和光用 Win2D 画，图标和文字是普通控件，坐标都来自 <see cref="FlowMap"/>。
/// 系统关掉动画时直接画走完的样子。
/// </summary>
public sealed class FlowRiverControl : UserControl
{
    private const float FishSize = 84, SpeakerSize = 60;

    private readonly AppServices _services = AppServices.Instance;
    private readonly CanvasControl _canvas = new() { IsHitTestVisible = false, ClearColor = Color.FromArgb(0, 0, 0, 0) };
    private readonly Canvas _labels = new();
    private readonly Image _fish = new() { Width = FishSize, Height = FishSize, Stretch = Stretch.Uniform, IsHitTestVisible = false };
    private readonly CompositeTransform _fishMove = new() { CenterX = FishSize / 2, CenterY = FishSize / 2 };
    private readonly FlowMotion _motion = new();
    private readonly List<CanvasGeometry> _beds = [];

    private CommandFlowRecord? _flow;
    private IReadOnlyList<string> _lanes = FlowLanes.For([], null);
    private IReadOnlyList<string> _enabled = [];
    private IReadOnlyList<string> _listening = [];
    private FlowMap? _map;
    private TrackFerryPalette _palette;
    private (bool Arrived, bool Landed) _labelled;
    private Vector2? _fishAt;
    private bool _animate = true, _rendering, _settled;
    private long _lastTick;
    private float _seconds;
    private FramePacer _pacer;

    public FlowRiverControl()
    {
        _palette = _services.ThemeManager.CurrentPalette;
        _fish.RenderTransform = _fishMove;
        var root = new Grid();
        root.Children.Add(_canvas);
        root.Children.Add(_labels);
        root.Children.Add(_fish);
        _fish.HorizontalAlignment = HorizontalAlignment.Left;
        _fish.VerticalAlignment = VerticalAlignment.Top;
        Content = root;
        IsTabStop = false;
        _canvas.Draw += OnDraw;
        _canvas.CreateResources += (_, _) => DropBeds();
        SizeChanged += (_, _) => Arrange();
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    public IReadOnlyList<string> EnabledSources { set { _enabled = value; Arrange(); } }
    public IReadOnlyList<string> Listening { set { _listening = value; Arrange(); } }

    /// <summary>换一条记录就从头走；同一条有了新进展就接着走。</summary>
    public void Show(CommandFlowRecord? flow)
    {
        var same = flow is not null && _flow is not null && (flow.Id == _flow.Id || flow.Replaces.Length > 0 && flow.Replaces == _flow.Id);
        _flow = flow;
        if (!same) _motion.Reset();
        _settled = false;
        Arrange();
    }

    public void Replay()
    {
        _motion.Reset();
        _settled = false;
        Arrange();
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        _animate = new UISettings().AnimationsEnabled;
        _services.ThemeManager.ThemeChanged += OnLookChanged;
        BrandAssets.BrandChanged += OnBrandChanged;
        SourceNames.CatalogChanged += OnBrandChanged;
        _fish.Source = BrandAssets.FishFull();
        _palette = _services.ThemeManager.CurrentPalette;
        Arrange();
        if (!_animate || _rendering) return;
        _rendering = true;
        _pacer.Reset();
        _lastTick = Stopwatch.GetTimestamp();
        CompositionTarget.Rendering += OnFrame;
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        _services.ThemeManager.ThemeChanged -= OnLookChanged;
        BrandAssets.BrandChanged -= OnBrandChanged;
        SourceNames.CatalogChanged -= OnBrandChanged;
        if (_rendering) CompositionTarget.Rendering -= OnFrame;
        _rendering = false;
        DropBeds();
    }

    private void OnLookChanged(object? sender, ThemePreset preset) => OnBrandChanged(sender, EventArgs.Empty);

    private void OnBrandChanged(object? sender, EventArgs e) => DispatcherQueue.TryEnqueue(() =>
    {
        if (!IsLoaded) return;
        _palette = _services.ThemeManager.CurrentPalette;
        _fish.Source = BrandAssets.FishFull();
        Arrange();
    });

    private void DropBeds()
    {
        foreach (var bed in _beds) bed.Dispose();
        _beds.Clear();
    }

    private int Hit => _flow is null ? -1 : _lanes.ToList().IndexOf(FlowLanes.HitOf(_flow));
    private bool Native => _flow?.Decision == "native";

    // ---------- 图标和文字 ----------

    private void Arrange()
    {
        var width = (float)ActualWidth;
        if (width < 200) return;
        _lanes = FlowLanes.For(_enabled, _flow);
        var tall = width < FlowMap.TallBelow;
        var height = tall ? 560f : Math.Max(340f, _lanes.Count * 58f);
        if (Math.Abs(Height - height) > .5 || double.IsNaN(Height)) Height = height;
        _map = new FlowMap(width, height, _lanes.Count);
        DropBeds();
        if (_flow is not null && !_animate) while (!_motion.Step(_flow, 1)) { }
        RenderLabels();
        PlaceFish(0);
        _canvas.Invalidate();
    }

    private TextBlock Words(string text, double size, Color color, bool strong = false, double maxWidth = 200) => new()
    {
        Text = text,
        FontSize = size,
        MaxWidth = maxWidth,
        TextTrimming = TextTrimming.CharacterEllipsis,
        TextWrapping = TextWrapping.NoWrap,
        Foreground = new SolidColorBrush(color),
        FontWeight = strong ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal
    };

    /// <summary>x、y 是相对该点的对齐：0 从这里开始，0.5 居中，1 到这里结束。</summary>
    private void Put(FrameworkElement element, Vector2 at, double x, double y)
    {
        element.Measure(new global::Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
        Canvas.SetLeft(element, at.X - element.DesiredSize.Width * x);
        Canvas.SetTop(element, at.Y - element.DesiredSize.Height * y);
        _labels.Children.Add(element);
    }

    private StackPanel Titled(string title, string note, double maxWidth, bool centered)
    {
        var panel = new StackPanel { MaxWidth = maxWidth };
        foreach (var line in note.Length > 0 ? new[] { Words(title, 13, _palette.Ink, true, maxWidth), Words(note, 12, _palette.Ink2, false, maxWidth) } : [Words(title, 13, _palette.Ink, true, maxWidth)])
        {
            if (centered) line.HorizontalAlignment = HorizontalAlignment.Center;
            panel.Children.Add(line);
        }
        return panel;
    }

    private void RenderLabels()
    {
        if (_map is not { } map) return;
        _labels.Children.Clear();
        _labelled = (_motion.Arrived, _motion.Landed);
        var flow = _flow;
        var progress = flow?.Progress ?? new FlowProgress();
        var hit = Hit;
        var side = (float)ActualWidth;

        var ear = flow is null
            ? (_listening.Count > 0 ? "正在听" : "没有在听", string.Join("、", _listening.Take(2)))
            : progress.Pushed ? (flow.Auto ? "自动接着放" : "手动点播", "") : (flow.DeviceName, progress.HeardMs > 0 ? $"{progress.HeardMs / 1000.0:0.0} 秒听到" : "");
        var mind = flow is not null && _motion.Arrived && progress.LookupMs > 0 ? $"{progress.LookupMs:N0} ms 想好" : "TrackFerry";
        if (map.Upright)
        {
            Put(Titled(ear.Item1, ear.Item2, side * .36, false), map.Ear + new Vector2(62, 0), 0, .5);
            Put(Titled(mind, "", side * .36, false), map.Mind + new Vector2(62, 0), 0, .5);
        }
        else
        {
            Put(Titled(ear.Item1, ear.Item2, side * .12, true), map.Ear + new Vector2(0, 26), .5, 0);
            Put(Titled(mind, "", side * .14, true), map.Mind + new Vector2(0, 46), .5, 0);
        }

        for (var i = 0; i < _lanes.Count; i++)
        {
            var key = _lanes[i];
            var here = i == hit && _motion.Arrived;
            var stage = flow?.Stages.FirstOrDefault(item => item.Asked && item.Key == key);
            var fade = _motion.Arrived && hit >= 0 && !here ? .55 : 1;
            var icon = new Border
            {
                CornerRadius = new CornerRadius(12),
                BorderThickness = new Thickness(2),
                BorderBrush = new SolidColorBrush(here ? Native ? _palette.Teal : _palette.Stone : stage?.Trouble == true ? _palette.Bad : Color.FromArgb(0, 0, 0, 0)),
                Opacity = fade,
                Child = new SourceBadgeControl(key, here ? flow?.MatchedOrigin : null, size: here ? 44 : 34)
            };
            AutomationProperties.SetAccessibilityView(icon, Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Raw);
            Put(icon, map.Lanes[i], .5, .5);

            var name = Words(here ? SourceNames.DisplayName(key, flow?.MatchedOrigin) is { Length: > 0 } shown ? shown : SourceNames.Of(key) : SourceNames.Of(key),
                13, stage?.Trouble == true && !here ? _palette.Bad : here ? _palette.Ink : _palette.Ink2, here,
                map.Upright ? Math.Max(52, side * .88 / _lanes.Count - 4) : FlowMap.WideRail - 10);
            name.Opacity = fade;
            if (map.Upright)
            {
                Put(name, map.Lanes[i] + new Vector2(0, FlowMap.Port + 4), .5, 0);
                continue;
            }
            Put(name, map.Lanes[i] + new Vector2(FlowMap.Port + 8, -2), 0, 1);
            var says = here && flow is not null && !Native ? flow.MatchedTitle : stage is null ? "" : stage.DurationMs > 0 ? $"{stage.DurationMs:N0} ms" : "";
            if (says.Length == 0) continue;
            var note = Words(says, 12, _palette.Ink3, false, FlowMap.WideRail - 10);
            note.Opacity = fade;
            Put(note, map.Lanes[i] + new Vector2(FlowMap.Port + 8, 3), 0, 0);
        }

        Put(new Border
        {
            CornerRadius = new CornerRadius(15),
            Background = new SolidColorBrush(_palette.SheetSolid),
            BorderBrush = new SolidColorBrush(_motion.Out >= 1 && !Native && flow is not null ? WithAlpha(_palette.Stone, .5f) : _palette.Line),
            BorderThickness = new Thickness(1),
            Padding = new Thickness(14, 5, 14, 5),
            Child = Words("接管", 13, _palette.Ink, true)
        }, map.Gate, .5, .5);

        var picture = _motion.Landed && flow is not null
            ? BrandAssets.CoverFor(progress.CoverUrl, flow.MatchedTitle, decodePixelWidth: 160)
            : BrandAssets.Speaker();
        Put(new Border
        {
            Width = SpeakerSize,
            Height = SpeakerSize,
            CornerRadius = new CornerRadius(SpeakerSize / 2),
            Background = new SolidColorBrush(_palette.SheetSolid),
            BorderBrush = new SolidColorBrush(_motion.Landed ? _palette.Stone : Native && _motion.Out >= 1 ? _palette.Teal : _palette.Line),
            BorderThickness = new Thickness(1.5),
            Child = new Image { Source = picture, Stretch = _motion.Landed ? Stretch.UniformToFill : Stretch.Uniform, Margin = new Thickness(_motion.Landed ? 0 : 12) }
        }, map.Speaker, .5, .5);
        var outcome = flow is null ? "" : Native ? "由小爱回答" : flow.Outcome;
        var speaker = Titled(flow?.DeviceName ?? "音箱", outcome, map.Upright ? side * .34 : side * .17, !map.Upright);
        if (map.Upright) Put(speaker, map.Speaker + new Vector2(SpeakerSize / 2 + 14, 0), 0, .5);
        else Put(speaker, map.Speaker + new Vector2(0, SpeakerSize / 2 + 14), .5, 0);

        AutomationProperties.SetName(this, flow is null ? "流转：还没有记录" : $"流转：{flow.SpokenText}，{SourceNames.Of(FlowLanes.HitOf(flow))}，{outcome}");
    }

    // ---------- 动画 ----------

    private void OnFrame(object? sender, object args)
    {
        var now = Stopwatch.GetTimestamp();
        var due = _pacer.Step(Stopwatch.GetElapsedTime(_lastTick, now).TotalSeconds, out var step, _settled ? FramePacer.CalmStep : FramePacer.MinStep);
        _lastTick = now;
        if (!due || XamlRoot?.IsHostVisible == false) return;
        var dt = (float)step;
        _seconds = (_seconds + dt) % 3600;
        if (_flow is not null)
        {
            _settled = _motion.Step(_flow, dt);
            if (_labelled != (_motion.Arrived, _motion.Landed)) RenderLabels();
        }
        else _settled = true;
        PlaceFish(dt);
        _canvas.Invalidate();
    }

    /// <summary>小鱼跟着这句话走，到了就停在音箱旁边。</summary>
    private void PlaceFish(float dt)
    {
        if (_map is not { } map) return;
        var hit = Hit;
        var want = map.Mind + new Vector2(MathF.Sin(_seconds * .45f) * 6, MathF.Cos(_seconds * .62f) * 5);
        if (_motion.Landed || Native && _motion.Out >= 1)
        {
            // 横着流时停在音箱上方，竖着流时停在不挡线的那一边
            var lift = map.Upright ? new Vector2(Native ? -64 : -70, 10) : new Vector2(0, -76);
            want = map.Speaker + lift + new Vector2(MathF.Sin(_seconds * .4f) * 7, MathF.Cos(_seconds * .5f) * 4);
        }
        else if (_motion.Trunk > 0) want = map.Trunk.At(_motion.Trunk * .9f);
        else if (hit >= 0 && _motion.Out > 0) want = map.Out[hit].At(_motion.Out * .8f);
        else if (hit >= 0 && _motion.Into > 0) want = map.Into[hit].At(_motion.Into * .8f);
        _fishAt = _fishAt is { } at && dt > 0 ? Vector2.Lerp(at, want, 1 - MathF.Exp(-dt * 4.6f)) : want;
        _fishMove.TranslateX = _fishAt.Value.X - FishSize / 2;
        _fishMove.TranslateY = _fishAt.Value.Y - FishSize / 2;
        _fishMove.Rotation = _animate ? MathF.Sin(_seconds * 1.5f) * 3 : 0;
    }

    // ---------- 画线 ----------

    private static Color WithAlpha(Color c, float alpha) => Color.FromArgb((byte)Math.Clamp(255 * alpha, 0, 255), c.R, c.G, c.B);

    private static readonly CanvasStrokeStyle Round = new() { StartCap = CanvasCapStyle.Round, EndCap = CanvasCapStyle.Round, LineJoin = CanvasLineJoin.Round };

    private static CanvasGeometry Trace(ICanvasResourceCreator device, FlowReach reach, float to)
    {
        using var path = new CanvasPathBuilder(device);
        path.BeginFigure(reach.Start);
        var steps = Math.Max(2, (int)(to * 60));
        for (var i = 1; i <= steps; i++) path.AddLine(reach.At(to * i / steps));
        path.EndFigure(CanvasFigureLoop.Open);
        return CanvasGeometry.CreatePath(path);
    }

    private void OnDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        if (_map is not { } map) return;
        var ds = args.DrawingSession;
        var pale = _palette.Teal;
        var reaches = map.Into.Concat(map.Out).Append(map.Hear).Append(map.Trunk).ToArray();
        if (_beds.Count == 0) _beds.AddRange(reaches.Select(reach => Trace(sender, reach, 1)));

        // 河床和两端的小口，水里慢慢漂着的微尘
        var bed = WithAlpha(pale, _palette.IsDark ? .2f : .32f);
        var dust = WithAlpha(pale, _palette.IsDark ? .42f : .52f);
        foreach (var line in _beds) ds.DrawGeometry(line, bed, 1.2f, Round);
        foreach (var reach in map.Into) ds.FillCircle(reach.End, 2, dust);
        foreach (var reach in map.Out) ds.FillCircle(reach.Start, 2, dust);
        // 没有事的时候整条河也在流
        foreach (var reach in reaches) Glints(ds, reach, 1, dust, _flow is null ? 26 : 10, _flow is null ? .045f : .028f, .016f, 1.3f);

        if (_flow is { } flow)
        {
            var hit = Hit;
            var color = Native ? pale : _palette.Stone;
            Lit(ds, sender, map.Hear, _motion.Hear, _palette.Stone);
            // 问过但没用上的来源也留一条淡线，出错的是红的
            for (var i = 0; i < _lanes.Count; i++)
            {
                if (i == hit || flow.Stages.FirstOrDefault(stage => stage.Asked && stage.Key == _lanes[i]) is not { } stage) continue;
                var f = flow.Progress?.Decided == false ? _motion.Hear : _motion.Into;
                if (f <= 0) continue;
                using var line = Trace(sender, map.Into[i], f);
                var shade = stage.Trouble ? _palette.Bad : pale;
                ds.DrawGeometry(line, WithAlpha(shade, .07f), 12, Round);
                ds.DrawGeometry(line, WithAlpha(shade, .42f), 1.3f, Round);
                Glints(ds, map.Into[i], f, WithAlpha(shade, .62f), 28, .07f, .02f, 1.5f);
            }
            if (hit >= 0)
            {
                Lit(ds, sender, map.Into[hit], _motion.Into, color);
                Lit(ds, sender, map.Out[hit], _motion.Out, color);
            }
            Lit(ds, sender, map.Trunk, _motion.Trunk, _palette.Stone);
        }

        // 想事情的水纹
        for (var i = 0; i < 2; i++)
        {
            var f = (_seconds * .2f + i / 2f) % 1;
            var radius = 16 + f * 46;
            ds.DrawEllipse(map.Mind + new Vector2(0, 14), radius, radius * .38f, WithAlpha(pale, .34f * (1 - f)), 1.2f);
        }

        // 耳朵：听到的那一下波纹更高，手动点播时保持平静
        var hearing = _flow is { Progress.Pushed: not true } && _motion.Hear is > 0 and < 1;
        var awake = _listening.Count > 0;
        for (var i = 0; i < 25; i++)
        {
            var z = (i - 12) / 12f;
            var v = .5f + .5f * MathF.Sin(_seconds * (hearing ? 6.4f : 1.4f) + i * 1.7f) * MathF.Sin(_seconds * (hearing ? 4.3f : .9f) + i * .83f);
            var half = ((hearing ? 5 + 24 * v : awake ? 3 + 8 * v : 3) * MathF.Exp(-z * z * 2.2f) + 1) / 2;
            var x = map.Ear.X + (i - 12) * 3.8f;
            ds.DrawLine(new Vector2(x, map.Ear.Y - half), new Vector2(x, map.Ear.Y + half),
                hearing ? _palette.Stone : WithAlpha(_palette.Ink, awake ? .74f : .34f), 1.8f, Round);
        }

        // 确认在响：音箱四周的声纹
        if (!_motion.Landed) return;
        const float inner = SpeakerSize / 2 + 5;
        for (var i = 0; i < 57; i++)
        {
            var v = MathF.Abs(MathF.Sin(_seconds * 1.8f + i * .61f) * MathF.Sin(_seconds * 1.1f + i * .27f) + .35f * MathF.Sin(_seconds * 3.1f + i * 1.3f));
            var (sin, cos) = MathF.SinCos(2 * MathF.PI * i / 57);
            var way = new Vector2(cos, sin);
            ds.DrawLine(map.Speaker + way * inner, map.Speaker + way * (inner + 2 + 7 * v), WithAlpha(_palette.Stone, .85f), 1.8f, Round);
        }
    }

    /// <summary>水里的碎光：顺着河道漂，各有各的快慢和偏离，每次画都从同样的种子算出来。</summary>
    private void Glints(CanvasDrawingSession ds, FlowReach reach, float to, Color color, int count, float pace, float dash, float width)
    {
        for (var i = 0; i < count; i++)
        {
            var x = (i * .618034f + .137f + _seconds * pace * (.6f + .8f * (i * .324718f % 1))) % 1;
            if (x > to) continue;
            var aside = (i * .754878f % 1 + i * .569840f % 1 - 1) * 1.1f + .3f * MathF.Sin(x * 9 + _seconds * .9f + i);
            var from = reach.At(x);
            var way = reach.At(Math.Min(to, x + dash)) - from;
            var length = way.Length();
            if (length < .5f) continue;
            var off = new Vector2(-way.Y, way.X) / length * (aside * 6);
            ds.DrawLine(from + off, from + way + off, color, width, Round);
        }
    }

    /// <summary>亮着的水：一层柔光、一根线，许多细碎的光顺流而下。</summary>
    private void Lit(CanvasDrawingSession ds, ICanvasResourceCreator device, FlowReach reach, float f, Color color)
    {
        if (f <= 0) return;
        using (var line = Trace(device, reach, f))
        {
            ds.DrawGeometry(line, WithAlpha(color, .11f), 15, Round);
            ds.DrawGeometry(line, WithAlpha(color, .75f), 1.6f, Round);
        }
        Glints(ds, reach, f, WithAlpha(color, .9f), 36, .11f, .026f, 1.7f);
    }
}
