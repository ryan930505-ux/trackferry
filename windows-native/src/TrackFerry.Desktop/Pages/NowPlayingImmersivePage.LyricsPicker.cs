using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Controls;

namespace TrackFerry.Desktop.Pages;

public sealed partial class NowPlayingImmersivePage
{
    private bool _lyricsPickerOpen;

    private async void OnOpenLyricsPickerClick(object sender, RoutedEventArgs e)
    {
        if (_lyricsPickerOpen) return;
        var track = _services.PlaybackStore.CurrentTrack;
        if (track is null || string.IsNullOrWhiteSpace(track.Id))
        {
            _services.MainWindow?.ShowToast("当前没有正在播放的歌曲");
            return;
        }
        if (_services.IsSandboxMode)
        {
            _services.MainWindow?.ShowToast("演示模式不支持在线重搜歌词");
            return;
        }

        _lyricsPickerOpen = true;
        try
        {
            var palette = _services.ThemeManager.CurrentPalette;
            var root = new StackPanel { Spacing = 12, MinWidth = 480, MaxWidth = 560 };

            // 顶部说明 + 搜索条
            var subtitle = new TextBlock
            {
                Text = string.IsNullOrWhiteSpace(track.ArtistName) ? track.Title : $"{track.Title} · {track.ArtistName}",
                FontSize = 12.5,
                Foreground = new SolidColorBrush(palette.Ink2),
                TextTrimming = TextTrimming.CharacterEllipsis
            };
            root.Children.Add(subtitle);

            var searchGrid = new Grid { ColumnSpacing = 8 };
            searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            searchGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var queryBox = new TextBox
            {
                Text = string.IsNullOrWhiteSpace(track.ArtistName) ? track.Title : $"{track.Title} {track.ArtistName}",
                PlaceholderText = "输入歌名或歌手重搜歌词…"
            };
            var searchBtn = new Button { Content = "搜索", CornerRadius = new CornerRadius(10), Padding = new Thickness(14, 6, 14, 6) };
            var titleOnlyBtn = new Button { Content = "仅搜歌名", CornerRadius = new CornerRadius(10), Padding = new Thickness(12, 6, 12, 6) };
            Grid.SetColumn(searchBtn, 1);
            Grid.SetColumn(titleOnlyBtn, 2);
            searchGrid.Children.Add(queryBox);
            searchGrid.Children.Add(searchBtn);
            searchGrid.Children.Add(titleOnlyBtn);
            root.Children.Add(searchGrid);

            // 筛选栏 + 恢复自动匹配
            var filterRow = new Grid { ColumnSpacing = 8 };
            filterRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            filterRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var filterTabs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
            var filterAllBtn = new Button { Content = "全部", Padding = new Thickness(10, 4, 10, 4), CornerRadius = new CornerRadius(8), FontSize = 12 };
            var filterBuiltinBtn = new Button { Content = "内置", Padding = new Thickness(10, 4, 10, 4), CornerRadius = new CornerRadius(8), FontSize = 12 };
            var filterOnlineBtn = new Button { Content = "网络", Padding = new Thickness(10, 4, 10, 4), CornerRadius = new CornerRadius(8), FontSize = 12 };
            filterTabs.Children.Add(filterAllBtn);
            filterTabs.Children.Add(filterBuiltinBtn);
            filterTabs.Children.Add(filterOnlineBtn);

            var resetAutoBtn = new Button
            {
                Content = "恢复自动匹配",
                Padding = new Thickness(10, 4, 10, 4),
                CornerRadius = new CornerRadius(8),
                FontSize = 12,
                Visibility = Visibility.Collapsed
            };
            Grid.SetColumn(resetAutoBtn, 1);
            filterRow.Children.Add(filterTabs);
            filterRow.Children.Add(resetAutoBtn);
            root.Children.Add(filterRow);

            var statusText = new TextBlock
            {
                Text = "正在聚合内置与各平台歌词…",
                FontSize = 12,
                Foreground = new SolidColorBrush(palette.Ink2),
                TextWrapping = TextWrapping.Wrap
            };
            root.Children.Add(statusText);

            var listStack = new StackPanel { Spacing = 8 };
            var listScroll = new ScrollViewer
            {
                MaxHeight = 380,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Content = listStack
            };
            root.Children.Add(listScroll);

            var dialog = new ContentDialog
            {
                RequestedTheme = DialogLook.Theme,
                Foreground = DialogLook.Ink,
                BorderBrush = DialogLook.Line,
                CornerRadius = DialogLook.Corner,
                XamlRoot = XamlRoot,
                Title = "选择歌词来源",
                Content = root,
                CloseButtonText = "关闭",
                DefaultButton = ContentDialogButton.Close
            };

            LyricCandidatesBundle? currentBundle = null;
            var activeFilter = "all";
            var busy = false;
            var expandedIds = new HashSet<string>(StringComparer.Ordinal);

            void StyleFilterButtons()
            {
                void Apply(Button btn, bool active)
                {
                    btn.Background = new SolidColorBrush(active ? palette.Stone : palette.Elevated);
                    btn.Foreground = new SolidColorBrush(active ? palette.Bg : palette.Ink2);
                    btn.BorderThickness = new Thickness(active ? 0 : 1);
                    btn.BorderBrush = new SolidColorBrush(palette.Line);
                }
                Apply(filterAllBtn, activeFilter == "all");
                Apply(filterBuiltinBtn, activeFilter == "builtin");
                Apply(filterOnlineBtn, activeFilter == "online");
            }

            async Task ApplyChoiceAsync(string mode, LyricCandidateItem? item)
            {
                if (busy) return;
                busy = true;
                statusText.Text = mode == "auto" ? "正在恢复自动匹配…" : $"正在切换为「{item?.SourceLabel}」…";
                try
                {
                    var doc = await _services.ActiveRepository.SaveLyricsChoiceAsync(track.Id, mode, item);
                    if (doc is not null)
                    {
                        _services.PlaybackStore.ReplaceCurrentLyrics(doc);
                        SyncTrackAndProgress(force: true);
                        _services.MainWindow?.ShowToast(mode == "auto" ? "已恢复自动匹配歌词" : $"已采用「{item?.SourceLabel}」歌词");
                        dialog.Hide();
                    }
                    else
                    {
                        statusText.Text = "保存歌词选择失败，请稍后重试。";
                    }
                }
                catch (Exception ex)
                {
                    statusText.Text = $"切换失败：{ex.Message}";
                }
                finally
                {
                    busy = false;
                }
            }

            void RenderList()
            {
                StyleFilterButtons();
                listStack.Children.Clear();
                if (currentBundle is null) return;

                var builtinCount = currentBundle.Candidates.Count(c => string.Equals(c.Origin, "builtin", StringComparison.OrdinalIgnoreCase));
                var onlineCount = currentBundle.Candidates.Count - builtinCount;
                filterAllBtn.Content = $"全部 ({currentBundle.Candidates.Count})";
                filterBuiltinBtn.Content = $"内置 ({builtinCount})";
                filterOnlineBtn.Content = $"网络 ({onlineCount})";
                resetAutoBtn.Visibility = !string.IsNullOrWhiteSpace(currentBundle.Mode) && currentBundle.Mode != "auto"
                    ? Visibility.Visible
                    : Visibility.Collapsed;

                var filtered = currentBundle.Candidates.Where(c => activeFilter switch
                {
                    "builtin" => string.Equals(c.Origin, "builtin", StringComparison.OrdinalIgnoreCase),
                    "online" => !string.Equals(c.Origin, "builtin", StringComparison.OrdinalIgnoreCase),
                    _ => true
                }).ToList();

                if (filtered.Count == 0)
                {
                    listStack.Children.Add(new TextBlock
                    {
                        Text = "当前筛选下没有候选歌词。可点击「仅搜歌名」或缩短关键词再试。",
                        FontSize = 12.5,
                        Foreground = new SolidColorBrush(palette.Ink3),
                        TextWrapping = TextWrapping.Wrap,
                        Margin = new Thickness(4, 12, 4, 12)
                    });
                    return;
                }

                foreach (var item in filtered)
                {
                    var cand = item;
                    var isSelected = cand.Selected || (!string.IsNullOrWhiteSpace(currentBundle.Selected) && currentBundle.Selected == cand.Id);
                    var card = new Border
                    {
                        CornerRadius = new CornerRadius(12),
                        Padding = new Thickness(12, 10, 12, 10),
                        Background = new SolidColorBrush(isSelected ? palette.Stone with { A = (byte)(palette.IsDark ? 42 : 24) } : palette.Elevated),
                        BorderBrush = new SolidColorBrush(isSelected ? palette.Stone : palette.Line),
                        BorderThickness = new Thickness(1)
                    };

                    var cardBody = new StackPanel { Spacing = 6 };
                    var topGrid = new Grid { ColumnSpacing = 10 };
                    topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                    topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                    var metaStack = new StackPanel { Spacing = 3 };
                    var titleRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
                    var sourceName = string.IsNullOrWhiteSpace(cand.SourceLabel) ? (cand.Origin == "builtin" ? "曲库内置" : cand.Source) : cand.SourceLabel;
                    titleRow.Children.Add(cand.Origin == "builtin"
                        ? new SourceBadgeControl("library", size: 15)
                        : new SourceBadgeControl(cand.Source, cand.OriginPlatform, size: 15));
                    titleRow.Children.Add(new TextBlock
                    {
                        Text = sourceName,
                        FontSize = 13.5,
                        FontWeight = FontWeights.SemiBold,
                        Foreground = new SolidColorBrush(palette.Ink)
                    });

                    var formatBadge = new Border
                    {
                        CornerRadius = new CornerRadius(6),
                        Padding = new Thickness(6, 1, 6, 1),
                        Background = new SolidColorBrush(palette.Bg),
                        BorderBrush = new SolidColorBrush(palette.Line),
                        BorderThickness = new Thickness(1),
                        Child = new TextBlock
                        {
                            Text = string.IsNullOrWhiteSpace(cand.FormatLabel) ? "纯文本" : cand.FormatLabel,
                            FontSize = 11,
                            Foreground = new SolidColorBrush(palette.Ink2)
                        }
                    };
                    titleRow.Children.Add(formatBadge);

                    if (isSelected)
                    {
                        titleRow.Children.Add(new TextBlock
                        {
                            Text = "当前使用",
                            FontSize = 11,
                            FontWeight = FontWeights.SemiBold,
                            Foreground = new SolidColorBrush(palette.Stone),
                            VerticalAlignment = VerticalAlignment.Center
                        });
                    }
                    metaStack.Children.Add(titleRow);

                    var detailParts = new List<string>();
                    if (!string.IsNullOrWhiteSpace(cand.Title))
                    {
                        detailParts.Add(string.IsNullOrWhiteSpace(cand.Artist) ? cand.Title : $"{cand.Title} - {cand.Artist}");
                    }
                    if (cand.LineCount > 0) detailParts.Add($"{cand.LineCount} 行");
                    if (cand.DurationMs > 0) detailParts.Add(TrackItem.FormatTime(TimeSpan.FromMilliseconds(cand.DurationMs)));
                    if (detailParts.Count > 0)
                    {
                        metaStack.Children.Add(new TextBlock
                        {
                            Text = string.Join(" · ", detailParts),
                            FontSize = 11.5,
                            Foreground = new SolidColorBrush(palette.Ink3),
                            TextTrimming = TextTrimming.CharacterEllipsis
                        });
                    }

                    var actionPanel = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
                    var expanded = expandedIds.Contains(cand.Id);
                    var previewBtn = new Button
                    {
                        Content = expanded ? "收起全文" : "预览全文",
                        Padding = new Thickness(9, 4, 9, 4),
                        CornerRadius = new CornerRadius(8),
                        FontSize = 11.5
                    };
                    previewBtn.Click += (_, _) =>
                    {
                        if (!expandedIds.Add(cand.Id)) expandedIds.Remove(cand.Id);
                        RenderList();
                    };

                    var applyBtn = new Button
                    {
                        Content = isSelected ? "已采用" : "采用",
                        Padding = new Thickness(12, 4, 12, 4),
                        CornerRadius = new CornerRadius(8),
                        FontSize = 11.5,
                        Background = new SolidColorBrush(isSelected ? palette.Elevated : palette.Stone),
                        Foreground = new SolidColorBrush(isSelected ? palette.Ink2 : palette.Bg)
                    };
                    applyBtn.Click += async (_, _) => await ApplyChoiceAsync(cand.Origin == "builtin" ? "builtin" : "manual", cand);
                    actionPanel.Children.Add(previewBtn);
                    actionPanel.Children.Add(applyBtn);

                    Grid.SetColumn(actionPanel, 1);
                    topGrid.Children.Add(metaStack);
                    topGrid.Children.Add(actionPanel);
                    cardBody.Children.Add(topGrid);

                    if (!string.IsNullOrWhiteSpace(cand.Preview) && !expanded)
                    {
                        cardBody.Children.Add(new TextBlock
                        {
                            Text = cand.Preview,
                            FontSize = 12,
                            Foreground = new SolidColorBrush(palette.Ink2),
                            TextWrapping = TextWrapping.Wrap,
                            MaxLines = 2,
                            TextTrimming = TextTrimming.CharacterEllipsis
                        });
                    }

                    if (expanded && !string.IsNullOrWhiteSpace(cand.Lyrics))
                    {
                        cardBody.Children.Add(new Border
                        {
                            CornerRadius = new CornerRadius(8),
                            Padding = new Thickness(10, 8, 10, 8),
                            Background = new SolidColorBrush(palette.Bg),
                            BorderBrush = new SolidColorBrush(palette.Line),
                            BorderThickness = new Thickness(1),
                            Child = new TextBlock
                            {
                                Text = cand.Lyrics.Trim(),
                                FontSize = 11.5,
                                Foreground = new SolidColorBrush(palette.Ink2),
                                TextWrapping = TextWrapping.Wrap,
                                IsTextSelectionEnabled = true
                            }
                        });
                    }

                    card.Child = cardBody;
                    listStack.Children.Add(card);
                }
            }

            async Task FetchAsync(string? q)
            {
                if (busy) return;
                busy = true;
                searchBtn.IsEnabled = titleOnlyBtn.IsEnabled = resetAutoBtn.IsEnabled = false;
                statusText.Text = "正在搜索候选歌词…";
                try
                {
                    currentBundle = await _services.ActiveRepository.GetLyricsCandidatesAsync(track.Id, q);
                    statusText.Text = currentBundle.Candidates.Count > 0
                        ? $"共找到 {currentBundle.Candidates.Count} 条候选歌词（点击「预览全文」可核对完整词句）"
                        : "暂未找到可用歌词，可改写关键词或点「仅搜歌名」重试。";
                    RenderList();
                }
                catch (Exception ex)
                {
                    statusText.Text = $"读取候选失败：{ex.Message}";
                }
                finally
                {
                    busy = false;
                    searchBtn.IsEnabled = titleOnlyBtn.IsEnabled = resetAutoBtn.IsEnabled = true;
                }
            }

            searchBtn.Click += async (_, _) => await FetchAsync(queryBox.Text);
            titleOnlyBtn.Click += async (_, _) =>
            {
                queryBox.Text = track.Title;
                await FetchAsync(track.Title);
            };
            queryBox.KeyDown += async (_, args) =>
            {
                if (args.Key == global::Windows.System.VirtualKey.Enter)
                {
                    args.Handled = true;
                    await FetchAsync(queryBox.Text);
                }
            };
            filterAllBtn.Click += (_, _) => { activeFilter = "all"; RenderList(); };
            filterBuiltinBtn.Click += (_, _) => { activeFilter = "builtin"; RenderList(); };
            filterOnlineBtn.Click += (_, _) => { activeFilter = "online"; RenderList(); };
            resetAutoBtn.Click += async (_, _) => await ApplyChoiceAsync("auto", null);

            StyleFilterButtons();
            dialog.Opened += async (_, _) => await FetchAsync(null);
            await dialog.ShowAsync();
        }
        finally
        {
            _lyricsPickerOpen = false;
        }
    }
}
