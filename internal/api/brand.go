package api

import (
	"bytes"
	"context"
	"errors"
	"image"
	"image/draw"
	"image/png"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	brandPresetSetting  = "brand.preset"
	brandVersionSetting = "brand.version"
	maxBrandImageBytes  = 2 << 20
	brandMainSize       = 512
	brandMarkSize       = 160
)

// BrandPreset 描述一套内置品牌形象预设（各端按 ID 匹配内置资源）。
type BrandPreset struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Note   string `json:"note"`
	Motion string `json:"motion"` // swim | float | pulse
}

// BrandPresets 为 8 套内置品牌形象的统一注册表，顺序即界面展示顺序。
var BrandPresets = []BrandPreset{
	{ID: "koi", Name: "锦鲤", Note: "水彩锦鲤轻轻摆尾", Motion: "swim"},
	{ID: "ferry", Name: "青瓷渡舟", Note: "纸船随水波轻摇", Motion: "float"},
	{ID: "vinyl", Name: "黑胶唱盘", Note: "光沿着唱片转动", Motion: "float"},
	{ID: "glass_note", Name: "液态琉璃", Note: "暖光流过透明音符", Motion: "float"},
	{ID: "cassette", Name: "透明卡带", Note: "两只卷轴一起转动", Motion: "float"},
	{ID: "headphones", Name: "头戴耳机", Note: "耳罩交替亮起青橙光", Motion: "float"},
	{ID: "soundwave", Name: "琉璃声波", Note: "五根玻璃柱交错起伏", Motion: "pulse"},
	{ID: "kitten", Name: "听歌小猫", Note: "小猫点头，尾巴轻卷", Motion: "float"},
}

func validBrandPreset(id string) bool {
	for _, p := range BrandPresets {
		if p.ID == id {
			return true
		}
	}
	return false
}

func (s *Server) brandDir() string {
	if s.Config.DataDir == "" {
		return ""
	}
	return filepath.Join(s.Config.DataDir, "brand")
}

func (s *Server) brandPaths() (mainPath, markPath string) {
	dir := s.brandDir()
	if dir == "" {
		return "", ""
	}
	return filepath.Join(dir, "custom.png"), filepath.Join(dir, "mark.png")
}

func (s *Server) hasCustomBrand() bool {
	mainPath, _ := s.brandPaths()
	if mainPath == "" {
		return false
	}
	st, err := os.Stat(mainPath)
	return err == nil && !st.IsDir() && st.Size() > 0
}

type brandView struct {
	Preset   string        `json:"preset"`
	Custom   bool          `json:"custom"`
	Version  int64         `json:"version"`
	ImageURL string        `json:"image_url,omitempty"`
	MarkURL  string        `json:"mark_url,omitempty"`
	Presets  []BrandPreset `json:"presets"`
}

func (s *Server) currentBrand(ctx context.Context) brandView {
	preset := "koi"
	var version int64
	if s.Store != nil {
		if v, err := s.Store.Setting(ctx, brandPresetSetting); err == nil && v != "" {
			preset = v
		}
		if v, err := s.Store.Setting(ctx, brandVersionSetting); err == nil && v != "" {
			version, _ = strconv.ParseInt(v, 10, 64)
		}
	}
	hasCustom := s.hasCustomBrand()
	if preset == "custom" && !hasCustom {
		preset = "koi"
	} else if preset != "custom" && !validBrandPreset(preset) {
		preset = "koi"
	}
	out := brandView{
		Preset:  preset,
		Custom:  hasCustom,
		Version: version,
		Presets: BrandPresets,
	}
	if hasCustom {
		qs := ""
		if version > 0 {
			qs = "?v=" + strconv.FormatInt(version, 10)
		}
		out.ImageURL = "/api/brand/image" + qs
		out.MarkURL = "/api/brand/mark" + qs
	}
	return out
}

func (s *Server) brandGet(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, http.StatusOK, s.currentBrand(r.Context()))
}

func (s *Server) tvBrand(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	out := s.currentBrand(r.Context())
	if out.Custom {
		qs := ""
		if out.Version > 0 {
			qs = "?v=" + strconv.FormatInt(out.Version, 10)
		}
		out.ImageURL = tvAPI + "/brand/image" + qs
		out.MarkURL = tvAPI + "/brand/mark" + qs
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) brandSave(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Preset string `json:"preset"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	preset := strings.TrimSpace(body.Preset)
	if preset == "custom" {
		if !s.hasCustomBrand() {
			writeError(w, http.StatusBadRequest, "no_custom_brand", "请先上传一张自定义图片")
			return
		}
	} else if !validBrandPreset(preset) {
		writeError(w, http.StatusBadRequest, "bad_brand_preset", "未知的品牌形象预设")
		return
	}
	if s.Store != nil {
		if err := s.Store.SetSetting(r.Context(), brandPresetSetting, preset); err != nil {
			writeError(w, http.StatusInternalServerError, "brand", "没能保存品牌形象设置")
			return
		}
	}
	writeJSON(w, http.StatusOK, s.currentBrand(r.Context()))
}

func (s *Server) brandUpload(w http.ResponseWriter, r *http.Request) {
	mainPath, markPath := s.brandPaths()
	if mainPath == "" {
		writeError(w, http.StatusInternalServerError, "brand", "未配置数据目录，无法保存自定义图片")
		return
	}
	raw, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxBrandImageBytes))
	var large *http.MaxBytesError
	switch {
	case errors.As(err, &large):
		writeError(w, http.StatusRequestEntityTooLarge, "brand_size", "图片不能超过 2 MB")
		return
	case err != nil || len(raw) == 0:
		writeError(w, http.StatusBadRequest, "brand_image", "请上传有效的 PNG 图片")
		return
	}
	if http.DetectContentType(raw) != "image/png" {
		writeError(w, http.StatusBadRequest, "brand_image", "请上传 PNG 格式图片（建议使用透明背景）")
		return
	}
	cfg, err := png.DecodeConfig(bytes.NewReader(raw))
	if err != nil || cfg.Width < 16 || cfg.Height < 16 || cfg.Width > 4096 || cfg.Height > 4096 {
		writeError(w, http.StatusBadRequest, "brand_image", "图片格式有误或尺寸超出 16–4096 像素限制")
		return
	}
	src, err := png.Decode(bytes.NewReader(raw))
	if err != nil {
		writeError(w, http.StatusBadRequest, "brand_image", "无法解析这张 PNG 图片")
		return
	}
	mainImg := fitBrandSquare(src, brandMainSize)
	markImg := fitBrandSquare(src, brandMarkSize)
	mainBytes, err := encodeBrandPNG(mainImg)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "brand", "图片处理失败")
		return
	}
	markBytes, err := encodeBrandPNG(markImg)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "brand", "图片处理失败")
		return
	}
	if err := os.MkdirAll(s.brandDir(), 0o755); err != nil {
		writeError(w, http.StatusInternalServerError, "brand", "没能创建图片目录")
		return
	}
	if err := writeFileAtomic(mainPath, mainBytes); err != nil {
		writeError(w, http.StatusInternalServerError, "brand", "没能保存自定义图片")
		return
	}
	if err := writeFileAtomic(markPath, markBytes); err != nil {
		writeError(w, http.StatusInternalServerError, "brand", "没能保存自定义图标")
		return
	}
	ver := time.Now().UnixMilli()
	if s.Store != nil {
		_ = s.Store.SetSetting(r.Context(), brandVersionSetting, strconv.FormatInt(ver, 10))
		if err := s.Store.SetSetting(r.Context(), brandPresetSetting, "custom"); err != nil {
			writeError(w, http.StatusInternalServerError, "brand", "没能切换为自定义形象")
			return
		}
	}
	writeJSON(w, http.StatusOK, s.currentBrand(r.Context()))
}

func (s *Server) brandDelete(w http.ResponseWriter, r *http.Request) {
	mainPath, markPath := s.brandPaths()
	if mainPath != "" {
		_ = os.Remove(mainPath)
		_ = os.Remove(markPath)
	}
	if s.Store != nil {
		if cur, err := s.Store.Setting(r.Context(), brandPresetSetting); err == nil && cur == "custom" {
			_ = s.Store.SetSetting(r.Context(), brandPresetSetting, "koi")
		}
		_ = s.Store.SetSetting(r.Context(), brandVersionSetting, strconv.FormatInt(time.Now().UnixMilli(), 10))
	}
	writeJSON(w, http.StatusOK, s.currentBrand(r.Context()))
}

func (s *Server) brandImage(w http.ResponseWriter, r *http.Request) {
	mainPath, _ := s.brandPaths()
	s.serveBrandFile(w, r, mainPath)
}

func (s *Server) brandMark(w http.ResponseWriter, r *http.Request) {
	mainPath, markPath := s.brandPaths()
	if _, err := os.Stat(markPath); err == nil {
		s.serveBrandFile(w, r, markPath)
		return
	}
	s.serveBrandFile(w, r, mainPath)
}

func (s *Server) serveBrandFile(w http.ResponseWriter, r *http.Request, path string) {
	if path == "" {
		http.NotFound(w, r)
		return
	}
	b, err := os.ReadFile(path)
	if err != nil || len(b) == 0 {
		http.NotFound(w, r)
		return
	}
	if r.URL.Query().Get("v") != "" {
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		w.Header().Set("Cache-Control", "no-store")
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	_, _ = w.Write(b)
}

func writeFileAtomic(path string, data []byte) error {
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o644); err != nil {
		return err
	}
	if err := os.Rename(tmp, path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func encodeBrandPNG(img image.Image) ([]byte, error) {
	var buf bytes.Buffer
	enc := png.Encoder{CompressionLevel: png.BestCompression}
	if err := enc.Encode(&buf, img); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

// fitBrandSquare 将任意图片按比例居中缩放绘制到固定 size×size 透明画布（使用双线性采样，零外部依赖）。
func fitBrandSquare(src image.Image, size int) *image.NRGBA {
	sb := src.Bounds()
	sw, sh := sb.Dx(), sb.Dy()
	// 先转为 NRGBA 以便按非预乘通道做平滑双线性插值
	rgba := image.NewNRGBA(image.Rect(0, 0, sw, sh))
	draw.Draw(rgba, rgba.Bounds(), src, sb.Min, draw.Src)

	if sw == size && sh == size {
		return rgba
	}
	scale := float64(size) / float64(max(sw, sh))
	nw := max(1, int(float64(sw)*scale+0.5))
	nh := max(1, int(float64(sh)*scale+0.5))
	ox := (size - nw) / 2
	oy := (size - nh) / 2

	dst := image.NewNRGBA(image.Rect(0, 0, size, size))
	for y := 0; y < nh; y++ {
		sy := (float64(y)+0.5)*float64(sh)/float64(nh) - 0.5
		y0 := max(0, min(sh-1, int(sy)))
		y1 := min(sh-1, y0+1)
		wy := max(0.0, sy-float64(y0))
		for x := 0; x < nw; x++ {
			sx := (float64(x)+0.5)*float64(sw)/float64(nw) - 0.5
			x0 := max(0, min(sw-1, int(sx)))
			x1 := min(sw-1, x0+1)
			wx := max(0.0, sx-float64(x0))

			c00 := rgba.NRGBAAt(x0, y0)
			c10 := rgba.NRGBAAt(x1, y0)
			c01 := rgba.NRGBAAt(x0, y1)
			c11 := rgba.NRGBAAt(x1, y1)

			// 预乘 alpha 后双线性混合，避免透明边界出现暗边
			w00 := (1 - wx) * (1 - wy)
			w10 := wx * (1 - wy)
			w01 := (1 - wx) * wy
			w11 := wx * wy

			a00, a10, a01, a11 := float64(c00.A), float64(c10.A), float64(c01.A), float64(c11.A)
			a := a00*w00 + a10*w10 + a01*w01 + a11*w11
			if a < 0.5 {
				continue
			}
			r := (float64(c00.R)*a00*w00 + float64(c10.R)*a10*w10 + float64(c01.R)*a01*w01 + float64(c11.R)*a11*w11) / a
			g := (float64(c00.G)*a00*w00 + float64(c10.G)*a10*w10 + float64(c01.G)*a01*w01 + float64(c11.G)*a11*w11) / a
			b := (float64(c00.B)*a00*w00 + float64(c10.B)*a10*w10 + float64(c01.B)*a01*w01 + float64(c11.B)*a11*w11) / a

			off := dst.PixOffset(ox+x, oy+y)
			dst.Pix[off] = uint8(min(255, int(r+0.5)))
			dst.Pix[off+1] = uint8(min(255, int(g+0.5)))
			dst.Pix[off+2] = uint8(min(255, int(b+0.5)))
			dst.Pix[off+3] = uint8(min(255, int(a+0.5)))
		}
	}
	return dst
}
