using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using TrackFerry.Desktop.Controls;
using Xunit;

namespace TrackFerry.Desktop.Tests
{
    public sealed class VirtualRowsTests
    {
        [Theory]
        [InlineData(30000)]
        [InlineData(5000)]
        [InlineData(20000)]
        public void OnlyRequestedRowsAreBuiltAndRecycledSlotsForgetOldContent(int count)
        {
            var requested = new List<int>();
            var list = VirtualRows.AddTo(new StackPanel(), count, i =>
            {
                requested.Add(i);
                return new Border();
            });
            Assert.Empty(requested);
            var factory = list.ItemTemplate;
            var start = factory.GetElement(new() { Data = list.ItemsSource[0] });
            factory.RecycleElement(new() { Element = start });
            Assert.Null(((Border)start).Child);
            var end = factory.GetElement(new() { Data = list.ItemsSource[count - 1] });
            Assert.NotNull(((Border)end).Child);
            Assert.Equal(new[] { 0, count - 1 }, requested);
        }
    }
}

// Mac 上只模拟宿主发出的取行、回收请求，不模拟 WinUI 的布局和滚动。
namespace Microsoft.UI.Xaml
{
    public class UIElement { }
}

namespace Microsoft.UI.Xaml.Controls
{
    public sealed class Border : UIElement { public UIElement? Child { get; set; } }
    public sealed class StackPanel : UIElement
    {
        public double Spacing { get; set; }
        public List<UIElement> Children { get; } = [];
    }
    public sealed class StackLayout { public double Spacing { get; set; } }
    public sealed class ItemsRepeater : UIElement
    {
        public required StackLayout Layout { get; set; }
        public required IElementFactory ItemTemplate { get; set; }
        public required IList<int> ItemsSource { get; set; }
    }
    public sealed class ElementFactoryGetArgs { public required object Data { get; init; } }
    public sealed class ElementFactoryRecycleArgs { public required UIElement Element { get; init; } }
    public interface IElementFactory
    {
        UIElement GetElement(ElementFactoryGetArgs args);
        void RecycleElement(ElementFactoryRecycleArgs args);
    }
}
