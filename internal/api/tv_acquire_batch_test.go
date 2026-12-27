package api

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"strings"
	"testing"

	"trackferry/internal/acquire"
)

func TestTVAcquireAcceptsLongMetadata(t *testing.T) {
	t.Parallel()
	var data struct {
		Songs []acquire.SongReq `json:"songs"`
	}
	for i := 0; i < 50; i++ {
		data.Songs = append(data.Songs, acquire.SongReq{Key: fmt.Sprint("demo:", i), Title: strings.Repeat("虚构歌名", 10), Artist: strings.Repeat("测试歌手", 5), Album: strings.Repeat("测试专辑", 10)})
	}

	server := &Server{Acquire: &acquire.Service{Dir: t.TempDir()}}
	post := func(want int, code string) {
		t.Helper()
		b, err := json.Marshal(data)
		if err != nil {
			t.Fatal(err)
		}
		w := httptest.NewRecorder()
		req := httptest.NewRequest("POST", "/api/tv/v1/acquire/tasks", bytes.NewReader(b))
		server.tvAcquireEnqueue(w, req)
		if w.Code != want || !strings.Contains(w.Body.String(), code) {
			t.Fatalf("%d items, %d bytes => %d %s", len(data.Songs), len(b), w.Code, w.Body.String())
		}
	}
	// 50 首应到达服务层，由未配置转存的假服务拒绝。只放宽转存接口，数量和字节上限都要生效。
	post(409, "acquire_unavailable")
	data.Songs = append(data.Songs, data.Songs[0])
	post(400, "bad_songs")
	data.Songs = data.Songs[:1]
	data.Songs[0].Title = strings.Repeat("x", maxAcquireBytes)
	post(413, "too_large")
}
