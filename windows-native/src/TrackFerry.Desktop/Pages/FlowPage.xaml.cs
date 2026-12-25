using System.Collections.ObjectModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Automation.Provider;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Shapes;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Design;
using TrackFerry.Desktop.Services;
using Windows.Foundation;
using Windows.System;
using Windows.UI;

namespace TrackFerry.Desktop.Pages;

public sealed partial class FlowPage : Page
{
    private readonly AppServices _services = AppServices.Instance;
    private FlowHistory _flows = new();
    private ITrackFerryApiClient? _api; // 正在订阅的那个，换了服务器要从它身上退掉
    private CancellationTokenSource? _life; // 页面关了或换了服务器就取消
    private int _loads;
    private string _filterDeviceId = string.Empty;
    private readonly ObservableCollection<RowSlot> _rows = new();
    private CommandFlowRecord? _picked; // 点开正在看的；空的表示跟着最新的走
    private string? _opened; // 展开的那段连播里的一首
    private readonly Dictionary<string, IReadOnlyList<CommandFlowRecord>> _older = new(); // 点开连播时读到的，按音箱放，只给点开的那段用
    private readonly HashSet<string> _reading = new(); // 正在读哪几台音箱，连点不重复读

    public FlowPage()
    {
        InitializeComponent();
        HistoryList.ItemTemplate = new RowFactory(this);
        HistoryList.ItemsSource = _rows;
        Scroller.VerticalAnchorRatio = double.NaN; // 位置由 Restore 保持，不让系统再挪一次
        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        _services.ThemeManager.ThemeChanged += OnThemeChanged;
        _services.RepositoryModeChanged += OnServerChanged;
        Attach();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        _services.ThemeManager.ThemeChanged -= OnThemeChanged;
        _services.RepositoryModeChanged -= OnServerChanged;
        Detach();
    }

    private void OnServerChanged(object? sender, EventArgs e) => DispatcherQueue.TryEnqueue(() =>
    {
        if (_life is not null && !ReferenceEquals(_api, _services.ApiClient)) Attach();
    });

    /// <summary>订阅现在的服务器并读一遍。换了服务器，原来的记录不留。</summary>
    private void Attach()
    {
        Detach();
        if (_api is not null && !ReferenceEquals(_api, _services.ApiClient))
        {
            _flows = new FlowHistory();
            _older.Clear();
            _opened = null;
            _filterDeviceId = string.Empty;
            Follow();
            RenderAll();
        }
        _api = _services.ApiClient;
        _life = new CancellationTokenSource();
        _flows.Interrupt(); // 离开页面这段时间没在听
        _api.LiveFlowReceived += OnLiveFlowReceived;
        _api.LiveConnected += OnLiveConnected;
        _ = ReloadAsync(_api, _life.Token);
    }

    private void Detach()
    {
        if (_api is not null)
        {
            _api.LiveFlowReceived -= OnLiveFlowReceived;
            _api.LiveConnected -= OnLiveConnected;
        }
        _life?.Cancel();
        _life?.Dispose();
        _life = null;
        _reading.Clear();
    }

    /// <summary>重连上了：断线期间的从历史里补。</summary>
    private void OnLiveConnected(object? sender, EventArgs e) => DispatcherQueue.TryEnqueue(() =>
    {
        if (_life is null || !ReferenceEquals(sender, _api)) return;
        _flows.Interrupt();
        _ = LoadHistoryAsync(_api!, _life.Token);
    });

    private void OnThemeChanged(object? sender, ThemePreset preset) => DispatcherQueue.TryEnqueue(() =>
    {
        if (_life is null) return;
        RenderAll();
        // 颜色变了，画着的每行原地重画，焦点和位置不动；没画的滚到时再画
        for (var i = 0; i < _rows.Count; i++)
            if (HistoryList.TryGetElement(i) is RowButton button) FillRow(button, _rows[i].Row);
    });

    private void OnLiveFlowReceived(object? sender, CommandFlowRecord record)
    {
        DispatcherQueue.TryEnqueue(() =>
        {
            if (_life is null || !ReferenceEquals(sender, _api)) return;
            var news = _flows.IsNews(record, _filterDeviceId);
            if (record.Replaces.Length > 0)
            {
                if (_picked?.Id == record.Replaces) _picked = record;
                if (_opened == record.Replaces) _opened = record.Id;
                foreach (var slot in _rows) // 同一行换了编号，不当成另一行
                {
                    if (slot.Row.Key == record.Replaces) slot.Row = slot.Row with { Key = record.Id };
                    else if (slot.Row.Key == $"+{record.Replaces}") slot.Row = slot.Row with { Key = $"+{record.Id}" };
                }
            }
            if (!_flows.Merge(record)) return;
            if (_picked is not null && news) ShowNewer(true);
            RenderAll();
        });
    }

    private async Task ReloadAsync(ITrackFerryApiClient api, CancellationToken ct)
    {
        var speakers = await api.GetSpeakersAsync(ct);
        if (ct.IsCancellationRequested) return;
        var onlineCount = speakers.Count(s => string.Equals(s.Presence, "online", StringComparison.OrdinalIgnoreCase));
        LivePulseSummaryText.Text = onlineCount > 0 ? $"{onlineCount} 台音箱实时监听中" : "当前没有音箱在听";

        BuildEarsFilter(speakers);
        River.Listening = speakers.Where(s => s.InAccount && string.Equals(s.Presence, "online", StringComparison.OrdinalIgnoreCase))
            .Select(s => string.IsNullOrWhiteSpace(s.Alias) ? s.Name : s.Alias).ToArray();
        var sources = await api.GetEnabledSourcesAsync(ct);
        if (ct.IsCancellationRequested) return;
        River.EnabledSources = sources;
        await LoadHistoryAsync(api, ct);
    }

    private async Task LoadHistoryAsync(ITrackFerryApiClient api, CancellationToken ct)
    {
        var load = ++_loads;
        var read = await api.GetRecentFlowsAsync(ct);
        if (ct.IsCancellationRequested || load != _loads) return; // 又重连过，用后读的那份
        _flows.Reload(read);
        if (_picked is { Progress.Open: true } && _flows.Items.All(flow => flow.Id != _picked.Id)) Follow();
        RenderAll();
    }

    private void BuildEarsFilter(IReadOnlyList<SpeakerDevice> speakers)
    {
        var palette = _services.ThemeManager.CurrentPalette;
        EarsFilterPanel.Children.Clear();

        void AddChip(string id, string label)
        {
            var active = _filterDeviceId == id;
            var btn = new Button
            {
                Content = label,
                FontSize = 12,
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(12, 5, 12, 5),
                Background = active ? new SolidColorBrush(palette.Stone) : new SolidColorBrush(palette.Elevated),
                Foreground = active ? new SolidColorBrush(palette.Bg) : new SolidColorBrush(palette.Ink2),
                BorderBrush = new SolidColorBrush(palette.Line),
                BorderThickness = new Thickness(1)
            };
            btn.Click += (_, _) =>
            {
                _filterDeviceId = id;
                Follow();
                BuildEarsFilter(speakers);
                RenderAll();
            };
            EarsFilterPanel.Children.Add(btn);
        }

        AddChip(string.Empty, "全部音箱");
        foreach (var s in speakers.Where(d => d.InAccount))
        {
            AddChip(s.DeviceId, string.IsNullOrWhiteSpace(s.Alias) ? s.Name : s.Alias);
        }
    }

    private IReadOnlyList<CommandFlowRecord> Filtered(bool cuts = false) => _flows.Items
        .Where(flow => (cuts || !flow.Cut) && (_filterDeviceId.Length == 0 || flow.DeviceId.Length == 0 || flow.DeviceId == _filterDeviceId)).ToList();

    private void Follow()
    {
        _picked = null;
        ShowNewer(false);
    }

    /// <summary>正在看点开的那条时来了新的，只提示，不切走。</summary>
    private void ShowNewer(bool show)
    {
        if (show == (NewerBtn.Visibility == Visibility.Visible)) return;
        NewerBtn.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        if (show) FrameworkElementAutomationPeer.CreatePeerForElement(NewerBtn)?.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
    }

    private void OnNewerClick(object sender, RoutedEventArgs e)
    {
        Follow();
        RenderAll();
    }

    private void Pick(CommandFlowRecord flow, string? row = null)
    {
        _picked = flow;
        if (flow.Id == Filtered().FirstOrDefault()?.Id) ShowNewer(false);
        RenderAll(row);
        River.Replay();
    }

    private async void OnRowClick(object sender, RoutedEventArgs e)
    {
        var row = ((RowButton)sender).Row;
        if (row.Chain.Length == 0)
        {
            Pick(row.Flow);
            return;
        }
        _opened = row.Open ? null : row.Flow.Id;
        if (row.Open)
        {
            // 看的就是这一段，收起后照旧跟着最新的走
            if (_rows.Any(slot => slot.Row.InChain && slot.Row.Key == _picked?.Id)) Follow();
            RenderAll(row.Key);
            return;
        }
        Pick(row.Flow, row.Key);
        var device = row.Flow.DeviceId;
        if (_api is not { } api || _life is not { } life || !_reading.Add(device)) return;
        var songs = await api.GetSpeakerSongsAsync(device, life.Token);
        if (life.IsCancellationRequested) return;
        _reading.Remove(device);
        if (songs is null)
        {
            if (!_rows.Any(slot => slot.Row.Open && slot.Row.Flow.DeviceId == device)) return; // 已经收起了，不用再说
            _services.MainWindow?.ShowToast("没读到这段连播更早的歌，收起后再点开重试", MainWindow.ToastKind.Error);
            return;
        }
        _older[device] = songs;
        RenderAll();
    }

    /// <summary>row 是刚点开或收起的那一行，画完要看得到它。</summary>
    private void RenderAll(string? row = null)
    {
        var held = Hold(row);
        var filtered = Filtered();
        if (_picked is not null) _picked = _flows.Items.FirstOrDefault(f => f.Id == _picked.Id) ?? _picked;
        var focus = _picked ?? filtered.FirstOrDefault();
        FocusPanel.Visibility = focus is null ? Visibility.Collapsed : Visibility.Visible;
        River.Show(focus);
        if (focus is not null) RenderFocus(focus);
        var opened = filtered.FirstOrDefault(flow => flow.Id == _opened)?.DeviceId ?? "";
        RenderHistory(FlowRow.Gather(Filtered(cuts: true), _opened, focus?.Id, _older.GetValueOrDefault(opened)));
        Restore(held);
    }

    private sealed record Held(string? Focused, FocusState Focus, string? Row, double Top, bool Clicked);

    private double TopOf(UIElement row) => row.TransformToVisual(Scroller).TransformPoint(new Point(0, 0)).Y;

    private int RowAt(string? key)
    {
        for (var i = 0; i < _rows.Count; i++)
            if (_rows[i].Row.Key == key) return i;
        return -1;
    }

    private RowButton? FocusedRow() =>
        XamlRoot is { } root && FocusManager.GetFocusedElement(root) is RowButton button && HistoryList.GetElementIndex(button) is var at && at >= 0 && at < _rows.Count ? button : null;

    /// <summary>重画前记下键盘焦点在哪行，以及哪一行要留在原处：点的那行，看得见的焦点行，或列表已经滚上去时最上面那行。</summary>
    private Held Hold(string? clicked)
    {
        var button = FocusedRow();
        var focused = button is null ? null : _rows[HistoryList.GetElementIndex(button)].Row.Key;
        var focus = button?.FocusState is { } state && state != FocusState.Unfocused ? state : FocusState.Programmatic;
        if (RowAt(clicked) is >= 0 and var at && HistoryList.TryGetElement(at) is { } row) return new(focused, focus, clicked, TopOf(row), true);
        if (button is not null && TopOf(button) is var top && top > -button.ActualHeight && top < Scroller.ViewportHeight) return new(focused, focus, focused, top, false);
        if (_rows.Count > 0 && XamlRoot is not null && TopOf(HistoryList) < 0)
            for (var i = 0; i < _rows.Count; i++)
                if (HistoryList.TryGetElement(i) is RowButton first && TopOf(first) is var y && y > -first.ActualHeight)
                    return new(focused, focus, _rows[i].Row.Key, y, false);
        return new(focused, focus, null, 0, false);
    }

    private void Restore(Held held)
    {
        if (held.Focused is null && held.Row is null) return;
        Scroller.UpdateLayout();
        int focused = RowAt(held.Focused), index = RowAt(held.Row);
        // 焦点那行被移动过，会丢焦点，还给它
        if (focused >= 0 && (FocusedRow() is not { } now || HistoryList.GetElementIndex(now) != focused) && HistoryList.GetOrCreateElement(focused) is RowButton lost)
        {
            Scroller.UpdateLayout();
            lost.Focus(held.Focus);
        }
        if (index < 0 || HistoryList.GetOrCreateElement(index) is not RowButton row) return;
        Scroller.UpdateLayout();
        // 刚展开的，下面留出几行，能看到这段的开头
        var top = held.Clicked && _rows[index].Row.Open ? Math.Clamp(held.Top, 0, Math.Max(0, Scroller.ViewportHeight - row.ActualHeight * 4)) : held.Top;
        var moved = TopOf(row) - top;
        if (Math.Abs(moved) >= 1) Scroller.ChangeView(null, Scroller.VerticalOffset + moved, null, true);
    }

    private static string SourceName(string? source, string? origin = null) =>
        TrackFerry.CoreBridge.Models.SourceNames.DisplayName(source, origin) is { Length: > 0 } name
            ? name
            : TrackFerry.CoreBridge.Models.SourceNames.Of(source);

    private void RenderFocus(CommandFlowRecord flow)
    {
        var palette = _services.ThemeManager.CurrentPalette;
        FocusSpokenText.Text = $"“{flow.SpokenText}”";
        FocusOutcomeText.Text = flow.Decision == "native" ? "交给小爱" : flow.Outcome;
        FocusTrackText.Text = string.IsNullOrWhiteSpace(flow.MatchedTitle)
            ? flow.IntentSummary
            : string.Join(" — ", new[] { flow.MatchedTitle, flow.MatchedArtist }.Where(value => !string.IsNullOrWhiteSpace(value)));
        var focusSrc = flow.Decision == "native" ? "xiaomi" : flow.MatchedSource;
        var focusOrigin = flow.Decision == "native" ? "" : flow.MatchedOrigin;
        FocusSourceIcon.SetSource(focusSrc, focusOrigin, size: 14);
        FocusSourceText.Text = SourceName(focusSrc, focusOrigin);
        FocusTotalMsText.Text = Duration(flow.TotalMs);
        FocusDeviceTimeText.Text = $"{flow.DeviceName} · {flow.Timestamp.LocalDateTime:HH:mm:ss}";

        // 分段耗时比例条（Scrub）
        ScrubBarGrid.Children.Clear();
        ScrubBarGrid.ColumnDefinitions.Clear();
        ScrubLegendPanel.Children.Clear();

        var stageColors = new[]
        {
            palette.Stone,
            Color.FromArgb(255, 62, 138, 126),
            Color.FromArgb(255, 198, 146, 72),
            Color.FromArgb(255, 114, 134, 178),
            Color.FromArgb(255, 92, 160, 108)
        };

        var totalStageMs = Math.Max(1, flow.Stages.Sum(s => Math.Max(40, s.DurationMs)));
        for (var i = 0; i < flow.Stages.Count; i++)
        {
            var st = flow.Stages[i];
            var col = stageColors[i % stageColors.Length];
            var weight = Math.Max(40, st.DurationMs) / (double)totalStageMs;
            ScrubBarGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(weight, GridUnitType.Star) });

            var bar = new Border
            {
                Background = new SolidColorBrush(col),
                Margin = new Thickness(i == 0 ? 0 : 1, 0, i == flow.Stages.Count - 1 ? 0 : 1, 0),
                CornerRadius = new CornerRadius(i == 0 ? 5 : 1, i == flow.Stages.Count - 1 ? 5 : 1, i == flow.Stages.Count - 1 ? 5 : 1, i == 0 ? 5 : 1)
            };
            Grid.SetColumn(bar, i);
            ScrubBarGrid.Children.Add(bar);

            var legendItem = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
            legendItem.Children.Add(new Ellipse { Width = 7, Height = 7, Fill = new SolidColorBrush(col), VerticalAlignment = VerticalAlignment.Center });
            legendItem.Children.Add(new TextBlock { Text = $"{st.Label} {Duration(st.DurationMs)}".TrimEnd(), FontSize = 11.5, Foreground = new SolidColorBrush(palette.Ink2) });
            ScrubLegendPanel.Children.Add(legendItem);
        }

        // 渡河节点步骤卡片
        StageNodesGrid.Children.Clear();
        StageNodesGrid.ColumnDefinitions.Clear();
        for (var i = 0; i < flow.Stages.Count; i++)
        {
            var st = flow.Stages[i];
            StageNodesGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var card = new Border
            {
                CornerRadius = new CornerRadius(12),
                Background = new SolidColorBrush(palette.Bg),
                BorderBrush = new SolidColorBrush(palette.Line),
                BorderThickness = new Thickness(1),
                Padding = new Thickness(12, 10, 12, 10),
                Child = new StackPanel
                {
                    Spacing = 4,
                    Children =
                    {
                        new TextBlock { Text = $"{i + 1}. {st.Label}", FontSize = 12.5, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(palette.Ink) },
                        new TextBlock { Text = Duration(st.DurationMs), Visibility = st.DurationMs > 0 ? Visibility.Visible : Visibility.Collapsed, FontSize = 11, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, Foreground = new SolidColorBrush(stageColors[i % stageColors.Length]) },
                        new TextBlock { Text = st.Detail, FontSize = 11.5, Foreground = new SolidColorBrush(palette.Ink2), TextWrapping = TextWrapping.Wrap }
                    }
                }
            };
            Grid.SetColumn(card, i);
            StageNodesGrid.Children.Add(card);
        }
    }

    private static string Duration(int ms) => ms > 0 ? $"{ms:N0} ms" : "";

    /// <summary>行按 Key 增、删、移动，只重画变了的。</summary>
    private void RenderHistory(IReadOnlyList<FlowRow> rows)
    {
        FlowRow.Arrange(_rows, rows, slot => slot.Row.Key, row => new RowSlot(row));
        for (var i = 0; i < rows.Count; i++)
        {
            if (_rows[i].Row == rows[i]) continue;
            _rows[i].Row = rows[i];
            if (HistoryList.TryGetElement(i) is RowButton button) FillRow(button, rows[i]);
        }
    }

    private sealed class RowSlot(FlowRow row)
    {
        public FlowRow Row = row;
    }

    /// <summary>滚出去的行收回来，换上别的内容再用。</summary>
    private sealed partial class RowFactory(FlowPage page) : IElementFactory
    {
        private readonly Stack<RowButton> _spare = new();

        public UIElement GetElement(ElementFactoryGetArgs args)
        {
            if (!_spare.TryPop(out var button))
            {
                button = new RowButton
                {
                    Style = (Style)Application.Current.Resources["TfButtonStyle"], // 默认样式只给 Button 本身，子类要写明
                    HorizontalAlignment = HorizontalAlignment.Stretch,
                    HorizontalContentAlignment = HorizontalAlignment.Stretch,
                    CornerRadius = new CornerRadius(14),
                    Padding = new Thickness(16, 12, 16, 12),
                    BorderThickness = new Thickness(1)
                };
                button.Click += page.OnRowClick;
            }
            page.FillRow(button, ((RowSlot)args.Data).Row);
            return button;
        }

        public void RecycleElement(ElementFactoryRecycleArgs args) => _spare.Push((RowButton)args.Element);
    }

    /// <summary>连播那一行让读屏报出已展开还是已收起，也能直接展开收起。</summary>
    private sealed partial class RowButton : Button
    {
        public FlowRow Row = null!;
        protected override AutomationPeer OnCreateAutomationPeer() => new RowPeer(this);
    }

    private sealed partial class RowPeer(RowButton owner) : ButtonAutomationPeer(owner), IExpandCollapseProvider
    {
        public ExpandCollapseState ExpandCollapseState => owner.Row.Open ? ExpandCollapseState.Expanded : ExpandCollapseState.Collapsed;
        public void Expand() { if (!owner.Row.Open) Invoke(); }
        public void Collapse() { if (owner.Row.Open) Invoke(); }
        protected override object GetPatternCore(PatternInterface pattern) =>
            pattern == PatternInterface.ExpandCollapse && owner.Row.Chain.Length > 0 ? this : base.GetPatternCore(pattern);
    }

    private void FillRow(RowButton button, FlowRow row)
    {
        var turned = button.Row is { } old && old.Key == row.Key && old.Open != row.Open;
        button.Row = row;
        var palette = _services.ThemeManager.CurrentPalette;
        var item = row.Flow;
        var chain = row.Chain.Length > 0;
        var time = item.Timestamp.LocalDateTime.ToString("HH:mm");
        var grid = new Grid { ColumnSpacing = 12 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

        var left = new StackPanel { Spacing = 2 };
        left.Children.Add(new TextBlock
        {
            Text = chain ? row.Chain : $"“{item.SpokenText}”",
            FontSize = 13.5,
            FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            Foreground = new SolidColorBrush(palette.Ink)
        });
        var itemSrc = item.Decision == "native" ? "xiaomi" : item.MatchedSource;
        var itemOrigin = item.Decision == "native" ? "" : item.MatchedOrigin;
        var subRow = new Grid { VerticalAlignment = VerticalAlignment.Center };
        subRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        subRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        if (!chain && !string.IsNullOrWhiteSpace(itemSrc))
        {
            subRow.Children.Add(new Controls.SourceBadgeControl(itemSrc, itemOrigin, size: 13) { Margin = new Thickness(0, 0, 5, 0) });
        }
        var subText = new TextBlock
        {
            Text = chain ? item.DeviceName : $"{item.From} · {SourceName(itemSrc, itemOrigin)} · {item.MatchedTitle}",
            FontSize = 12,
            Foreground = new SolidColorBrush(palette.Ink2),
            TextTrimming = TextTrimming.CharacterEllipsis,
            VerticalAlignment = VerticalAlignment.Center
        };
        Grid.SetColumn(subText, 1);
        subRow.Children.Add(subText);
        left.Children.Add(subRow);
        if (item.Decision == "native" && long.TryParse(item.Id, out var cmdId))
        {
            var noteBar = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, Margin = new Thickness(0, 6, 0, 0) };
            foreach (var (noteVal, noteLabel) in new[] { ("playing", "放了歌"), ("spoke", "只说了话"), ("silent", "没响") })
            {
                var nv = noteVal;
                var nl = noteLabel;
                var nb = new Button
                {
                    Content = nl,
                    FontSize = 11,
                    Padding = new Thickness(8, 2, 8, 2),
                    CornerRadius = new CornerRadius(6),
                    Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
                    BorderBrush = new SolidColorBrush(palette.Line),
                    BorderThickness = new Thickness(1)
                };
                nb.Click += async (_, _) =>
                {
                    var r = await _services.ApiClient.SetCommandNativeNoteAsync(cmdId, nv);
                    _services.MainWindow?.ShowToast(r.Message);
                };
                noteBar.Children.Add(nb);
            }
            left.Children.Add(noteBar);
        }
        if (row.More) left.Children.Add(new TextBlock { Text = $"只显示最近 {FlowRow.Older} 条", FontSize = 12, Margin = new Thickness(0, 6, 0, 0), Foreground = new SolidColorBrush(palette.Ink3) });
        Grid.SetColumn(left, 0);
        grid.Children.Add(left);

        var right = new StackPanel { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        if (chain) right.Children.Add(new FontIcon
        {
            FontFamily = new FontFamily("Segoe Fluent Icons"),
            Glyph = row.Open ? "\uE70D" : "\uE76C",
            FontSize = 9.5,
            HorizontalAlignment = HorizontalAlignment.Right,
            Foreground = new SolidColorBrush(palette.Ink2)
        });
        else right.Children.Add(new TextBlock
        {
            Text = Duration(item.TotalMs),
            FontSize = 12.5,
            FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            HorizontalAlignment = HorizontalAlignment.Right,
            Foreground = new SolidColorBrush(palette.Stone)
        });
        right.Children.Add(new TextBlock
        {
            Text = time,
            FontSize = 11,
            HorizontalAlignment = HorizontalAlignment.Right,
            Foreground = new SolidColorBrush(palette.Ink3)
        });
        Grid.SetColumn(right, 1);
        grid.Children.Add(right);

        button.Content = grid;
        button.Margin = new Thickness(row.InChain ? 24 : 0, 0, 0, 0);
        button.Background = new SolidColorBrush(palette.Elevated);
        button.BorderBrush = new SolidColorBrush(row.Selected ? palette.Stone : palette.Line);
        AutomationProperties.SetName(button, chain ? $"{row.Chain}，{item.DeviceName}，{time}" : $"{item.SpokenText}，{subText.Text}，{time}{(row.More ? $"，只显示最近 {FlowRow.Older} 条" : "")}");
        AutomationProperties.SetItemStatus(button, row.Selected ? "正在看" : "");
        if (turned) FrameworkElementAutomationPeer.FromElement(button)?.RaisePropertyChangedEvent(
            ExpandCollapsePatternIdentifiers.ExpandCollapseStateProperty,
            row.Open ? ExpandCollapseState.Collapsed : ExpandCollapseState.Expanded,
            row.Open ? ExpandCollapseState.Expanded : ExpandCollapseState.Collapsed);
    }

    private async void OnTryRouteClick(object sender, RoutedEventArgs e) => await RunTryAsync();

    private async void OnTryKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.Enter) await RunTryAsync();
    }

    private async Task RunTryAsync()
    {
        var text = TryRouteInput.Text.Trim();
        if (string.IsNullOrEmpty(text) || _api is not { } api || _life is not { } life) return;
        TryRouteBtn.IsEnabled = false;
        Follow(); // 自己试的，出来就看，之后照旧跟着最新的走
        RenderAll();
        try
        {
            var flow = await api.SimulateVoiceCommandAsync("", text, life.Token); // 试一句不分音箱
            if (life.IsCancellationRequested) return;
            TryRouteInput.Text = string.Empty;
            var news = _flows.IsNews(flow);
            if (!_flows.MergeTry(flow, api.IsSandbox)) return; // 实时消息会送来
            if (_picked is not null && news) ShowNewer(true); // 等结果时又点开了别的
            RenderAll();
            if (_picked is null) River.Replay();
        }
        finally
        {
            TryRouteBtn.IsEnabled = true;
        }
    }
}
