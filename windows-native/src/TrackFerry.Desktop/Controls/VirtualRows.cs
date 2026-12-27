using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace TrackFerry.Desktop.Controls;

// 和流转页一样，让 ItemsRepeater 根据外层 ScrollViewer 的可见范围取行。
// 复用容器，回收时释放行内封面和绑定到旧歌曲的事件。
internal sealed partial class VirtualRows(Func<int, UIElement> build) : IElementFactory
{
    private readonly Stack<Border> _spare = new();

    internal static ItemsRepeater AddTo(StackPanel host, int count, Func<int, UIElement> build)
    {
        var rows = new ItemsRepeater
        {
            Layout = new StackLayout { Spacing = host.Spacing },
            ItemTemplate = new VirtualRows(build),
            ItemsSource = Enumerable.Range(0, count).ToList(),
        };
        host.Children.Add(rows);
        return rows;
    }

    public UIElement GetElement(ElementFactoryGetArgs args)
    {
        if (!_spare.TryPop(out var slot)) slot = new Border();
        slot.Child = build((int)args.Data);
        return slot;
    }

    public void RecycleElement(ElementFactoryRecycleArgs args)
    {
        var slot = (Border)args.Element;
        slot.Child = null;
        _spare.Push(slot);
    }
}
