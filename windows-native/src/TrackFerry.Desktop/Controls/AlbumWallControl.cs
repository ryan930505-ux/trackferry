using System.Diagnostics;
using System.Numerics;
using Microsoft.Graphics.Canvas;
using Microsoft.Graphics.Canvas.Brushes;
using Microsoft.Graphics.Canvas.Geometry;
using Microsoft.Graphics.Canvas.Text;
using Microsoft.Graphics.Canvas.UI;
using Microsoft.Graphics.Canvas.UI.Xaml;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using TrackFerry.CoreBridge.Models;
using TrackFerry.Desktop.Services;
using Windows.Foundation;
using Windows.Storage.Streams;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace TrackFerry.Desktop.Controls;

/// <summary>
/// 三行倾斜流动封面墙（Win2D Direct2D HighQualityCubic 16-tap 抗混叠 GPU 渲染）：
/// - 从完整高清封面原图直接高质量采样，兼得刀锋清晰度与零细线闪烁；
/// - 沿 -2.2° 倾斜轨道纯浮点平滑滚动，零上下锯齿抖动；
/// - 悬停暂停、单张平滑回正放大 1.13x 浮起并显露专辑/歌手信息，点击进入专辑详情。
/// </summary>
public sealed class AlbumWallControl : UserControl
{
    private const float TileSize = 112f;
    private const float TileGap = 14f;
    private const float TileRadius = 12f;
    private const float TopPad = 22f;
    private const float BottomPad = 24f;
    private const int RowCount = 3;
    private const float HoverScaleTarget = 1.13f;

    private static readonly float TiltRad = (float)(AlbumWallMotion.Tilt * Math.PI / 180.0);
    private static readonly float WallHeight = TileSize * RowCount + TileGap * (RowCount - 1) + TopPad + BottomPad;

    private readonly Grid _host;
    private readonly CanvasControl _canvas;
    private readonly UISettings _settings = new();
    private readonly List<WallRow> _rows = new();
    private readonly Dictionary<string, CanvasBitmap> _bitmaps = new(StringComparer.Ordinal);
    private readonly HashSet<string> _loading = new(StringComparer.Ordinal);

    private AlbumWallMotion _motion = new();
    private FramePacer _pacer;
    private long _lastFrame;
    private bool _rendering;
    private bool _hovered;
    private bool _resourcesReady;
    private CancellationTokenSource? _loadCts;

    private CanvasGeometry? _tileClip;
    private CanvasLinearGradientBrush? _captionBrush;
    private CanvasTextFormat? _titleFormat;
    private CanvasTextFormat? _artistFormat;

    private (int Row, int Slot) _hoverKey = (-1, -1);
    private (int Row, int Slot) _animHoverKey = (-1, -1);
    private float _hoverProgress;

    private sealed record WallTile(AlbumItem Album, string CacheKey, string FallbackPath);
    private sealed record WallRow(List<WallTile> Tiles, bool Reverse);

    public event EventHandler<AlbumItem>? AlbumClicked;

    public AlbumWallControl()
    {
        _canvas = new CanvasControl
        {
            IsHitTestVisible = false,
            ClearColor = Color.FromArgb(0, 0, 0, 0),
        };
        _canvas.CreateResources += OnCreateResources;
        _canvas.Draw += OnDraw;

        _host = new Grid
        {
            Height = WallHeight,
            HorizontalAlignment = HorizontalAlignment.Stretch,
            Background = new SolidColorBrush(Color.FromArgb(0, 0, 0, 0)),
            Children = { _canvas },
        };

        _host.PointerEntered += OnPointerEntered;
        _host.PointerMoved += OnPointerMoved;
        _host.PointerExited += OnPointerExited;
        _host.Tapped += OnTapped;

        Content = _host;

        Loaded += OnLoaded;
        Unloaded += OnUnloaded;
    }

    public void SetAlbums(IReadOnlyList<AlbumItem> albums, bool shuffle = false)
    {
        Stop();
        CancelLoads();
        _motion = new AlbumWallMotion();
        _rows.Clear();
        _hoverKey = (-1, -1);
        _animHoverKey = (-1, -1);
        _hoverProgress = 0f;

        if (albums.Count == 0)
        {
            _canvas.Invalidate();
            return;
        }

        var source = shuffle ? albums.OrderBy(_ => Random.Shared.Next()).ToList() : albums.ToList();
        var expanded = new List<AlbumItem>(Math.Max(30, source.Count));
        while (expanded.Count < 30)
        {
            expanded.AddRange(source);
        }

        for (var r = 0; r < RowCount; r++)
        {
            var rowTiles = new List<WallTile>();
            var col = 0;
            for (var idx = 0; idx < expanded.Count; idx++)
            {
                if (idx % RowCount != r) continue;
                var album = expanded[idx];
                var fallback = BrandAssets.ResolveFallbackCoverFullPath(album.Title, r * 11 + col);
                var key = !string.IsNullOrWhiteSpace(album.CoverUri) ? album.CoverUri! : "local:" + fallback;
                rowTiles.Add(new WallTile(album, key, fallback));
                col++;
            }
            if (rowTiles.Count > 0)
            {
                _rows.Add(new WallRow(rowTiles, r % 2 == 1));
            }
        }

        PruneUnusedBitmaps();
        if (_resourcesReady)
        {
            StartBitmapLoads();
        }
        _canvas.Invalidate();
        Start();
    }

    private void OnLoaded(object sender, RoutedEventArgs e)
    {
        _settings.AnimationsEnabledChanged += OnMotionPreferenceChanged;
        if (_resourcesReady && _rows.Count > 0)
        {
            StartBitmapLoads();
        }
        _canvas.Invalidate();
        Start();
    }

    private void OnUnloaded(object sender, RoutedEventArgs e)
    {
        _settings.AnimationsEnabledChanged -= OnMotionPreferenceChanged;
        Stop();
        CancelLoads();
        _hovered = false;
        _hoverKey = (-1, -1);
        _animHoverKey = (-1, -1);
        _hoverProgress = 0f;
    }

    private void OnCreateResources(CanvasControl sender, CanvasCreateResourcesEventArgs args)
    {
        DisposeGpuResources();
        _tileClip = CanvasGeometry.CreateRoundedRectangle(sender, 0f, 0f, TileSize, TileSize, TileRadius, TileRadius);
        _captionBrush = new CanvasLinearGradientBrush(sender,
        [
            new CanvasGradientStop { Position = 0.25f, Color = Color.FromArgb(0, 10, 14, 18) },
            new CanvasGradientStop { Position = 1.00f, Color = Color.FromArgb(228, 10, 14, 18) },
        ])
        {
            StartPoint = new Vector2(0f, 0f),
            EndPoint = new Vector2(0f, TileSize),
        };
        _titleFormat = new CanvasTextFormat
        {
            FontFamily = "Microsoft YaHei UI",
            FontSize = 11.5f,
            FontWeight = FontWeights.SemiBold,
            WordWrapping = CanvasWordWrapping.NoWrap,
            TrimmingGranularity = CanvasTextTrimmingGranularity.Character,
            TrimmingSign = CanvasTrimmingSign.Ellipsis,
        };
        _artistFormat = new CanvasTextFormat
        {
            FontFamily = "Microsoft YaHei UI",
            FontSize = 10f,
            FontWeight = FontWeights.Normal,
            WordWrapping = CanvasWordWrapping.NoWrap,
            TrimmingGranularity = CanvasTextTrimmingGranularity.Character,
            TrimmingSign = CanvasTrimmingSign.Ellipsis,
        };
        _resourcesReady = true;
        if (_rows.Count > 0)
        {
            StartBitmapLoads();
        }
    }

    private void DisposeGpuResources()
    {
        foreach (var bmp in _bitmaps.Values) bmp.Dispose();
        _bitmaps.Clear();
        _loading.Clear();
        _tileClip?.Dispose(); _tileClip = null;
        _captionBrush?.Dispose(); _captionBrush = null;
        _titleFormat?.Dispose(); _titleFormat = null;
        _artistFormat?.Dispose(); _artistFormat = null;
    }

    private void PruneUnusedBitmaps()
    {
        var active = new HashSet<string>(StringComparer.Ordinal);
        foreach (var row in _rows)
        {
            foreach (var tile in row.Tiles) active.Add(tile.CacheKey);
        }
        var stale = _bitmaps.Keys.Where(k => !active.Contains(k)).ToList();
        foreach (var key in stale)
        {
            if (_bitmaps.Remove(key, out var bmp)) bmp.Dispose();
        }
    }

    private void CancelLoads()
    {
        _loadCts?.Cancel();
        _loadCts?.Dispose();
        _loadCts = null;
        _loading.Clear();
    }

    private void StartBitmapLoads()
    {
        if (!_resourcesReady || _rows.Count == 0) return;
        CancelLoads();
        var cts = new CancellationTokenSource();
        _loadCts = cts;
        var ct = cts.Token;

        var unique = new List<WallTile>();
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var row in _rows)
        {
            foreach (var tile in row.Tiles)
            {
                if (!_bitmaps.ContainsKey(tile.CacheKey) && seen.Add(tile.CacheKey))
                {
                    unique.Add(tile);
                }
            }
        }
        if (unique.Count == 0) return;

        var gate = new SemaphoreSlim(6);
        foreach (var tile in unique)
        {
            _loading.Add(tile.CacheKey);
            _ = LoadTileBitmapAsync(tile, gate, ct);
        }
    }

    private async Task LoadTileBitmapAsync(WallTile tile, SemaphoreSlim gate, CancellationToken ct)
    {
        try
        {
            await gate.WaitAsync(ct);
            try
            {
                var bytes = await AuthenticatedImageLoader.FetchBytesAsync(tile.Album.CoverUri, tile.FallbackPath, ct);
                if (ct.IsCancellationRequested || bytes is null || bytes.Length == 0) return;
                DispatcherQueue.TryEnqueue(async () =>
                {
                    if (ct.IsCancellationRequested || !_resourcesReady) return;
                    try
                    {
                        using var ras = new InMemoryRandomAccessStream();
                        using (var writer = new DataWriter(ras.GetOutputStreamAt(0)))
                        {
                            writer.WriteBytes(bytes);
                            await writer.StoreAsync();
                            await writer.FlushAsync();
                            writer.DetachStream();
                        }
                        ras.Seek(0);
                        var bmp = await CanvasBitmap.LoadAsync(_canvas, ras);
                        if (ct.IsCancellationRequested || !_resourcesReady)
                        {
                            bmp.Dispose();
                            return;
                        }
                        if (_bitmaps.TryGetValue(tile.CacheKey, out var old)) old.Dispose();
                        _bitmaps[tile.CacheKey] = bmp;
                        _loading.Remove(tile.CacheKey);
                        _canvas.Invalidate();
                    }
                    catch
                    {
                        _loading.Remove(tile.CacheKey);
                    }
                });
            }
            finally
            {
                gate.Release();
            }
        }
        catch (OperationCanceledException) { }
        catch { }
    }

    private void OnMotionPreferenceChanged(UISettings sender, object args)
        => DispatcherQueue.TryEnqueue(() =>
        {
            if (_settings.AnimationsEnabled) Start();
            else if (!NeedsHoverAnimation()) Stop();
        });

    private bool NeedsHoverAnimation()
    {
        var target = _hoverKey.Row >= 0 ? 1f : 0f;
        return Math.Abs(_hoverProgress - target) > 0.005f;
    }

    private void Start()
    {
        if (_rendering || !IsLoaded || _rows.Count == 0) return;
        var shouldDrift = !_hovered && _settings.AnimationsEnabled;
        if (!shouldDrift && !NeedsHoverAnimation()) return;
        _lastFrame = Stopwatch.GetTimestamp();
        _pacer.Reset();
        _rendering = true;
        CompositionTarget.Rendering += OnFrame;
    }

    private void Stop()
    {
        if (!_rendering) return;
        CompositionTarget.Rendering -= OnFrame;
        _rendering = false;
    }

    private void OnFrame(object? sender, object args)
    {
        var now = Stopwatch.GetTimestamp();
        var elapsed = Stopwatch.GetElapsedTime(_lastFrame, now).TotalSeconds;
        _lastFrame = now;
        if (!_pacer.Step(elapsed, out var step)) return;

        var dirty = false;
        if (!_hovered && _settings.AnimationsEnabled)
        {
            _motion.Advance(step);
            dirty = true;
        }

        var hoverTarget = _hoverKey.Row >= 0 ? 1f : 0f;
        if (Math.Abs(_hoverProgress - hoverTarget) > 0.005f)
        {
            var alpha = (float)(1.0 - Math.Exp(-step * 18.0));
            _hoverProgress += (hoverTarget - _hoverProgress) * alpha;
            if (Math.Abs(_hoverProgress - hoverTarget) <= 0.005f)
            {
                _hoverProgress = hoverTarget;
                if (_hoverProgress == 0f) _animHoverKey = (-1, -1);
            }
            dirty = true;
        }

        if (dirty)
        {
            _canvas.Invalidate();
        }
        else if (_hovered || !_settings.AnimationsEnabled)
        {
            Stop();
        }
    }

    private Matrix3x2 BuildWallMatrix(float width, float height)
    {
        var cx = width * 0.5f;
        var cy = height * 0.5f;
        return Matrix3x2.CreateTranslation(-cx, -cy)
             * Matrix3x2.CreateScale((float)AlbumWallMotion.Zoom)
             * Matrix3x2.CreateRotation(TiltRad)
             * Matrix3x2.CreateTranslation(cx, cy);
    }

    private float RowOffsetX(WallRow row)
    {
        var period = row.Tiles.Count * (TileSize + TileGap);
        if (period <= 0f) return 0f;
        var (x, _) = _motion.Offset(period, row.Reverse, 1.0);
        return (float)x;
    }

    private void OnPointerEntered(object sender, PointerRoutedEventArgs e)
    {
        _hovered = true;
        UpdateHoverFromPoint(e.GetCurrentPoint(_host).Position);
    }

    private void OnPointerMoved(object sender, PointerRoutedEventArgs e)
    {
        _hovered = true;
        UpdateHoverFromPoint(e.GetCurrentPoint(_host).Position);
    }

    private void OnPointerExited(object sender, PointerRoutedEventArgs e)
    {
        _hovered = false;
        _hoverKey = (-1, -1);
        Start();
        _canvas.Invalidate();
    }

    private void OnTapped(object sender, TappedRoutedEventArgs e)
    {
        var hit = HitTest(e.GetPosition(_host));
        if (hit.Row >= 0 && hit.Row < _rows.Count)
        {
            var row = _rows[hit.Row];
            var idx = Mod(hit.Slot, row.Tiles.Count);
            AlbumClicked?.Invoke(this, row.Tiles[idx].Album);
        }
    }

    private void UpdateHoverFromPoint(Point pt)
    {
        var hit = HitTest(pt);
        if (hit == _hoverKey) return;
        _hoverKey = hit;
        if (hit.Row >= 0)
        {
            if (_animHoverKey != hit)
            {
                _animHoverKey = hit;
                _hoverProgress = 0.08f;
            }
        }
        if (!_settings.AnimationsEnabled)
        {
            _hoverProgress = hit.Row >= 0 ? 1f : 0f;
            if (hit.Row < 0) _animHoverKey = (-1, -1);
            _canvas.Invalidate();
        }
        else
        {
            Start();
            _canvas.Invalidate();
        }
    }

    private (int Row, int Slot) HitTest(Point screenPt)
    {
        var w = (float)_host.ActualWidth;
        var h = (float)_host.ActualHeight;
        if (w < 2f || h < 2f || _rows.Count == 0) return (-1, -1);

        var wall = BuildWallMatrix(w, h);
        if (!Matrix3x2.Invert(wall, out var inv)) return (-1, -1);
        var local = Vector2.Transform(new Vector2((float)screenPt.X, (float)screenPt.Y), inv);

        var stride = TileSize + TileGap;
        var yRel = local.Y - TopPad;
        if (yRel < 0f) return (-1, -1);
        var r = (int)MathF.Floor(yRel / stride);
        if (r < 0 || r >= _rows.Count) return (-1, -1);
        if (yRel - r * stride > TileSize) return (-1, -1);

        var row = _rows[r];
        var xRel = local.X - RowOffsetX(row);
        var slot = (int)MathF.Floor(xRel / stride);
        if (xRel - slot * stride > TileSize) return (-1, -1);
        return (r, slot);
    }

    private static int Mod(int a, int m) => ((a % m) + m) % m;

    private static Rect SquareCropBounds(CanvasBitmap bmp)
    {
        var b = bmp.Bounds;
        var side = Math.Min(b.Width, b.Height);
        var ox = (b.Width - side) * 0.5;
        var oy = (b.Height - side) * 0.5;
        return new Rect(ox, oy, side, side);
    }

    private void OnDraw(CanvasControl sender, CanvasDrawEventArgs args)
    {
        var w = (float)sender.Size.Width;
        var h = (float)sender.Size.Height;
        if (w < 2f || h < 2f || _rows.Count == 0 || _tileClip is null) return;

        var ds = args.DrawingSession;
        ds.Antialiasing = CanvasAntialiasing.Antialiased;

        var wall = BuildWallMatrix(w, h);
        var stride = TileSize + TileGap;
        // 计算略大于视口的可见槽位区间，覆盖 -2.2° 倾斜角左右边缘。
        const float margin = TileSize * 1.6f;

        (int Row, int Slot, float X, float Y, WallTile Tile)? deferredHover = null;
        (int Row, int Slot) hoverTargetKey = _hoverProgress > 0.005f ? _animHoverKey : (-1, -1);

        for (var r = 0; r < _rows.Count; r++)
        {
            var row = _rows[r];
            var count = row.Tiles.Count;
            if (count == 0) continue;

            var offsetX = RowOffsetX(row);
            var rowY = TopPad + r * stride;
            var minSlot = (int)MathF.Floor((-margin - offsetX) / stride);
            var maxSlot = (int)MathF.Ceiling((w + margin - offsetX) / stride);

            for (var slot = minSlot; slot <= maxSlot; slot++)
            {
                var tileX = offsetX + slot * stride;
                var tile = row.Tiles[Mod(slot, count)];
                if (r == hoverTargetKey.Row && slot == hoverTargetKey.Slot)
                {
                    deferredHover = (r, slot, tileX, rowY, tile);
                    continue;
                }
                DrawTile(ds, wall, tileX, rowY, tile, hoverAmount: 0f);
            }
        }

        // 悬停唱片最后绘制，自然浮于所有邻卡之上。
        if (deferredHover is { } hov)
        {
            DrawTile(ds, wall, hov.X, hov.Y, hov.Tile, _hoverProgress);
        }

        ds.Transform = Matrix3x2.Identity;
    }

    private void DrawTile(CanvasDrawingSession ds, Matrix3x2 wall, float x, float y, WallTile tile, float hoverAmount)
    {
        var tileLocal = Matrix3x2.CreateTranslation(x, y);
        if (hoverAmount > 0.001f)
        {
            var half = TileSize * 0.5f;
            var scale = 1f + (HoverScaleTarget - 1f) * hoverAmount;
            var counterTilt = -TiltRad * hoverAmount;
            tileLocal = Matrix3x2.CreateTranslation(-half, -half)
                      * Matrix3x2.CreateScale(scale)
                      * Matrix3x2.CreateRotation(counterTilt)
                      * Matrix3x2.CreateTranslation(x + half, y + half);
        }

        ds.Transform = tileLocal * wall;

        if (hoverAmount > 0.02f)
        {
            var shadowAlpha = (byte)(120 * hoverAmount);
            ds.FillRoundedRectangle(-2f, 5f, TileSize + 4f, TileSize + 4f, TileRadius + 2f, TileRadius + 2f, Color.FromArgb(shadowAlpha, 0, 0, 0));
        }

        using (ds.CreateLayer(1f, _tileClip))
        {
            if (_bitmaps.TryGetValue(tile.CacheKey, out var bmp))
            {
                // Direct2D HighQualityCubic：16-tap 高质量立方重采样，从高清原图直出，既锐利又彻底消除滚动细线闪烁。
                ds.DrawImage(
                    bmp,
                    new Rect(0, 0, TileSize, TileSize),
                    SquareCropBounds(bmp),
                    1f,
                    CanvasImageInterpolation.HighQualityCubic);
            }
            else
            {
                ds.FillRoundedRectangle(0f, 0f, TileSize, TileSize, TileRadius, TileRadius, Color.FromArgb(26, 255, 255, 255));
            }

            if (hoverAmount > 0.02f && _captionBrush is not null && _titleFormat is not null && _artistFormat is not null)
            {
                using (ds.CreateLayer(hoverAmount))
                {
                    ds.FillRectangle(0f, 0f, TileSize, TileSize, _captionBrush);
                    var textWidth = TileSize - 16f;
                    ds.DrawText(
                        tile.Album.Title,
                        new Rect(8, TileSize - 33, textWidth, 16),
                        Color.FromArgb(255, 246, 249, 251),
                        _titleFormat);
                    if (!string.IsNullOrWhiteSpace(tile.Album.ArtistName))
                    {
                        ds.DrawText(
                            tile.Album.ArtistName,
                            new Rect(8, TileSize - 18, textWidth, 14),
                            Color.FromArgb(205, 215, 224, 230),
                            _artistFormat);
                    }
                }
            }
        }
    }
}
