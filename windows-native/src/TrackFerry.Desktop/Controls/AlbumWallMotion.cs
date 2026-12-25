namespace TrackFerry.Desktop.Controls;

internal sealed class AlbumWallMotion
{
    public const double Tilt = -2.2;
    public const double Zoom = 1.04;
    private const double Speed = 30; // 屏幕水平方向每秒移动的逻辑像素
    private static readonly double Cos = Math.Cos(Tilt * Math.PI / 180);
    private double _distance;

    public void Advance(double seconds)
    {
        // 保留不足一像素的路程，卡顿恢复后不追赶丢掉的帧。
        _distance += Speed * Math.Clamp(seconds, 0, FramePacer.MaxStep);
    }

    public (double X, double Y) Offset(double period, bool reverse, double dpiScale)
    {
        var width = period * Zoom * Cos;
        var travel = _distance % width;
        var offset = reverse ? travel - width : -travel;

        // 仅沿行内 X 轴做连续浮点平移（Y 恒为 0），交由 DirectComposition GPU 亚像素合成。
        // 不可在屏幕坐标上把 Y 强行取整再逆变换回行内，否则倾斜 2.2° 下每走约 26px 就会产生一次 1px 上下锯齿跳动。
        _ = dpiScale;
        return (offset / (Zoom * Cos), 0);
    }
}
