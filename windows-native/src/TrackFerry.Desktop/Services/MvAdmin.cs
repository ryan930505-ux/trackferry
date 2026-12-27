using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using TrackFerry.Desktop.Controls;
using TrackFerry.Desktop.Design;

namespace TrackFerry.Desktop.Services;

/// <summary>管理员管理 MV：歌曲菜单项、改配窗口、保存后刷新「MV」标。</summary>
internal static class MvAdmin
{
    private static bool _pickerOpen;

    public static bool CanManage(TrackItem track, AppServices services) =>
        !services.IsSandboxMode && services.MvTracks.CanManage(track, services.CanSettings);

    public static bool WantsMenu(TrackItem track, AppServices services) =>
        services.MvTracks.Has(track.Id) || CanManage(track, services) && services.MvTracks.AnyVideo;

    /// <summary>歌曲菜单里的 MV 两行：看 MV；管理员还能更换或指定。</summary>
    public static void AddMenuItems(MenuFlyout menu, TrackItem track, AppServices services, XamlRoot? xamlRoot = null)
    {
        var has = services.MvTracks.Has(track.Id);
        if (has)
        {
            var watch = new MenuFlyoutItem { Text = "看 MV" };
            watch.Click += (_, _) => services.MainWindow?.OpenMv(track);
            menu.Items.Add(watch);
        }
        if (CanManage(track, services) && services.MvTracks.AnyVideo)
        {
            var change = new MenuFlyoutItem { Text = has ? "更换 MV" : "指定 MV" };
            change.Click += (_, _) =>
            {
                var root = xamlRoot ?? services.MainWindow?.Content?.XamlRoot;
                if (root is not null) _ = ShowPickerAsync(root, track);
            };
            menu.Items.Add(change);
        }
    }

    /// <summary>保存后刷新全页的 MV 标和当前开着的 MV 页，并提示一句。</summary>
    public static async Task AfterSavedAsync(
        AppServices services, HttpTrackFerryApiClient api, TrackItem track, IReadOnlyList<MvItem> items, string message)
    {
        bool Connected() => ReferenceEquals(api, services.ApiClient) && !services.IsSandboxMode;
        if (!Connected()) return;
        if (await services.MvTracks.ApplySavedAsync(track.Id, items, services.Mv, Connected) && message.Length > 0)
            services.MainWindow?.ShowToast(message);
    }

    public static async Task ShowPickerAsync(XamlRoot xamlRoot, TrackItem track)
    {
        if (_pickerOpen) return;
        var services = AppServices.Instance;
        var api = services.ApiClient as HttpTrackFerryApiClient;
        if (api is null || !CanManage(track, services))
        {
            services.MainWindow?.ShowToast("当前连接不支持管理 MV。");
            return;
        }
        _pickerOpen = true;
        var closed = false;
        CancellationTokenSource? poolCts = null;

        void StopPool()
        {
            var cts = poolCts;
            poolCts = null;
            if (cts is null) return;
            try { cts.Cancel(); } catch (ObjectDisposedException) { }
            cts.Dispose();
        }

        try
        {
            await services.EnsureMvAbilityAsync();
            if (!ReferenceEquals(api, services.ApiClient) || !CanManage(track, services)) return;

            var palette = services.ThemeManager.CurrentPalette;
            var body = new StackPanel { Spacing = 12 };
            var mineSection = new StackPanel { Spacing = 8 };
            var resultSection = new StackPanel { Spacing = 8 };
            var search = new TextBox
            {
                PlaceholderText = "按文件名找", MaxLength = 100, IsSpellCheckEnabled = false,
                Text = track.Title, Foreground = new SolidColorBrush(palette.Ink),
            };
            AutomationProperties.SetName(search, "按文件名找视频");
            var errorText = new TextBlock
            {
                Foreground = new SolidColorBrush(palette.Bad), TextWrapping = TextWrapping.Wrap,
                Visibility = Visibility.Collapsed,
            };
            AutomationProperties.SetLiveSetting(errorText, AutomationLiveSetting.Assertive);
            var footer = new StackPanel
            {
                Orientation = Orientation.Horizontal, Spacing = 10, Visibility = Visibility.Collapsed,
            };
            body.Children.Add(mineSection);
            body.Children.Add(new TextBlock
            {
                Text = "换成别的视频", FontSize = 13, FontWeight = FontWeights.SemiBold,
                Foreground = new SolidColorBrush(palette.Ink),
            });
            body.Children.Add(search);
            body.Children.Add(errorText);
            body.Children.Add(resultSection);

            var root = new StackPanel { Spacing = 12 };
            root.Children.Add(new ScrollViewer
            {
                Content = body,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                MaxHeight = Math.Min(460, Math.Max(220, xamlRoot.Size.Height * 0.58)),
            });
            root.Children.Add(footer);
            var dialog = new ContentDialog
            {
                Title = $"《{track.Title}》的 MV",
                Content = root,
                CloseButtonText = "关闭",
                DefaultButton = ContentDialogButton.Close,
                XamlRoot = xamlRoot,
                RequestedTheme = palette.IsDark ? ElementTheme.Dark : ElementTheme.Light,
                Foreground = new SolidColorBrush(palette.Ink),
                BorderBrush = new SolidColorBrush(palette.Line),
                CornerRadius = DialogLook.Corner,
            };
            dialog.Resources["ContentDialogSeparatorBorderBrush"] = new SolidColorBrush(palette.Line);
            dialog.Resources["ContentDialogMinWidth"] = Math.Min(560d, Math.Max(0d, xamlRoot.Size.Width - 48d));

            IReadOnlyList<MvItem>? mine = null;
            IReadOnlyList<MvItem> foundItems = [];
            var foundTotal = 0;
            var found = false;
            var busy = false;
            var searchVersion = 0;

            TextBlock Heading(string text) => new()
            {
                Text = text, FontSize = 13, FontWeight = FontWeights.SemiBold,
                Foreground = new SolidColorBrush(palette.Ink),
            };

            Button RowButton(string title, string sub, bool bad, Action act)
            {
                var stack = new StackPanel { Spacing = 2 };
                stack.Children.Add(new TextBlock
                {
                    Text = title, FontSize = 14, Foreground = new SolidColorBrush(palette.Ink),
                    TextTrimming = TextTrimming.CharacterEllipsis,
                });
                stack.Children.Add(new TextBlock
                {
                    Text = sub, FontSize = 11.5, TextWrapping = TextWrapping.Wrap,
                    Foreground = new SolidColorBrush(bad ? palette.Bad : palette.Ink2),
                });
                var button = new Button
                {
                    Content = stack,
                    HorizontalAlignment = HorizontalAlignment.Stretch,
                    HorizontalContentAlignment = HorizontalAlignment.Stretch,
                    Padding = new Thickness(12, 8, 12, 8),
                    CornerRadius = new CornerRadius(10),
                    Background = new SolidColorBrush(palette.Elevated),
                    BorderBrush = new SolidColorBrush(palette.Line),
                    BorderThickness = new Thickness(1),
                    Foreground = new SolidColorBrush(palette.Ink),
                    IsEnabled = !busy,
                };
                AutomationProperties.SetName(button, $"{title}，{sub}");
                button.Click += (_, _) => act();
                return button;
            }

            Button FooterButton(string text, Action act)
            {
                var button = new Button
                {
                    Content = text,
                    Style = Application.Current.Resources["TfSecondaryButtonStyle"] as Style,
                    IsEnabled = !busy,
                };
                button.Click += (_, _) => act();
                return button;
            }

            static string FactsText(MvItem item, bool bad) =>
                string.Join(" · ", new[] { MvRules.Facts(item), bad ? "这台电脑放不了" : "" }.Where(x => x.Length > 0));

            void SetError(string text)
            {
                errorText.Text = text;
                errorText.Visibility = text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
            }

            void RenderMine()
            {
                mineSection.Children.Clear();
                if (mine is not { Count: > 0 } list) return;
                mineSection.Children.Add(Heading(list[0].Auto ? "现在用的，自动配上" : "现在用的，手动指定"));
                foreach (var video in list)
                {
                    var current = video;
                    var bad = services.MvVerdictOf(current).Fit == MvFit.No;
                    mineSection.Children.Add(RowButton(current.Name, FactsText(current, bad), bad,
                        () => _ = SaveAsync(current.Id, $"《{track.Title}》的 MV 换成了「{current.Name}」")));
                }
            }

            void RenderResults()
            {
                resultSection.Children.Clear();
                if (!found)
                {
                    if (errorText.Text.Length == 0)
                        resultSection.Children.Add(new TextBlock
                        {
                            Text = "正在读取…", FontSize = 12, Foreground = new SolidColorBrush(palette.Ink2),
                        });
                    return;
                }
                var on = new HashSet<long>(mine?.Select(v => v.Id) ?? Array.Empty<long>());
                var others = foundItems.Where(v => !on.Contains(v.Id)).ToList();
                foreach (var video in others)
                {
                    var current = video;
                    var bad = services.MvVerdictOf(current).Fit == MvFit.No;
                    resultSection.Children.Add(RowButton(current.Name, FactsText(current, bad), bad,
                        () => _ = SaveAsync(current.Id, $"《{track.Title}》的 MV 换成了「{current.Name}」")));
                }
                if (others.Count == 0)
                {
                    var q = search.Text.Trim();
                    resultSection.Children.Add(new TextBlock
                    {
                        Text = foundTotal == 0 ? "还没有扫到视频。"
                            : q.Length > 0 ? $"没有别的文件名带“{q}”的视频，换个词试试。" : "没有别的视频了。",
                        FontSize = 12, Foreground = new SolidColorBrush(palette.Ink2), TextWrapping = TextWrapping.Wrap,
                    });
                }
                if (others.Count >= 50)
                    resultSection.Children.Add(new TextBlock
                    {
                        Text = "只列出前 50 个，多打几个字能更快找到。",
                        FontSize = 12, Foreground = new SolidColorBrush(palette.Ink3), TextWrapping = TextWrapping.Wrap,
                    });
            }

            void RenderFooter()
            {
                footer.Children.Clear();
                footer.Visibility = mine is null ? Visibility.Collapsed : Visibility.Visible;
                if (mine is null) return;
                if (mine.Count > 0)
                    footer.Children.Add(FooterButton("不要 MV", () => _ = SaveAsync(0, $"《{track.Title}》不再显示 MV")));
                if (!mine.Any(v => v.Auto))
                    footer.Children.Add(FooterButton("恢复自动", () => _ = SaveAsync(null, $"《{track.Title}》恢复自动配 MV")));
            }

            void RenderAll()
            {
                RenderMine();
                RenderResults();
                RenderFooter();
            }

            async Task SaveAsync(long? video, string message)
            {
                if (busy || closed) return;
                busy = true;
                search.IsEnabled = false;
                SetError("");
                RenderAll();
                var (ok, items, error) = await api.SetMvAsync(track.Id, video);
                if (!ReferenceEquals(api, services.ApiClient) || services.IsSandboxMode)
                {
                    busy = false;
                    if (!closed) dialog.Hide();
                    return;
                }
                if (!ok)
                {
                    busy = false;
                    if (closed) return;
                    search.IsEnabled = true;
                    SetError(error);
                    RenderAll();
                    return;
                }
                busy = false;
                if (!closed) dialog.Hide();
                await AfterSavedAsync(services, api, track, items, message);
            }

            async Task SearchAsync(string q, bool debounce)
            {
                if (closed) return;
                var version = ++searchVersion;
                StopPool();
                var cts = new CancellationTokenSource();
                poolCts = cts;
                var token = cts.Token;
                try
                {
                    if (debounce) await Task.Delay(220, token);
                    if (closed || version != searchVersion || token.IsCancellationRequested || !ReferenceEquals(api, services.ApiClient)) return;
                    var (items, total, error) = await api.GetMvPoolAsync(q, token);
                    if (closed || version != searchVersion || token.IsCancellationRequested || !ReferenceEquals(api, services.ApiClient)) return;
                    if (error.Length > 0)
                    {
                        SetError(error);
                        RenderAll();
                        return;
                    }
                    foundItems = items;
                    foundTotal = total;
                    found = true;
                    SetError("");
                    RenderAll();
                }
                catch (OperationCanceledException) { }
            }

            async Task LoadMineAsync()
            {
                try
                {
                    var items = await api.GetMvItemsAsync(track.Id);
                    if (closed || !ReferenceEquals(api, services.ApiClient)) return;
                    mine = items;
                    RenderAll();
                }
                catch (MvException error)
                {
                    if (closed || !ReferenceEquals(api, services.ApiClient)) return;
                    SetError(error.Trouble switch
                    {
                        MvTrouble.SignedOut => "登录失效了，请重新登录。",
                        MvTrouble.Offline => "连不上 TrackFerry，请检查网络后重试。",
                        _ => error.Message.Length > 0 ? error.Message : "读取这首歌的 MV 失败，请重试。",
                    });
                    RenderAll();
                }
                catch (Exception error)
                {
                    if (closed || !ReferenceEquals(api, services.ApiClient)) return;
                    SetError(string.IsNullOrWhiteSpace(error.Message) ? "读取这首歌的 MV 失败，请重试。" : error.Message);
                    RenderAll();
                }
            }

            search.TextChanged += (_, _) =>
            {
                if (closed) return;
                SetError("");
                _ = SearchAsync(search.Text.Trim(), debounce: true);
            };
            dialog.Closing += (_, args) => { if (busy) args.Cancel = true; };
            dialog.Closed += (_, _) =>
            {
                closed = true;
                StopPool();
            };
            RenderAll();
            _ = LoadMineAsync();
            _ = SearchAsync(search.Text.Trim(), debounce: false);
            try { await dialog.ShowAsync(); }
            catch (Exception error) { services.MainWindow?.ShowToast($"MV 窗口打不开：{error.Message}"); }
        }
        finally
        {
            closed = true;
            StopPool();
            _pickerOpen = false;
        }
    }
}
