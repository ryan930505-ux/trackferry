using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Shapes;
using global::Windows.Foundation;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.State;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Controls;
using TrackFerry.Desktop.Services;

namespace TrackFerry.Desktop.Pages;

public sealed partial class LibraryPage
{
    private FolderTreePayload? _folderTree;
    private FolderDetailPayload? _folderDetail;
    private string _activeFolderId = "";
    private string _folderChildSort = "name";
    private string _folderTrackSort = "";
    private readonly HashSet<string> _expandedFolders = new(StringComparer.Ordinal);
    private bool _folderSidebarOpen = true;
    private bool _suppressFolderRuleEvents;
    private int _folderPlayRequest;
    private CancellationTokenSource? _folderLoad;

    private void CancelFolderRequests()
    {
        _folderPlayRequest++;
        _folderLoad?.Cancel();
        _folderLoad = null;
        _folderDetail = null;
        if (_mode != "folders") _folderTree = null;
    }

    private int _folderTreeRenderLimit = 240;
    // 目录树每次都整棵重建：记下键盘焦点在哪一行的哪颗按钮，重建后放回去，不让焦点掉回页首。
    private string? _treeFocusId;
    private bool _treeFocusArrow;
    private int _folderChildRenderLimit = 48;

    private static readonly FontFamily FluentIconsFont = new("Segoe Fluent Icons");

    private async Task RefreshFoldersTabVisibilityAsync(int attempt = 0)
    {
        if (_services.ActiveRepository is not CoreMusicRepository core)
        {
            TabFoldersBtn.Visibility = Visibility.Collapsed;
            return;
        }
        try
        {
            var tree = await core.GetFoldersTreeAsync(summary: true);
            if (_mode != "wall" || !ReferenceEquals(core, _services.ActiveRepository)) return;
            TabFoldersBtn.Visibility = tree.Enabled && tree.Available ? Visibility.Visible : Visibility.Collapsed;
        }
        catch (HttpRequestException e) when (e.StatusCode is System.Net.HttpStatusCode.NotFound or System.Net.HttpStatusCode.Forbidden)
        {
            // 服务端没有这项（旧版本）或不让看：确定不显示。
            TabFoldersBtn.Visibility = Visibility.Collapsed;
        }
        catch
        {
            // 网络一时不通、服务端正忙：入口保持原样，过一会儿再问，别因为一次失败把文件夹页藏起来。
            if (attempt >= 3) return;
            await Task.Delay(TimeSpan.FromSeconds(5 << attempt));
            if (_mode == "wall" && IsLoaded && ReferenceEquals(core, _services.ActiveRepository))
                await RefreshFoldersTabVisibilityAsync(attempt + 1);
        }
    }

    private async Task LoadFoldersViewAsync(string folderId, bool resetTrackSort = true)
    {
        if (_services.ActiveRepository is not CoreMusicRepository core)
        {
            ShowFolderEmpty("当前数据源不支持文件夹视图。", allowResetRoot: false);
            return;
        }

        CancelFolderRequests();
        using var request = new CancellationTokenSource();
        _folderLoad = request;
        bool Current() => !request.IsCancellationRequested && _mode == "folders" &&
            ReferenceEquals(_folderLoad, request) && ReferenceEquals(_services.ActiveRepository, core);
        if (resetTrackSort)
        {
            _folderTrackSort = "";
            FolderTracksFilterBox.Text = "";
            FolderDetailScroll.ChangeView(null, 0, null, true);
        }
        _folderChildRenderLimit = 48;
        FolderBreadcrumbPanel.Children.Clear();
        ShowFolderEmpty("正在读取目录…", allowResetRoot: false);
        try
        {
            var tree = _folderTree ?? await core.GetFoldersTreeAsync(request.Token);
            if (!Current()) return;
            _folderTree = tree;
            TabFoldersBtn.Visibility = tree.Enabled && tree.Available ? Visibility.Visible : Visibility.Collapsed;
            if (!tree.Enabled || !tree.Available)
            {
                ShowFolderEmpty(!tree.Enabled ? "文件夹视图已在服务端设置中关闭。" : "当前曲库暂无目录信息，请重新同步曲库。", false);
                return;
            }
            if (string.IsNullOrWhiteSpace(folderId)) folderId = tree.RootId;
            _activeFolderId = folderId;
            ExpandAncestorsInTree(folderId);
            RenderFolderTreeList();
            var detail = await core.GetFolderDetailAsync(folderId, _folderChildSort, _folderTrackSort, request.Token);
            if (!Current()) return;
            if (detail == null || detail.Folder.Id != folderId)
            {
                _folderTree = null;
                ShowFolderEmpty("找不到这个文件夹，可能已在 NAS 上重命名或移动。", true);
                return;
            }
            _folderDetail = detail;
            FolderEmptyPanel.Visibility = Visibility.Collapsed;
            FolderHeroCard.Visibility = Visibility.Visible;
            FolderRulesExpander.IsEnabled = true;
            RenderFolderDetail(detail);
        }
        catch (OperationCanceledException) when (request.IsCancellationRequested) { }
        catch (Exception)
        {
            if (Current()) ShowFolderEmpty("目录读取失败，请稍后重试。", true);
        }
        finally
        {
            if (ReferenceEquals(_folderLoad, request)) _folderLoad = null;
        }
    }

    private void ShowFolderEmpty(string message, bool allowResetRoot)
    {
        FolderHeroCard.Visibility = Visibility.Collapsed;
        FolderChildrenSection.Visibility = Visibility.Collapsed;
        FolderTracksSection.Visibility = Visibility.Collapsed;
        FolderUpBtn.Visibility = Visibility.Collapsed;
        FolderEmptyHint.Text = message;
        FolderResetRootBtn.Visibility = allowResetRoot ? Visibility.Visible : Visibility.Collapsed;
        FolderEmptyPanel.Visibility = Visibility.Visible;
    }

    private void ExpandAncestorsInTree(string activeId)
    {
        if (_folderTree == null) return;
        var byId = _folderTree.Nodes.ToDictionary(n => n.Id, StringComparer.Ordinal);
        if (!string.IsNullOrWhiteSpace(_folderTree.RootId))
            _expandedFolders.Add(_folderTree.RootId);
        var cur = activeId;
        while (!string.IsNullOrWhiteSpace(cur) && byId.TryGetValue(cur, out var node))
        {
            if (!string.IsNullOrWhiteSpace(node.ParentId))
                _expandedFolders.Add(node.ParentId);
            cur = node.ParentId;
        }
    }

    private static UIElement BuildOpticalPlayGlyph(double size, Brush fill)
    {
        var s = size / 24.0;
        var fig = new PathFigure { StartPoint = new Point(8.1 * s, 6.72 * s), IsClosed = true, IsFilled = true };
        fig.Segments.Add(new BezierSegment { Point1 = new Point(8.1 * s, 5.46 * s), Point2 = new Point(9.48 * s, 4.68 * s), Point3 = new Point(10.56 * s, 5.34 * s) });
        fig.Segments.Add(new LineSegment { Point = new Point(19.22 * s, 10.62 * s) });
        fig.Segments.Add(new BezierSegment { Point1 = new Point(20.26 * s, 11.25 * s), Point2 = new Point(20.26 * s, 12.75 * s), Point3 = new Point(19.22 * s, 13.38 * s) });
        fig.Segments.Add(new LineSegment { Point = new Point(10.56 * s, 18.66 * s) });
        fig.Segments.Add(new BezierSegment { Point1 = new Point(9.48 * s, 19.32 * s), Point2 = new Point(8.1 * s, 18.54 * s), Point3 = new Point(8.1 * s, 17.28 * s) });
        var geom = new PathGeometry();
        geom.Figures.Add(fig);
        return new Microsoft.UI.Xaml.Shapes.Path
        {
            Width = size,
            Height = size,
            Data = geom,
            Fill = fill,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
        };
    }

    private UIElement BuildFolderSleeve(FolderNodeItem node, double width, double radius)
    {
        var p = _services.ThemeManager.CurrentPalette;
        var height = width * 1.10;
        var previews = node.PreviewCoverUris.Where(u => !string.IsNullOrWhiteSpace(u)).ToList();
        var isStack = previews.Count >= 2;
        var hasSingleVinyl = !isStack && !string.IsNullOrWhiteSpace(node.CoverUri);

        var host = new Grid { Width = width, Height = height };

        if (isStack)
        {
            // 多图合集：两层真实立体叠层唱片
            var w2 = width * 0.76;
            var w1 = width * 0.88;
            host.Children.Add(new Border
            {
                Width = w2,
                Height = w2,
                CornerRadius = new CornerRadius(Math.Max(6, radius - 3)),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Top,
                Opacity = 0.68,
                Child = new Image { Stretch = Stretch.UniformToFill, Source = BrandAssets.CoverFor(previews[2 % previews.Count], node.Name, 2) },
            });
            host.Children.Add(new Border
            {
                Width = w1,
                Height = w1,
                Margin = new Thickness(0, height * 0.045, 0, 0),
                CornerRadius = new CornerRadius(Math.Max(8, radius - 1)),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Top,
                BorderBrush = new SolidColorBrush(p.Line),
                BorderThickness = new Thickness(1),
                Opacity = 0.86,
                Child = new Image { Stretch = Stretch.UniformToFill, Source = BrandAssets.CoverFor(previews[1], node.Name, 1) },
            });
        }
        else if (hasSingleVinyl)
        {
            // 单图目录：黑胶唱片光盘顶弧微露
            var discSize = width * 0.82;
            var discGrid = new Grid
            {
                Width = discSize,
                Height = discSize,
                Margin = new Thickness(0, height * 0.015, 0, 0),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Top,
            };
            discGrid.Children.Add(new Ellipse
            {
                Fill = new SolidColorBrush(global::Windows.UI.Color.FromArgb(255, 22, 24, 29)),
                Stroke = new SolidColorBrush(global::Windows.UI.Color.FromArgb(64, 255, 255, 255)),
                StrokeThickness = 1,
            });
            discGrid.Children.Add(new Ellipse
            {
                Width = discSize * 0.72,
                Height = discSize * 0.72,
                Stroke = new SolidColorBrush(global::Windows.UI.Color.FromArgb(24, 255, 255, 255)),
                StrokeThickness = 1,
            });
            discGrid.Children.Add(new Ellipse
            {
                Width = discSize * 0.54,
                Height = discSize * 0.54,
                Stroke = new SolidColorBrush(global::Windows.UI.Color.FromArgb(24, 255, 255, 255)),
                StrokeThickness = 1,
            });
            discGrid.Children.Add(new Ellipse
            {
                Width = discSize * 0.34,
                Height = discSize * 0.34,
                Fill = new SolidColorBrush(p.Stone),
                Opacity = 0.85,
            });
            host.Children.Add(discGrid);
        }

        var pocket = BuildFolderArtwork(node, width, width, radius);
        pocket.VerticalAlignment = VerticalAlignment.Bottom;
        host.Children.Add(pocket);
        return host;
    }

    private Border BuildFolderArtwork(FolderNodeItem node, double width, double height, double radius)
    {
        var p = _services.ThemeManager.CurrentPalette;
        var previews = node.PreviewCoverUris.Where(u => !string.IsNullOrWhiteSpace(u)).ToList();
        if (node.DirectTracks == 0 && previews.Count >= 2)
        {
            var grid = new Grid { Width = width, Height = height, ColumnSpacing = 1.5, RowSpacing = 1.5 };
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            grid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            for (var i = 0; i < 4; i++)
            {
                var uri = previews[i % previews.Count];
                var img = new Image { Stretch = Stretch.UniformToFill, Source = BrandAssets.CoverFor(uri, node.Name, i) };
                Grid.SetRow(img, i / 2);
                Grid.SetColumn(img, i % 2);
                grid.Children.Add(img);
            }
            return new Border
            {
                Width = width,
                Height = height,
                CornerRadius = new CornerRadius(radius),
                BorderBrush = new SolidColorBrush(p.Line),
                BorderThickness = new Thickness(1),
                Child = grid,
            };
        }
        if (!string.IsNullOrWhiteSpace(node.CoverUri))
        {
            var img = new Image
            {
                Width = width,
                Height = height,
                Stretch = Stretch.UniformToFill,
                Source = BrandAssets.CoverFor(node.CoverUri, node.Name, 0),
            };
            return new Border
            {
                Width = width,
                Height = height,
                CornerRadius = new CornerRadius(radius),
                BorderBrush = new SolidColorBrush(p.Line),
                BorderThickness = new Thickness(1),
                Child = img,
            };
        }
        return new Border
        {
            Width = width,
            Height = height,
            CornerRadius = new CornerRadius(radius),
            Background = new SolidColorBrush(p.Elevated),
            BorderBrush = new SolidColorBrush(p.Line),
            BorderThickness = new Thickness(1),
            Child = new FontIcon
            {
                FontFamily = FluentIconsFont,
                Glyph = "\uED25",
                FontSize = Math.Min(width, height) * 0.34,
                Foreground = new SolidColorBrush(p.Ink2),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
            },
        };
    }

    private void RenderFolderTreeList()
    {
        FolderTreeStack.Children.Clear();
        if (_folderTree == null || !_folderTree.Available) return;

        var dirTotal = Math.Max(0, _folderTree.Nodes.Count - (_folderTree.MultiSource ? 1 : 0));
        var byId = _folderTree.Nodes.ToDictionary(n => n.Id, StringComparer.Ordinal);
        var childrenMap = _folderTree.Nodes
            .Where(n => !string.IsNullOrWhiteSpace(n.ParentId))
            .GroupBy(n => n.ParentId, StringComparer.Ordinal)
            .ToDictionary(g => g.Key, g => g.ToList(), StringComparer.Ordinal);

        var activePath = new HashSet<string>(StringComparer.Ordinal);
        var walkUp = _activeFolderId;
        while (!string.IsNullOrWhiteSpace(walkUp) && byId.TryGetValue(walkUp, out var anc))
        {
            activePath.Add(walkUp);
            walkUp = anc.ParentId;
        }

        var term = FolderTreeFilterBox.Text?.Trim() ?? "";
        HashSet<string>? allow = null;
        var hitCount = 0;
        if (!string.IsNullOrEmpty(term))
        {
            allow = new HashSet<string>(StringComparer.Ordinal);
            foreach (var n in _folderTree.Nodes)
            {
                if (n.Name.Contains(term, StringComparison.OrdinalIgnoreCase))
                {
                    hitCount++;
                    var cur = n.Id;
                    while (!string.IsNullOrWhiteSpace(cur) && byId.TryGetValue(cur, out var hit))
                    {
                        allow.Add(cur);
                        cur = hit.ParentId;
                    }
                }
            }
        }
        FolderTreeSummaryText.Text = string.IsNullOrEmpty(term) ? $"共 {dirTotal:N0} 个目录" : $"命中 {hitCount:N0} 个目录";

        var p = _services.ThemeManager.CurrentPalette;
        var flatRows = new List<(FolderNodeItem Node, int Depth, bool HasKids, bool IsOpen)>();
        void Collect(string id, int depth)
        {
            if (!byId.TryGetValue(id, out var node)) return;
            if (allow != null && !allow.Contains(id)) return;
            var kids = childrenMap.TryGetValue(id, out var list)
                ? list.Where(c => allow == null || allow.Contains(c.Id)).ToList()
                : new List<FolderNodeItem>();
            var isOpen = !string.IsNullOrEmpty(term) || _expandedFolders.Contains(id);
            flatRows.Add((node, depth, kids.Count > 0, isOpen));
            if (isOpen)
            {
                foreach (var child in kids) Collect(child.Id, depth + 1);
            }
        }

        if (!string.IsNullOrWhiteSpace(_folderTree.RootId))
            Collect(_folderTree.RootId, 0);

        var shownCount = Math.Min(flatRows.Count, _folderTreeRenderLimit);
        for (var rowIdx = 0; rowIdx < shownCount; rowIdx++)
        {
            var (node, depth, hasKids, isOpen) = flatRows[rowIdx];
            var id = node.Id;
            var isActive = string.Equals(id, _activeFolderId, StringComparison.Ordinal);

            var rowBorder = new Border
            {
                CornerRadius = new CornerRadius(11),
                Background = new SolidColorBrush(isActive ? p.GlassFill : Microsoft.UI.Colors.Transparent),
                BorderBrush = new SolidColorBrush(isActive ? p.Line : Microsoft.UI.Colors.Transparent),
                BorderThickness = new Thickness(isActive ? 1 : 0),
            };

            var rowHost = new Grid();
            var rowGrid = new Grid { Padding = new Thickness(8 + depth * 14, 4, 8, 4), ColumnSpacing = 4 };
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(22) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            if (hasKids)
            {
                var arrow = new Button
                {
                    Content = new FontIcon
                    {
                        FontFamily = FluentIconsFont,
                        Glyph = isOpen ? "\uE70D" : "\uE76C",
                        FontSize = 9.5,
                        Foreground = new SolidColorBrush(p.Ink2),
                    },
                    Padding = new Thickness(0),
                    Width = 22,
                    Height = 24,
                    Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
                    BorderThickness = new Thickness(0),
                };
                Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(arrow, isOpen ? $"收起 {node.Name}" : $"展开 {node.Name}");
                arrow.Tag = "arrow:" + id;
                arrow.Click += (_, _) =>
                {
                    if (!_expandedFolders.Remove(id)) _expandedFolders.Add(id);
                    _treeFocusId = id;
                    _treeFocusArrow = true;
                    RenderFolderTreeList();
                };
                Grid.SetColumn(arrow, 0);
                rowGrid.Children.Add(arrow);
            }

            var contentRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 7, VerticalAlignment = VerticalAlignment.Center };
            contentRow.Children.Add(new FontIcon
            {
                FontFamily = FluentIconsFont,
                Glyph = (isActive || (hasKids && isOpen)) ? "\uED25" : "\uE8B7",
                FontSize = 13.5,
                Foreground = new SolidColorBrush(isActive ? p.Stone : (activePath.Contains(id) ? p.Ink : p.Ink2)),
            });

            var titleBlock = new TextBlock
            {
                FontSize = 13,
                FontWeight = isActive ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal,
                Foreground = new SolidColorBrush(isActive ? p.Ink : (activePath.Contains(id) ? p.Ink : p.Ink2)),
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center,
            };
            if (!string.IsNullOrEmpty(term))
            {
                var idx = node.Name.IndexOf(term, StringComparison.OrdinalIgnoreCase);
                if (idx >= 0)
                {
                    if (idx > 0) titleBlock.Inlines.Add(new Run { Text = node.Name[..idx] });
                    titleBlock.Inlines.Add(new Run
                    {
                        Text = node.Name.Substring(idx, term.Length),
                        Foreground = new SolidColorBrush(p.Stone),
                        FontWeight = Microsoft.UI.Text.FontWeights.Bold,
                    });
                    if (idx + term.Length < node.Name.Length)
                        titleBlock.Inlines.Add(new Run { Text = node.Name[(idx + term.Length)..] });
                }
                else
                {
                    titleBlock.Text = node.Name;
                }
            }
            else
            {
                titleBlock.Text = node.Name;
            }
            contentRow.Children.Add(titleBlock);

            var labelBtn = new Button
            {
                Content = contentRow,
                HorizontalAlignment = HorizontalAlignment.Stretch,
                HorizontalContentAlignment = HorizontalAlignment.Left,
                Padding = new Thickness(4, 3, 4, 3),
                Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
                BorderThickness = new Thickness(0),
            };
            Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(labelBtn, $"{node.Name}，{node.TotalTracks} 首{(isActive ? "，当前目录" : "")}");
            labelBtn.Tag = "row:" + id;
            labelBtn.Click += async (_, _) =>
            {
                _treeFocusId = id;
                _treeFocusArrow = false;
                await LoadFoldersViewAsync(id);
            };
            Grid.SetColumn(labelBtn, 1);
            rowGrid.Children.Add(labelBtn);

            var tail = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5, VerticalAlignment = VerticalAlignment.Center };
            if (node.RandomExcluded || node.InheritedExcluded)
            {
                tail.Children.Add(new FontIcon
                {
                    FontFamily = FluentIconsFont,
                    Glyph = "\uE74F",
                    FontSize = 11,
                    Foreground = new SolidColorBrush(p.Stone),
                });
            }
            tail.Children.Add(new TextBlock
            {
                Text = node.TotalTracks.ToString("N0"),
                FontSize = 11.5,
                VerticalAlignment = VerticalAlignment.Center,
                Foreground = new SolidColorBrush(isActive ? p.Stone : p.Ink3),
            });
            Grid.SetColumn(tail, 2);
            rowGrid.Children.Add(tail);

            rowHost.Children.Add(rowGrid);
            rowBorder.Child = rowHost;
            FolderTreeStack.Children.Add(rowBorder);
        }

        if (flatRows.Count > shownCount)
        {
            var moreBtn = new Button
            {
                Content = $"加载更多目录（还有 {flatRows.Count - shownCount:N0} 个）",
                HorizontalAlignment = HorizontalAlignment.Stretch,
                Margin = new Thickness(4, 6, 4, 4),
                Style = (Style)Application.Current.Resources["TfSecondaryButtonStyle"],
            };
            moreBtn.Click += (_, _) =>
            {
                _treeFocusId = flatRows[shownCount].Node.Id; // 焦点落到新露出来的第一行
                _treeFocusArrow = false;
                _folderTreeRenderLimit += 240;
                RenderFolderTreeList();
            };
            FolderTreeStack.Children.Add(moreBtn);
        }
        RestoreTreeFocus();
    }

    private void RestoreTreeFocus()
    {
        if (_treeFocusId is not { } id) return;
        _treeFocusId = null;
        var want = (_treeFocusArrow ? "arrow:" : "row:") + id;
        foreach (var row in FolderTreeStack.Children.OfType<Border>())
        {
            if (row.Child is not Grid host || host.Children.FirstOrDefault() is not Grid grid) continue;
            var target = grid.Children.OfType<Button>().FirstOrDefault(b => Equals(b.Tag, want))
                ?? grid.Children.OfType<Button>().FirstOrDefault(b => Equals(b.Tag, "row:" + id));
            if (target == null) continue;
            DispatcherQueue.TryEnqueue(() => target.Focus(FocusState.Programmatic));
            return;
        }
    }

    private void RenderFolderDetail(FolderDetailPayload detail)
    {
        var folder = detail.Folder;
        var p = _services.ThemeManager.CurrentPalette;

        FolderUpBtn.Visibility = string.IsNullOrWhiteSpace(folder.ParentId) ? Visibility.Collapsed : Visibility.Visible;

        // 面包屑（尖角分隔）
        FolderBreadcrumbPanel.Children.Clear();
        for (var i = 0; i < detail.Breadcrumbs.Count; i++)
        {
            var crumb = detail.Breadcrumbs[i];
            if (i > 0)
            {
                FolderBreadcrumbPanel.Children.Add(new FontIcon
                {
                    FontFamily = FluentIconsFont,
                    Glyph = "\uE76C",
                    FontSize = 9.5,
                    VerticalAlignment = VerticalAlignment.Center,
                    Foreground = new SolidColorBrush(p.Ink3),
                });
            }
            var isLast = i == detail.Breadcrumbs.Count - 1;
            var btn = new Button
            {
                Content = crumb.Name,
                IsEnabled = !isLast,
                Padding = new Thickness(9, 4, 9, 4),
                CornerRadius = new CornerRadius(14),
                Background = new SolidColorBrush(isLast ? p.GlassFill : Microsoft.UI.Colors.Transparent),
                BorderThickness = new Thickness(0),
                Foreground = new SolidColorBrush(isLast ? p.Ink : p.Ink2),
                FontWeight = isLast ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal,
            };
            if (!isLast)
            {
                var targetId = crumb.Id;
                btn.Click += async (_, _) => await LoadFoldersViewAsync(targetId);
            }
            FolderBreadcrumbPanel.Children.Add(btn);
        }

        // Hero（一体化斜坡文件夹封套 + 去重元信息）
        FolderHeroArtHost.Child = BuildFolderSleeve(folder, 120, 12);
        FolderHeroTitle.Text = folder.Name;
        var metaParts = new List<string>();
        if (!string.IsNullOrWhiteSpace(folder.SourceName) && !string.Equals(folder.SourceName, folder.Name, StringComparison.Ordinal))
            metaParts.Add(folder.SourceName);
        if (folder.ChildCount > 0) metaParts.Add($"{folder.ChildCount:N0} 个子目录");
        if (folder.DirectTracks > 0) metaParts.Add($"{folder.DirectTracks:N0} 首本层歌曲");
        if (folder.TotalTracks > folder.DirectTracks) metaParts.Add($"共 {folder.TotalTracks:N0} 首");
        FolderHeroMeta.Text = string.Join(" · ", metaParts);
        FolderAboutView.Show(detail.About, p);

        var activeRules = new List<string>();
        if (detail.RandomExcluded) activeRules.Add("不参与随机");
        else if (detail.InheritedFrom != null) activeRules.Add($"继承排除：{detail.InheritedFrom.Name}");
        if (detail.Listening.Ordered) activeRules.Add("顺序播一次");
        if (detail.Listening.Remember) activeRules.Add("跨设备记进度");
        if (detail.Listening.ByTitle) activeRules.Add("按歌名排序");

        if (activeRules.Count > 0)
        {
            FolderHeroRuleHint.Text = string.Join(" · ", activeRules);
            FolderHeroRuleHint.Visibility = Visibility.Visible;
            FolderRulesExpander.Header = $"顺序与进度 · 排除随机（{string.Join(" / ", activeRules)}）";
        }
        else
        {
            FolderHeroRuleHint.Visibility = Visibility.Collapsed;
            FolderRulesExpander.Header = "顺序与进度 · 排除随机";
        }

        // 智能播放按钮（透传 listId / ordered / effectiveSort）
        FolderHeroActions.Children.Clear();
        var isPureCategory = folder.DirectTracks == 0 && folder.TotalTracks > 0;
        var isMixed = folder.DirectTracks > 0 && folder.ChildCount > 0;
        if (isPureCategory)
        {
            var playAll = new Button
            {
                Content = $"播放全部（{folder.TotalTracks:N0} 首）",
                Style = (Style)Application.Current.Resources["TfPrimaryButtonStyle"],
            };
            playAll.Click += async (_, _) => await PlayFolderTracksAsync(folder.Id, recursive: true);
            FolderHeroActions.Children.Add(playAll);
        }
        else if (folder.DirectTracks > 0)
        {
            var playDirect = new Button
            {
                Content = isMixed ? $"播放当前（{folder.DirectTracks:N0} 首）" : "播放文件夹",
                Style = (Style)Application.Current.Resources["TfPrimaryButtonStyle"],
            };
            playDirect.Click += async (_, _) => await PlayFolderTracksAsync(folder.Id, recursive: false);
            FolderHeroActions.Children.Add(playDirect);

            if (isMixed)
            {
                var playAll = new Button
                {
                    Content = $"含子目录（{folder.TotalTracks:N0} 首）",
                    Style = (Style)Application.Current.Resources["TfSecondaryButtonStyle"],
                };
                playAll.Click += async (_, _) => await PlayFolderTracksAsync(folder.Id, recursive: true);
                FolderHeroActions.Children.Add(playAll);
            }
        }

        if (!_services.IsSandboxMode && folder.TotalTracks > 0)
        {
            var add = new Button { Content = "加入歌单（含子目录）", Style = (Style)Application.Current.Resources["TfSecondaryButtonStyle"] };
            add.Click += async (_, _) =>
            {
                if (folder.TotalTracks > 2000) { _services.MainWindow?.ShowToast("目录超过 2,000 首，请进入子目录操作"); return; }
                var client = _services.LiveApiClient;
                add.IsEnabled = false;
                try
                {
                    var all = await _services.CoreRepository.GetFolderDetailAsync(folder.Id, sort: _folderTrackSort, recursive: true);
                    if (_activeFolderId != folder.Id || client != _services.LiveApiClient) return;
                    if (all == null || all.Tracks.Count == 0) { _services.MainWindow?.ShowToast("没有可加入的曲库歌曲"); return; }
                    if (_services.MainWindow is { } window) await window.ChoosePlaylistForTracksAsync(all.Tracks);
                }
                catch (Exception ex) { _services.MainWindow?.ShowToast($"读取文件夹失败。{ex.Message}"); }
                finally { add.IsEnabled = true; }
            };
            FolderHeroActions.Children.Add(add);
        }
        if (detail.Listening.Remember && detail.Resume != null && folder.TotalTracks > 0)
        {
            var restart = new Button
            {
                Content = isMixed && detail.Resume.Recursive ? "含子目录从头放" : "按顺序从头放",
                Style = (Style)Application.Current.Resources["TfSecondaryButtonStyle"],
            };
            restart.Click += async (_, _) => await PlayFolderTracksAsync(folder.Id, isPureCategory || detail.Resume.Recursive, restart: true);
            FolderHeroActions.Children.Add(restart);
            var resumeTrack = detail.Tracks.FirstOrDefault(t => !string.IsNullOrEmpty(detail.Resume.TrackId) && t.Id == detail.Resume.TrackId);
            var resumeDurationMs = resumeTrack != null ? (long)resumeTrack.Duration.TotalMilliseconds : 0L;
            FolderResumeTitle.Text = $"继续上次：第 {detail.Resume.Index + 1} 首 · {detail.Resume.Title}";
            var posStr = TimeSpan.FromMilliseconds(detail.Resume.PositionMs).ToString(@"mm\:ss");
            var durStr = resumeDurationMs > 0 ? $" / {TimeSpan.FromMilliseconds(resumeDurationMs):mm\\:ss}" : "";
            FolderResumeSub.Text = $"进度 {posStr}{durStr} · 跨设备同步续播";
            FolderResumeBar.Value = resumeDurationMs > 0
                ? Math.Clamp(detail.Resume.PositionMs * 100.0 / resumeDurationMs, 2, 100)
                : 0;
            FolderResumeBar.Visibility = resumeDurationMs > 0 ? Visibility.Visible : Visibility.Collapsed;
            FolderResumeBanner.Visibility = Visibility.Visible;
        }
        else
        {
            FolderResumeBanner.Visibility = Visibility.Collapsed;
        }

        // 规则面板
        _suppressFolderRuleEvents = true;
        FolderRandomExcludeToggle.IsOn = detail.RandomExcluded;
        FolderOrderedToggle.IsOn = detail.Listening.Ordered;
        FolderRememberToggle.IsOn = detail.Listening.Remember;
        FolderByTitleToggle.IsOn = detail.Listening.ByTitle;
        _suppressFolderRuleEvents = false;
        FolderRuleErrorText.Visibility = Visibility.Collapsed;

        if (detail.InheritedFrom != null)
        {
            FolderInheritText.Text = $"上级「{detail.InheritedFrom.Name}」已排除随机，关闭本层开关也不会恢复。";
            FolderInheritBanner.Visibility = Visibility.Visible;
        }
        else
        {
            FolderInheritBanner.Visibility = Visibility.Collapsed;
        }

        // 排序按钮激活态
        UpdateFolderSortButtonStyles(detail);

        RenderFolderChildren(detail);
        RenderFolderTracks(detail);
    }

    private int _folderColumns = 1;

    private void OnFolderChildrenSizeChanged(object sender, SizeChangedEventArgs e)
    {
        var columns = Math.Max(1, (int)((e.NewSize.Width + 16) / (152 + 16)));
        if (columns == _folderColumns) return;
        _folderColumns = columns;
        if (_folderDetail is { } detail) RenderFolderChildren(detail);
    }

    private void RenderFolderChildren(FolderDetailPayload detail)
    {
        var folder = detail.Folder;
        var p = _services.ThemeManager.CurrentPalette;
        FolderChildrenStack.Children.Clear();
        if (detail.Children.Count > 0)
        {
            FolderChildrenHeader.Text = $"子文件夹（{detail.Children.Count:N0}）";
            FolderChildSortPanel.Visibility = folder.Id == "fld:all" ? Visibility.Collapsed : Visibility.Visible;
            FolderChildrenSection.Visibility = Visibility.Visible;
            var cols = _folderColumns;
            var childCountShown = Math.Min(detail.Children.Count, _folderChildRenderLimit);
            for (var start = 0; start < childCountShown; start += cols)
            {
                var rowGrid = new Grid { ColumnSpacing = 16 };
                for (var c = 0; c < cols; c++)
                    rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

                for (var c = 0; c < cols && start + c < childCountShown; c++)
                {
                    var child = detail.Children[start + c];
                    var cid = child.Id;
                    var cardHost = new Grid { HorizontalAlignment = HorizontalAlignment.Left, Width = 152 };
                    var cardStack = new StackPanel { Spacing = 8 };
                    cardStack.Children.Add(BuildFolderSleeve(child, 152, 12));

                    var infoStack = new StackPanel { Spacing = 2, Width = 152 };
                    infoStack.Children.Add(new TextBlock
                    {
                        Text = child.Name,
                        FontSize = 14,
                        FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                        Foreground = new SolidColorBrush(p.Ink),
                        TextTrimming = TextTrimming.CharacterEllipsis,
                    });
                    var sub = child.ChildCount > 0 ? $"{child.ChildCount:N0} 个目录 · {child.TotalTracks:N0} 首" : $"{child.TotalTracks:N0} 首";
                    if (child.RandomExcluded || child.InheritedExcluded) sub += " · 排除随机";
                    infoStack.Children.Add(new TextBlock
                    {
                        Text = sub,
                        FontSize = 12,
                        Foreground = new SolidColorBrush(p.Ink2),
                        TextTrimming = TextTrimming.CharacterEllipsis,
                    });
                    cardStack.Children.Add(infoStack);

                    var openBtn = new Button
                    {
                        HorizontalAlignment = HorizontalAlignment.Stretch,
                        HorizontalContentAlignment = HorizontalAlignment.Left,
                        Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent),
                        BorderThickness = new Thickness(0),
                        Padding = new Thickness(0),
                        Content = cardStack,
                    };
                    Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(openBtn, $"打开文件夹 {child.Name}，{child.TotalTracks} 首");
                    openBtn.Click += async (_, _) => await LoadFoldersViewAsync(cid);
                    cardHost.Children.Add(openBtn);

                    if (child.TotalTracks > 0)
                    {
                        var quickPlay = new Button
                        {
                            Width = 36,
                            Height = 36,
                            Padding = new Thickness(0),
                            Margin = new Thickness(0, 122, 8, 0),
                            CornerRadius = new CornerRadius(18),
                            HorizontalAlignment = HorizontalAlignment.Right,
                            VerticalAlignment = VerticalAlignment.Top,
                            Background = new SolidColorBrush(global::Windows.UI.Color.FromArgb(198, 18, 19, 24)),
                            BorderBrush = new SolidColorBrush(global::Windows.UI.Color.FromArgb(68, 255, 255, 255)),
                            BorderThickness = new Thickness(1),
                            Content = BuildOpticalPlayGlyph(17, new SolidColorBrush(Microsoft.UI.Colors.White)),
                        };
                        ToolTipService.SetToolTip(quickPlay, $"播放 {child.Name}");
                        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(quickPlay, $"播放 {child.Name}");
                        var recursiveChild = child.DirectTracks == 0;
                        quickPlay.Click += async (_, _) => await PlayFolderTracksAsync(cid, recursiveChild);
                        cardHost.Children.Add(quickPlay);
                    }

                    Grid.SetColumn(cardHost, c);
                    rowGrid.Children.Add(cardHost);
                }
                FolderChildrenStack.Children.Add(rowGrid);
            }
            if (detail.Children.Count > childCountShown)
            {
                var moreChildrenBtn = new Button
                {
                    Content = $"加载更多子文件夹（还有 {detail.Children.Count - childCountShown:N0} 个）",
                    HorizontalAlignment = HorizontalAlignment.Left,
                    Style = (Style)Application.Current.Resources["TfSecondaryButtonStyle"],
                };
                moreChildrenBtn.Click += (_, _) =>
                {
                    _folderChildRenderLimit += 48;
                    if (_folderDetail != null) RenderFolderChildren(_folderDetail);
                };
                FolderChildrenStack.Children.Add(moreChildrenBtn);
            }
        }
        else
        {
            FolderChildrenSection.Visibility = Visibility.Collapsed;
        }

    }

    private void UpdateFolderSortButtonStyles(FolderDetailPayload detail)
    {
        var primary = (Style)Application.Current.Resources["TfPrimaryButtonStyle"];
        var secondary = (Style)Application.Current.Resources["TfSecondaryButtonStyle"];
        FolderChildSortNameBtn.Style = _folderChildSort == "name" ? primary : secondary;
        FolderChildSortAddedBtn.Style = _folderChildSort == "added" ? primary : secondary;
        FolderChildSortTracksBtn.Style = _folderChildSort == "tracks" ? primary : secondary;

        var effTrackSort = string.IsNullOrEmpty(_folderTrackSort)
            ? (detail.Listening.ByTitle ? "title" : "source")
            : _folderTrackSort;
        FolderTrackSortSourceBtn.Style = effTrackSort == "source" ? primary : secondary;
        FolderTrackSortTitleBtn.Style = effTrackSort == "title" ? primary : secondary;
        FolderTrackSortAddedBtn.Style = effTrackSort == "added" ? primary : secondary;
    }

    private void RenderFolderTracks(FolderDetailPayload detail)
    {
        SetFolderPicking(false);
        FolderPickBtn.Visibility = _services.IsSandboxMode ? Visibility.Collapsed : Visibility.Visible;
        FolderTracksList.ItemsSource = null;
        if (detail.Tracks.Count == 0)
        {
            FolderTracksSection.Visibility = Visibility.Collapsed;
            return;
        }
        var term = FolderTracksFilterBox.Text?.Trim() ?? "";
        var shown = string.IsNullOrEmpty(term)
            ? detail.Tracks
            : detail.Tracks.Where(t =>
                t.Title.Contains(term, StringComparison.OrdinalIgnoreCase) ||
                t.ArtistName.Contains(term, StringComparison.OrdinalIgnoreCase) ||
                t.AlbumTitle.Contains(term, StringComparison.OrdinalIgnoreCase)).ToList();

        FolderTracksHeader.Text = $"本层歌曲（{shown.Count:N0}）";
        FolderTracksSection.Visibility = Visibility.Visible;
        FolderTracksList.ItemsSource = shown;
    }

    private void OnFolderPickClick(object sender, RoutedEventArgs args) =>
        SetFolderPicking(FolderTracksList.SelectionMode == ListViewSelectionMode.None);

    private void OnFolderPickAllClick(object sender, RoutedEventArgs args)
    {
        var count = FolderTracksList.Items.Count;
        if (count == 0) return;
        FolderTracksList.SelectRange(new Microsoft.UI.Xaml.Data.ItemIndexRange(0, (uint)Math.Min(count, 2000)));
        if (count > 2000) _services.MainWindow?.ShowToast("一次最多选 2,000 首，已选前 2,000 首");
    }

    private void SetFolderPicking(bool select)
    {
        FolderTracksList.IsItemClickEnabled = !select;
        FolderTracksList.SelectionMode = select ? ListViewSelectionMode.Multiple : ListViewSelectionMode.None;
        FolderPickBtn.Content = select ? "取消" : "多选";
        FolderAddBtn.Visibility = select ? Visibility.Visible : Visibility.Collapsed;
        FolderPickAllBtn.Visibility = FolderAddBtn.Visibility;
        MarkFolderMvs();
    }

    private async void OnFolderAddClick(object sender, RoutedEventArgs args)
    {
        var picked = FolderTracksList.SelectedItems.OfType<TrackItem>().ToHashSet();
        var tracks = FolderTracksList.Items.OfType<TrackItem>().Where(picked.Contains).ToList();
        var detail = _folderDetail;
        // 写入时可能已经换了目录，只收起原来那一层的多选
        if (_services.MainWindow is { } window && await window.ChoosePlaylistForTracksAsync(tracks) && ReferenceEquals(detail, _folderDetail))
            SetFolderPicking(false);
    }

    private void OnFolderTrackChanging(ListViewBase sender, ContainerContentChangingEventArgs args)
    {
        if (args.ItemContainer?.ContentTemplateRoot is not FrameworkElement root) return;
        if (FindDescendant<Image>(root, "FolderTrackCover") is { } image)
            image.Source = !args.InRecycleQueue && args.Item is TrackItem track
                ? BrandAssets.CoverFor(track.CoverUri, track.AlbumTitle, args.ItemIndex) : null;
        if (!args.InRecycleQueue && args.Item is TrackItem shown) MarkFolderMv(root, shown);
    }

    /// <summary>有 MV 的歌带小标；多选时收起。</summary>
    private void MarkFolderMvs()
    {
        if (FolderTracksList.ItemsPanelRoot is not Panel panel) return;
        foreach (var child in panel.Children)
            if (child is ListViewItem { ContentTemplateRoot: { } root } row && FolderTracksList.ItemFromContainer(row) is TrackItem track) MarkFolderMv(root, track);
    }

    private void MarkFolderMv(DependencyObject root, TrackItem track)
    {
        if (FindDescendant<Button>(root, "FolderMvMark") is { } mark)
            MvMark.Apply(mark, track, FolderTracksList.SelectionMode == ListViewSelectionMode.None && _services.MvTracks.Has(track.Id));
    }

    private void OnFolderMvClick(object sender, RoutedEventArgs args)
    {
        if (FolderTracksList.SelectionMode == ListViewSelectionMode.None &&
            sender is FrameworkElement { DataContext: TrackItem track } &&
            _services.MvTracks.Has(track.Id))
            _services.MainWindow?.OpenMv(track);
    }

    private void OnFolderMvTapped(object sender, Microsoft.UI.Xaml.Input.TappedRoutedEventArgs args) => args.Handled = true;
    private void OnFolderMvDoubleTapped(object sender, Microsoft.UI.Xaml.Input.DoubleTappedRoutedEventArgs args) => args.Handled = true;

    private void OnFolderTrackRightTapped(object sender, Microsoft.UI.Xaml.Input.RightTappedRoutedEventArgs args)
    {
        if (FolderTracksList.SelectionMode != ListViewSelectionMode.None || !_services.MvTracks.Has(((args.OriginalSource as FrameworkElement)?.DataContext as TrackItem)?.Id)) return;
        var track = (TrackItem)((FrameworkElement)args.OriginalSource).DataContext;
        var watch = new MenuFlyoutItem { Text = "看 MV" };
        watch.Click += (_, _) => _services.MainWindow?.OpenMv(track);
        new MenuFlyout { Items = { watch } }.ShowAt(FolderTracksList, args.GetPosition(FolderTracksList));
    }

    private async void OnFolderTrackClicked(object sender, ItemClickEventArgs args)
    {
        if (_folderDetail is not { } detail || args.ClickedItem is not TrackItem track) return;
        if (detail.Tracks.Count > ListRules.MaxQueue)
        {
            _services.MainWindow?.ShowToast("一次最多播放 20,000 首，请选择较小的歌单");
            return;
        }
        var index = -1;
        for (var i = 0; i < detail.Tracks.Count; i++)
        {
            if (detail.Tracks[i].Id != track.Id) continue;
            index = i;
            break;
        }
        if (index < 0) return;
        _folderPlayRequest++;
        try
        {
            await _services.PlaybackStore.PlayQueueAsync(detail.Tracks, index,
                sourcePlaylistId: detail.ListId, ordered: detail.Listening.Ordered);
        }
        catch (Exception)
        {
            _services.MainWindow?.ShowToast("播放失败，请刷新后重试");
        }
    }

    private async Task PlayFolderTracksAsync(string folderId, bool recursive, FolderResumeInfo? resume = null, bool restart = false)
    {
        if (_services.ActiveRepository is not CoreMusicRepository core) return;
        var request = ++_folderPlayRequest;
        var sort = folderId == _activeFolderId ? _folderTrackSort : "";
        try
        {
            var queue = await core.GetFolderDetailAsync(folderId, sort: sort, recursive: recursive);
            if (request != _folderPlayRequest || !ReferenceEquals(core, _services.ActiveRepository)) return;
            if (queue == null || queue.Folder.Id != folderId)
            {
                _services.MainWindow?.ShowToast("无法读取文件夹，请刷新");
                return;
            }
            if (queue.Tracks.Count > ListRules.MaxQueue)
            {
                _services.MainWindow?.ShowToast("一次最多播放 20,000 首，请选择子目录或较小的歌单");
                return;
            }
            if (!restart && resume == null && queue.Listening.Remember && queue.Resume?.Recursive == recursive)
                resume = queue.Resume;
            var index = queue.IndexFor(resume);
            if (index < 0)
            {
                _services.MainWindow?.ShowToast("曲目已移走，请刷新文件夹");
                return;
            }
            await _services.PlaybackStore.PlayQueueAsync(queue.Tracks, index,
                sourcePlaylistId: string.IsNullOrEmpty(queue.PlaybackId) ? queue.ListId : queue.PlaybackId,
                startPosition: resume == null ? null : TimeSpan.FromMilliseconds(resume.PositionMs),
                ordered: restart || queue.Listening.Ordered);
        }
        catch (InvalidOperationException e)
        {
            if (request == _folderPlayRequest) _services.MainWindow?.ShowToast(e.Message);
        }
        catch (HttpRequestException e) when (e.StatusCode == System.Net.HttpStatusCode.BadRequest)
        {
            if (request == _folderPlayRequest) _services.MainWindow?.ShowToast("请检查播放范围，一次最多播放 20,000 首");
        }
        catch (Exception)
        {
            if (request == _folderPlayRequest) _services.MainWindow?.ShowToast("文件夹播放失败，请重试");
        }
    }

    private void OnFolderTreeFilterChanged(object sender, TextChangedEventArgs e)
    {
        _folderTreeRenderLimit = 240;
        RenderFolderTreeList();
    }

    private void OnExpandAllFoldersClick(object sender, RoutedEventArgs e)
    {
        if (_folderTree == null) return;
        _folderTreeRenderLimit = 240;
        foreach (var n in _folderTree.Nodes)
            if (n.ChildCount > 0) _expandedFolders.Add(n.Id);
        RenderFolderTreeList();
    }

    private void OnCollapseAllFoldersClick(object sender, RoutedEventArgs e)
    {
        _folderTreeRenderLimit = 240;
        _expandedFolders.Clear();
        if (_folderTree != null && !string.IsNullOrWhiteSpace(_folderTree.RootId))
            _expandedFolders.Add(_folderTree.RootId);
        RenderFolderTreeList();
    }

    private void OnFolderTracksFilterChanged(object sender, TextChangedEventArgs e)
    {
        if (_folderDetail != null) RenderFolderTracks(_folderDetail);
    }

    private async void OnFolderChildSortClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string sort && sort != _folderChildSort)
        {
            _folderChildSort = sort;
            await LoadFoldersViewAsync(_activeFolderId, resetTrackSort: false);
        }
    }

    private async void OnFolderTrackSortClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string sort)
        {
            _folderTrackSort = sort;
            await LoadFoldersViewAsync(_activeFolderId, resetTrackSort: false);
        }
    }

    private async void OnFolderUpClick(object sender, RoutedEventArgs e)
    {
        if (!string.IsNullOrWhiteSpace(_folderDetail?.Folder.ParentId))
            await LoadFoldersViewAsync(_folderDetail.Folder.ParentId);
    }

    private async void OnFolderResetRootClick(object sender, RoutedEventArgs e)
    {
        await LoadFoldersViewAsync(_folderTree?.RootId ?? "");
    }

    private void OnToggleFolderSidebarClick(object sender, RoutedEventArgs e)
    {
        _folderSidebarOpen = !_folderSidebarOpen;
        FoldersSidebarCol.Width = _folderSidebarOpen ? new GridLength(296) : new GridLength(0);
        FoldersSidebarBorder.Visibility = _folderSidebarOpen ? Visibility.Visible : Visibility.Collapsed;
        FolderSidebarToggleBtn.Content = _folderSidebarOpen ? "收起目录树" : "展开目录树";
    }

    private async void OnFolderResumeClick(object sender, RoutedEventArgs e)
    {
        if (_folderDetail?.Resume == null) return;
        var resume = _folderDetail.Resume;
        await PlayFolderTracksAsync(_folderDetail.Folder.Id,
            resume.Recursive || _folderDetail.Folder.DirectTracks == 0, resume);
    }

    private async void OnFolderInheritJumpClick(object sender, RoutedEventArgs e)
    {
        if (_folderDetail?.InheritedFrom == null) return;
        await LoadFoldersViewAsync(_folderDetail.InheritedFrom.Id);
    }

    private async void OnFolderRandomExcludeToggled(object sender, RoutedEventArgs e)
    {
        if (_suppressFolderRuleEvents || _folderDetail == null || _services.ActiveRepository is not CoreMusicRepository core) return;
        var exclude = FolderRandomExcludeToggle.IsOn;
        await SaveFolderRuleAsync(async id =>
        {
            var (ok, _, error) = await core.SetFolderRandomExclusionAsync(id, exclude);
            return (ok, error);
        });
    }

    private async void OnFolderListeningToggled(object sender, RoutedEventArgs e)
    {
        if (_suppressFolderRuleEvents || _folderDetail == null || _services.ActiveRepository is not CoreMusicRepository core) return;
        var next = new FolderListeningPolicy(
            Ordered: FolderOrderedToggle.IsOn,
            Remember: FolderRememberToggle.IsOn,
            ByTitle: FolderByTitleToggle.IsOn);
        await SaveFolderRuleAsync(id => core.SetFolderListeningAsync(id, next), refreshTree: false);
    }

    private async Task SaveFolderRuleAsync(Func<string, Task<(bool Ok, string Error)>> save, bool refreshTree = true)
    {
        var original = _folderDetail;
        if (original == null || !FolderRulesExpander.IsEnabled) return;
        FolderRulesExpander.IsEnabled = false;
        (bool Ok, string Error) result;
        try { result = await save(original.ListId); }
        catch (Exception) { result = (false, "保存失败，请重试"); }
        if (result.Ok && refreshTree) _folderTree = null;
        if (!ReferenceEquals(original, _folderDetail)) return;
        FolderRulesExpander.IsEnabled = true;
        if (!result.Ok)
        {
            RenderFolderDetail(original);
            FolderRuleErrorText.Text = string.IsNullOrWhiteSpace(result.Error) ? "更新失败" : result.Error;
            FolderRuleErrorText.Visibility = Visibility.Visible;
            return;
        }
        await LoadFoldersViewAsync(original.Folder.Id, resetTrackSort: false);
    }
}
