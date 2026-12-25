using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Design;

namespace TrackFerry.Desktop.Controls;

/// <summary>
/// 列表的来历（1:1 对齐网页 ListAbout.tsx、安卓 ListAboutBlock）：标题下一行摘要，
/// 有细节时点「怎么来的」展开；文字由服务端统一写好，各端照着显示。
/// </summary>
public sealed class ListAboutView : StackPanel
{
    private readonly TextBlock _summary = new() { FontSize = 12.5, TextWrapping = TextWrapping.Wrap, MaxWidth = 560, HorizontalAlignment = HorizontalAlignment.Left };
    private readonly HyperlinkButton _toggle = new() { Padding = new Thickness(0), FontSize = 12.5, HorizontalAlignment = HorizontalAlignment.Left };
    private readonly Border _box = new() { CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 10, 14, 10), BorderThickness = new Thickness(1), Visibility = Visibility.Collapsed, MaxWidth = 560, HorizontalAlignment = HorizontalAlignment.Left };
    private readonly StackPanel _points = new() { Spacing = 4 };
    private bool _open;

    public ListAboutView()
    {
        Spacing = 4;
        Visibility = Visibility.Collapsed;
        _box.Child = _points;
        _toggle.Click += (_, _) => { _open = !_open; Sync(); };
        Children.Add(_summary);
        Children.Add(_toggle);
        Children.Add(_box);
    }

    /// <summary>换成另一份说明；null 就收起不显示。</summary>
    public void Show(ListAboutModel? about, TrackFerryPalette palette)
    {
        if (about is null || string.IsNullOrWhiteSpace(about.Summary))
        {
            Visibility = Visibility.Collapsed;
            return;
        }
        Visibility = Visibility.Visible;
        _summary.Text = about.Summary;
        _summary.Foreground = new SolidColorBrush(palette.Ink2);
        _toggle.Foreground = new SolidColorBrush(palette.Stone);
        _box.Background = new SolidColorBrush(palette.GlassFill);
        _box.BorderBrush = new SolidColorBrush(palette.Line);
        _points.Children.Clear();
        foreach (var p in about.Points)
            _points.Children.Add(new TextBlock { Text = "· " + p, FontSize = 12.5, TextWrapping = TextWrapping.Wrap, Foreground = new SolidColorBrush(palette.Ink2) });
        _toggle.Visibility = about.Points.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (about.Points.Count == 0) _open = false;
        Sync();
    }

    private void Sync()
    {
        _toggle.Content = _open ? "收起 ▴" : "怎么来的 ▾";
        _box.Visibility = _open ? Visibility.Visible : Visibility.Collapsed;
    }

    /// <summary>本机的播放列表是在这里点的：和网页、手机同样的话。</summary>
    public static ListAboutModel Here(string modeWire)
    {
        var how = modeWire switch
        {
            "order" => "顺序播放：放完最后一首就停",
            "shuffle" => "随机播放",
            "loop" => "顺序循环：放完从头再来",
            "one" => "单曲循环",
            _ => ""
        };
        var points = new List<string>();
        if (how.Length > 0) points.Add($"现在是{how}，点播放方式按钮能换");
        points.Add("只在这台设备上放，不影响音箱和别的设备");
        return new ListAboutModel("在本机点的", points);
    }
}
