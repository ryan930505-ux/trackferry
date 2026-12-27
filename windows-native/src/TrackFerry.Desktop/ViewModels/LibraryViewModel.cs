using System.Collections.ObjectModel;
using System.Collections.Specialized;
using System.ComponentModel;
using CommunityToolkit.Mvvm.ComponentModel;
using TrackFerry.CoreBridge.Diagnostics;
using TrackFerry.CoreBridge.Models;

namespace TrackFerry.Desktop.ViewModels;

// 先读取、后绑定的列表在读取期间还没有表格分页版本，由页面判断是否已经切走。
internal sealed class LibraryPageRequests
{
    private int _version;
    public int Begin() => ++_version;
    public bool IsCurrent(int version) => version == _version;

    public async Task BindAsync(Task<IReadOnlyList<TrackItem>> read, Action<IReadOnlyList<TrackItem>> bind)
    {
        var version = _version;
        var rows = await read;
        if (IsCurrent(version)) bind(rows);
    }
}

public enum TrackSortColumn
{
    Default,
    Title,
    Artist,
    Album,
    AudioSpec,
    Duration,
}

/// <summary>
/// 曲库表格视图模型：支持列头排序、多选、右键菜单操作与拖拽排序。
/// </summary>
public sealed partial class LibraryViewModel : ObservableObject
{
    private List<TrackItem> _sourceTracks = [];
    private IReadOnlyList<TrackItem> _ordered = [];
    private int _revision;

    // ListView 对每条 Add 都要处理一次。整表更换只通知一次，正常翻页仍增量追加。
    private sealed class TrackRows : ObservableCollection<TrackItem>
    {
        public void Replace(IEnumerable<TrackItem> tracks)
        {
            CheckReentrancy();
            Items.Clear();
            foreach (var track in tracks) Items.Add(track);
            OnPropertyChanged(new PropertyChangedEventArgs(nameof(Count)));
            OnPropertyChanged(new PropertyChangedEventArgs("Item[]"));
            OnCollectionChanged(new NotifyCollectionChangedEventArgs(NotifyCollectionChangedAction.Reset));
        }
    }

    private readonly TrackRows _rows = new();

    [ObservableProperty] private string _filterText = string.Empty;
    [ObservableProperty] private TrackSortColumn _sortColumn = TrackSortColumn.Default;
    [ObservableProperty] private bool _sortDescending;

    public ObservableCollection<TrackItem> DisplayedTracks => _rows;

    public Task LoadExplicitTracks(IReadOnlyList<TrackItem> tracks, string? filter = null)
    {
        if (filter != null) FilterText = filter;
        _sourceTracks = tracks.ToList();
        _ordered = [];
        return SortAsync();
    }

    public Task AppendTracks(IReadOnlyList<TrackItem> tracks)
    {
        _sourceTracks.AddRange(tracks);
        if (SortColumn != TrackSortColumn.Default) return SortAsync();
        _ordered = _sourceTracks;
        if (!string.IsNullOrEmpty(FilterText)) ApplyFilter();
        else
        {
            foreach (var track in tracks) _rows.Add(track);
        }
        return Task.CompletedTask;
    }

    public Task ToggleSort(TrackSortColumn column)
    {
        var previousColumn = SortColumn;
        var previousDescending = SortDescending;
        if (SortColumn == column)
        {
            SortDescending = !SortDescending;
        }
        else
        {
            SortColumn = column;
            SortDescending = false;
        }
        return SortAsync(previousColumn, previousDescending);
    }

    public void Clear(string filter = "")
    {
        _revision++;
        FilterText = filter ?? string.Empty;
        _sourceTracks = [];
        _ordered = [];
        if (_rows.Count != 0) _rows.Clear();
    }

    public void SetFilter(string query)
    {
        FilterText = query ?? string.Empty;
        ApplyFilter();
    }

    private void ApplyFilter()
    {
        IEnumerable<TrackItem> seq = _ordered;

        if (!string.IsNullOrWhiteSpace(FilterText))
        {
            var q = FilterText.Trim();
            seq = seq.Where(t =>
                t.Title.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                t.ArtistName.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                t.AlbumTitle.Contains(q, StringComparison.OrdinalIgnoreCase) ||
                t.PinyinInitials.Contains(q, StringComparison.OrdinalIgnoreCase));
        }

        _rows.Replace(seq);
    }

    private async Task SortAsync(TrackSortColumn? rollbackColumn = null, bool rollbackDescending = false)
    {
        var revision = ++_revision;
        var column = SortColumn;
        var descending = SortDescending;
        if (column == TrackSortColumn.Default) _ordered = _sourceTracks;
        else if (_sourceTracks.Count < 5000) _ordered = Sort(_sourceTracks, column, descending);
        else
        {
            // 翻页会追加，后台只看这一次的快照。切换列表后旧行不能配上新歌单编号。
            if (_ordered.Count == 0 && _rows.Count != 0) _rows.Clear();
            var snapshot = _sourceTracks.ToArray();
            IReadOnlyList<TrackItem> sorted;
            try
            {
                sorted = await Task.Run(() => Sort(snapshot, column, descending));
            }
            catch (Exception ex)
            {
                DiagLog.W("曲库", "后台排序失败，保留当前列表", ex);
                if (revision != _revision) return;
                if (rollbackColumn is { } col)
                {
                    SortColumn = col;
                    SortDescending = rollbackDescending;
                }
                if (_ordered.Count == 0)
                {
                    _ordered = _sourceTracks;
                    ApplyFilter();
                }
                return;
            }
            if (revision != _revision) return;
            _ordered = sorted;
        }
        ApplyFilter();
    }

    private static IReadOnlyList<TrackItem> Sort(IReadOnlyList<TrackItem> seq, TrackSortColumn column, bool descending)
    {
        IEnumerable<TrackItem> sorted = column switch
        {
            TrackSortColumn.Title => descending
                ? seq.OrderByDescending(t => t.Title, StringComparer.CurrentCultureIgnoreCase)
                : seq.OrderBy(t => t.Title, StringComparer.CurrentCultureIgnoreCase),
            TrackSortColumn.Artist => descending
                ? seq.OrderByDescending(t => t.ArtistName, StringComparer.CurrentCultureIgnoreCase)
                : seq.OrderBy(t => t.ArtistName, StringComparer.CurrentCultureIgnoreCase),
            TrackSortColumn.Album => descending
                ? seq.OrderByDescending(t => t.AlbumTitle, StringComparer.CurrentCultureIgnoreCase)
                : seq.OrderBy(t => t.AlbumTitle, StringComparer.CurrentCultureIgnoreCase),
            TrackSortColumn.AudioSpec => descending
                ? seq.OrderByDescending(t => t.SampleRateHz).ThenByDescending(t => t.BitDepth)
                : seq.OrderBy(t => t.SampleRateHz).ThenBy(t => t.BitDepth),
            TrackSortColumn.Duration => descending
                ? seq.OrderByDescending(t => t.Duration)
                : seq.OrderBy(t => t.Duration),
            _ => seq,
        };
        return sorted.ToArray();
    }
}
