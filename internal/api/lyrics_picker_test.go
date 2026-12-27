package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
	"time"

	"trackferry/internal/fill"
	"trackferry/internal/library"
	"trackferry/internal/online"
	"trackferry/internal/routing"
	"trackferry/internal/store"
)

type fakeLyricProvider struct {
	name    string
	results []online.Candidate
	lyrics  map[string]string
}

func (f fakeLyricProvider) Name() string { return f.name }
func (f fakeLyricProvider) Search(context.Context, string) ([]online.Candidate, error) {
	return f.results, nil
}
func (f fakeLyricProvider) Resolve(context.Context, online.Candidate) (string, error) {
	return "", online.ErrNoLyrics
}
func (f fakeLyricProvider) Lyrics(_ context.Context, c online.Candidate) (string, error) {
	if l, ok := f.lyrics[c.ID]; ok {
		return l, nil
	}
	return "", online.ErrNoLyrics
}

type fakeSubsonicLyricProvider struct {
	name    string
	label   string
	results map[string][]online.Candidate
	lyrics  map[string]string
}

func (f fakeSubsonicLyricProvider) Name() string  { return f.name }
func (f fakeSubsonicLyricProvider) Label() string { return f.label }
func (f fakeSubsonicLyricProvider) Kind() string  { return "subsonic" }
func (f fakeSubsonicLyricProvider) Brand() string { return "navidrome" }
func (f fakeSubsonicLyricProvider) Search(_ context.Context, q string) ([]online.Candidate, error) {
	return f.results[q], nil
}
func (f fakeSubsonicLyricProvider) Resolve(context.Context, online.Candidate) (string, error) {
	return "", online.ErrNoLyrics
}
func (f fakeSubsonicLyricProvider) Lyrics(_ context.Context, c online.Candidate) (string, error) {
	if l, ok := f.lyrics[c.ID]; ok {
		return l, nil
	}
	return "", online.ErrNoLyrics
}

func TestLyricsPickerSubsonicFallbackTitleSearch(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	s, admin := newServer(t)
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	if err := s.Store.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "晴天.flac", Title: "晴天", Artist: "示例歌手", DurationMS: 220000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	// 模拟真实 Subsonic 服务器：搜索 "晴天 示例歌手" 返回空，但纯歌名 "晴天" 能返回多条候选
	sub := fakeSubsonicLyricProvider{
		name:  "subsonic-demo",
		label: "家里音乐服",
		results: map[string][]online.Candidate{
			"晴天": {
				{Source: "subsonic-demo", Origin: "qq", ID: "s2", Title: "晴天", Artist: "别的翻唱", Duration: 210 * time.Second},
				{Source: "subsonic-demo", Origin: "qq", ID: "s1", Title: "晴天", Artist: "示例歌手", Duration: 220 * time.Second},
			},
		},
		lyrics: map[string]string{
			"s1": "[00:01.00]Subsonic 原唱第一句\n[00:04.00]Subsonic 原唱第二句",
			"s2": "[00:01.00]Subsonic 翻唱第一句",
		},
	}
	s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, nil, sub)}
	h := s.Handler()

	req := httptest.NewRequest(http.MethodGet, "/api/library/tracks/1/lyrics/candidates", nil)
	req.Header.Set("Authorization", "Bearer "+admin)
	res := httptest.NewRecorder()
	h.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	var got struct {
		Candidates []LyricCandidate `json:"candidates"`
	}
	if err := json.Unmarshal(res.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	if len(got.Candidates) != 2 {
		t.Fatalf("expected 2 subsonic candidates via title fallback, got %d: %+v", len(got.Candidates), got.Candidates)
	}
	if got.Candidates[0].Artist != "示例歌手" || got.Candidates[0].OriginPlatform != "qq" || got.Candidates[0].SourceLabel != "QQ 音乐 · 家里音乐服" {
		t.Fatalf("expected artist-matched candidate first with resolved label, got %+v", got.Candidates[0])
	}
}

func TestAnalyzeLyricsFormats(t *testing.T) {
	t.Parallel()
	fmt1, label1, trans1, lines1, prev1 := analyzeLyrics("[00:01.00]第一句\n[00:01.00]First line\n[00:05.00]第二句")
	if fmt1 != "lrc" || label1 != "逐行·含翻译" || !trans1 || lines1 != 3 || prev1 == "" {
		t.Fatalf("unexpected bilingual lrc: %s %s %v %d %q", fmt1, label1, trans1, lines1, prev1)
	}
	fmt2, label2, trans2, lines2, _ := analyzeLyrics("[00:01.00]<00:01.00>逐<00:01.50>字")
	if fmt2 != "yrc" || label2 != "逐字时间轴" || trans2 || lines2 != 1 {
		t.Fatalf("unexpected word-timed lrc: %s %s %v %d", fmt2, label2, trans2, lines2)
	}
	fmt3, label3, _, lines3, _ := analyzeLyrics("纯文本第一行\n纯文本第二行")
	if fmt3 != "plain" || label3 != "纯文本" || lines3 != 2 {
		t.Fatalf("unexpected plain: %s %s %d", fmt3, label3, lines3)
	}
}

func TestLyricsPickerCandidatesAndChoice(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	musicDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(musicDir, "晴天.mp3"), []byte("ID3demo"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(musicDir, "晴天.lrc"), []byte("[0:1,0]内置第一句\n[00:04.00]内置第二句"), 0o644); err != nil {
		t.Fatal(err)
	}

	s, admin := newServer(t)
	s.Library = library.New(musicDir, s.Store, s.Log)
	if err := s.Store.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "晴天.mp3", Title: "晴天", Artist: "示例歌手", Album: "示例专辑", DurationMS: 220000},
	}, nil); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.Load(ctx); err != nil {
		t.Fatal(err)
	}
	svc := online.New(s.Log, nil,
		fakeLyricProvider{
			name: "netease",
			results: []online.Candidate{
				{Source: "netease", ID: "n1", Title: "晴天", Artist: "示例歌手", Album: "精选辑", Duration: 220 * time.Second},
			},
			lyrics: map[string]string{
				"n1": "[1:40,0]网易云第一句\n[01:40.00]Netease line 1\n[01:45.00]网易云第二句",
			},
		},
		fakeLyricProvider{
			name: "kuwo",
			results: []online.Candidate{
				{Source: "kuwo", ID: "k1", Title: "晴天 (Live)", Artist: "示例歌手", Duration: 230 * time.Second},
			},
			lyrics: map[string]string{
				"k1": "酷我纯文本歌词\n第二行",
			},
		},
	)
	s.Router = &routing.Router{Library: s.Library, Online: svc}
	h := s.Handler()

	// 1. 拉取候选列表：应包含 1 条内置 + 2 条在线，并识别出不同格式类型
	req := httptest.NewRequest(http.MethodGet, "/api/library/tracks/1/lyrics/candidates", nil)
	req.Header.Set("Authorization", "Bearer "+admin)
	res := httptest.NewRecorder()
	h.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("candidates status=%d body=%s", res.Code, res.Body.String())
	}
	var candRes struct {
		Candidates []LyricCandidate `json:"candidates"`
	}
	if err := json.Unmarshal(res.Body.Bytes(), &candRes); err != nil {
		t.Fatal(err)
	}
	if len(candRes.Candidates) != 3 {
		t.Fatalf("expected 3 candidates, got %d: %+v", len(candRes.Candidates), candRes.Candidates)
	}
	if candRes.Candidates[0].Origin != "builtin" || candRes.Candidates[1].Source != "netease" || !candRes.Candidates[1].HasTranslation || candRes.Candidates[2].Format != "plain" {
		t.Fatalf("unexpected candidates: %+v", candRes.Candidates)
	}

	if candRes.Candidates[0].Lyrics != "[00:01.000]内置第一句\n[00:04.000]内置第二句" || candRes.Candidates[1].Lyrics != "[01:40.000]网易云第一句\n[01:40.000]Netease line 1\n[01:45.000]网易云第二句" {
		t.Fatal(candRes.Candidates)
	}
	// 2. 手动切到网易云候选
	body, _ := json.Marshal(map[string]any{
		"mode":         "online",
		"candidate_id": candRes.Candidates[1].ID,
		"source":       "netease",
		"source_label": "网易云音乐",
		"lyrics":       candRes.Candidates[1].Lyrics,
	})
	putReq := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", bytes.NewReader(body))
	putReq.Header.Set("X-Requested-With", "trackferry")
	putReq.Header.Set("Authorization", "Bearer "+admin)
	putRes := httptest.NewRecorder()
	h.ServeHTTP(putRes, putReq)
	if putRes.Code != http.StatusOK {
		t.Fatalf("save choice status=%d body=%s", putRes.Code, putRes.Body.String())
	}

	// 3. 再次读取歌词接口应返回用户选中的网易云歌词
	getReq := httptest.NewRequest(http.MethodGet, "/api/library/tracks/1/lyrics", nil)
	getReq.Header.Set("Authorization", "Bearer "+admin)
	getRes := httptest.NewRecorder()
	h.ServeHTTP(getRes, getReq)
	var got struct {
		Lyrics string `json:"lyrics"`
		From   string `json:"from"`
		Origin string `json:"origin"`
		Choice string `json:"choice"`
	}
	if err := json.Unmarshal(getRes.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	if got.From != "netease" || got.Origin != "online" || got.Choice != "online:netease:n1" || got.Lyrics != candRes.Candidates[1].Lyrics {
		t.Fatalf("saved choice not applied: %+v", got)
	}

	// 4. 恢复自动选择，应回到内置歌词
	resetBody := []byte(`{"mode":"auto"}`)
	resetReq := httptest.NewRequest(http.MethodPut, "/api/library/tracks/1/lyrics/choice", bytes.NewReader(resetBody))
	resetReq.Header.Set("X-Requested-With", "trackferry")
	resetReq.Header.Set("Authorization", "Bearer "+admin)
	resetRes := httptest.NewRecorder()
	h.ServeHTTP(resetRes, resetReq)
	if resetRes.Code != http.StatusOK {
		t.Fatalf("reset status=%d body=%s", resetRes.Code, resetRes.Body.String())
	}
	if err := json.Unmarshal(resetRes.Body.Bytes(), &got); err != nil {
		t.Fatal(err)
	}
	if got.Origin != "builtin" || got.Choice != "auto" {
		t.Fatalf("reset did not restore builtin: %+v", got)
	}
}

func TestOnlineLyricsChoiceKeepsOriginal(t *testing.T) {
	t.Parallel()
	s, admin := newServer(t)
	s.Library = library.New(t.TempDir(), s.Store, s.Log)
	s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, nil)}
	h := s.Handler()
	body := []byte(`{"key":"demo:1","lyrics":"[0:2,05]海"}`)
	for _, req := range []struct {
		method, path string
		body         []byte
	}{
		{"PUT", "/api/online/lyrics/choice", body}, {"GET", "/api/online/lyrics?key=demo:1", nil},
	} {
		if code, v := ask(t, h, req.method, req.path, admin, req.body); code != 200 || v["lyrics"] != "[00:02.050]海" {
			t.Fatal(code, v)
		}
	}
	if raw, _, _, _, err := s.Store.OnlineLyrics(t.Context(), "demo:1"); err != nil || raw != "[0:2,05]海" {
		t.Error(raw, err)
	}
}

type cancelLyricProvider struct {
	fakeLyricProvider
	onLyrics func()
}

func (c cancelLyricProvider) Lyrics(ctx context.Context, cand online.Candidate) (string, error) {
	if c.onLyrics != nil {
		c.onLyrics()
	}
	return c.fakeLyricProvider.Lyrics(ctx, cand)
}

func TestOnlineLyricsTimeoutPlainNotStored(t *testing.T) {
	t.Parallel()
	// 1. online.ByName 分支：超时拿到纯文本应返回给用户，但不存库；正常问完只有纯文本则照旧存库
	t.Run("ByName超时纯文本不存库", func(t *testing.T) {
		s, admin := newServer(t)
		s.Library = library.New(t.TempDir(), s.Store, s.Log)
		var cancelReq context.CancelFunc
		p1 := cancelLyricProvider{
			fakeLyricProvider: fakeLyricProvider{
				name:    "p1",
				results: []online.Candidate{{Source: "p1", ID: "1", Title: "晴天", Artist: "甲"}},
				lyrics:  map[string]string{"1": "纯文本歌词"},
			},
			onLyrics: func() {
				if cancelReq != nil {
					cancelReq()
				}
			},
		}
		p2 := fakeLyricProvider{
			name:    "p2",
			results: []online.Candidate{{Source: "p2", ID: "2", Title: "晴天", Artist: "甲"}},
			lyrics:  map[string]string{"2": "[00:01.00]同步歌词"},
		}
		s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, nil, p1, p2)}
		s.Fill = fill.New(s.Library, s.Store, s.Router.Online, s.Log)
		h := s.Handler()

		key := online.NameKey("晴天", "甲")
		reqCtx, cancel := context.WithCancel(t.Context())
		cancelReq = cancel
		req := httptest.NewRequest(http.MethodGet, "/api/online/lyrics?key="+url.QueryEscape(key), nil).WithContext(reqCtx)
		req.Header.Set("Authorization", "Bearer "+admin)
		res := httptest.NewRecorder()
		h.ServeHTTP(res, req)
		if res.Code != http.StatusOK {
			t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
		}
		var got map[string]string
		if err := json.Unmarshal(res.Body.Bytes(), &got); err != nil || got["lyrics"] != "纯文本歌词" {
			t.Fatalf("应返回纯文本，得到 %+v %v", got, err)
		}
		if raw, _, _, hit, err := s.Store.OnlineLyrics(t.Context(), key); err != nil || hit || raw != "" {
			t.Fatalf("超时拿到纯文本不应存库，实际 hit=%v raw=%q err=%v", hit, raw, err)
		}
	})

	// 2. 普通平台无歌词走 lyricsElsewhere 分支：超时拿到纯文本返回给用户但不存库
	t.Run("Elsewhere超时纯文本不存库", func(t *testing.T) {
		s, admin := newServer(t)
		s.Library = library.New(t.TempDir(), s.Store, s.Log)
		var cancelReq context.CancelFunc
		orig := fakeLyricProvider{
			name:    "orig",
			results: []online.Candidate{{Source: "orig", ID: "1", Title: "晴天", Artist: "甲"}},
			lyrics:  map[string]string{},
		}
		p1 := cancelLyricProvider{
			fakeLyricProvider: fakeLyricProvider{
				name:    "p1",
				results: []online.Candidate{{Source: "p1", ID: "1", Title: "晴天", Artist: "甲"}},
				lyrics:  map[string]string{"1": "纯文本歌词"},
			},
			onLyrics: func() {
				if cancelReq != nil {
					cancelReq()
				}
			},
		}
		p2 := fakeLyricProvider{
			name:    "p2",
			results: []online.Candidate{{Source: "p2", ID: "2", Title: "晴天", Artist: "甲"}},
			lyrics:  map[string]string{"2": "[00:01.00]同步歌词"},
		}
		svc := online.New(s.Log, nil, orig, p1, p2)
		// 先搜索让 Online 记住 orig:1 的元数据
		svc.Search(t.Context(), "晴天 甲")
		s.Router = &routing.Router{Library: s.Library, Online: svc}
		s.Fill = fill.New(s.Library, s.Store, svc, s.Log)
		h := s.Handler()

		reqCtx, cancel := context.WithCancel(t.Context())
		cancelReq = cancel
		req := httptest.NewRequest(http.MethodGet, "/api/online/lyrics?key=orig:1", nil).WithContext(reqCtx)
		req.Header.Set("Authorization", "Bearer "+admin)
		res := httptest.NewRecorder()
		h.ServeHTTP(res, req)
		if res.Code != http.StatusOK {
			t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
		}
		var got map[string]string
		if err := json.Unmarshal(res.Body.Bytes(), &got); err != nil || got["lyrics"] != "纯文本歌词" {
			t.Fatalf("应返回纯文本，得到 %+v %v", got, err)
		}
		if raw, _, _, hit, err := s.Store.OnlineLyrics(t.Context(), "orig:1"); err != nil || hit || raw != "" {
			t.Fatalf("超时拿到纯文本不应存库，实际 hit=%v raw=%q err=%v", hit, raw, err)
		}
	})

	// 3. 正常问完各家只有纯文本：照旧存库
	t.Run("正常纯文本照旧存库", func(t *testing.T) {
		s, admin := newServer(t)
		s.Library = library.New(t.TempDir(), s.Store, s.Log)
		p1 := fakeLyricProvider{
			name:    "p1",
			results: []online.Candidate{{Source: "p1", ID: "1", Title: "晴天", Artist: "甲"}},
			lyrics:  map[string]string{"1": "纯文本歌词"},
		}
		s.Router = &routing.Router{Library: s.Library, Online: online.New(s.Log, nil, p1)}
		s.Fill = fill.New(s.Library, s.Store, s.Router.Online, s.Log)
		h := s.Handler()

		key := online.NameKey("晴天", "甲")
		if code, v := ask(t, h, http.MethodGet, "/api/online/lyrics?key="+url.QueryEscape(key), admin, nil); code != 200 || v["lyrics"] != "纯文本歌词" {
			t.Fatalf("status=%d v=%+v", code, v)
		}
		if raw, _, _, hit, err := s.Store.OnlineLyrics(t.Context(), key); err != nil || !hit || raw != "纯文本歌词" {
			t.Fatalf("正常问完纯文本应存库，实际 hit=%v raw=%q err=%v", hit, raw, err)
		}
	})
}
