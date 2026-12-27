using System.Numerics;
using System.Runtime.InteropServices.WindowsRuntime;
using Microsoft.Graphics.Canvas;
using Microsoft.Graphics.Canvas.Brushes;
using Microsoft.Graphics.Canvas.Effects;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Input;
using Microsoft.UI.System;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Documents;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using TrackFerry.Desktop.Design;
using TrackFerry.Desktop.Services;
using Windows.Foundation;
using Windows.Graphics.DirectX;
using Windows.System;
using Windows.UI;
using Windows.UI.Core;
using Windows.UI.ViewManagement;

namespace TrackFerry.Desktop.Controls;

/// <summary>
/// MV 播放层（横着看，一律深底浅字）：
/// - 画面铺满整个窗口（含标题栏区域），比例不合时用封面色彩延伸并在画面边缘收黑，不裁自带黑边
/// - 顶部只保留无框关闭钮与可拖拽标题栏区域；底部无框、无底板，仅靠渐暗与画面融合
/// - 复用小鱼进度条、IconPaths 图标与播放页共用的热评开关/数据/抽屉；弹幕由 Composition 动画驱动
/// - 放什么、停不停歌与按键归属全部由 <see cref="MvController"/> 决定
/// </summary>
public sealed class MvView : UserControl
{
    private static readonly TimeSpan IdleAfter = TimeSpan.FromSeconds(3);
    private static readonly TimeSpan FadeDuration = TimeSpan.FromMilliseconds(350);

    private static readonly Color DarkInk = Color.FromArgb(255, 246, 243, 236);
    private static readonly Color DarkInk2 = Color.FromArgb(199, 246, 243, 236);
    private static readonly Color DarkInkMuted = Color.FromArgb(158, 246, 243, 236);
    private static readonly Color DarkTalkBar = Color.FromArgb(255, 246, 248, 251);
    private static readonly Color DarkHover = Color.FromArgb(46, 246, 243, 236);
    private static readonly Color DarkFill = Color.FromArgb(38, 246, 243, 236);
    private static readonly Color DarkSliderTrack = Color.FromArgb(72, 246, 243, 236);
    private static readonly Color DarkStone = Color.FromArgb(255, 244, 201, 93);
    private static readonly Color DarkOnStone = Color.FromArgb(255, 13, 20, 23);

    private readonly AppServices _services = AppServices.Instance;
    private readonly DispatcherTimer _idle = new() { Interval = IdleAfter };
    private readonly DispatcherTimer _clock = new() { Interval = TimeSpan.FromMilliseconds(80) };
    private readonly DispatcherTimer _tap = new() { Interval = TimeSpan.FromMilliseconds(240) };
    private readonly UISettings _ui = new();

    private readonly Grid _root = new();
    private readonly Image _coverSample = new() { Width = 32, Height = 32, Stretch = Stretch.UniformToFill, HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Top, IsHitTestVisible = false };
    private readonly MvBackdropCanvas _backdrop = new();
    private readonly Grid _stage = new() { Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent) };
    private readonly Grid _frame = new() { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly MediaPlayerElement _screen = new() { AreTransportControlsEnabled = false, AutoPlay = false, Stretch = Stretch.Uniform, IsTabStop = false, IsHitTestVisible = false };
    private readonly Image _cover = new() { Stretch = Stretch.Uniform, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly ProgressRing _busy = new() { Width = 44, Height = 44, IsActive = false };
    private readonly TextBlock _hushing = new() { FontSize = 14.5, TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap };
    private readonly Border _hushingBox = new() { CornerRadius = new(10), Padding = new(14, 8, 14, 8), HorizontalAlignment = HorizontalAlignment.Center };
    private readonly StackPanel _message = new() { Spacing = 12, MaxWidth = 460, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock _messageTitle = new() { FontSize = 22, FontWeight = FontWeights.SemiBold, TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap };
    private readonly TextBlock _messageText = new() { FontSize = 15, LineHeight = 24, TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap };

    private readonly Border _shadeTop = new() { VerticalAlignment = VerticalAlignment.Top, Height = 140, IsHitTestVisible = false };
    private readonly Border _shadeBottom = new() { VerticalAlignment = VerticalAlignment.Bottom, Height = 280, IsHitTestVisible = false };

    private readonly Grid _top = new() { VerticalAlignment = VerticalAlignment.Top };
    private readonly Border _dragRegion = new() { Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), VerticalAlignment = VerticalAlignment.Top, Height = 38 };
    private readonly ColumnDefinition _captionInsetCol = new() { Width = new GridLength(138) };

    private readonly Grid _bottom = new() { VerticalAlignment = VerticalAlignment.Bottom };
    private readonly RowDefinition _seekRowDef = new() { Height = new GridLength(40) };
    private readonly RowDefinition _controlRowDef = new() { Height = new GridLength(60) };
    private readonly Grid _seekRow = new() { ColumnSpacing = 14 };
    private readonly Grid _controlRow = new();
    private readonly ColumnDefinition _leftCol = new() { Width = new GridLength(1, GridUnitType.Star) };
    private readonly ColumnDefinition _centerCol = new() { Width = GridLength.Auto };
    private readonly ColumnDefinition _rightCol = new() { Width = new GridLength(1, GridUnitType.Star) };

    private readonly FishProgressBar _progress = new() { ThemePreset = ThemePreset.Night, IsolatedSurface = true, Height = 40 };
    private readonly TextBlock _elapsed = new() { Text = "0:00", FontSize = 14, VerticalAlignment = VerticalAlignment.Center, MinWidth = 44 };
    private readonly TextBlock _duration = new() { Text = "0:00", FontSize = 14, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Right, MinWidth = 44 };

    private readonly Grid _songInfo = new() { ColumnSpacing = 12, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Left };
    private readonly Border _thumbBox = new() { Width = 44, Height = 44, CornerRadius = new(10), VerticalAlignment = VerticalAlignment.Center };
    private readonly Image _thumb = new() { Stretch = Stretch.UniformToFill };
    private readonly TextBlock _title = new() { FontSize = 16, FontWeight = FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = 1 };
    private readonly TextBlock _facts = new() { FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = 1 };

    private readonly StackPanel _centerKeys = new() { Orientation = Orientation.Horizontal, Spacing = 20, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly StackPanel _rightTools = new() { Orientation = Orientation.Horizontal, Spacing = 4, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
    private readonly Slider _volume = new() { Width = 84, Minimum = 0, Maximum = 100, VerticalAlignment = VerticalAlignment.Center };

    private readonly MorphIcon _playIcon = new() { Kind = IconKind.Playback, Size = 42 };
    private readonly MorphIcon _backIcon = new() { Kind = IconKind.Refresh, Size = 24 };
    private readonly MorphIcon _forwardIcon = new() { Kind = IconKind.Refresh, Size = 24 };
    private readonly MorphIcon _muteIcon = new() { Kind = IconKind.Volume, Size = 20 };
    private readonly MorphIcon _talkIcon = new() { Kind = IconKind.Comments, Size = 20 };
    private readonly Border _talkBar = new() { Width = 18, Height = 2, CornerRadius = new(1), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Bottom, Margin = new(0, 0, 0, 3), IsHitTestVisible = false };
    private readonly MorphIcon _swapIcon = new() { Kind = IconKind.Handoff, Size = 20 };
    private readonly MorphIcon _fullIcon = new() { Kind = IconKind.Expand, Size = 20 };

    private readonly Button _close, _back, _play, _forward, _mute, _talk, _swap, _full, _retry, _leave;
    private readonly MvDanmakuOverlay _danmaku = new();

    private ThemeSettings? _contrast;
    private XamlRoot? _rootXaml;
    private MenuFlyout? _menu;
    private MvShow? _drawn;
    private string? _track;
    private HotCommentsSnapshot? _hotComments;
    private CancellationTokenSource? _commentsCts;
    private int _commentsVersion;
    private int _coverSampleVersion;
    private bool _isFull;
    private bool _awake = true;
    private bool _scrubbing;
    private bool _volumeDragging;
    private double _scrubSeconds;
    private bool _syncing;
    private bool _drawerOpen;
    private Point _pointer;
    private Color _ink = DarkInk, _ink2 = DarkInk2;
    private (double StageW, double StageH, double VideoW, double VideoH, bool Seen, bool Stuck) _lastFrame;

    /// <summary>MV 那首歌的封面有了，播放页拿去给背景取色。</summary>
    internal event Action<Image>? CoverOpened;

    /// <summary>供主窗口设置为非全屏下的窗口拖拽区，保证标题栏融进画面后依然可拖动。</summary>
    internal UIElement DragRegion => _dragRegion;

    /// <summary>当前高对比度是否开启（供主窗口决定是否强制浅色系统标题栏按钮）。</summary>
    internal bool IsHighContrast => _contrast?.HighContrast == true;

    public MvView()
    {
        IsTabStop = true;
        UseSystemFocusVisuals = false;
        RequestedTheme = ElementTheme.Dark;
        // 底下的播放页和主界面都看不见，Tab 只在这一层里转
        TabFocusNavigation = KeyboardNavigationMode.Cycle;
        AutomationProperties.SetLandmarkType(this, AutomationLandmarkType.Main);
        AutomationProperties.SetLiveSetting(_messageText, AutomationLiveSetting.Assertive);
        AutomationProperties.SetLiveSetting(_hushing, AutomationLiveSetting.Polite);
        AutomationProperties.SetAccessibilityView(_screen, AccessibilityView.Raw);
        AutomationProperties.SetAccessibilityView(_cover, AccessibilityView.Raw);
        AutomationProperties.SetAccessibilityView(_coverSample, AccessibilityView.Raw);
        AutomationProperties.SetAccessibilityView(_thumb, AccessibilityView.Raw);
        AutomationProperties.SetAccessibilityView(_busy, AccessibilityView.Raw);
        Typography.SetNumeralAlignment(_elapsed, FontNumeralAlignment.Tabular);
        Typography.SetNumeralAlignment(_duration, FontNumeralAlignment.Tabular);

        _close = MakeIconButton(new MorphIcon { Kind = IconKind.Close, Size = 18 }, "关闭 MV", "关闭 MV (Esc)", _services.Mv.Close, 44);
        _close.HorizontalAlignment = HorizontalAlignment.Left;
        _close.VerticalAlignment = VerticalAlignment.Top;

        _back = MakeIconButton(TenBadge(_backIcon, mirror: false), "后退 10 秒", "后退 10 秒", () => _services.Mv.Jump(-10), 48);
        _play = MakeIconButton(_playIcon, "播放", null, _services.Mv.Toggle, 60);
        AutomationProperties.SetAcceleratorKey(_play, "空格");
        _forward = MakeIconButton(TenBadge(_forwardIcon, mirror: true), "前进 10 秒", "前进 10 秒", () => _services.Mv.Jump(10), 48);

        _mute = MakeIconButton(_muteIcon, "静音", "静音", _services.ToggleMute, 44);
        _talk = MakeIconButton(BuildTalkGlyph(), "收起热评", "收起热评", OnTalkToggleClick, 44);
        _talk.Visibility = Visibility.Collapsed;
        _swap = MakeIconButton(_swapIcon, "换一个视频", "换一个", ShowMenu, 44);
        _swap.Visibility = Visibility.Collapsed;
        _full = MakeIconButton(_fullIcon, "全屏", "全屏 (F)", ToggleFull, 44);

        _retry = MakeTextButton("TfPrimaryButtonStyle", "重试", "重试", _services.Mv.Retry);
        _leave = MakeTextButton("TfPrimaryButtonStyle", "回到歌曲", "回到歌曲", _services.Mv.Close);

        AutomationProperties.SetName(_progress, "MV 进度");
        AutomationProperties.SetName(_volume, "音量");
        SliderWheel.SetStep(_volume, 5);

        Build();

        _idle.Tick += (_, _) => Rest();
        _clock.Tick += (_, _) => SyncClock();
        _tap.Tick += (_, _) =>
        {
            _tap.Stop();
            _services.Mv.Toggle();
        };

        _cover.ImageOpened += (_, _) => CoverOpened?.Invoke(_cover);
        _coverSample.ImageOpened += (_, _) => _ = SampleCoverForBackdropAsync();
        SizeChanged += (_, _) => UpdateLayoutMetrics();
        _stage.SizeChanged += (_, _) => FitFrame();
        _stage.Tapped += OnTapped;
        _stage.DoubleTapped += OnDoubleTapped;

        _progress.ScrubStarted += OnProgressScrubStarted;
        _progress.ScrubChanged += OnProgressScrubChanged;
        _progress.ScrubCanceled += OnProgressScrubCanceled;
        _progress.SeekCommitted += OnProgressSeekCommitted;

        _volume.ValueChanged += (_, args) =>
        {
            if (!_syncing) _services.PlaybackStore.LocalVolume = (float)(args.NewValue / 100);
        };
        _volume.AddHandler(PointerPressedEvent, new PointerEventHandler((_, _) => { _volumeDragging = true; Wake(); }), true);
        _volume.AddHandler(PointerReleasedEvent, new PointerEventHandler((_, _) => { _volumeDragging = false; Wake(); }), true);
        _volume.AddHandler(PointerCanceledEvent, new PointerEventHandler((_, _) => { _volumeDragging = false; Wake(); }), true);
        _volume.AddHandler(PointerCaptureLostEvent, new PointerEventHandler((_, _) => { _volumeDragging = false; Wake(); }), true);

        _danmaku.OpenAllRequested += commentId =>
        {
            if (_services.Mv.Show is { } show)
            {
                _ = _services.MainWindow?.OpenCommentsDrawerAsync(show.Track, commentId);
            }
        };
        _danmaku.CardOpenChanged += open =>
        {
            Wake();
            if (!open && _drawn is not null) Focus(FocusState.Programmatic);
        };

        AddHandler(PointerMovedEvent, new PointerEventHandler(OnPointerMoved), true);
        AddHandler(PointerExitedEvent, new PointerEventHandler((_, _) => _danmaku.ClearHover()), true);
        AddHandler(PointerPressedEvent, new PointerEventHandler((_, _) => Wake()), true);
        AddHandler(PointerWheelChangedEvent, new PointerEventHandler((_, _) => Wake()), true);
        AddHandler(PreviewKeyDownEvent, new KeyEventHandler((_, _) => Wake()), true);
        KeyDown += OnKeyDown;
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private static Button MakeIconButton(UIElement content, string name, string? tip, Action act, double size)
    {
        var button = new Button
        {
            Style = (Style)Application.Current.Resources["TfIconButtonStyle"],
            Content = content,
            Width = size,
            Height = size,
            Padding = new Thickness(0),
            CornerRadius = new CornerRadius(size / 2),
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center,
        };
        AutomationProperties.SetName(button, name);
        if (tip is not null) ToolTipService.SetToolTip(button, tip);
        button.Click += (_, _) => act();
        return button;
    }

    private static Button MakeTextButton(string style, string text, string name, Action act)
    {
        var button = new Button
        {
            Style = (Style)Application.Current.Resources[style],
            Content = new TextBlock { Text = text, FontSize = 14 },
            Padding = new Thickness(22, 9, 22, 9),
        };
        AutomationProperties.SetName(button, name);
        button.Click += (_, _) => act();
        return button;
    }

    private static Grid TenBadge(MorphIcon icon, bool mirror)
    {
        if (mirror)
        {
            icon.RenderTransformOrigin = new Point(0.5, 0.5);
            icon.RenderTransform = new ScaleTransform { ScaleX = -1 };
        }
        var label = new TextBlock
        {
            Text = "10",
            FontSize = 9,
            FontWeight = FontWeights.SemiBold,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(0, 2, 0, 0),
            IsHitTestVisible = false,
        };
        return new Grid { Children = { icon, label } };
    }

    private Grid BuildTalkGlyph()
    {
        var host = new Grid { Width = 44, Height = 44 };
        _talkIcon.HorizontalAlignment = HorizontalAlignment.Center;
        _talkIcon.VerticalAlignment = VerticalAlignment.Center;
        host.Children.Add(_talkIcon);
        host.Children.Add(_talkBar);
        return host;
    }

    private void Build()
    {
        // 画面舞台
        _hushingBox.Child = _hushing;
        var waiting = new StackPanel
        {
            Spacing = 14,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            IsHitTestVisible = false,
            Children = { _busy, _hushingBox },
        };
        _frame.Children.Add(_screen);
        _frame.Children.Add(_cover);
        _stage.Children.Add(_frame);
        _stage.Children.Add(waiting);

        // 放不了/断流：直接放在画面中间，不套外框
        _message.Children.Add(_messageTitle);
        _message.Children.Add(_messageText);
        _message.Children.Add(new StackPanel
        {
            Orientation = Orientation.Horizontal,
            Spacing = 10,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 8, 0, 0),
            Children = { _retry, _leave },
        });
        _stage.Children.Add(_message);

        // 顶栏：左无框关闭按钮 | 中窗口拖拽区 | 右系统最小化/最大化/关闭留空
        _top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        _top.ColumnDefinitions.Add(_captionInsetCol);
        Grid.SetColumn(_close, 0);
        Grid.SetColumn(_dragRegion, 1);
        _top.Children.Add(_close);
        _top.Children.Add(_dragRegion);

        // 底栏：无框两行（小鱼进度条 + 左封面歌名 / 中退播进 / 右工具）
        _bottom.RowDefinitions.Add(_seekRowDef);
        _bottom.RowDefinitions.Add(_controlRowDef);

        _seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        _seekRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        Grid.SetColumn(_elapsed, 0);
        Grid.SetColumn(_progress, 1);
        Grid.SetColumn(_duration, 2);
        _seekRow.Children.Add(_elapsed);
        _seekRow.Children.Add(_progress);
        _seekRow.Children.Add(_duration);

        _thumbBox.Child = _thumb;
        _songInfo.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _songInfo.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var textStack = new StackPanel { Spacing = 1, VerticalAlignment = VerticalAlignment.Center };
        textStack.Children.Add(_title);
        textStack.Children.Add(_facts);
        Grid.SetColumn(_thumbBox, 0);
        Grid.SetColumn(textStack, 1);
        _songInfo.Children.Add(_thumbBox);
        _songInfo.Children.Add(textStack);

        _centerKeys.Children.Add(_back);
        _centerKeys.Children.Add(_play);
        _centerKeys.Children.Add(_forward);

        _rightTools.Children.Add(_mute);
        _rightTools.Children.Add(_volume);
        _rightTools.Children.Add(_talk);
        _rightTools.Children.Add(_swap);
        _rightTools.Children.Add(_full);

        _controlRow.ColumnDefinitions.Add(_leftCol);
        _controlRow.ColumnDefinitions.Add(_centerCol);
        _controlRow.ColumnDefinitions.Add(_rightCol);
        Grid.SetColumn(_songInfo, 0);
        Grid.SetColumn(_centerKeys, 1);
        Grid.SetColumn(_rightTools, 2);
        _controlRow.Children.Add(_songInfo);
        _controlRow.Children.Add(_centerKeys);
        _controlRow.Children.Add(_rightTools);

        Grid.SetRow(_seekRow, 0);
        Grid.SetRow(_controlRow, 1);
        _bottom.Children.Add(_seekRow);
        _bottom.Children.Add(_controlRow);

        // 图层顺序：隐藏采样图 -> 封面延伸背景 -> 视频舞台 -> 顶底渐暗 -> 顶底控件 -> 弹幕层（空白穿透，展开卡片浮在最上）
        _root.Children.Add(_coverSample);
        _root.Children.Add(_backdrop);
        _root.Children.Add(_stage);
        _root.Children.Add(_shadeTop);
        _root.Children.Add(_shadeBottom);
        _root.Children.Add(_top);
        _root.Children.Add(_bottom);
        _root.Children.Add(_danmaku);
        Content = _root;

        SetFullScreen(false);
        UpdateLayoutMetrics();
    }

    private void OnLoaded(object sender, RoutedEventArgs args)
    {
        _services.MvPlayerChanged += OnPlayerChanged;
        _services.HotComments.EnabledChanged += OnHotCommentsEnabledChanged;
        _services.HotComments.CacheCleared += OnHotCommentsCacheCleared;
        _ui.AnimationsEnabledChanged += OnAnimationsEnabledChanged;
        _rootXaml = XamlRoot;
        if (_rootXaml is not null) _rootXaml.Changed += OnXamlRootChanged;
        try
        {
            if (_rootXaml is not null)
            {
                _contrast = ThemeSettings.CreateForWindowId(_rootXaml.ContentIslandEnvironment.AppWindowId);
                _contrast.Changed += OnContrastChanged;
            }
        }
        catch (Exception) { _contrast = null; }

        _danmaku.SetSwitchEnabled(_services.HotComments.Enabled);
        _danmaku.SetReducedMotion(!_ui.AnimationsEnabled);
        _progress.MotionEnabled = _ui.AnimationsEnabled;
        UpdateCaptionInset();
        Restyle();
        UpdateLayoutMetrics();
        SyncDanmakuPause();
        SyncTitleBarChrome();
    }

    private void OnUnloaded(object sender, RoutedEventArgs args)
    {
        _services.MvPlayerChanged -= OnPlayerChanged;
        _services.HotComments.EnabledChanged -= OnHotCommentsEnabledChanged;
        _services.HotComments.CacheCleared -= OnHotCommentsCacheCleared;
        _ui.AnimationsEnabledChanged -= OnAnimationsEnabledChanged;
        if (_rootXaml is not null) _rootXaml.Changed -= OnXamlRootChanged;
        _rootXaml = null;
        if (_contrast is not null) _contrast.Changed -= OnContrastChanged;
        _contrast = null;
        _drawn = null;
        _scrubbing = false;
        _volumeDragging = false;
        _commentsCts?.Cancel();
        _commentsCts?.Dispose();
        _commentsCts = null;
        _danmaku.StopAndClear();
        OnPlayerChanged(null);
        _idle.Stop();
        _clock.Stop();
        _tap.Stop();
    }

    private void OnXamlRootChanged(XamlRoot sender, XamlRootChangedEventArgs args) => UpdateCaptionInset();

    private void OnContrastChanged(ThemeSettings sender, object args) => DispatcherQueue.TryEnqueue(() =>
    {
        Restyle();
        SyncTitleBarChrome();
    });

    private void OnAnimationsEnabledChanged(UISettings sender, object args) => DispatcherQueue.TryEnqueue(() =>
    {
        if (!IsLoaded) return;
        var enabled = _ui.AnimationsEnabled;
        _progress.MotionEnabled = enabled;
        _danmaku.SetReducedMotion(!enabled);
        UpdateTalkVisual();
    });

    private void OnHotCommentsEnabledChanged(bool enabled) => DispatcherQueue.TryEnqueue(() =>
    {
        if (!IsLoaded) return;
        _danmaku.SetSwitchEnabled(enabled);
        UpdateTalkVisual();
    });

    private void OnHotCommentsCacheCleared() => DispatcherQueue.TryEnqueue(() =>
    {
        if (!IsLoaded || _services.Mv.Show is not { } show) return;
        _ = LoadHotCommentsAsync(show.Track);
    });

    /// <summary>收起点开的那条热评卡片（给主窗口 Esc 优先消费）。</summary>
    internal bool DismissPopup() => _danmaku.CloseOpenCard();

    /// <summary>外面的热评抽屉打开或收起时同步：抽屉开着时控件不淡出、弹幕暂停。</summary>
    internal void SetCommentsDrawerOpen(bool open)
    {
        if (_drawerOpen == open) return;
        _drawerOpen = open;
        if (open) Wake();
        else if (_drawn is not null)
        {
            Wake();
            Focus(FocusState.Programmatic);
        }
        SyncDanmakuPause();
    }

    /// <summary>
    /// 播放器释放之前先松手，不然画面会拿着一个关掉的播放器。
    /// 副屏的歌词页里也有这个控件，没在用就不接，免得把画面抢走。
    /// </summary>
    private void OnPlayerChanged(MvPlayer? player) => _screen.SetMediaPlayer(_drawn is null ? null : player?.Media);

    /// <summary>横着看 MV 一律深底浅字；只有系统高对比度时跟着系统配色走。</summary>
    public void Restyle()
    {
        var high = IsHighContrast;
        Color Sys(UIElementType type) => _ui.UIElementColor(type);
        RequestedTheme = high ? ElementTheme.Default : ElementTheme.Dark;

        _ink = high ? Sys(UIElementType.WindowText) : DarkInk;
        _ink2 = high ? _ink : DarkInk2;
        var window = high ? Sys(UIElementType.Window) : Microsoft.UI.Colors.Black;

        // 局部覆盖深色按钮与滑块画刷，浅色主题下悬停、按压和次按钮依然清晰
        Resources["TfHoverBrush"] = new SolidColorBrush(high ? Sys(UIElementType.Highlight) : DarkHover);
        Resources["TfFillBrush"] = new SolidColorBrush(high ? Sys(UIElementType.Window) : DarkFill);
        Resources["TfInkBrush"] = new SolidColorBrush(_ink);
        Resources["TfInk2Brush"] = new SolidColorBrush(_ink2);
        Resources["TfOnStoneBrush"] = new SolidColorBrush(high ? Sys(UIElementType.HighlightText) : DarkOnStone);
        Resources["TfPrimaryFillBrush"] = new SolidColorBrush(high ? Sys(UIElementType.Highlight) : DarkStone);

        _backdrop.SetHighContrast(high, window);
        _frame.Background = new SolidColorBrush(high ? window : Microsoft.UI.Colors.Black);
        _title.Foreground = _messageTitle.Foreground = new SolidColorBrush(_ink);
        _facts.Foreground = _elapsed.Foreground = _duration.Foreground = _messageText.Foreground = new SolidColorBrush(_ink2);
        _hushing.Foreground = new SolidColorBrush(high ? _ink : Microsoft.UI.Colors.White);
        _hushingBox.Background = new SolidColorBrush(high ? window : Color.FromArgb(148, 0, 0, 0));
        _busy.Foreground = new SolidColorBrush(high ? _ink : Microsoft.UI.Colors.White);
        _thumbBox.Background = new SolidColorBrush(high ? window : Color.FromArgb(255, 24, 34, 38));

        foreach (var button in new[] { _close, _back, _play, _forward, _mute, _swap, _full })
        {
            button.Foreground = new SolidColorBrush(high ? Sys(UIElementType.ButtonText) : _ink);
            Edge(button);
        }
        Edge(_talk);
        UpdateTalkVisual();

        var isBlocked = _drawn?.Phase == MvPhase.Blocked;
        foreach (var button in new[] { _retry, _leave })
        {
            if (high)
            {
                button.Background = new SolidColorBrush(Sys(UIElementType.Highlight));
                button.Foreground = new SolidColorBrush(Sys(UIElementType.HighlightText));
            }
            else if (ReferenceEquals(button, _retry) || isBlocked)
            {
                button.Background = new SolidColorBrush(DarkStone);
                button.Foreground = new SolidColorBrush(DarkOnStone);
            }
            else
            {
                button.Background = new SolidColorBrush(DarkFill);
                button.Foreground = new SolidColorBrush(DarkInk);
            }
            Edge(button);
        }

        _progress.ThemePreset = ThemePreset.Night;
        _progress.IsolatedSurface = true;
        _progress.HighContrast = high;

        var sliderTrack = high ? Sys(UIElementType.GrayText) : DarkSliderTrack;
        var sliderValue = high ? Sys(UIElementType.Highlight) : DarkInk;
        _volume.Resources["TfSliderTrackBrush"] = new SolidColorBrush(sliderTrack);
        _volume.Resources["TfSliderValueBrush"] = new SolidColorBrush(sliderValue);
        _volume.Resources["TfSliderThumbBrush"] = new SolidColorBrush(sliderValue);
        _volume.Background = new SolidColorBrush(sliderTrack);
        _volume.Foreground = new SolidColorBrush(sliderValue);

        _shadeTop.Background = high ? null : TopFade();
        _shadeBottom.Background = high ? null : BottomFade();
        _danmaku.SetHighContrast(high);

        void Edge(Button button)
        {
            if (high)
            {
                button.BorderBrush = new SolidColorBrush(Sys(UIElementType.ButtonText));
                button.BorderThickness = new Thickness(1);
            }
            else
            {
                button.ClearValue(BorderBrushProperty);
                button.ClearValue(BorderThicknessProperty);
            }
        }
    }

    private static LinearGradientBrush TopFade() => new()
    {
        StartPoint = new(0, 0),
        EndPoint = new(0, 1),
        GradientStops =
        {
            new GradientStop { Offset = 0.00, Color = Color.FromArgb(112, 0, 0, 0) },
            new GradientStop { Offset = 0.36, Color = Color.FromArgb(82, 0, 0, 0) },
            new GradientStop { Offset = 0.70, Color = Color.FromArgb(31, 0, 0, 0) },
            new GradientStop { Offset = 1.00, Color = Color.FromArgb(0, 0, 0, 0) },
        },
    };

    private static LinearGradientBrush BottomFade() => new()
    {
        StartPoint = new(0, 1),
        EndPoint = new(0, 0),
        GradientStops =
        {
            new GradientStop { Offset = 0.00, Color = Color.FromArgb(204, 0, 0, 0) },
            new GradientStop { Offset = 0.18, Color = Color.FromArgb(184, 0, 0, 0) },
            new GradientStop { Offset = 0.38, Color = Color.FromArgb(143, 0, 0, 0) },
            new GradientStop { Offset = 0.60, Color = Color.FromArgb(82, 0, 0, 0) },
            new GradientStop { Offset = 0.80, Color = Color.FromArgb(31, 0, 0, 0) },
            new GradientStop { Offset = 1.00, Color = Color.FromArgb(0, 0, 0, 0) },
        },
    };

    /// <summary>全屏与窗口都铺满画面；只在全屏时让出标题栏拖拽和系统窗口按钮区域。</summary>
    public void SetFullScreen(bool full)
    {
        _isFull = full;
        _dragRegion.Visibility = full ? Visibility.Collapsed : Visibility.Visible;
        UpdateCaptionInset();
        AutomationProperties.SetName(_full, full ? "退出全屏" : "全屏");
        ToolTipService.SetToolTip(_full, full ? "退出全屏 (F 或 Esc)" : "全屏 (F)");
        SyncTitleBarChrome();
        FitFrame();
        Wake();
    }

    private void UpdateCaptionInset()
    {
        if (_isFull)
        {
            _captionInsetCol.Width = new GridLength(0);
            return;
        }
        var inset = _services.MainWindow?.TitleBarRightInset ?? 138;
        var height = _services.MainWindow?.TitleBarHeight ?? 38;
        _captionInsetCol.Width = new GridLength(Math.Max(0, inset));
        _dragRegion.Height = Math.Max(32, height);
    }

    private void SyncTitleBarChrome()
    {
        if (!IsLoaded) return;
        _services.MainWindow?.SyncMvChrome(_drawn is not null && Visibility == Visibility.Visible, _isFull ? null : _dragRegion, IsHighContrast);
    }

    private void UpdateLayoutMetrics()
    {
        var width = ActualWidth;
        var height = ActualHeight;
        var on = _drawn is not null && _drawn.Phase is not (MvPhase.Held or MvPhase.Blocked or MvPhase.Failed);
        var hasComments = _hotComments?.HasComments == true;
        var swapLabel = _drawn is { Items.Count: > 1 } ? "换一个" : "更换 MV";
        AutomationProperties.SetName(_swap, swapLabel);
        ToolTipService.SetToolTip(_swap, swapLabel);
        var canManage = _drawn is not null && MvAdmin.CanManage(_drawn.Track, _services);
        var hasSwap = _drawn is not null && (_drawn.Items.Count > 1 || canManage);
        var layout = MvControlLayout.Compute(width, height, on, hasComments, hasSwap);

        _close.Margin = new Thickness(layout.SideMargin, layout.TopCloseMargin, 8, 0);
        _bottom.Margin = new Thickness(layout.SideMargin, 0, layout.SideMargin, layout.BottomMargin);
        _shadeTop.Height = layout.ShadeTopHeight;
        _shadeBottom.Height = layout.ShadeBottomHeight;

        _seekRowDef.Height = on ? new GridLength(layout.SeekRowHeight) : new GridLength(0);
        _controlRowDef.Height = new GridLength(layout.ControlRowHeight);
        _progress.Height = layout.SeekRowHeight;
        _seekRow.ColumnSpacing = layout.SeekSpacing;
        _elapsed.MinWidth = _duration.MinWidth = layout.SeekTimeWidth;
        _elapsed.FontSize = _duration.FontSize = layout.SeekFontSize;

        _play.Width = _play.Height = layout.MainButtonSize;
        _play.CornerRadius = new CornerRadius(layout.MainButtonSize / 2.0);
        _playIcon.Size = layout.MainIconSize;

        _back.Width = _back.Height = _forward.Width = _forward.Height = layout.TenButtonSize;
        _back.CornerRadius = _forward.CornerRadius = new CornerRadius(layout.TenButtonSize / 2.0);
        _backIcon.Size = _forwardIcon.Size = layout.TenIconSize;

        _thumbBox.Width = _thumbBox.Height = layout.ThumbSize;
        _thumbBox.CornerRadius = new CornerRadius(layout.ThumbCornerRadius);
        _thumbBox.Visibility = layout.ShowThumb ? Visibility.Visible : Visibility.Collapsed;
        _songInfo.Visibility = layout.ShowSongInfo ? Visibility.Visible : Visibility.Collapsed;

        _centerKeys.Spacing = layout.CenterSpacing;

        if (!on)
        {
            _leftCol.Width = new GridLength(1, GridUnitType.Star);
            _centerCol.Width = new GridLength(0);
            _rightCol.Width = GridLength.Auto;
            _centerKeys.Margin = new Thickness(0);
            _rightTools.Margin = layout.ShowSwap ? new Thickness(layout.ColumnGap, 0, 0, 0) : new Thickness(0);
        }
        else if (layout.CenterCentered)
        {
            _leftCol.Width = new GridLength(1, GridUnitType.Star);
            _centerCol.Width = GridLength.Auto;
            _rightCol.Width = new GridLength(1, GridUnitType.Star);
            _centerKeys.Margin = new Thickness(layout.ColumnGap, 0, layout.ColumnGap, 0);
            _rightTools.Margin = new Thickness(0);
        }
        else
        {
            _leftCol.Width = new GridLength(0);
            _centerCol.Width = GridLength.Auto;
            _rightCol.Width = new GridLength(1, GridUnitType.Star);
            _centerKeys.Margin = new Thickness(0);
            _rightTools.Margin = new Thickness(layout.ColumnGap, 0, 0, 0);
        }

        _volume.Visibility = layout.ShowVolume ? Visibility.Visible : Visibility.Collapsed;
        _mute.Visibility = layout.ShowMute ? Visibility.Visible : Visibility.Collapsed;
        _talk.Visibility = layout.ShowTalk ? Visibility.Visible : Visibility.Collapsed;
        _swap.Visibility = layout.ShowSwap ? Visibility.Visible : Visibility.Collapsed;
        _full.Visibility = layout.ShowFull ? Visibility.Visible : Visibility.Collapsed;

        if (width > 0)
        {
            _message.MaxWidth = Math.Min(460, Math.Max(220, width - 48));
        }

        FitFrame();
    }

    /// <summary>按视频真实比例居中铺满，不裁也不拉，并同步告诉背景在画面四边收黑。</summary>
    private void FitFrame()
    {
        double width = _stage.ActualWidth, height = _stage.ActualHeight;
        if (width <= 0 || height <= 0) return;

        double w = 16, h = 9;
        var session = _services.MvScreen?.Media.PlaybackSession;
        if (session is { NaturalVideoWidth: > 0, NaturalVideoHeight: > 0 })
        {
            w = session.NaturalVideoWidth;
            h = session.NaturalVideoHeight;
        }
        else if (_services.Mv.Show?.Item is { Width: > 0, Height: > 0 } item)
        {
            w = item.Width;
            h = item.Height;
        }

        var show = _services.Mv.Show;
        var stuck = show is { Phase: MvPhase.Held or MvPhase.Blocked or MvPhase.Failed };
        var seen = show is { Seen: true } && !stuck;
        var spec = (width, height, w, h, seen, stuck);
        if (_lastFrame == spec) return;
        _lastFrame = spec;

        var scale = Math.Min(width / w, height / h);
        var frameW = w * scale;
        var frameH = h * scale;
        _frame.Width = frameW;
        _frame.Height = frameH;

        var rect = new Rect((width - frameW) / 2, (height - frameH) / 2, frameW, frameH);
        _backdrop.SetVideoFrame(rect, seen, stuck);
    }

    /// <summary>MV 有变化就重画一遍；没有 MV 时由播放页收起这一层。</summary>
    public void Refresh()
    {
        if (_services.Mv.Show is not { } show)
        {
            _drawn = null;
            _track = null;
            _lastFrame = default;
            _scrubbing = false;
            _volumeDragging = false;
            _hotComments = null;
            _commentsCts?.Cancel();
            _commentsCts?.Dispose();
            _commentsCts = null;
            _cover.Source = null;
            _coverSample.Source = null;
            _thumb.Source = null;
            _backdrop.ClearCover();
            _danmaku.StopAndClear();
            _danmaku.SetSnapshot(null);
            _menu?.Hide();
            _idle.Stop();
            _clock.Stop();
            _tap.Stop();
            OnPlayerChanged(null);
            SyncTitleBarChrome();
            return;
        }

        var opening = _drawn is null;
        var phase = show.Phase;
        var stuck = phase is MvPhase.Held or MvPhase.Blocked or MvPhase.Failed;
        var on = !stuck;

        if (_track != show.Track.Id)
        {
            _track = show.Track.Id;
            _title.Text = show.Track.Title;
            var coverSource = BrandAssets.CoverFor(show.Track.CoverUri, show.Track.AlbumTitle ?? show.Track.Title);
            _cover.Source = coverSource;
            _coverSample.Source = coverSource;
            _thumb.Source = coverSource;
            _backdrop.ClearCover();
            _ = LoadHotCommentsAsync(show.Track);
        }

        if (!ReferenceEquals(_drawn, show))
        {
            var changed = _drawn?.Phase != phase;
            var seenChanged = _drawn?.Seen != show.Seen;
            _drawn = show;

            var sharp = show.Item is { } item ? MvRules.Sharpness(item.Width, item.Height) : "";
            _facts.Text = $"{show.Track.ArtistName} · MV{(sharp.Length > 0 ? " " + sharp : "")}";
            _seekRow.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
            _centerKeys.Visibility = on ? Visibility.Visible : Visibility.Collapsed;

            _frame.Visibility = stuck ? Visibility.Collapsed : Visibility.Visible;
            _message.Visibility = stuck ? Visibility.Visible : Visibility.Collapsed;
            _cover.Visibility = show.Seen || stuck ? Visibility.Collapsed : Visibility.Visible;
            _cover.Opacity = phase == MvPhase.On ? 1 : 0.65;

            _retry.Visibility = phase is MvPhase.Held or MvPhase.Failed ? Visibility.Visible : Visibility.Collapsed;
            _leave.Style = (Style)Application.Current.Resources[phase == MvPhase.Blocked ? "TfPrimaryButtonStyle" : "TfSecondaryButtonStyle"];
            _messageTitle.Text = phase switch { MvPhase.Held => "MV 还没开始放", MvPhase.Failed => "MV 停下了", _ => "这里放不了这个 MV" };
            _hushing.Text = phase == MvPhase.Hushing ? $"正在请{show.Far}停下…" : "";
            _hushingBox.Visibility = phase == MvPhase.Hushing ? Visibility.Visible : Visibility.Collapsed;
            _messageText.Text = phase == MvPhase.Blocked && _services.PlaybackStore.Mv.Song()?.On == true
                ? show.Why + "歌接着放，不受影响。" : show.Why;

            AutomationProperties.SetName(this, stuck ? $"《{show.Track.Title}》的 MV，{_messageTitle.Text}" : $"《{show.Track.Title}》的 MV");
            UpdateLayoutMetrics();

            if (changed || seenChanged)
            {
                if (stuck)
                {
                    _menu?.Hide(); // 开着菜单时键盘归菜单，播放键就管不到歌了
                    _danmaku.StopAndClear();
                    Restyle();
                    Speak(_messageText);
                }
                else if (phase == MvPhase.Hushing) Speak(_hushing);
                Wake();
            }

            // 焦点留在这一层自己身上：空格就能播放、暂停，也不会落到已经收起的按钮上
            if (opening || changed && (stuck || !HoldsFocus()))
            {
                DispatcherQueue.TryEnqueue(() => { if (_drawn is not null) Focus(FocusState.Programmatic); });
            }
        }

        if (opening)
        {
            OnPlayerChanged(_services.MvScreen);
            SyncTitleBarChrome();
            DispatcherQueue.TryEnqueue(SyncTitleBarChrome);
        }
        FitFrame();
        SyncDanmakuPause();
        _clock.Start();
        SyncClock();
    }

    private async Task LoadHotCommentsAsync(TrackItem track)
    {
        var version = ++_commentsVersion;
        _commentsCts?.Cancel();
        _commentsCts?.Dispose();
        var cts = new CancellationTokenSource();
        _commentsCts = cts;

        _hotComments = null;
        _danmaku.SetSnapshot(null);
        UpdateLayoutMetrics();

        HotCommentsSnapshot snapshot;
        try
        {
            snapshot = await _services.HotComments.LoadAsync(_services.ActiveRepository, track, cts.Token);
        }
        catch (OperationCanceledException)
        {
            return;
        }
        catch
        {
            return;
        }

        if (version != _commentsVersion || _track != track.Id) return;

        _hotComments = snapshot;
        UpdateLayoutMetrics();
        UpdateTalkVisual();
        _danmaku.SetSwitchEnabled(_services.HotComments.Enabled);
        _danmaku.SetSnapshot(snapshot);
        SyncDanmakuPause();
    }

    private void OnTalkToggleClick()
    {
        _services.HotComments.Toggle();
        Wake();
    }

    private void UpdateTalkVisual()
    {
        var on = _services.HotComments.Enabled;
        var high = IsHighContrast;
        var bright = high ? _ui.UIElementColor(UIElementType.Highlight) : DarkInk;
        var barColor = high ? _ui.UIElementColor(UIElementType.Highlight) : DarkTalkBar;
        var muted = high ? _ui.UIElementColor(UIElementType.ButtonText) : DarkInkMuted;

        _talk.Foreground = new SolidColorBrush(on ? bright : muted);
        _talkBar.Background = new SolidColorBrush(barColor);
        _talkBar.OpacityTransition = _ui.AnimationsEnabled ? new ScalarTransition { Duration = TimeSpan.FromMilliseconds(200) } : null;
        _talkBar.Opacity = on ? 1 : 0;

        var label = on ? "收起热评" : "热评";
        AutomationProperties.SetName(_talk, on ? "收起热评弹幕" : "开启热评弹幕");
        ToolTipService.SetToolTip(_talk, label);
    }

    private async Task SampleCoverForBackdropAsync()
    {
        var version = ++_coverSampleVersion;
        var source = _coverSample.Source;
        if (source is null) return;
        try
        {
            var sample = new RenderTargetBitmap();
            await sample.RenderAsync(_coverSample, 32, 32);
            if (!IsLoaded || version != _coverSampleVersion || !ReferenceEquals(source, _coverSample.Source)) return;
            var buffer = await sample.GetPixelsAsync();
            if (!IsLoaded || version != _coverSampleVersion || sample.PixelWidth <= 0 || sample.PixelHeight <= 0) return;
            var pixels = buffer.ToArray();
            _backdrop.SetCoverPixels(sample.PixelWidth, sample.PixelHeight, pixels);
        }
        catch (Exception) { }
    }

    private static void Speak(TextBlock text) =>
        FrameworkElementAutomationPeer.CreatePeerForElement(text)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);

    private bool HoldsFocus()
    {
        if (XamlRoot is null) return false;
        for (var node = FocusManager.GetFocusedElement(XamlRoot) as DependencyObject; node is not null; node = VisualTreeHelper.GetParent(node))
            if (ReferenceEquals(node, this)) return true;
        return false;
    }

    private void SyncClock()
    {
        var mv = _services.Mv;
        if (mv.Show is not { } show) return;
        var total = mv.Duration;
        var at = _scrubbing ? _scrubSeconds : mv.Position;

        var volume = _services.PlaybackStore.LocalVolume * 100.0;
        if (!_volumeDragging)
        {
            _syncing = true;
            if (Math.Abs(_volume.Value - volume) > 0.5) _volume.Value = volume;
            _syncing = false;
        }

        var canSeek = show.Phase == MvPhase.On;
        _progress.IsEnabled = _back.IsEnabled = _forward.IsEnabled = canSeek;
        _play.IsEnabled = mv.OwnsKeys;

        var waits = show.Phase is MvPhase.Opening or MvPhase.Hushing || show.Phase == MvPhase.On && mv.Waiting && (mv.Playing || !show.Seen);
        _progress.SongKey = $"{show.Track.Id}:{show.Item?.Id}";
        _progress.IsWaiting = waits;
        _progress.UpdateProgress(at, mv.Loaded, total, mv.Playing);

        var elapsedText = MvRules.Clock(at);
        var durationText = MvRules.Clock(total);
        if (_elapsed.Text != elapsedText) _elapsed.Text = elapsedText;
        if (_duration.Text != durationText) _duration.Text = durationText;

        _playIcon.SetActive(mv.Playing);
        _muteIcon.SetActive(volume <= 0.01);
        if (_busy.IsActive != waits) _busy.IsActive = waits;

        SyncDanmakuPause();
        if (!MayRest() && !_awake) Wake();
        else if (MayRest() && _awake && !_idle.IsEnabled) _idle.Start();
    }

    private void SyncDanmakuPause()
    {
        var mv = _services.Mv;
        var show = mv.Show;
        var paused = show is null
            || show.Phase != MvPhase.On
            || !show.Seen
            || !mv.Playing
            || !mv.Visible
            || _drawerOpen
            || _menu is not null;
        _danmaku.SetExternalPaused(paused);
    }

    // ---- 按钮的显示和淡出

    /// <summary>有画面、正在放、没在操作、没开抽屉和热评卡时才淡出；暂停或开着抽屉时不淡出。</summary>
    private bool MayRest() =>
        _services.Mv is { Playing: true, Show: { Phase: MvPhase.On, Seen: true } }
        && !_scrubbing
        && !_volumeDragging
        && _menu is null
        && !_drawerOpen
        && !_danmaku.HasOpenCard;

    private void Wake()
    {
        _idle.Stop();
        if (!_awake) Show(true);
        if (MayRest()) _idle.Start();
    }

    private void Rest()
    {
        _idle.Stop();
        if (!MayRest()) return;
        // 焦点不能留在看不见的按钮上
        if (HoldsFocus()) Focus(FocusState.Programmatic);
        Show(false);
    }

    private void Show(bool on)
    {
        _awake = on;
        var animate = _ui.AnimationsEnabled;
        foreach (var part in new UIElement[] { _close, _bottom, _shadeTop, _shadeBottom })
        {
            part.OpacityTransition = animate ? new ScalarTransition { Duration = FadeDuration } : null;
            part.Opacity = on ? 1 : 0;
        }
        _bottom.TranslationTransition = animate ? new Vector3Transition { Duration = FadeDuration } : null;
        _bottom.Translation = on ? Vector3.Zero : new Vector3(0, 14, 0);
        _close.IsHitTestVisible = _bottom.IsHitTestVisible = on;
        _danmaku.SetControlsVisible(on);
    }

    // ---- 操作

    private void OnPointerMoved(object sender, PointerRoutedEventArgs args)
    {
        // 布局一变，没动鼠标也会来一次
        var at = args.GetCurrentPoint(this).Position;
        _danmaku.OnHostPointerMoved(at);
        if (Math.Abs(at.X - _pointer.X) + Math.Abs(at.Y - _pointer.Y) < 2) return;
        _pointer = at;
        Wake();
    }

    private void OnTapped(object sender, TappedRoutedEventArgs args)
    {
        if (_danmaku.TryTapAt(args.GetPosition(this)))
        {
            args.Handled = true;
            _tap.Stop();
            Wake();
            return;
        }
        if (!_services.Mv.OwnsKeys) return;
        args.Handled = true;
        Focus(FocusState.Programmatic);
        _tap.Stop();
        _tap.Start(); // 等一下，双击是全屏
    }

    private void OnDoubleTapped(object sender, DoubleTappedRoutedEventArgs args)
    {
        if (_danmaku.HitTestAt(args.GetPosition(this)))
        {
            args.Handled = true;
            _tap.Stop();
            return;
        }
        if (!_services.Mv.OwnsKeys) return;
        args.Handled = true;
        _tap.Stop();
        ToggleFull();
    }

    private void ToggleFull() => _services.MainWindow?.ToggleImmersiveFullScreen();

    /// <summary>空格暂停、左右键跳 5 秒、F 全屏。Esc 在主窗口那里按先后处理。</summary>
    private void OnKeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || !_services.Mv.OwnsKeys || Held(VirtualKey.Control) || Held(VirtualKey.Menu) || Held(VirtualKey.Shift)) return;
        Action? act = args.Key switch
        {
            VirtualKey.Space => _services.Mv.Toggle,
            VirtualKey.Left => () => _services.Mv.Jump(-5),
            VirtualKey.Right => () => _services.Mv.Jump(5),
            VirtualKey.F => ToggleFull,
            _ => null,
        };
        if (act is null) return;
        args.Handled = true;
        if (args.KeyStatus.WasKeyDown && (args.Key is VirtualKey.Space or VirtualKey.F)) return; // 按住不放只算一次
        act();

        static bool Held(VirtualKey key) => InputKeyboardSource.GetKeyStateForCurrentThread(key).HasFlag(CoreVirtualKeyStates.Down);
    }

    private void OnProgressScrubStarted(object? sender, double seconds)
    {
        _scrubbing = true;
        _scrubSeconds = seconds;
        _elapsed.Text = MvRules.Clock(seconds);
        Wake();
    }

    private void OnProgressScrubChanged(object? sender, double seconds)
    {
        _scrubSeconds = seconds;
        _elapsed.Text = MvRules.Clock(seconds);
    }

    private void OnProgressScrubCanceled(object? sender, EventArgs args)
    {
        _scrubbing = false;
        Wake();
    }

    private void OnProgressSeekCommitted(object? sender, double seconds)
    {
        _scrubbing = false;
        _services.Mv.SeekTo(seconds);
        Wake();
    }

    private void ShowMenu()
    {
        if (_services.Mv.Show is not { } show) return;
        var canManage = MvAdmin.CanManage(show.Track, _services);
        if (show.Items.Count <= 1)
        {
            if (canManage) _ = OpenPickerAsync(show.Track);
            return;
        }
        var menu = new MenuFlyout();
        foreach (var item in show.Items)
        {
            var cannot = _services.MvVerdictOf(item).Fit == MvFit.No;
            var facts = MvRules.Facts(item);
            var row = new ToggleMenuFlyoutItem
            {
                Text = item.Name + (facts.Length > 0 ? $"　{facts}" : "") + (cannot ? "　这台电脑放不了" : ""),
                IsChecked = item.Id == show.Item?.Id,
                IsEnabled = !cannot,
            };
            row.Click += (_, _) => _services.Mv.Swap(item);
            menu.Items.Add(row);
        }
        if (canManage)
        {
            menu.Items.Add(new MenuFlyoutSeparator());
            var admin = new MenuFlyoutItem { Text = "指定或取消" };
            ToolTipService.SetToolTip(admin, "改过以后，大家看到的都是新的");
            admin.Click += (_, _) =>
            {
                menu.Hide();
                _ = OpenPickerAsync(show.Track);
            };
            menu.Items.Add(admin);
        }
        menu.Closed += (_, _) =>
        {
            if (ReferenceEquals(_menu, menu)) _menu = null;
            SyncDanmakuPause();
            Wake();
        };
        _menu = menu;
        SyncDanmakuPause();
        Wake();
        menu.ShowAt(_swap);
    }

    private async Task OpenPickerAsync(TrackItem track)
    {
        var root = XamlRoot ?? _services.MainWindow?.Content?.XamlRoot;
        if (root is not null) await MvAdmin.ShowPickerAsync(root, track);
    }

    /// <summary>
    /// MV 背景层：按封面颜色做模糊饱和延伸；视频出画面后在画面四边向黑收口，
    /// 让比例不合的窗口（扁窗、窄窗）和视频自带黑边自然融合，无接缝也不占播放帧率。
    /// </summary>
    private sealed class MvBackdropCanvas : UserControl
    {
        private readonly CanvasControl _canvas = new() { IsHitTestVisible = false, ClearColor = Microsoft.UI.Colors.Black };
        private byte[]? _pixels;
        private int _pixelW, _pixelH;
        private CanvasBitmap? _bitmap;
        private bool _bitmapDirty;
        private Rect _videoFrame;
        private bool _videoVisible;
        private bool _stuck;
        private bool _highContrast;
        private Color _highContrastWindow = Microsoft.UI.Colors.Black;

        public MvBackdropCanvas()
        {
            IsHitTestVisible = false;
            IsTabStop = false;
            AutomationProperties.SetAccessibilityView(this, AccessibilityView.Raw);
            _canvas.Draw += OnDraw;
            _canvas.CreateResources += (_, _) =>
            {
                _bitmap?.Dispose();
                _bitmap = null;
                _bitmapDirty = _pixels is not null;
            };
            Content = _canvas;
            Unloaded += (_, _) =>
            {
                _bitmap?.Dispose();
                _bitmap = null;
            };
        }

        public void SetCoverPixels(int width, int height, byte[] pixels)
        {
            if (width <= 0 || height <= 0 || pixels.Length < width * height * 4) return;
            _pixelW = width;
            _pixelH = height;
            _pixels = pixels;
            _bitmapDirty = true;
            _canvas.Invalidate();
        }

        public void ClearCover()
        {
            _pixels = null;
            _bitmapDirty = true;
            _canvas.Invalidate();
        }

        public void SetVideoFrame(Rect frame, bool videoVisible, bool stuck)
        {
            if (_videoFrame == frame && _videoVisible == videoVisible && _stuck == stuck) return;
            _videoFrame = frame;
            _videoVisible = videoVisible;
            _stuck = stuck;
            _canvas.Invalidate();
        }

        public void SetHighContrast(bool highContrast, Color windowColor)
        {
            _highContrast = highContrast;
            _highContrastWindow = windowColor;
            _canvas.Invalidate();
        }

        private void OnDraw(CanvasControl sender, CanvasDrawEventArgs args)
        {
            var w = (float)sender.ActualWidth;
            var h = (float)sender.ActualHeight;
            if (w < 2 || h < 2) return;
            var ds = args.DrawingSession;

            if (_highContrast)
            {
                ds.Clear(_highContrastWindow);
                return;
            }

            ds.Clear(Microsoft.UI.Colors.Black);

            if (_bitmapDirty)
            {
                _bitmap?.Dispose();
                _bitmap = null;
                if (_pixels is not null && _pixelW > 0 && _pixelH > 0)
                {
                    _bitmap = CanvasBitmap.CreateFromBytes(sender, _pixels, _pixelW, _pixelH, DirectXPixelFormat.B8G8R8A8UIntNormalized);
                }
                _bitmapDirty = false;
            }

            if (_bitmap is not null)
            {
                // 放大 1.24 倍（四周外溢 12%）并做高饱和柔和模糊，与网页 .mv-back 一致
                var side = Math.Max(w, h) * 1.24f;
                var dest = new Rect((w - side) / 2, (h - side) / 2, side, side);
                using var sat = new SaturationEffect { Source = _bitmap, Saturation = 1.35f };
                using var blur = new GaussianBlurEffect { Source = sat, BlurAmount = 3.2f, BorderMode = EffectBorderMode.Hard };
                ds.DrawImage(blur, dest, _bitmap.Bounds, 1f, CanvasImageInterpolation.HighQualityCubic);
                ds.FillRectangle(0, 0, w, h, Color.FromArgb(_stuck ? (byte)136 : (byte)86, 0, 0, 0));
            }
            else if (_stuck)
            {
                // 封面还没来时的深色兜底
                ds.FillRectangle(0, 0, w, h, Color.FromArgb(255, 13, 20, 23));
            }

            if (!_videoVisible || _videoFrame.Width <= 0 || _videoFrame.Height <= 0) return;

            var fx = (float)_videoFrame.X;
            var fy = (float)_videoFrame.Y;
            var fw = (float)_videoFrame.Width;
            var fh = (float)_videoFrame.Height;
            var fr = fx + fw;
            var fb = fy + fh;

            // 画面底托收黑，贴着画面四边 76px 向外柔化到透明，盖掉自带黑边接缝
            ds.FillRectangle(fx, fy, fw, fh, Microsoft.UI.Colors.Black);
            const float feather = 76f;

            if (fx > 0.5f)
            {
                var start = fx - feather;
                using var brush = new CanvasLinearGradientBrush(sender, new[]
                {
                    new CanvasGradientStop { Position = 0f, Color = Color.FromArgb(0, 0, 0, 0) },
                    new CanvasGradientStop { Position = 0.78f, Color = Color.FromArgb(195, 0, 0, 0) },
                    new CanvasGradientStop { Position = 1f, Color = Microsoft.UI.Colors.Black },
                }) { StartPoint = new Vector2(start, 0), EndPoint = new Vector2(fx, 0) };
                ds.FillRectangle(start, 0, feather, h, brush);
            }

            if (fr < w - 0.5f)
            {
                var end = fr + feather;
                using var brush = new CanvasLinearGradientBrush(sender, new[]
                {
                    new CanvasGradientStop { Position = 0f, Color = Microsoft.UI.Colors.Black },
                    new CanvasGradientStop { Position = 0.22f, Color = Color.FromArgb(195, 0, 0, 0) },
                    new CanvasGradientStop { Position = 1f, Color = Color.FromArgb(0, 0, 0, 0) },
                }) { StartPoint = new Vector2(fr, 0), EndPoint = new Vector2(end, 0) };
                ds.FillRectangle(fr, 0, feather, h, brush);
            }

            if (fy > 0.5f)
            {
                var start = fy - feather;
                using var brush = new CanvasLinearGradientBrush(sender, new[]
                {
                    new CanvasGradientStop { Position = 0f, Color = Color.FromArgb(0, 0, 0, 0) },
                    new CanvasGradientStop { Position = 0.78f, Color = Color.FromArgb(195, 0, 0, 0) },
                    new CanvasGradientStop { Position = 1f, Color = Microsoft.UI.Colors.Black },
                }) { StartPoint = new Vector2(0, start), EndPoint = new Vector2(0, fy) };
                ds.FillRectangle(0, start, w, feather, brush);
            }

            if (fb < h - 0.5f)
            {
                var end = fb + feather;
                using var brush = new CanvasLinearGradientBrush(sender, new[]
                {
                    new CanvasGradientStop { Position = 0f, Color = Microsoft.UI.Colors.Black },
                    new CanvasGradientStop { Position = 0.22f, Color = Color.FromArgb(195, 0, 0, 0) },
                    new CanvasGradientStop { Position = 1f, Color = Color.FromArgb(0, 0, 0, 0) },
                }) { StartPoint = new Vector2(0, fb), EndPoint = new Vector2(0, end) };
                ds.FillRectangle(0, fb, w, feather, brush);
            }
        }
    }
}
