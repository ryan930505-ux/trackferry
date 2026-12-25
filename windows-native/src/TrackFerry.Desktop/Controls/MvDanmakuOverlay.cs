using System.Diagnostics;
using System.Numerics;
using Microsoft.UI.Composition;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using Windows.Foundation;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace TrackFerry.Desktop.Controls;

/// <summary>
/// MV 横着看时的轻量热评弹幕层：
/// - 排轨、速度、行数、顶距、暂停与关动效降级全部交给 <see cref="MvDanmakuEngine"/>
/// - 每条弹幕只建一次控件，水平平移、顶距过渡与原地淡入淡出均走 WinUI 3 <see cref="UIElement.StartAnimation"/> Composition 动画，不做每帧布局
/// - 悬停与单击/触屏通过引擎实时坐标 <see cref="MvDanmakuEngine.HitTest"/> 精准命中，不依赖 XAML 静态布局框
/// - 点开一条时全部暂停，原地弹出完整热评卡片，点「全部热评」复用外面的热评抽屉
/// </summary>
public sealed class MvDanmakuOverlay : UserControl
{
    private sealed class PillSlot
    {
        public required MvDanmakuItem Item { get; init; }
        public required Border Element { get; init; }
        public double CurrentY { get; set; }
        public ScalarKeyFrameAnimation? XAnim { get; set; }
        public ScalarKeyFrameAnimation? YAnim { get; set; }
        public ScalarKeyFrameAnimation? OpacityAnim { get; set; }
    }

    private static readonly TimeSpan TickInterval = TimeSpan.FromMilliseconds(200);
    private static readonly Color PillBg = Color.FromArgb(97, 9, 15, 18);
    private static readonly Color PillHoverBg = Color.FromArgb(153, 9, 15, 18);
    private static readonly Color PillInk = Color.FromArgb(242, 246, 243, 236);
    private static readonly Color PillMuted = Color.FromArgb(158, 246, 243, 236);
    private static readonly Color HeartColor = Color.FromArgb(255, 236, 106, 92);
    private static readonly Color LitBg = Color.FromArgb(248, 247, 243, 234);
    private static readonly Color LitRim = Color.FromArgb(140, 246, 243, 236);
    private static readonly Color LitInk = Color.FromArgb(255, 18, 26, 29);
    private static readonly Color LitInk2 = Color.FromArgb(158, 18, 26, 29);
    private static readonly Color LitBtnBg = Color.FromArgb(255, 17, 24, 27);
    private static readonly Color LitBtnInk = Color.FromArgb(255, 246, 243, 236);

    private readonly MvDanmakuEngine _engine = new();
    private readonly DispatcherTimer _timer = new() { Interval = TickInterval };
    private readonly UISettings _ui = new();
    private readonly Dictionary<int, PillSlot> _slots = new();

    private readonly Grid _root = new() { Background = null };
    private readonly Canvas _laneCanvas = new() { Background = null, IsHitTestVisible = false };
    private readonly Border _cardDismiss = new() { Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), Visibility = Visibility.Collapsed };
    private readonly Canvas _cardCanvas = new() { Background = null };
    private readonly RectangleGeometry _clip = new();

    private Compositor? _compositor;
    private HotCommentsSnapshot? _snapshot;
    private int? _hoveredKey;
    private int? _openKey;
    private long _lastTick;
    private bool _externalPaused;
    private bool _highContrast;

    /// <summary>点开卡片里的「全部热评」按钮，传入对应评论 Id。</summary>
    public event Action<string>? OpenAllRequested;

    /// <summary>点开或收起单条弹幕卡片时通知外层（展开期间禁止控件自动淡出）。</summary>
    public event Action<bool>? CardOpenChanged;

    public bool HasOpenCard => _openKey.HasValue;

    public MvDanmakuOverlay()
    {
        IsTabStop = false;
        HorizontalAlignment = HorizontalAlignment.Stretch;
        VerticalAlignment = VerticalAlignment.Stretch;
        AutomationProperties.SetName(this, "网易云热评弹幕");

        _root.Clip = _clip;
        _root.Children.Add(_laneCanvas);
        _root.Children.Add(_cardDismiss);
        _root.Children.Add(_cardCanvas);
        Content = _root;

        _cardDismiss.PointerPressed += (_, e) =>
        {
            e.Handled = true;
            CloseOpenCard();
        };
        _cardDismiss.Tapped += (_, e) =>
        {
            e.Handled = true;
            CloseOpenCard();
        };

        _timer.Tick += OnTick;
        SizeChanged += OnSizeChanged;
        Loaded += (_, _) =>
        {
            _compositor = ElementCompositionPreview.GetElementVisual(this).Compositor;
            _lastTick = Stopwatch.GetTimestamp();
            SyncRunning();
        };
        Unloaded += (_, _) => StopAndClear();
    }

    public void SetSnapshot(HotCommentsSnapshot? snapshot)
    {
        _snapshot = snapshot;
        ClearVisuals();
        _engine.SetSnapshot(snapshot);
        SyncRunning();
    }

    public void SetSwitchEnabled(bool enabled)
    {
        if (!_engine.SetSwitchEnabled(enabled)) return;
        if (!enabled) ClearVisuals();
        SyncRunning();
    }

    public void SetControlsVisible(bool visible)
    {
        if (_engine.ControlsVisible == visible) return;
        var prevTop = _engine.Layout.Top;
        var resized = _engine.SetViewport(ActualWidth, ActualHeight, visible);
        if (resized)
        {
            ClearVisuals();
            SyncRunning();
            return;
        }
        var nextTop = _engine.Layout.Top;
        if (Math.Abs(nextTop - prevTop) > 0.5)
        {
            UpdateLanePositions(animate: !_engine.ReducedMotion);
        }
    }

    public void SetReducedMotion(bool reducedMotion)
    {
        if (!_engine.SetReducedMotion(reducedMotion)) return;
        ClearVisuals();
        SyncRunning();
    }

    public void SetHighContrast(bool highContrast)
    {
        if (_highContrast == highContrast) return;
        _highContrast = highContrast;
        ClearVisuals();
        _engine.Reset();
        SyncRunning();
    }

    public void SetExternalPaused(bool paused)
    {
        if (_externalPaused == paused) return;
        _externalPaused = paused;
        SyncPausedState();
    }

    /// <summary>由外层在鼠标移动时通知：命中有弹幕就高亮并冻结，移开后恢复。</summary>
    public void OnHostPointerMoved(Point point)
    {
        if (_openKey.HasValue || !IsLoaded || !_engine.ShouldDisplay) return;
        var hit = _engine.HitTest(point.X, point.Y, CurrentFrameExtraSeconds());
        SetHoveredKey(hit?.Key);
    }

    /// <summary>鼠标移出 MV 区域时清掉悬停态，避免弹幕一直停着。</summary>
    public void ClearHover() => SetHoveredKey(null);

    /// <summary>单击或触屏点在画面上时先问弹幕层：点到弹幕则展开卡片并返回 true，不触发暂停。</summary>
    public bool TryTapAt(Point point)
    {
        if (_openKey.HasValue)
        {
            CloseOpenCard();
            return true;
        }
        if (!IsLoaded || !_engine.ShouldDisplay) return false;
        var hit = _engine.HitTest(point.X, point.Y, CurrentFrameExtraSeconds());
        if (hit is null || !_slots.TryGetValue(hit.Key, out var slot)) return false;
        OpenCardFor(slot);
        return true;
    }

    /// <summary>判断某坐标当前是否落在弹幕上（双击时用来避免误触全屏）。</summary>
    public bool HitTestAt(Point point) =>
        _openKey.HasValue || (IsLoaded && _engine.ShouldDisplay && _engine.HitTest(point.X, point.Y, CurrentFrameExtraSeconds()) is not null);

    /// <summary>收起点开的那条热评卡片；如果确实收起了一张返回 true（给 Esc 先消费）。</summary>
    public bool CloseOpenCard()
    {
        if (_openKey is null) return false;
        var key = _openKey.Value;
        _openKey = null;
        SetHoveredKey(null, syncPause: false);
        _cardCanvas.Children.Clear();
        _cardDismiss.Visibility = Visibility.Collapsed;

        foreach (var (slotKey, slot) in _slots)
        {
            if (slotKey == key) slot.Element.Visibility = Visibility.Visible;
            slot.Element.Opacity = slot.Item.ReducedMotion ? _engine.ReducedMotionOpacity(slot.Item) : 1.0;
        }

        CardOpenChanged?.Invoke(false);
        SyncPausedState();
        return true;
    }

    public void StopAndClear()
    {
        _timer.Stop();
        ClearVisuals();
        _engine.Reset();
    }

    private double CurrentFrameExtraSeconds() =>
        EffectivePaused ? 0.0 : Math.Clamp(Stopwatch.GetElapsedTime(_lastTick, Stopwatch.GetTimestamp()).TotalSeconds, 0, 0.25);

    private void SetHoveredKey(int? nextKey, bool syncPause = true)
    {
        if (_hoveredKey == nextKey) return;
        if (_hoveredKey is int prev && _slots.TryGetValue(prev, out var prevSlot) && prevSlot.Element.Tag is ValueTuple<Color, Color> prevColors)
        {
            prevSlot.Element.Background = new SolidColorBrush(prevColors.Item1);
        }
        _hoveredKey = nextKey;
        if (nextKey is int cur && _slots.TryGetValue(cur, out var curSlot) && curSlot.Element.Tag is ValueTuple<Color, Color> curColors)
        {
            curSlot.Element.Background = new SolidColorBrush(curColors.Item2);
        }
        if (syncPause) SyncPausedState();
    }

    private void OnSizeChanged(object sender, SizeChangedEventArgs e)
    {
        var w = Math.Max(0, e.NewSize.Width);
        var h = Math.Max(0, e.NewSize.Height);
        _clip.Rect = new Rect(0, 0, w, h);
        var resized = _engine.SetViewport(w, h, _engine.ControlsVisible);
        if (resized)
        {
            ClearVisuals();
        }
        SyncRunning();
    }

    private bool EffectivePaused => _externalPaused || _hoveredKey.HasValue || _openKey.HasValue;

    private void SyncRunning()
    {
        if (!IsLoaded || !_engine.ShouldDisplay)
        {
            _timer.Stop();
            if (_slots.Count > 0 || _openKey.HasValue) ClearVisuals();
            return;
        }
        SyncPausedState();
        if (!EffectivePaused)
        {
            // 首条马上出来，不用干等 3.2 秒
            AdvanceEngine(0);
        }
    }

    private void SyncPausedState()
    {
        var paused = EffectivePaused;
        var wasPaused = _engine.Paused;
        _engine.SetPaused(paused);

        if (!IsLoaded || !_engine.ShouldDisplay)
        {
            _timer.Stop();
            return;
        }

        if (paused)
        {
            if (!wasPaused)
            {
                var now = Stopwatch.GetTimestamp();
                var dt = Math.Clamp(Stopwatch.GetElapsedTime(_lastTick, now).TotalSeconds, 0, 0.25);
                _engine.SetPaused(false);
                AdvanceEngine(dt);
                _engine.SetPaused(true);
            }
            _timer.Stop();
            FreezeAllAnimations();
        }
        else
        {
            _lastTick = Stopwatch.GetTimestamp();
            ResumeAllAnimations();
            if (!_timer.IsEnabled) _timer.Start();
        }
    }

    private void OnTick(object? sender, object e)
    {
        if (!IsLoaded || !_engine.ShouldDisplay || EffectivePaused)
        {
            _timer.Stop();
            return;
        }
        var now = Stopwatch.GetTimestamp();
        var dt = Math.Clamp(Stopwatch.GetElapsedTime(_lastTick, now).TotalSeconds, 0, 0.5);
        _lastTick = now;
        AdvanceEngine(dt);
    }

    private void AdvanceEngine(double dt)
    {
        Border? pendingPill = null;
        TrackComment? pendingComment = null;

        var step = _engine.Step(dt, (comment, layout) =>
        {
            pendingComment = comment;
            pendingPill = CreatePillElement(comment, layout);
            pendingPill.Measure(new Size(layout.MaxItemWidth, layout.RowHeight));
            var measured = pendingPill.DesiredSize.Width;
            return measured > 1 ? Math.Min(measured, layout.MaxItemWidth) : MvDanmakuEngine.EstimateItemWidth(comment, layout);
        });

        foreach (var expiredKey in step.Expired)
        {
            RemoveSlot(expiredKey);
        }

        foreach (var item in step.Spawned)
        {
            var pill = pendingPill is not null && ReferenceEquals(pendingComment, item.Comment)
                ? pendingPill
                : CreatePillElement(item.Comment, _engine.Layout);
            pendingPill = null;
            AttachSlot(item, pill);
        }
    }

    private Border CreatePillElement(TrackComment comment, MvDanmakuLayout layout)
    {
        var single = MvDanmakuEngine.SingleLineText(comment.Content);
        var high = _highContrast;
        var bg = high ? _ui.UIElementColor(UIElementType.Window) : PillBg;
        var hoverBg = high ? _ui.UIElementColor(UIElementType.Highlight) : PillHoverBg;
        var ink = high ? _ui.UIElementColor(UIElementType.WindowText) : PillInk;
        var muted = high ? _ui.UIElementColor(UIElementType.WindowText) : PillMuted;
        var heart = high ? _ui.UIElementColor(UIElementType.Highlight) : HeartColor;

        var row = new Grid { ColumnSpacing = 10, VerticalAlignment = VerticalAlignment.Center };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var body = new TextBlock
        {
            Text = single,
            FontSize = layout.FontSize,
            Foreground = new SolidColorBrush(ink),
            TextWrapping = TextWrapping.NoWrap,
            TextTrimming = TextTrimming.CharacterEllipsis,
            MaxLines = 1,
            VerticalAlignment = VerticalAlignment.Center,
        };
        row.Children.Add(body);

        if (comment.Likes > 0)
        {
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var likes = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                Spacing = 4,
                VerticalAlignment = VerticalAlignment.Center,
            };
            likes.Children.Add(new FontIcon
            {
                Glyph = "\uEB52",
                FontSize = 10,
                Foreground = new SolidColorBrush(heart),
                VerticalAlignment = VerticalAlignment.Center,
            });
            likes.Children.Add(new TextBlock
            {
                Text = HotCommentsStore.FormatLikes(comment.Likes),
                FontSize = 12,
                Foreground = new SolidColorBrush(muted),
                VerticalAlignment = VerticalAlignment.Center,
            });
            Grid.SetColumn(likes, 1);
            row.Children.Add(likes);
        }

        var radius = layout.RowHeight / 2.0;
        var tail = layout.IsShort ? 5.0 : 6.0;
        var padH = layout.IsShort ? 12.0 : 14.0;
        var pill = new Border
        {
            Height = layout.RowHeight,
            MaxWidth = layout.MaxItemWidth,
            Padding = new Thickness(padH, 0, padH, 0),
            CornerRadius = new CornerRadius(radius, radius, radius, tail),
            Background = new SolidColorBrush(bg),
            BorderBrush = high ? new SolidColorBrush(_ui.UIElementColor(UIElementType.WindowText)) : null,
            BorderThickness = high ? new Thickness(1) : new Thickness(0),
            Child = row,
        };
        AutomationProperties.SetName(pill, $"{AuthorOf(comment)}：{single}");
        pill.Tag = (bg, hoverBg);
        return pill;
    }

    private void AttachSlot(MvDanmakuItem item, Border pill)
    {
        var y = _engine.Layout.LaneY(item.Lane);
        var startX = _engine.PositionX(item);

        Canvas.SetLeft(pill, 0);
        Canvas.SetTop(pill, 0);
        pill.Translation = new Vector3((float)startX, (float)y, 0f);
        if (item.ReducedMotion) pill.Opacity = 0;

        var slot = new PillSlot { Item = item, Element = pill, CurrentY = y };
        _slots[item.Key] = slot;
        _laneCanvas.Children.Add(pill);

        if (!EffectivePaused)
        {
            StartSlotAnimation(slot);
        }
    }

    private Compositor GetCompositor() =>
        _compositor ??= ElementCompositionPreview.GetElementVisual(this).Compositor;

    private void StartSlotAnimation(PillSlot slot)
    {
        var item = slot.Item;
        var remaining = _engine.RemainingSeconds(item);
        if (remaining <= 0.01) return;
        var compositor = GetCompositor();

        if (item.ReducedMotion)
        {
            StopOpacityAnimation(slot);
            var x = (float)_engine.PositionX(item);
            slot.Element.Translation = new Vector3(x, (float)slot.CurrentY, 0f);
            var elapsed = Math.Clamp(_engine.Clock - item.SpawnedAt, 0, item.Duration);
            var startNorm = item.Duration > 0 ? elapsed / item.Duration : 0;
            var currentOpacity = (float)_engine.ReducedMotionOpacity(item);
            slot.Element.Opacity = currentOpacity;

            var anim = compositor.CreateScalarKeyFrameAnimation();
            anim.Target = "Opacity";
            anim.InsertKeyFrame(0f, currentOpacity);
            if (startNorm < 0.10)
            {
                var k1 = (float)((0.10 - startNorm) / (1.0 - startNorm));
                anim.InsertKeyFrame(Math.Clamp(k1, 0.01f, 0.98f), 1f);
            }
            if (startNorm < 0.88)
            {
                var k2 = (float)((0.88 - startNorm) / (1.0 - startNorm));
                anim.InsertKeyFrame(Math.Clamp(k2, 0.02f, 0.99f), 1f);
            }
            anim.InsertKeyFrame(1f, 0f);
            anim.Duration = TimeSpan.FromSeconds(remaining);
            slot.OpacityAnim = anim;
            slot.Element.StartAnimation(anim);
        }
        else
        {
            StopXAnimation(slot);
            var fromX = (float)_engine.PositionX(item);
            var toX = (float)(-item.Width);
            slot.Element.Translation = new Vector3(fromX, (float)slot.CurrentY, 0f);

            var anim = compositor.CreateScalarKeyFrameAnimation();
            anim.Target = "Translation.X";
            var linear = compositor.CreateLinearEasingFunction();
            anim.InsertKeyFrame(0f, fromX);
            anim.InsertKeyFrame(1f, toX, linear);
            anim.Duration = TimeSpan.FromSeconds(remaining);
            slot.XAnim = anim;
            slot.Element.StartAnimation(anim);
        }
    }

    private void FreezeAllAnimations()
    {
        foreach (var (key, slot) in _slots)
        {
            if (slot.Item.ReducedMotion)
            {
                StopOpacityAnimation(slot);
                if (!_openKey.HasValue) slot.Element.Opacity = _engine.ReducedMotionOpacity(slot.Item);
            }
            else
            {
                StopXAnimation(slot);
                var x = (float)_engine.PositionX(slot.Item);
                slot.Element.Translation = new Vector3(x, (float)slot.CurrentY, 0f);
            }
            if (_openKey.HasValue && key != _openKey.Value)
            {
                slot.Element.Opacity = 0.35;
            }
        }
    }

    private void ResumeAllAnimations()
    {
        foreach (var slot in _slots.Values)
        {
            if (!slot.Item.ReducedMotion) slot.Element.Opacity = 1.0;
            StartSlotAnimation(slot);
        }
    }

    private void UpdateLanePositions(bool animate)
    {
        var layout = _engine.Layout;
        foreach (var slot in _slots.Values)
        {
            var nextY = layout.LaneY(slot.Item.Lane);
            if (Math.Abs(nextY - slot.CurrentY) < 0.5) continue;
            var prevY = slot.CurrentY;
            slot.CurrentY = nextY;
            StopYAnimation(slot);

            if (!animate)
            {
                var x = (float)_engine.PositionX(slot.Item);
                slot.Element.Translation = new Vector3(x, (float)nextY, 0f);
            }
            else
            {
                var compositor = GetCompositor();
                var anim = compositor.CreateScalarKeyFrameAnimation();
                anim.Target = "Translation.Y";
                var ease = compositor.CreateCubicBezierEasingFunction(new Vector2(0.16f, 1f), new Vector2(0.3f, 1f));
                anim.InsertKeyFrame(0f, (float)prevY);
                anim.InsertKeyFrame(1f, (float)nextY, ease);
                anim.Duration = TimeSpan.FromMilliseconds(350);
                slot.YAnim = anim;
                slot.Element.StartAnimation(anim);
            }
        }
    }

    private void OpenCardFor(PillSlot slot)
    {
        if (_openKey == slot.Item.Key)
        {
            CloseOpenCard();
            return;
        }
        if (_openKey.HasValue) CloseOpenCard();

        _openKey = slot.Item.Key;
        SetHoveredKey(null, syncPause: false);
        SyncPausedState();

        foreach (var (key, other) in _slots)
        {
            if (key == slot.Item.Key)
            {
                other.Element.Visibility = Visibility.Collapsed;
            }
            else
            {
                other.Element.Opacity = 0.35;
            }
        }

        var comment = slot.Item.Comment;
        var layout = _engine.Layout;
        var maxCardW = Math.Max(220, Math.Min(360, ActualWidth - 32));
        var maxBodyH = Math.Max(90, ActualHeight * 0.42);
        var high = _highContrast;

        var cardBg = high ? _ui.UIElementColor(UIElementType.Window) : LitBg;
        var cardRim = high ? _ui.UIElementColor(UIElementType.WindowText) : LitRim;
        var cardInk = high ? _ui.UIElementColor(UIElementType.WindowText) : LitInk;
        var cardInk2 = high ? _ui.UIElementColor(UIElementType.WindowText) : LitInk2;
        var heart = high ? _ui.UIElementColor(UIElementType.Highlight) : HeartColor;
        var btnBg = high ? _ui.UIElementColor(UIElementType.Highlight) : LitBtnBg;
        var btnInk = high ? _ui.UIElementColor(UIElementType.HighlightText) : LitBtnInk;

        var bodyScroll = new ScrollViewer
        {
            MaxHeight = maxBodyH,
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            Content = new TextBlock
            {
                Text = comment.Content,
                FontSize = 15,
                LineHeight = 25,
                TextWrapping = TextWrapping.Wrap,
                Foreground = new SolidColorBrush(cardInk),
            },
        };

        var meta = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        meta.Children.Add(new TextBlock
        {
            Text = AuthorOf(comment),
            FontSize = 12,
            FontWeight = FontWeights.SemiBold,
            Foreground = new SolidColorBrush(cardInk),
            MaxWidth = 170,
            TextTrimming = TextTrimming.CharacterEllipsis,
        });
        if (comment.Likes > 0)
        {
            var likes = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
            likes.Children.Add(new FontIcon { Glyph = "\uEB52", FontSize = 10, Foreground = new SolidColorBrush(heart), VerticalAlignment = VerticalAlignment.Center });
            likes.Children.Add(new TextBlock { Text = HotCommentsStore.FormatLikes(comment.Likes), FontSize = 11.5, Foreground = new SolidColorBrush(cardInk2), VerticalAlignment = VerticalAlignment.Center });
            meta.Children.Add(likes);
        }
        if (comment.CreatedAt.Year > 2000)
        {
            meta.Children.Add(new TextBlock
            {
                Text = comment.CreatedAt.Year.ToString(),
                FontSize = 11.5,
                Foreground = new SolidColorBrush(cardInk2),
                VerticalAlignment = VerticalAlignment.Center,
            });
        }

        var total = _snapshot?.TotalCount ?? 0;
        var allBtn = new Button
        {
            Content = total > 0 ? $"全部热评 {total:N0}" : "全部热评",
            FontSize = 12.5,
            Padding = new Thickness(14, 5, 14, 5),
            CornerRadius = new CornerRadius(15),
            BorderThickness = new Thickness(0),
            Background = new SolidColorBrush(btnBg),
            Foreground = new SolidColorBrush(btnInk),
            Margin = new Thickness(0, 4, 0, 0),
            HorizontalAlignment = HorizontalAlignment.Left,
        };
        allBtn.Click += (_, _) =>
        {
            var id = comment.Id;
            CloseOpenCard();
            OpenAllRequested?.Invoke(id);
        };

        var stack = new StackPanel { Spacing = 8 };
        stack.Children.Add(bodyScroll);
        stack.Children.Add(meta);
        stack.Children.Add(allBtn);

        var card = new Border
        {
            MaxWidth = maxCardW,
            Padding = new Thickness(16, 14, 16, 14),
            CornerRadius = new CornerRadius(18, 18, 18, 6),
            Background = new SolidColorBrush(cardBg),
            BorderBrush = new SolidColorBrush(cardRim),
            BorderThickness = new Thickness(1),
            Child = stack,
        };
        card.Shadow = new ThemeShadow();
        card.Translation = new Vector3(0, 0, 24);
        card.Tapped += (_, e) => e.Handled = true;
        card.DoubleTapped += (_, e) => e.Handled = true;
        card.PointerPressed += (_, e) => e.Handled = true;

        card.Measure(new Size(maxCardW, Math.Max(120, ActualHeight - 48)));
        var cardW = Math.Min(maxCardW, Math.Max(200, card.DesiredSize.Width));
        var cardH = card.DesiredSize.Height;
        var anchorX = _engine.PositionX(slot.Item);
        var left = MvDanmakuEngine.ComputeOpenCardX(anchorX, ActualWidth, cardW, layout.IsShort);
        var top = Math.Clamp(layout.Top, 12, Math.Max(12, ActualHeight - cardH - 16));

        var openKey = slot.Item.Key;
        allBtn.Loaded += (_, _) =>
        {
            DispatcherQueue.TryEnqueue(() =>
            {
                if (_openKey == openKey && allBtn.IsLoaded)
                {
                    allBtn.Focus(FocusState.Programmatic);
                }
            });
        };

        _cardDismiss.Visibility = Visibility.Visible;
        _cardCanvas.Children.Clear();
        Canvas.SetLeft(card, left);
        Canvas.SetTop(card, top);
        _cardCanvas.Children.Add(card);

        CardOpenChanged?.Invoke(true);
    }

    private void RemoveSlot(int key)
    {
        if (!_slots.TryGetValue(key, out var slot)) return;
        StopAllAnimations(slot);
        _laneCanvas.Children.Remove(slot.Element);
        _slots.Remove(key);
        if (_hoveredKey == key) SetHoveredKey(null);
        if (_openKey == key) CloseOpenCard();
    }

    private void ClearVisuals()
    {
        var wasOpen = _openKey.HasValue;
        _openKey = null;
        _hoveredKey = null;
        _cardCanvas.Children.Clear();
        _cardDismiss.Visibility = Visibility.Collapsed;
        foreach (var slot in _slots.Values)
        {
            StopAllAnimations(slot);
        }
        _slots.Clear();
        _laneCanvas.Children.Clear();
        if (wasOpen) CardOpenChanged?.Invoke(false);
    }

    private static void StopXAnimation(PillSlot slot)
    {
        if (slot.XAnim is null) return;
        slot.Element.StopAnimation(slot.XAnim);
        slot.XAnim = null;
    }

    private static void StopYAnimation(PillSlot slot)
    {
        if (slot.YAnim is null) return;
        slot.Element.StopAnimation(slot.YAnim);
        slot.YAnim = null;
    }

    private static void StopOpacityAnimation(PillSlot slot)
    {
        if (slot.OpacityAnim is null) return;
        slot.Element.StopAnimation(slot.OpacityAnim);
        slot.OpacityAnim = null;
    }

    private static void StopAllAnimations(PillSlot slot)
    {
        StopXAnimation(slot);
        StopYAnimation(slot);
        StopOpacityAnimation(slot);
    }

    private static string AuthorOf(TrackComment c) =>
        string.IsNullOrWhiteSpace(c.AuthorName) ? "网易云用户" : c.AuthorName;
}
