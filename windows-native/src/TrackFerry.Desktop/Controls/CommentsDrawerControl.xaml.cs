using System.Numerics;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.State;
using TrackFerry.Desktop.Services;

namespace TrackFerry.Desktop.Controls;

public sealed partial class CommentsDrawerControl : UserControl
{
    private sealed class CommentVm
    {
        public string Id { get; init; } = string.Empty;
        public string Author { get; init; } = string.Empty;
        public string Content { get; init; } = string.Empty;
        public int Likes { get; init; }
        public DateTimeOffset CreatedAt { get; init; }
        public bool Expanded { get; set; }
    }

    private readonly AppServices _services = AppServices.Instance;
    private readonly List<CommentVm> _items = new();
    private TrackItem? _currentTrack;
    private bool _sortHot = true;
    private readonly CommentPaging _paging = new();
    private int _totalCount;
    private string? _highlightCommentId;

    public bool IsOpen => Visibility == Visibility.Visible;

    /// <summary>抽屉打开或收起时通知外面（例如 MV 页用来停/续弹幕和取消淡出）。</summary>
    public event EventHandler<bool>? IsOpenChanged;

    public CommentsDrawerControl()
    {
        InitializeComponent();
        var shadow = new ThemeShadow();
        DrawerCard.Shadow = shadow;
        DrawerCard.Translation = new Vector3(0, 0, 16);
        SizeChanged += (_, _) => UpdateDrawerWidth();
    }

    private void UpdateDrawerWidth()
    {
        if (ActualWidth <= 0) return;
        DrawerCard.Width = Math.Min(440, Math.Max(260, ActualWidth - 30));
    }

    public async Task OpenForTrackAsync(TrackItem track, string? highlightCommentId = null)
    {
        _currentTrack = track;
        _highlightCommentId = highlightCommentId;
        _sortHot = true;

        SongTitleText.Text = track.Title;
        SongArtistText.Text = track.ArtistName;
        var wasOpen = IsOpen;
        Visibility = Visibility.Visible;
        UpdateDrawerWidth();
        UpdateTabVisual();
        if (!wasOpen) IsOpenChanged?.Invoke(this, true);
        await LoadCommentsPageAsync(reset: true, locateId: highlightCommentId);
    }

    private async void OnMoreCommentsClick(object sender, RoutedEventArgs e)
    {
        if (_paging.Loading || (!_paging.HasMore && _paging.Error is null)) return;
        var first = _paging.Offset == 0;
        await LoadCommentsPageAsync(first, first ? _highlightCommentId : null);
    }

    private void UpdateCommentFooter()
    {
        CommentErrorText.Text = _paging.Error ?? "";
        CommentErrorText.Visibility = _paging.Error is null ? Visibility.Collapsed : Visibility.Visible;
        CommentMoreBtn.Visibility = _paging.HasMore || _paging.Error is not null ? Visibility.Visible : Visibility.Collapsed;
        CommentMoreBtn.IsEnabled = !_paging.Loading;
        CommentMoreBtn.Content = _paging.Loading ? "正在加载…" : _paging.Error is null ? "加载更多评论" : "重试";
    }

    private async Task LoadCommentsPageAsync(bool reset, string? locateId = null)
    {
        if (!IsOpen || _currentTrack is not { } track) return;
        if (reset)
        {
            _paging.Reset();
            _items.Clear();
            SourceSummaryText.Text = "网易云 · 正在加载…";
            CommentsListStack.Children.Clear();
            CommentsScroller.ChangeView(null, 0, null, true);
        }
        if (_paging.Begin() is not int version) return;
        UpdateCommentFooter();
        var tab = _sortHot ? "hot" : "new";
        CommentPage page;
        try
        {
            page = await _services.ActiveRepository.GetCommentsAsync(
                track.Id, track.Title, track.ArtistName, tab, _paging.Offset);
        }
        catch (Exception ex)
        {
            page = new CommentPage(track.Id, 1, 20, 0, false, [], Failed: true) { FailureReason = ex.Message };
        }
        if (!_paging.Complete(version, page)) return;
        UpdateCommentFooter();
        if (page.Failed)
        {
            if (reset) SourceSummaryText.Text = "网易云 · 评论加载失败";
            return;
        }

        foreach (var c in page.Items)
        {
            _items.Add(new CommentVm
            {
                Id = c.Id,
                Author = string.IsNullOrWhiteSpace(c.AuthorName) ? "网易云用户" : c.AuthorName,
                Content = c.Content,
                Likes = c.Likes,
                CreatedAt = c.CreatedAt,
                Expanded = !string.IsNullOrEmpty(_highlightCommentId) && c.Id == _highlightCommentId
            });
        }

        _totalCount = page.TotalCount > 0 ? page.TotalCount : _items.Count;
        SourceSummaryText.Text = _totalCount > 0 ? $"网易云　共 {_totalCount:N0} 条" : "网易云";

        RenderList();
        if (!reset) return;
        // 从气泡点进来的停在那一条（对齐 Comments.tsx 的 start），其余从第一条开始
        var target = string.IsNullOrEmpty(locateId)
            ? null
            : CommentsListStack.Children.OfType<StackPanel>().FirstOrDefault(b => b.Tag as string == locateId);
        if (target is null)
        {
            CommentsScroller.ChangeView(null, 0, null, true);
            return;
        }
        CommentsScroller.UpdateLayout();
        target.StartBringIntoView(new BringIntoViewOptions { AnimationDesired = false, VerticalAlignmentRatio = 0.5 });
    }

    public void Close()
    {
        if (!IsOpen) return;
        _paging.Reset();
        _currentTrack = null;
        Visibility = Visibility.Collapsed;
        IsOpenChanged?.Invoke(this, false);
    }

    public void RefreshTheme()
    {
        UpdateTabVisual();
        if (IsOpen) RenderList();
    }

    private void OnBackdropTapped(object sender, TappedRoutedEventArgs e) => Close();
    private void OnCloseClick(object sender, RoutedEventArgs e) => Close();

    private async void OnTabHotClick(object sender, RoutedEventArgs e)
    {
        if (_sortHot) return;
        _sortHot = true;
        UpdateTabVisual();
        await LoadCommentsPageAsync(reset: true);
    }

    private async void OnTabNewClick(object sender, RoutedEventArgs e)
    {
        if (!_sortHot) return;
        _sortHot = false;
        UpdateTabVisual();
        await LoadCommentsPageAsync(reset: true);
    }

    private void UpdateTabVisual()
    {
        var p = _services.ThemeManager.CurrentPalette;
        TabHotBtn.Background = _sortHot ? new SolidColorBrush(p.Stone) : new SolidColorBrush(Microsoft.UI.Colors.Transparent);
        TabHotBtn.Foreground = _sortHot ? new SolidColorBrush(p.Bg) : new SolidColorBrush(p.Ink2);
        TabNewBtn.Background = !_sortHot ? new SolidColorBrush(p.Stone) : new SolidColorBrush(Microsoft.UI.Colors.Transparent);
        TabNewBtn.Foreground = !_sortHot ? new SolidColorBrush(p.Bg) : new SolidColorBrush(p.Ink2);
    }

    private static string FormatLikes(int n)
    {
        if (n >= 100_000_000) return $"{n / 100_000_000.0:0.#}亿";
        if (n >= 10_000) return n >= 100_000 ? $"{Math.Round(n / 10_000.0):0}万" : $"{n / 10_000.0:0.#}万";
        return n.ToString("N0");
    }

    private void RenderList()
    {
        var p = _services.ThemeManager.CurrentPalette;
        CommentsListStack.Children.Clear();

        var ordered = _items;

        if (ordered.Count == 0)
        {
            if (_paging.Loading || _paging.Error is not null) return;
            CommentsListStack.Children.Add(new TextBlock
            {
                Text = "还没有评论",
                FontSize = 13.5,
                Foreground = new SolidColorBrush(p.Ink3),
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 64, 0, 0)
            });
            return;
        }

        for (var idx = 0; idx < ordered.Count; idx++)
        {
            var item = ordered[idx];
            var box = new StackPanel
            {
                Tag = item.Id,
                Spacing = 7,
                Padding = new Thickness(2, 16, 2, 15)
            };

            var header = new Grid();
            var leftMeta = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                Spacing = 10,
                VerticalAlignment = VerticalAlignment.Center
            };
            leftMeta.Children.Add(new TextBlock
            {
                Text = item.Author,
                FontSize = 12.5,
                FontWeight = Microsoft.UI.Text.FontWeights.Medium,
                Foreground = new SolidColorBrush(p.Ink2),
                MaxWidth = 220,
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            if (item.CreatedAt.Year > 2000)
            {
                leftMeta.Children.Add(new TextBlock
                {
                    Text = item.CreatedAt.Year.ToString(),
                    FontSize = 12,
                    Foreground = new SolidColorBrush(p.Ink3),
                    VerticalAlignment = VerticalAlignment.Center
                });
            }
            header.Children.Add(leftMeta);

            if (item.Likes > 0)
            {
                var likesMeta = new StackPanel
                {
                    Orientation = Orientation.Horizontal,
                    Spacing = 4,
                    HorizontalAlignment = HorizontalAlignment.Right,
                    VerticalAlignment = VerticalAlignment.Center
                };
                likesMeta.Children.Add(new FontIcon
                {
                    Glyph = "\uEB52",
                    FontSize = 10.5,
                    Foreground = new SolidColorBrush(p.Heart)
                });
                likesMeta.Children.Add(new TextBlock
                {
                    Text = FormatLikes(item.Likes),
                    FontSize = 12,
                    Foreground = new SolidColorBrush(p.Ink3)
                });
                header.Children.Add(likesMeta);
            }
            box.Children.Add(header);

            var isLong = item.Content.Length > 135;
            box.Children.Add(new TextBlock
            {
                Text = item.Content,
                FontSize = 15,
                LineHeight = 26,
                TextWrapping = TextWrapping.Wrap,
                MaxLines = isLong && !item.Expanded ? 6 : 0,
                Foreground = new SolidColorBrush(p.Ink)
            });

            if (isLong)
            {
                var foldBtn = new Button
                {
                    Content = item.Expanded ? "收起" : "展开",
                    FontSize = 12.5,
                    Padding = new Thickness(0, 3, 0, 3),
                    Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
                    BorderThickness = new Thickness(0),
                    Foreground = new SolidColorBrush(p.Ink2),
                    HorizontalAlignment = HorizontalAlignment.Left
                };
                foldBtn.Click += (_, _) =>
                {
                    item.Expanded = !item.Expanded;
                    RenderList();
                };
                box.Children.Add(foldBtn);
            }

            CommentsListStack.Children.Add(box);

            if (idx < ordered.Count - 1)
            {
                CommentsListStack.Children.Add(new Border
                {
                    Height = 1,
                    Background = new SolidColorBrush(p.Line)
                });
            }
        }

        if (!_paging.HasMore)
        {
            CommentsListStack.Children.Add(new TextBlock
            {
                Text = "没有更多了",
                FontSize = 12,
                Foreground = new SolidColorBrush(p.Ink3),
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 22, 0, 12)
            });
        }
    }
}
