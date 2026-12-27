using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Mv;
using TrackFerry.Desktop.Design;
using TrackFerry.Desktop.Services;

namespace TrackFerry.Desktop.Controls;

/// <summary>列表行里的「MV」小标按钮与右键项，样式与 TrackTableView 保持一致。</summary>
internal static class MvMark
{
    private sealed record Slot(TrackItem Track, FrameworkElement? HideWhenEmpty);

    public static string Label(string title) =>
        string.IsNullOrWhiteSpace(title) ? "看 MV" : $"看《{title}》的 MV";

    public static void Apply(Button button, TrackItem track, bool show)
    {
        button.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        AutomationProperties.SetName(button, Label(track.Title));
    }

    public static bool FromButton(object? source, DependencyObject stop)
    {
        for (var node = source as DependencyObject; node is not null && node != stop;
             node = VisualTreeHelper.GetParent(node))
        {
            if (node is Button) return true;
        }
        return false;
    }

    /// <summary>歌名下面一行：有 MV 时把可点小标排在最前，没有时与原样无异。</summary>
    public static Grid SubLine(TrackItem track, FrameworkElement? trailing, TrackFerryPalette palette, AppServices services)
    {
        var line = new Grid { VerticalAlignment = VerticalAlignment.Center };
        line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        line.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        var button = new Button
        {
            Style = Application.Current.Resources["TfIconButtonStyle"] as Style,
            Margin = new Thickness(0, 0, 6, 0),
            Padding = new Thickness(4, 0, 4, 0),
            MinWidth = 0,
            MinHeight = 0,
            CornerRadius = new CornerRadius(4),
            BorderThickness = new Thickness(1),
            BorderBrush = new SolidColorBrush(palette.Ink3),
            VerticalAlignment = VerticalAlignment.Center,
            Content = new TextBlock
            {
                Text = "MV",
                FontSize = 10,
                FontWeight = FontWeights.SemiBold,
                Foreground = new SolidColorBrush(palette.Ink2)
            }
        };
        ToolTipService.SetToolTip(button, "看 MV");
        button.Click += (_, _) =>
        {
            if (services.MvTracks.Has(track.Id)) services.MainWindow?.OpenMv(track);
        };
        button.Tapped += (_, args) => args.Handled = true;
        button.DoubleTapped += (_, args) => args.Handled = true;

        var slot = new Slot(track, trailing is null ? line : null);
        button.Tag = slot;
        SyncSlot(button, slot, services.MvTracks);

        line.Children.Add(button);
        if (trailing is not null)
        {
            Grid.SetColumn(trailing, 1);
            line.Children.Add(trailing);
        }
        return line;
    }

    /// <summary>清单晚到或更新后，把容器里已画出的行原地刷新一遍。</summary>
    public static void SyncIn(UIElement? root, MvIndex mv)
    {
        if (root is null) return;
        if (root is Button { Tag: Slot slot } button)
        {
            SyncSlot(button, slot, mv);
            return;
        }
        switch (root)
        {
            case Panel panel:
                foreach (var child in panel.Children) SyncIn(child, mv);
                break;
            case Border border:
                SyncIn(border.Child, mv);
                break;
            case ContentControl content when content.Content is UIElement child:
                SyncIn(child, mv);
                break;
        }
    }

    public static void AttachContextMenu(FrameworkElement row, TrackItem track, AppServices services)
    {
        row.RightTapped += (_, args) =>
        {
            if (!MvAdmin.WantsMenu(track, services)) return;
            args.Handled = true;
            var menu = new MenuFlyout();
            MvAdmin.AddMenuItems(menu, track, services, row.XamlRoot);
            menu.ShowAt(row, args.GetPosition(row));
        };
    }

    public static void AddMenuItems(MenuFlyout menu, TrackItem track, AppServices services, Microsoft.UI.Xaml.XamlRoot? xamlRoot = null)
        => MvAdmin.AddMenuItems(menu, track, services, xamlRoot);

    private static void SyncSlot(Button button, Slot slot, MvIndex mv)
    {
        var show = mv.Has(slot.Track.Id);
        Apply(button, slot.Track, show);
        if (slot.HideWhenEmpty is not null)
            slot.HideWhenEmpty.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
    }
}
