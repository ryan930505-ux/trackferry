using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Data;
using TrackFerry.CoreBridge.Mv;

namespace TrackFerry.Desktop.Pages;

/// <summary>MV 文件夹：和音乐文件夹同一套控件，单独存放的 MV 在这里添加、移除。</summary>
public sealed partial class SettingsPage
{
    private MvFolderWatch? _mvFolderWatch;
    private HttpTrackFerryApiClient? _mvFoldersClient;
    private MvFoldersState? _mvFolders;
    private string _mvFoldersNote = "";
    private string _mvFoldersError = "";
    private string? _mvFolderRemoving;
    private bool _mvFoldersBusy;
    private bool _mvFolderPickerOpen;

    private void SetupMvFolders()
    {
        _mvFolderWatch = new MvFolderWatch(FetchMvFoldersForWatchAsync, OnMvFoldersRefreshRequested);
        _mvFolderWatch.Updated += OnMvFoldersUpdated;
        _mvFolderWatch.Failed += OnMvFoldersFailed;
    }

    private void StopMvFoldersWatch()
    {
        _mvFolderWatch?.Stop();
        _mvFoldersClient = null;
    }

    private void OnMvFoldersModeChanged(object? sender, EventArgs e) => RunMvUi(() =>
    {
        if (!_services.CanSettings || _services.IsSandboxMode || !ReferenceEquals(_mvFoldersClient, _services.ApiClient))
            StopMvFoldersWatch();
    });

    private void RunMvUi(Action act)
    {
        if (DispatcherQueue.HasThreadAccess) act();
        else DispatcherQueue.TryEnqueue(() => act());
    }

    private async Task<MvFoldersAnswer> FetchMvFoldersForWatchAsync(CancellationToken ct)
    {
        if (!_services.CanSettings || _services.IsSandboxMode) return MvFoldersAnswer.Unsupported;
        var client = _services.ApiClient as HttpTrackFerryApiClient;
        if (client is null || !ReferenceEquals(client, _mvFoldersClient)) return MvFoldersAnswer.Unsupported;
        var answer = await client.GetMvFoldersAsync(ct);
        return _services.CanSettings && !_services.IsSandboxMode &&
               ReferenceEquals(client, _services.ApiClient) && ReferenceEquals(client, _mvFoldersClient)
            ? answer
            : MvFoldersAnswer.Unsupported;
    }

    private async Task RefreshMvFoldersAsync()
    {
        var version = _settingsVersion;
        var client = _services.ApiClient as HttpTrackFerryApiClient;
        if (client is null || _services.IsSandboxMode || !_services.CanSettings)
        {
            ApplyMvFoldersAnswer(MvFoldersAnswer.Unsupported, null, false);
            return;
        }
        var answer = await client.GetMvFoldersAsync();
        if (!IsLoaded || version != _settingsVersion || !_services.CanSettings || !ReferenceEquals(client, _services.ApiClient)) return;
        ApplyMvFoldersAnswer(answer, client, false);
    }

    private void ApplyMvFoldersAnswer(MvFoldersAnswer answer, HttpTrackFerryApiClient? client, bool saved)
    {
        if (!answer.Supported)
        {
            if (client is not null && ReferenceEquals(client, _services.ApiClient))
                _services.MvTracks.SetAdminSupported(false);
            StopMvFoldersWatch();
            _mvFolders = null;
            _mvFoldersNote = "";
            _mvFoldersError = "";
            MvFoldersLibrary.Visibility = Visibility.Collapsed;
            return;
        }
        MvFoldersLibrary.Visibility = Visibility.Visible;
        if (answer.State is not null)
        {
            _services.MvTracks.SetAdminSupported(true);
            _mvFolders = answer.State;
            _mvFoldersClient = client;
            _mvFoldersError = "";
        }
        if (answer.Error.Length > 0) _mvFoldersError = answer.Error;
        RenderMvFolders();
        if (answer.State is not null && IsLoaded) _mvFolderWatch?.Feed(answer.State, saved);
    }

    private void OnMvFoldersUpdated(MvFoldersState state) => RunMvUi(() =>
    {
        if (!IsLoaded || !_services.CanSettings || _services.IsSandboxMode || !ReferenceEquals(_mvFoldersClient, _services.ApiClient)) return;
        _mvFolders = state;
        _mvFoldersError = "";
        RenderMvFolders();
    });

    private void OnMvFoldersFailed(string error) => RunMvUi(() =>
    {
        if (!IsLoaded || !_services.CanSettings || _services.IsSandboxMode || !ReferenceEquals(_mvFoldersClient, _services.ApiClient)) return;
        if (_mvFolders is { } current)
            _mvFolders = new MvFoldersState(current.Folders, current.Auto, current.Covered, false);
        _mvFoldersError = error;
        RenderMvFolders();
    });

    private void OnMvFoldersRefreshRequested() => RunMvUi(() =>
    {
        if (_services.CanSettings && !_services.IsSandboxMode && ReferenceEquals(_mvFoldersClient, _services.ApiClient))
            _ = RefreshMvTrackMarksAsync();
    });

    private async Task RefreshMvTrackMarksAsync()
    {
        try { await _services.MvTracks.RefreshAsync(); }
        catch { /* 暂时连不上，下次再问 */ }
    }

    private void RenderMvFolders()
    {
        if (MvFolderRows is null) return;
        var palette = _services.ThemeManager.CurrentPalette;
        var state = _mvFolders;
        var folders = state?.Folders ?? Array.Empty<MvFolderInfo>();
        var auto = state?.Auto ?? Array.Empty<MvFolderInfo>();
        var packaged = _lastSnap?.MusicFolders?.Packaged == true;

        MvFolderStateText.Text = folders.Count > 0 ? $"{folders.Count} 个" : "";
        MvFolderStateText.Foreground = new SolidColorBrush(
            folders.Any(f => f.Error is "missing" or "denied") ? palette.Stone : palette.Ink2);
        var denied = MvFolderRules.ReadNote(auto, "denied", packaged);
        MvFolderDeniedText.Text = denied;
        MvFolderDeniedText.Visibility = denied.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        var missing = MvFolderRules.ReadNote(auto, "missing", packaged);
        MvFolderAutoNoteText.Text = missing;
        MvFolderAutoNoteText.Visibility = missing.Length > 0 ? Visibility.Visible : Visibility.Collapsed;

        MvFolderRows.Children.Clear();
        foreach (var folder in folders)
        {
            var name = MvFolderRules.Last(folder.Dir);
            var warn = folder.Error.Length > 0 && folder.Error != "covered";
            var row = new Grid { ColumnSpacing = 12 };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var text = new StackPanel { Spacing = 1, VerticalAlignment = VerticalAlignment.Center };
            text.Children.Add(FolderText(name, 14));
            text.Children.Add(FolderText(folder.Dir, 12, faint: true));
            text.Children.Add(FolderText(MvFolderRules.Status(folder, auto, state?.Scanning == true), 12, warn: warn));
            row.Children.Add(text);
            if (folder.Deploy)
            {
                var tag = FolderText("安装时指定", 12, faint: true);
                Grid.SetColumn(tag, 1);
                row.Children.Add(tag);
            }
            else
            {
                var removing = _mvFolderRemoving == folder.Dir;
                var remove = new Button
                {
                    Content = removing ? "正在移除…" : "移除",
                    CornerRadius = new CornerRadius(10),
                    Padding = new Thickness(12, 7, 12, 7),
                    VerticalAlignment = VerticalAlignment.Center,
                    IsEnabled = !_mvFoldersBusy && state is not null,
                    Foreground = new SolidColorBrush(palette.Ink),
                };
                AutomationProperties.SetName(remove, $"移除 {name}");
                remove.Click += async (_, _) => await RemoveMvFolderAsync(folder);
                Grid.SetColumn(remove, 1);
                row.Children.Add(remove);
            }
            MvFolderRows.Children.Add(row);
        }
        MvFolderAddBtn.IsEnabled = state is not null && !_mvFoldersBusy;
        var deployNote = MvFolderRules.DeployNote(folders, packaged);
        MvFolderDeployNoteText.Text = deployNote;
        MvFolderDeployNoteText.Visibility = deployNote.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        MvFolderNoteText.Text = _mvFoldersNote;
        MvFolderNoteText.Visibility = _mvFoldersNote.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        MvFolderErrorText.Text = _mvFoldersError;
        MvFolderErrorText.Visibility = _mvFoldersError.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private async Task RemoveMvFolderAsync(MvFolderInfo folder)
    {
        if (_mvFoldersBusy || _mvFolders is null || folder.Deploy) return;
        _mvFoldersBusy = true;
        _mvFolderRemoving = folder.Dir;
        RenderMvFolders();
        var before = _mvFolders.Folders.Select(f => f.Dir).ToList();
        var dirs = _mvFolders.Folders.Where(f => !f.Deploy && f.Dir != folder.Dir).Select(f => f.Dir).ToList();
        var (ok, error) = await SaveMvFoldersAsync(dirs, "", before);
        if (!ok) _mvFoldersError = error;
        _mvFoldersBusy = false;
        _mvFolderRemoving = null;
        if (IsLoaded) RenderMvFolders();
    }

    private async Task<(bool Ok, string Error)> SaveMvFoldersAsync(IReadOnlyList<string> dirs, string added, IReadOnlyList<string> before)
    {
        var client = _services.ApiClient as HttpTrackFerryApiClient;
        if (client is null || _services.IsSandboxMode || !_services.CanSettings) return (false, "当前连接不支持修改 MV 文件夹。");
        var (ok, state, error) = await client.SaveMvFoldersAsync(dirs);
        if (!ok || state is null)
            return (false, error.Length > 0 ? error : "保存失败，请重试");
        if (!ReferenceEquals(client, _services.ApiClient) || _services.IsSandboxMode || !_services.CanSettings)
        {
            StopMvFoldersWatch();
            return (false, "当前连接已变化，请重试");
        }
        var after = state.Folders.Select(f => f.Dir).ToList();
        var auto = state.Auto.Select(f => f.Dir).ToList();
        _mvFoldersNote = MvFolderRules.SaveNote(state.Covered, auto, before, after, added);
        _mvFolders = state;
        _mvFoldersClient = client;
        _mvFoldersError = "";
        _services.MvTracks.SetAdminSupported(true);
        if (IsLoaded)
        {
            _mvFolderWatch?.Feed(state, saved: true);
            RenderMvFolders();
        }
        else
        {
            StopMvFoldersWatch();
            _ = RefreshMvTrackMarksAsync();
        }
        return (true, "");
    }

    private async void OnAddMvFolderClick(object sender, RoutedEventArgs e) => await ShowMvFolderPickerAsync();

    /// <summary>选一个目录，和添加音乐文件夹一样可以填路径或一层层点进去。</summary>
    private async Task ShowMvFolderPickerAsync()
    {
        if (_mvFolders is null || _mvFoldersBusy || _mvFolderPickerOpen) return;
        var xamlRoot = XamlRoot;
        if (xamlRoot is null) return;
        _mvFolderPickerOpen = true;
        var added = false;
        try
        {
            var api = _services.ApiClient;
            var palette = _services.ThemeManager.CurrentPalette;
            var packaged = _lastSnap?.MusicFolders?.Packaged == true;
            var path = new TextBox
            {
                Header = "文件夹路径",
                PlaceholderText = packaged ? "/vol2/1000/Live" : "/music-live",
                IsSpellCheckEnabled = false,
            };
            var error = FolderText("", 12, warn: true);
            var rows = new StackPanel { Spacing = 2 };
            var root = new StackPanel { Spacing = 10 };
            root.Children.Add(path);
            root.Children.Add(error);
            root.Children.Add(new ScrollViewer { Content = rows, MaxHeight = Math.Min(320, xamlRoot.Size.Height * 0.4) });
            root.Children.Add(FolderText(packaged
                ? "看不到或读不了的文件夹，先到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。"
                : "这里只能看到挂进容器的文件夹。没有的话，先在 compose.yaml 的 volumes 里加一行，例如 /vol2/1000/Live:/music-live:ro，执行 docker compose up -d，再回来选 /music-live。", 12, faint: true));
            var dialog = AccountDialog("添加 MV 文件夹", root, palette);
            dialog.PrimaryButtonText = "添加这个文件夹";
            dialog.CloseButtonText = "取消";
            dialog.DefaultButton = ContentDialogButton.Primary;
            dialog.IsPrimaryButtonEnabled = false;
            var busy = false;

            void Ready() => dialog.IsPrimaryButtonEnabled = !busy && path.Text.Trim().Length > 0;
            void Busy(bool on)
            {
                busy = on;
                rows.IsHitTestVisible = !on;
                path.IsEnabled = !on;
                Ready();
            }
            void Choice(string label, string dir)
            {
                var item = AccountAction(label, "", palette);
                item.Click += async (_, _) => await Open(dir);
                rows.Children.Add(item);
            }
            async Task Open(string dir)
            {
                if (busy) return;
                Busy(true);
                error.Text = "";
                if (dir.Length > 0) path.Text = dir;
                var (at, why) = await api.BrowseMusicFoldersAsync(dir);
                if (at is null)
                {
                    error.Text = why;
                    Busy(false);
                    return;
                }
                path.Text = at.Dir;
                rows.Children.Clear();
                if (at.Authorized.Count > 0) rows.Children.Add(FolderText("已授权给 TrackFerry", 12, faint: true));
                foreach (var folder in at.Authorized) Choice(folder.Path, folder.Path);
                rows.Children.Add(FolderText(at.Dir.Length > 0 ? at.Dir : packaged ? "存储空间" : "容器里的文件夹", 12, faint: true));
                if (at.Dir.Length > 0) Choice("← 上一层", at.Parent);
                foreach (var folder in at.Dirs) Choice(folder.Name, folder.Path);
                if (at.Dirs.Count == 0) rows.Children.Add(FolderText("里面没有文件夹了。", 12, faint: true));
                Busy(false);
            }

            path.TextChanged += (_, _) => { error.Text = ""; Ready(); };
            dialog.PrimaryButtonClick += async (_, args) =>
            {
                var deferral = args.GetDeferral();
                args.Cancel = true;
                Busy(true);
                var before = _mvFolders?.Folders.Select(f => f.Dir).ToList() ?? new List<string>();
                var custom = _mvFolders?.Folders.Where(f => !f.Deploy).Select(f => f.Dir).ToList() ?? new List<string>();
                var dir = path.Text.Trim();
                var (ok, why) = await SaveMvFoldersAsync(custom.Append(dir).ToList(), dir, before);
                if (ok)
                {
                    args.Cancel = false;
                    added = true;
                }
                else error.Text = why;
                Busy(false);
                deferral.Complete();
            };
            dialog.Opened += async (_, _) => await Open("");
            _mvFoldersNote = "";
            RenderMvFolders();
            await dialog.ShowAsync();
        }
        catch (Exception ex)
        {
            NotifyFeedback($"添加文件夹窗口打开失败：{ex.Message}");
        }
        finally
        {
            _mvFolderPickerOpen = false;
        }
        if (added && IsLoaded) RenderMvFolders();
    }
}
