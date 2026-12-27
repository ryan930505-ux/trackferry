package api

import (
	"encoding/json"
	"net/http"
	"testing"

	"trackferry/internal/store"
)

func TestWritePlaylistsBatchAPIAndLocalMode(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s, _, memberTok, _ := setupTransferAPIServer(t)
	h := s.Handler()

	t1, ok1 := s.Library.ByPath("华语/示例歌手 - 测试歌甲.flac")
	t2, ok2 := s.Library.ByPath("华语/示例歌手 - 测试歌乙.mp3")
	if !ok1 || !ok2 {
		t.Fatalf("missing test tracks: %v %v", ok1, ok2)
	}
	pl, err := s.Lists.CreateLocal(ctx, "夜跑列表")
	if err != nil {
		t.Fatal(err)
	}

	// 1. 未登录被拒
	unauth := clientCall(h, http.MethodPost, "/api/lists/playlist-writes/batch", "", `{"ids":["`+pl.ID+`"],"songs":[{"track_id":1}]}`, nil, "")
	if unauth.Code != http.StatusUnauthorized {
		t.Fatalf("unauth status = %d, want 401", unauth.Code)
	}

	// 2. 参数校验失败（空歌单 / 空曲目 / 无效歌曲）
	for _, body := range []string{
		`{"ids":[],"songs":[{"track_id":1}]}`,
		`{"ids":["` + pl.ID + `"],"songs":[]}`,
		`{"ids":["` + pl.ID + `"],"songs":[{}]}`,
	} {
		bad := clientCall(h, http.MethodPost, "/api/lists/playlist-writes/batch", memberTok, body, nil, "")
		if bad.Code != http.StatusBadRequest {
			t.Fatalf("body %s: status = %d, want 400 (%s)", body, bad.Code, bad.Body.String())
		}
	}

	// 3. 普通成员在家庭模式下批量加入成功
	payload, _ := json.Marshal(map[string]any{
		"ids":   []string{pl.ID},
		"songs": []map[string]any{{"track_id": t1.ID}, {"track_id": t2.ID}},
	})
	res := clientCall(h, http.MethodPost, "/api/lists/playlist-writes/batch", memberTok, string(payload), nil, "")
	if res.Code != http.StatusOK {
		t.Fatalf("member batch write: %d %s", res.Code, res.Body.String())
	}
	var out struct {
		Targets []struct {
			ID        string `json:"id"`
			Status    string `json:"status"`
			Added     int    `json:"added"`
			Unchanged int    `json:"unchanged"`
		} `json:"targets"`
	}
	if err := json.Unmarshal(res.Body.Bytes(), &out); err != nil || len(out.Targets) != 1 || out.Targets[0].Status != "changed" || out.Targets[0].Added != 2 {
		t.Fatalf("unexpected response: %v %s", err, res.Body.String())
	}

	// 4. 切换到纯听模式（local_player）后同样放行，重复加入返回 unchanged
	headers := map[string]string{experienceHeader: "1"}
	sw := clientCall(h, http.MethodPut, clientAPI+"/me/experience", memberTok, `{"mode":"`+store.LocalPlayer+`"}`, headers, "")
	if sw.Code != http.StatusOK {
		t.Fatalf("switch to local_player: %d %s", sw.Code, sw.Body.String())
	}
	res2 := clientCall(h, http.MethodPost, "/api/lists/playlist-writes/batch", memberTok, string(payload), headers, "")
	if res2.Code != http.StatusOK {
		t.Fatalf("local_player batch write: %d %s", res2.Code, res2.Body.String())
	}
	if err := json.Unmarshal(res2.Body.Bytes(), &out); err != nil || len(out.Targets) != 1 || out.Targets[0].Status != "unchanged" || out.Targets[0].Unchanged != 2 {
		t.Fatalf("unexpected local_player response: %v %s", err, res2.Body.String())
	}
}
