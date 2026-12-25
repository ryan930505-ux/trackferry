using TrackFerry.Desktop.Controls;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;
using TrackFerry.CoreBridge.Models;
using TrackFerry.CoreBridge.Data;
using TrackFerry.Desktop.Services;

namespace TrackFerry.Desktop.Pages;

public sealed partial class PlaylistDetailPage : Page
{
    private readonly AppServices _services = AppServices.Instance;
    private PlaylistItem? _playlist;
    private string _playlistId = "";
    private int _loadRequest;
    private IDisposable? _loading;
    private bool _ordered;
    private ListAboutModel? _about;
    private IReadOnlyList<TrackItem> _tracks = Array.Empty<TrackItem>();

    public PlaylistDetailPage()
    {
        InitializeComponent();
    }

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        _playlist = e.Parameter as PlaylistItem;
        _playlistId = _playlist?.Id ?? e.Parameter as string ?? "";
        await LoadPlaylistAsync();
    }

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        ++_loadRequest;
        _loading?.Dispose();
        base.OnNavigatedFrom(e);
    }

    private async void OnRetryPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_services.ActiveRepository is CoreMusicRepository core)
        {
            core.NotifyPlaylistsChanged();
            _playlist = null;
        }
        await LoadPlaylistAsync();
    }

    private async Task LoadPlaylistAsync()
    {
        var request = ++_loadRequest;
        var repository = _services.ActiveRepository;
        bool IsCurrent() => request == _loadRequest && ReferenceEquals(repository, _services.ActiveRepository);
        PlaylistActions.Visibility = ResumeBanner.Visibility = RetryPlaylistBtn.Visibility = Visibility.Collapsed;
        PlaylistTitleText.Text = _playlist?.Name ?? "";
        PlaylistMetaTag.Text = PlaylistDescText.Text = "";
        PlaylistCoverImage.Source = null;
        PlayPlaylistText.Text = "播放全部";
        AboutView.Show(null, _services.ThemeManager.CurrentPalette);
        _tracks = [];
        PlaylistTrackTable.BindTracks(_tracks);
        using (_loading = _services.MainWindow?.BeginLoading("正在读取歌单…"))
        {
            try
            {
                if (string.IsNullOrWhiteSpace(_playlistId)) throw new InvalidOperationException("缺少歌单编号");
                var playlist = _playlist ?? await repository.GetPlaylistAsync(_playlistId);
                if (!IsCurrent()) return;
                _playlist = playlist ?? throw new InvalidOperationException("找不到这张歌单，或暂时无法读取歌单信息");
                if (repository is CoreMusicRepository core)
                {
                    var detail = await core.GetPlaylistDetailAsync(_playlistId);
                    if (!IsCurrent()) return;
                    _tracks = detail.Tracks;
                    _ordered = detail.Ordered;
                    _about = detail.About;
                    if (detail.Index >= 0)
                        _playlist = _playlist with { LastPlayedTrackId = _tracks[detail.Index].Id,
                            LastPlayedPosition = detail.Position, LastPlayedIndex = detail.Index };
                }
                else
                {
                    var tracks = await repository.GetPlaylistTracksAsync(_playlistId);
                    if (!IsCurrent()) return;
                    _tracks = tracks;
                    _ordered = false;
                    _about = null;
                }
            }
            catch (Exception error)
            {
                if (!IsCurrent()) return;
                PlaylistTitleText.Text = _playlist?.Name ?? "歌单读取失败";
                PlaylistDescText.Text = error.Message;
                RetryPlaylistBtn.Visibility = Visibility.Visible;
                return;
            }
        }

        if (_playlist is not null)
        {
            var mgrSuffix = !string.IsNullOrWhiteSpace(_playlist.ManagersLabel)
                ? $" · 由 {_playlist.ManagersLabel} 管理"
                : string.Empty;
            PlaylistMetaTag.Text = $"精选歌单 · {_tracks.Count} 首{mgrSuffix}";
            PlaylistTitleText.Text = _playlist.Name;
            PlaylistDescText.Text = _playlist.Description;
            AboutView.Show(_about, _services.ThemeManager.CurrentPalette);
            PlaylistCoverImage.Source = BrandAssets.PlaylistCover(_playlist.CoverUri);
            var playable = _tracks.Any(track => track.CanPlay);
            PlayPlaylistBtn.Visibility = playable ? Visibility.Visible : Visibility.Collapsed;
            PushPlaylistBtn.Visibility = playable && _services.CanUseHomeControl ? Visibility.Visible : Visibility.Collapsed;
            PlaylistActions.Visibility = Visibility.Visible;
            // 和网页、安卓一致：有管理权，且是本地歌单或曲库那边允许删的，才给删除
            DeletePlaylistBtn.Visibility = _services.ActiveRepository is CoreMusicRepository && !_playlist.IsReadOnly && _playlist.CanManage
                && (_playlist.SourceKind == "local" || _playlist.Deletable) ? Visibility.Visible : Visibility.Collapsed;

            if (!string.IsNullOrEmpty(_playlist.LastPlayedTrackId))
            {
                var idx = _playlist.LastPlayedIndex;
                var lastTrack = idx >= 0 && idx < _tracks.Count ? _tracks[idx] : _tracks.FirstOrDefault(t => t.Id == _playlist.LastPlayedTrackId);
                if (lastTrack is { CanPlay: true })
                {
                    var showIndex = idx >= 0 && idx < _tracks.Count ? idx : _tracks.ToList().FindIndex(t => t.Id == lastTrack.Id);
                    ResumeBannerText.Text = $"跨端进度记忆 · 上次听到第 {showIndex + 1} 首《{lastTrack.Title}》({TrackItem.FormatTime(_playlist.LastPlayedPosition)})";
                    ResumeBanner.Visibility = Visibility.Visible;
                    PlayPlaylistText.Text = "继续播放";
                }
            }
        }

        PlaylistTrackTable.BindTracks(_tracks, _playlist?.Id, _ordered);
    }

    // 有进度时主按钮接着听，和专辑页、网页、安卓一致；要重听点横条里的「从头播放」
    private void OnPlayPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (ResumeBanner.Visibility == Visibility.Visible) OnResumeProgressClick(sender, e);
        else OnPlayFromStartClick(sender, e);
    }

    private async void OnPlayFromStartClick(object sender, RoutedEventArgs e)
    {
        if (_tracks.Count > 0) await _services.PlaybackStore.PlayQueueAsync(_tracks, 0, _playlist?.Id, ordered: _ordered);
    }

    private async void OnPushPlaylistClick(object sender, RoutedEventArgs e)
    {
        var targets = await _services.ActiveRepository.GetOutputTargetsAsync();
        var flyout = new MenuFlyout();
        foreach (var target in targets.Where(t => t.Kind != OutputTargetKind.LocalDesktop))
        {
            var t = target;
            var item = new MenuFlyoutItem { Text = $"推送歌单到 {t.Name}" };
            item.Click += async (_, _) =>
            {
                if (_tracks.Count > 0)
                {
                    // 位置只属于上次那首：序号对不上时从头放，不带旧位置
                    var hasResume = _playlist is not null && !string.IsNullOrEmpty(_playlist.LastPlayedTrackId)
                        && _playlist.LastPlayedIndex >= 0 && _playlist.LastPlayedIndex < _tracks.Count;
                    var startIndex = hasResume ? _playlist!.LastPlayedIndex : 0;
                    TimeSpan? startPos = hasResume ? _playlist!.LastPlayedPosition : null;
                    var ok = await _services.PlaybackStore.PushQueueToTargetAsync(t, _tracks, startIndex, _playlist?.Name, _playlist?.Id, startPos, ordered: _ordered);
                    _services.MainWindow?.ShowToast(ok ? $"已将整张歌单「{_playlist?.Name}」（{_tracks.Count} 首）推送至 {t.Name}" : $"推送至 {t.Name} 失败");
                }
            };
            flyout.Items.Add(item);
        }
        flyout.ShowAt(PushPlaylistBtn);
    }

    private async void OnResumeProgressClick(object sender, RoutedEventArgs e)
    {
        if (_playlist is null || _tracks.Count == 0) return;
        var idx = _playlist.LastPlayedIndex;
        if (idx < 0 || idx >= _tracks.Count)
            idx = _tracks.ToList().FindIndex(track => track.Id == _playlist.LastPlayedTrackId);
        // 上次那首已经不在歌单里：从头放，不把它的位置套到第一首上
        await _services.PlaybackStore.PlayQueueAsync(_tracks, Math.Max(0, idx), _playlist.Id, idx < 0 ? null : _playlist.LastPlayedPosition, ordered: _ordered);
    }

    private async void OnDownloadAllClick(object sender, RoutedEventArgs e)
    {
        var result = await _services.ActiveRepository.DownloadSelectionAsync(_tracks);
        _services.MainWindow?.ShowToast(result);
    }

    private async void OnExportPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_playlist is null) return;
        await LibraryPage.ExportPlaylistWithPickerAsync(this, _playlist.Id, _playlist.Name);
    }

    private async void OnDeletePlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_playlist is null || _services.ActiveRepository is not CoreMusicRepository repository) return;
        var where = _playlist.SourceKind == "local" ? "" : "在曲库服务器上";
        var dialog = new ContentDialog
        {
            RequestedTheme = DialogLook.Theme, Foreground = DialogLook.Ink, BorderBrush = DialogLook.Line, CornerRadius = DialogLook.Corner,
            XamlRoot = XamlRoot,
            Title = "删除歌单",
            Content = _playlist.SourceKind == "local"
                ? $"删除「{_playlist.Name}」？里面的歌曲会留在曲库和收藏中。"
                : $"{where}删除「{_playlist.Name}」？那边的 App 里也会一起消失，里面的歌曲会留在曲库和收藏中。",
            PrimaryButtonText = "删除",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Close,
        };
        if (await dialog.ShowAsync() != ContentDialogResult.Primary) return;
        DeletePlaylistBtn.IsEnabled = false;
        var result = await repository.DeletePlaylistAsync(_playlist.Id);
        _services.MainWindow?.ShowToast(result.Message);
        if (!result.Ok)
        {
            DeletePlaylistBtn.IsEnabled = true;
            return;
        }
        if (Frame.CanGoBack) Frame.GoBack();
    }

    private void OnBackClick(object sender, RoutedEventArgs e)
    {
        if (Frame.CanGoBack) Frame.GoBack();
    }
}
