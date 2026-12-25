using Microsoft.UI.Xaml.Controls;

namespace TrackFerry.Desktop.Controls;

internal static class ComboPresets
{
    // 下拉框只临时保留这一份配置中不在预设内的值。
    public static void SelectCurrent(ComboBox combo, string tag, string label)
    {
        if (combo.Tag is ComboBoxItem previous)
        {
            combo.Items.Remove(previous);
            combo.Tag = null;
        }
        foreach (var item in combo.Items.OfType<ComboBoxItem>())
        {
            if (item.Tag as string != tag) continue;
            combo.SelectedItem = item;
            return;
        }
        var current = new ComboBoxItem { Tag = tag, Content = label };
        combo.Items.Add(current);
        combo.Tag = current;
        combo.SelectedItem = current;
    }
}
