namespace TrackFerry.CoreBridge.Mv;

/// <summary>
/// MV 底部控制栏与渐暗层的精确尺寸和窄宽取舍规则（纯逻辑，与 UI 框架无关）：
/// - 尺寸对齐规格最终表（普通 / 矮屏高 ≤480）
/// - 宽窗口时中间三键严格居中；窗口变窄先省歌名、再收次要按钮，中间三键与全屏始终可点且绝不重叠
/// </summary>
public readonly record struct MvControlLayout(
    bool IsShort,
    double SideMargin,
    double TopCloseMargin,
    double BottomMargin,
    double ShadeTopHeight,
    double ShadeBottomHeight,
    double SeekRowHeight,
    double ControlRowHeight,
    double SeekTimeWidth,
    double SeekSpacing,
    double SeekFontSize,
    double MainButtonSize,
    double MainIconSize,
    double TenButtonSize,
    double TenIconSize,
    double ThumbSize,
    double ThumbCornerRadius,
    double CenterSpacing,
    double ColumnGap,
    bool CenterCentered,
    bool ShowSongInfo,
    bool ShowThumb,
    bool ShowVolume,
    bool ShowMute,
    bool ShowTalk,
    bool ShowSwap,
    bool ShowFull)
{
    public const double ToolButtonSize = 44.0;
    public const double VolumeSliderWidth = 84.0;
    public const double ToolSpacing = 4.0;
    private const double MinTitleTextWidth = 64.0;
    private const double ThumbGap = 12.0;

    /// <summary>中间退 10 秒 / 播放 / 进 10 秒三键总宽度。</summary>
    public double CenterKeysWidth => TenButtonSize * 2 + MainButtonSize + CenterSpacing * 2;

    /// <summary>右侧工具栏当前可见控件的总宽度。</summary>
    public double RightToolsWidth => MeasureToolsWidth(ShowMute, ShowVolume, ShowTalk, ShowSwap, ShowFull);

    public static double MeasureToolsWidth(bool mute, bool volume, bool talk, bool swap, bool full)
    {
        var width = 0.0;
        var count = 0;
        if (mute) { width += ToolButtonSize; count++; }
        if (volume) { width += VolumeSliderWidth; count++; }
        if (talk) { width += ToolButtonSize; count++; }
        if (swap) { width += ToolButtonSize; count++; }
        if (full) { width += ToolButtonSize; count++; }
        if (count > 1) width += (count - 1) * ToolSpacing;
        return width;
    }

    public static MvControlLayout Compute(double width, double height, bool on, bool hasComments, bool hasSwap)
    {
        var isShort = height > 0 && MvDanmakuEngine.IsShortScreen(height);
        var compact = width > 0 && width <= 720;
        var narrowSeek = width > 0 && width <= 760;

        var sideMargin = isShort ? 16.0 : 22.0;
        var topCloseMargin = isShort ? 12.0 : 18.0;
        var bottomMargin = isShort ? 6.0 : 12.0;
        var shadeTopHeight = isShort ? 104.0 : 140.0;
        var shadeBottomHeight = isShort ? 190.0 : 280.0;
        var seekRowHeight = isShort ? 34.0 : 40.0;
        var controlRowHeight = isShort ? 54.0 : 60.0;
        var seekTimeWidth = narrowSeek ? 38.0 : 44.0;
        var seekSpacing = narrowSeek ? 12.0 : 14.0;
        var seekFontSize = narrowSeek ? 13.0 : 14.0;

        var mainSize = isShort ? 54.0 : 60.0;
        var mainIcon = isShort ? 36.0 : 42.0;
        var tenSize = isShort ? 44.0 : 48.0;
        var tenIcon = isShort ? 22.0 : 24.0;
        var thumbSize = isShort ? 38.0 : 44.0;
        var thumbRadius = isShort ? 8.0 : 10.0;
        var centerSpacing = compact ? 6.0 : isShort ? 12.0 : 20.0;
        var colGap = compact ? 10.0 : isShort ? 12.0 : 20.0;

        if (!on)
        {
            return new MvControlLayout(
                IsShort: isShort,
                SideMargin: sideMargin,
                TopCloseMargin: topCloseMargin,
                BottomMargin: bottomMargin,
                ShadeTopHeight: shadeTopHeight,
                ShadeBottomHeight: shadeBottomHeight,
                SeekRowHeight: seekRowHeight,
                ControlRowHeight: controlRowHeight,
                SeekTimeWidth: seekTimeWidth,
                SeekSpacing: seekSpacing,
                SeekFontSize: seekFontSize,
                MainButtonSize: mainSize,
                MainIconSize: mainIcon,
                TenButtonSize: tenSize,
                TenIconSize: tenIcon,
                ThumbSize: thumbSize,
                ThumbCornerRadius: thumbRadius,
                CenterSpacing: centerSpacing,
                ColumnGap: colGap,
                CenterCentered: false,
                ShowSongInfo: true,
                ShowThumb: !compact,
                ShowVolume: false,
                ShowMute: false,
                ShowTalk: false,
                ShowSwap: hasSwap,
                ShowFull: false);
        }

        // 尚未完成首次布局（width <= 0）时使用宽屏默认显示集合
        if (width <= 0)
        {
            return new MvControlLayout(
                IsShort: isShort,
                SideMargin: sideMargin,
                TopCloseMargin: topCloseMargin,
                BottomMargin: bottomMargin,
                ShadeTopHeight: shadeTopHeight,
                ShadeBottomHeight: shadeBottomHeight,
                SeekRowHeight: seekRowHeight,
                ControlRowHeight: controlRowHeight,
                SeekTimeWidth: seekTimeWidth,
                SeekSpacing: seekSpacing,
                SeekFontSize: seekFontSize,
                MainButtonSize: mainSize,
                MainIconSize: mainIcon,
                TenButtonSize: tenSize,
                TenIconSize: tenIcon,
                ThumbSize: thumbSize,
                ThumbCornerRadius: thumbRadius,
                CenterSpacing: centerSpacing,
                ColumnGap: colGap,
                CenterCentered: true,
                ShowSongInfo: true,
                ShowThumb: true,
                ShowVolume: true,
                ShowMute: true,
                ShowTalk: hasComments,
                ShowSwap: hasSwap,
                ShowFull: true);
        }

        var rowWidth = Math.Max(0, width - sideMargin * 2);
        var centerW = tenSize * 2 + mainSize + centerSpacing * 2;
        var halfSide = (rowWidth - centerW - colGap * 2) / 2.0;

        var showMute = true;
        var showTalk = hasComments;
        var showSwap = hasSwap;
        var showFull = true;
        var showVolume = width > 960;
        var showThumb = !compact;

        // 宽窗口尽量保持中间三键严格居中；若仅因音量滑块超出半边宽，先收滑块再判是否能居中
        if (showVolume && MeasureToolsWidth(showMute, true, showTalk, showSwap, showFull) > halfSide)
        {
            showVolume = false;
        }

        var rightW = MeasureToolsWidth(showMute, showVolume, showTalk, showSwap, showFull);
        var minSongW = (showThumb ? thumbSize + ThumbGap : 0) + MinTitleTextWidth;
        if (rightW <= halfSide && halfSide >= minSongW)
        {
            return new MvControlLayout(
                IsShort: isShort,
                SideMargin: sideMargin,
                TopCloseMargin: topCloseMargin,
                BottomMargin: bottomMargin,
                ShadeTopHeight: shadeTopHeight,
                ShadeBottomHeight: shadeBottomHeight,
                SeekRowHeight: seekRowHeight,
                ControlRowHeight: controlRowHeight,
                SeekTimeWidth: seekTimeWidth,
                SeekSpacing: seekSpacing,
                SeekFontSize: seekFontSize,
                MainButtonSize: mainSize,
                MainIconSize: mainIcon,
                TenButtonSize: tenSize,
                TenIconSize: tenIcon,
                ThumbSize: thumbSize,
                ThumbCornerRadius: thumbRadius,
                CenterSpacing: centerSpacing,
                ColumnGap: colGap,
                CenterCentered: true,
                ShowSongInfo: true,
                ShowThumb: showThumb,
                ShowVolume: showVolume,
                ShowMute: showMute,
                ShowTalk: showTalk,
                ShowSwap: showSwap,
                ShowFull: showFull);
        }

        // 窗口变窄，居中已放不下右侧按钮或歌名：先省歌名，再按次要程度依次收按钮，中间三键与全屏始终保留
        showVolume = false;
        var maxToolsW = rowWidth - centerW - colGap;
        if (MeasureToolsWidth(showMute, false, showTalk, showSwap, showFull) > maxToolsW) showMute = false;
        if (MeasureToolsWidth(showMute, false, showTalk, showSwap, showFull) > maxToolsW) showSwap = false;
        if (MeasureToolsWidth(showMute, false, showTalk, showSwap, showFull) > maxToolsW) showTalk = false;

        return new MvControlLayout(
            IsShort: isShort,
            SideMargin: sideMargin,
            TopCloseMargin: topCloseMargin,
            BottomMargin: bottomMargin,
            ShadeTopHeight: shadeTopHeight,
            ShadeBottomHeight: shadeBottomHeight,
            SeekRowHeight: seekRowHeight,
            ControlRowHeight: controlRowHeight,
            SeekTimeWidth: seekTimeWidth,
            SeekSpacing: seekSpacing,
            SeekFontSize: seekFontSize,
            MainButtonSize: mainSize,
            MainIconSize: mainIcon,
            TenButtonSize: tenSize,
            TenIconSize: tenIcon,
            ThumbSize: thumbSize,
            ThumbCornerRadius: thumbRadius,
            CenterSpacing: centerSpacing,
            ColumnGap: colGap,
            CenterCentered: false,
            ShowSongInfo: false,
            ShowThumb: false,
            ShowVolume: false,
            ShowMute: showMute,
            ShowTalk: showTalk,
            ShowSwap: showSwap,
            ShowFull: showFull);
    }
}
