using System.Collections.Concurrent;
using System.Net.Http;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Storage.Streams;

namespace TrackFerry.Desktop.Services;

/// <summary>
/// 带鉴权头/Cookie 与 data:base64 支持的图片异步加载器（修复 P12：/api/client/v1/cover/* 需要 Device Bearer Token，/api/about/partners/avatar/* 等管理接口需要管理员 Cookie）。
/// </summary>
public static class AuthenticatedImageLoader
{
    private static readonly ConcurrentDictionary<string, byte[]> s_cache = new(StringComparer.Ordinal);
    private static readonly HttpClient s_plainHttp = new() { Timeout = TimeSpan.FromSeconds(12) };

    /// <summary>
    /// 拉取图片原始字节（复用内存缓存，支持 data:、鉴权接口、普通 HTTP 与本地兜底文件），供 Win2D 高质量渲染使用。
    /// </summary>
    public static async Task<byte[]?> FetchBytesAsync(string? uri, string? fallbackLocalAssetPath = null, CancellationToken ct = default)
    {
        byte[]? bytes = null;
        if (!string.IsNullOrWhiteSpace(uri))
        {
            if (uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
            {
                bytes = TryDecodeDataUri(uri);
            }
            else if (uri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
                     uri.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            {
                var ephemeral = IsEphemeralImage(uri);
                if (ephemeral || !s_cache.TryGetValue(uri, out bytes))
                {
                    try
                    {
                        bytes = NeedsAuthenticatedFetch(uri)
                            ? await AppServices.Instance.FetchAuthenticatedImageBytesAsync(uri, ct)
                            : await s_plainHttp.GetByteArrayAsync(uri, ct);
                    }
                    catch
                    {
                        bytes = null;
                    }
                    if (bytes is { Length: > 0 } && !ephemeral)
                    {
                        if (s_cache.Count > 240) s_cache.Clear();
                        s_cache[uri] = bytes;
                    }
                }
            }
        }
        if ((bytes is null || bytes.Length == 0) &&
            !string.IsNullOrWhiteSpace(fallbackLocalAssetPath) &&
            File.Exists(fallbackLocalAssetPath))
        {
            try { bytes = await File.ReadAllBytesAsync(fallbackLocalAssetPath, ct); }
            catch { bytes = null; }
        }
        return bytes is { Length: > 0 } ? bytes : null;
    }

    public static bool IsEphemeralImage(string uri) =>
        uri.Contains("/api/xiaomi/password/captcha.png", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/xiaomi/qr.png", StringComparison.OrdinalIgnoreCase);

    public static bool NeedsAuthenticatedFetch(string uri) =>
        uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/client/v1/", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/about/partners/avatar/", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/cover", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/library/", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/xiaomi/", StringComparison.OrdinalIgnoreCase) ||
        uri.Contains("/api/netease/", StringComparison.OrdinalIgnoreCase);

    private static byte[]? TryDecodeDataUri(string uri)
    {
        if (!uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase)) return null;
        var comma = uri.IndexOf(',');
        if (comma < 0) return null;
        var meta = uri[..comma];
        var payload = uri[(comma + 1)..];
        try
        {
            return meta.Contains(";base64", StringComparison.OrdinalIgnoreCase)
                ? Convert.FromBase64String(payload)
                : System.Text.Encoding.UTF8.GetBytes(Uri.UnescapeDataString(payload));
        }
        catch
        {
            return null;
        }
    }

    private static async Task<bool> ApplyBytesToBitmapAsync(BitmapImage bmp, byte[] bytes)
    {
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
            await bmp.SetSourceAsync(ras);
            return true;
        }
        catch
        {
            return false;
        }
    }

    public static async Task<ImageSource?> LoadAsync(string? uri, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(uri)) return null;

        if (uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
        {
            var raw = TryDecodeDataUri(uri);
            if (raw is null || raw.Length == 0) return null;
            var bmpData = new BitmapImage();
            return await ApplyBytesToBitmapAsync(bmpData, raw) ? bmpData : null;
        }

        if (!uri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
            !uri.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            try { return new BitmapImage(new Uri(uri)); }
            catch { return null; }
        }

        if (!NeedsAuthenticatedFetch(uri))
        {
            try { return new BitmapImage(new Uri(uri)); }
            catch { return null; }
        }

        var ephemeral = IsEphemeralImage(uri);
        byte[]? bytes = null;
        if (ephemeral || !s_cache.TryGetValue(uri, out bytes))
        {
            bytes = await AppServices.Instance.FetchAuthenticatedImageBytesAsync(uri, ct);
            if (bytes is null || bytes.Length == 0) return null;
            if (!ephemeral)
            {
                if (s_cache.Count > 240) s_cache.Clear();
                s_cache[uri] = bytes;
            }
        }

        var bmp = new BitmapImage();
        return await ApplyBytesToBitmapAsync(bmp, bytes) ? bmp : null;
    }

    /// <summary>
    /// 同步创建 BitmapImage 并后台带鉴权下载填充，兼容所有同步调用方（含 Image 与 ImageBrush）。
    /// 传入 decodePixelWidth（物理像素）可在 WIC 解码阶段做高质量抗锯齿降采样，避免高分原图大幅缩小滚动时出现纹理闪烁。
    /// </summary>
    public static BitmapImage CreateDeferredBitmap(string uri, string? fallbackLocalAssetPath = null, int decodePixelWidth = 0)
    {
        var bmp = new BitmapImage();
        if (decodePixelWidth > 0)
        {
            bmp.DecodePixelType = DecodePixelType.Physical;
            bmp.DecodePixelWidth = decodePixelWidth;
        }
        var dq = DispatcherQueue.GetForCurrentThread();
        _ = PopulateAsync(bmp, uri, fallbackLocalAssetPath, dq);
        return bmp;
    }

    private static async Task PopulateAsync(BitmapImage bmp, string uri, string? fallbackLocalAssetPath, DispatcherQueue? dq)
    {
        byte[]? bytes = null;
        var ephemeral = IsEphemeralImage(uri);
        if (uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
        {
            bytes = TryDecodeDataUri(uri);
        }
        else if (ephemeral || !s_cache.TryGetValue(uri, out bytes))
        {
            bytes = await AppServices.Instance.FetchAuthenticatedImageBytesAsync(uri);
            if (bytes is { Length: > 0 } && !ephemeral)
            {
                if (s_cache.Count > 240) s_cache.Clear();
                s_cache[uri] = bytes;
            }
        }

        if (bytes is null || bytes.Length == 0)
        {
            if (!string.IsNullOrWhiteSpace(fallbackLocalAssetPath) && File.Exists(fallbackLocalAssetPath))
            {
                try { bytes = await File.ReadAllBytesAsync(fallbackLocalAssetPath); }
                catch { bytes = null; }
            }
        }

        if (bytes is null || bytes.Length == 0) return;

        if (dq is not null)
        {
            dq.TryEnqueue(async () => { _ = await ApplyBytesToBitmapAsync(bmp, bytes); });
        }
        else
        {
            _ = await ApplyBytesToBitmapAsync(bmp, bytes);
        }
    }

    public static async void BindToImage(Image target, string? uri)
    {
        var src = await LoadAsync(uri);
        if (src is not null) target.Source = src;
    }
}
