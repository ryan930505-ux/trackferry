using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.Desktop.Pages;

/// <summary>音乐文件夹清单：主文件夹和另外添加的，可以随时加、随时移除。</summary>
public sealed partial class SettingsPage
{
    private void RenderMusicFolders(MusicFolderState? state, bool enabled)
    {
        MusicFolderRows.Children.Clear();
        MusicFolderRows.Visibility = state is null ? Visibility.Collapsed : Visibility.Visible;
        if (state is null) return;
        if (state.Main.Length > 0)
            MusicFolderRows.Children.Add(FolderRow(state.Main[(state.Main.LastIndexOf('/') + 1)..], state.Main, "", FolderText("主文件夹", 12, faint: true)));
        foreach (var folder in state.Extras)
        {
            var remove = new Button { Content = "移除", CornerRadius = new CornerRadius(10), Padding = new Thickness(12, 7, 12, 7) };
            Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(remove, $"移除 {folder.Name}");
            remove.Click += async (_, _) => await RemoveMusicFolderAsync(folder, remove);
            MusicFolderRows.Children.Add(FolderRow(folder.Name, folder.Path, folder.Trouble, remove));
        }
        var add = new Button { Content = "添加文件夹", CornerRadius = new CornerRadius(10), Padding = new Thickness(12, 7, 12, 7) };
        add.Click += async (_, _) => await ShowFolderPickerAsync(state.Packaged, enabled);
        MusicFolderRows.Children.Add(add);
    }

    private TextBlock FolderText(string text, double size, bool faint = false, bool warn = false)
    {
        var palette = _services.ThemeManager.CurrentPalette;
        return new TextBlock
        {
            Text = text, FontSize = size, TextWrapping = TextWrapping.Wrap, VerticalAlignment = VerticalAlignment.Center,
            Foreground = new SolidColorBrush(warn ? palette.Stone : faint ? palette.Ink3 : palette.Ink)
        };
    }

    private Grid FolderRow(string name, string path, string trouble, FrameworkElement action)
    {
        var row = new Grid { ColumnSpacing = 12 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var text = new StackPanel { Spacing = 1 };
        text.Children.Add(FolderText(name, 14));
        text.Children.Add(FolderText(path, 12, faint: true));
        if (trouble.Length > 0) text.Children.Add(FolderText(trouble, 12, warn: true));
        row.Children.Add(text);
        Grid.SetColumn(action, 1);
        row.Children.Add(action);
        return row;
    }

    private async Task RemoveMusicFolderAsync(MusicFolder folder, Button button)
    {
        if (!await ConfirmAsync("移除文件夹", $"把「{folder.Name}」移出曲库？文件不会动。以后再加回来，收藏和歌单还认得这些歌。")) return;
        button.IsEnabled = false;
        var result = await _services.ApiClient.RemoveMusicFolderAsync(folder.Name);
        NotifyFeedback(result.Message);
        button.IsEnabled = true;
        if (result.Ok) await RefreshServerAdminAsync();
    }

    /// <summary>填路径，或者一层层点进去选。</summary>
    private async Task ShowFolderPickerAsync(bool packaged, bool enabled)
    {
        var api = _services.ApiClient;
        var palette = _services.ThemeManager.CurrentPalette;
        var path = new TextBox { Header = "文件夹路径", PlaceholderText = packaged ? "/vol2/1000/Live" : "/music-live", IsSpellCheckEnabled = false };
        var error = FolderText("", 12, warn: true);
        var rows = new StackPanel { Spacing = 2 };
        var root = new StackPanel { Spacing = 10 };
        root.Children.Add(path);
        root.Children.Add(error);
        root.Children.Add(new ScrollViewer { Content = rows, MaxHeight = Math.Min(320, XamlRoot.Size.Height * 0.4) });
        root.Children.Add(FolderText(packaged
            ? "看不到或读不了的文件夹，先到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。"
            : "这里只能看到挂进容器的文件夹。没有的话，先在 compose.yaml 的 volumes 里加一行，例如 /vol2/1000/Live:/music-live:ro，执行 docker compose up -d，再回来选 /music-live。", 12, faint: true));
        var dialog = AccountDialog("添加文件夹", root, palette);
        dialog.PrimaryButtonText = "添加这个文件夹";
        dialog.CloseButtonText = "取消";
        dialog.DefaultButton = ContentDialogButton.Primary;
        dialog.IsPrimaryButtonEnabled = false;
        var busy = false;
        var added = false;

        void Ready() => dialog.IsPrimaryButtonEnabled = !busy && path.Text.Trim().Length > 0;
        void Busy(bool on)
        {
            busy = on;
            rows.IsHitTestVisible = !on;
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
            if (dir.Length > 0) path.Text = dir; // 看不了里面，仍可能已经授权，留着让人直接添加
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

        path.TextChanged += (_, _) => Ready();
        dialog.PrimaryButtonClick += async (_, args) =>
        {
            var deferral = args.GetDeferral();
            args.Cancel = true;
            Busy(true);
            var result = await api.AddMusicFolderAsync(path.Text.Trim());
            if (result.Ok)
            {
                args.Cancel = false;
                added = true;
                // 加了文件夹就是要用它：音乐文件夹还关着时顺手打开
                if (!enabled) await api.ToggleLibrarySourceAsync("folder", true);
                NotifyFeedback(result.Message);
            }
            else
            {
                error.Text = result.Message;
            }
            Busy(false);
            deferral.Complete();
        };
        dialog.Opened += async (_, _) => await Open("");
        await dialog.ShowAsync();
        if (added && IsLoaded) await RefreshServerAdminAsync();
    }
}
