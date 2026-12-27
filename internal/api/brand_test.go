package api

import (
	"bytes"
	"encoding/json"
	"image"
	"image/color"
	"image/png"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func makeTestBrandPNG(t *testing.T, w, h int) []byte {
	t.Helper()
	im := image.NewNRGBA(image.Rect(0, 0, w, h))
	for y := h / 4; y < h*3/4; y++ {
		for x := w / 4; x < w*3/4; x++ {
			im.SetNRGBA(x, y, color.NRGBA{R: 200, G: 90, B: 50, A: 255})
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, im); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func TestBrandPresetAndCustomUpload(t *testing.T) {
	t.Parallel()
	srv, adminTok, memberTok, _ := setupTransferAPIServer(t)
	h := srv.Handler()

	// 未登录也可读默认品牌形象（供登录页和所有客户端读取）
	w := httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/api/brand", nil))
	if w.Code != http.StatusOK {
		t.Fatalf("GET /api/brand: %d %s", w.Code, w.Body.String())
	}
	var view brandView
	if err := json.Unmarshal(w.Body.Bytes(), &view); err != nil {
		t.Fatal(err)
	}
	if view.Preset != "koi" || view.Custom || len(view.Presets) != 8 {
		t.Fatalf("unexpected default brand: %+v", view)
	}

	// 普通成员无权修改品牌形象
	res := clientCall(h, http.MethodPut, "/api/brand", memberTok, `{"preset":"ferry"}`, nil, "")
	if res.Code != http.StatusForbidden {
		t.Fatalf("member PUT /api/brand should be 403, got %d", res.Code)
	}

	// 未上传自定义图时不能直接切到 custom
	res = clientCall(h, http.MethodPut, "/api/brand", adminTok, `{"preset":"custom"}`, nil, "")
	if res.Code != http.StatusBadRequest {
		t.Fatalf("PUT custom without image should be 400, got %d", res.Code)
	}

	// 管理员切换内置预设
	res = clientCall(h, http.MethodPut, "/api/brand", adminTok, `{"preset":"ferry"}`, nil, "")
	if res.Code != http.StatusOK {
		t.Fatalf("PUT ferry failed: %d %s", res.Code, res.Body.String())
	}
	if err := json.Unmarshal(res.Body.Bytes(), &view); err != nil || view.Preset != "ferry" {
		t.Fatalf("unexpected preset after save: %+v %v", view, err)
	}

	// 上传非 PNG 被拒
	req := httptest.NewRequest(http.MethodPut, "/api/brand/image", strings.NewReader("not-a-png"))
	req.Header.Set("Authorization", "Bearer "+adminTok)
	w = httptest.NewRecorder()
	h.ServeHTTP(w, req)
	if w.Code != http.StatusBadRequest {
		t.Fatalf("non-png upload should be 400, got %d", w.Code)
	}

	// 上传 200x120 透明 PNG：服务端定死输出 512x512 主图与 160x160 小标并切到 custom
	raw := makeTestBrandPNG(t, 200, 120)
	req = httptest.NewRequest(http.MethodPut, "/api/brand/image", bytes.NewReader(raw))
	req.Header.Set("Authorization", "Bearer "+adminTok)
	w = httptest.NewRecorder()
	h.ServeHTTP(w, req)
	if w.Code != http.StatusOK {
		t.Fatalf("upload failed: %d %s", w.Code, w.Body.String())
	}
	if err := json.Unmarshal(w.Body.Bytes(), &view); err != nil || view.Preset != "custom" || !view.Custom || view.ImageURL == "" || view.MarkURL == "" {
		t.Fatalf("unexpected view after upload: %+v", view)
	}

	// 电视端 /api/tv/v1/brand 返回电视直连路径前缀，供独立 TLS 端口拉取自定义图
	tvW := httptest.NewRecorder()
	srv.tvBrand(tvW, httptest.NewRequest(http.MethodGet, "/api/tv/v1/brand", nil))
	var tvView brandView
	if tvW.Code != http.StatusOK || json.Unmarshal(tvW.Body.Bytes(), &tvView) != nil {
		t.Fatalf("tvBrand failed: %d %s", tvW.Code, tvW.Body.String())
	}
	if tvView.Preset != "custom" || !strings.HasPrefix(tvView.ImageURL, "/api/tv/v1/brand/image") || !strings.HasPrefix(tvView.MarkURL, "/api/tv/v1/brand/mark") {
		t.Fatalf("unexpected tvBrand view: %+v", tvView)
	}

	// 验证导出的主图与小标均为固定正方形尺寸且保留透明像素
	for _, tc := range []struct {
		url  string
		size int
	}{{view.ImageURL, brandMainSize}, {view.MarkURL, brandMarkSize}} {
		w = httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, tc.url, nil))
		if w.Code != http.StatusOK || w.Header().Get("Content-Type") != "image/png" {
			t.Fatalf("GET %s: %d %s", tc.url, w.Code, w.Header().Get("Content-Type"))
		}
		img, err := png.Decode(bytes.NewReader(w.Body.Bytes()))
		if err != nil {
			t.Fatalf("decode %s: %v", tc.url, err)
		}
		if img.Bounds().Dx() != tc.size || img.Bounds().Dy() != tc.size {
			t.Fatalf("%s size=%dx%d want %d", tc.url, img.Bounds().Dx(), img.Bounds().Dy(), tc.size)
		}
		_, _, _, cornerA := img.At(0, 0).RGBA()
		if cornerA != 0 {
			t.Fatalf("%s corner should stay transparent, got alpha=%d", tc.url, cornerA)
		}
	}

	// 删除自定义图片后自动回退到 koi，图片接口返回 404
	res = clientCall(h, http.MethodDelete, "/api/brand/image", adminTok, "", nil, "")
	if res.Code != http.StatusOK {
		t.Fatalf("delete failed: %d %s", res.Code, res.Body.String())
	}
	if err := json.Unmarshal(res.Body.Bytes(), &view); err != nil || view.Preset != "koi" || view.Custom {
		t.Fatalf("unexpected view after delete: %+v", view)
	}
	w = httptest.NewRecorder()
	h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/api/brand/image", nil))
	if w.Code != http.StatusNotFound {
		t.Fatalf("deleted image should return 404, got %d", w.Code)
	}
}
