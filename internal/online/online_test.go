package online

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"
)

// platform fakes both platforms and their CDN.
type platform struct {
	kuwo, migu string // search answers
	size       int    // audio bytes
	expired    bool   // the first audio address stops working
	slow       time.Duration
}

func (p *platform) start(t *testing.T) *Service {
	mux := http.NewServeMux()
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	mux.HandleFunc("/ks", func(w http.ResponseWriter, _ *http.Request) {
		time.Sleep(p.slow)
		if p.kuwo == "500" {
			http.Error(w, "", 500)
			return
		}
		fmt.Fprint(w, p.kuwo)
	})
	mux.HandleFunc("/ms", func(w http.ResponseWriter, _ *http.Request) { fmt.Fprint(w, p.migu) })
	n := 0
	mux.HandleFunc("/kp", func(w http.ResponseWriter, r *http.Request) {
		n++
		json.NewEncoder(w).Encode(map[string]any{"data": map[string]any{"url": fmt.Sprintf("%s/audio/%d", srv.URL, n), "rid": r.URL.Query().Get("rid")}})
	})
	mux.HandleFunc("/mp", func(w http.ResponseWriter, _ *http.Request) {
		fmt.Fprint(w, `{"data":{"cannotCode":"440006"}}`)
	})
	mux.HandleFunc("/audio/", func(w http.ResponseWriter, r *http.Request) {
		if p.expired && strings.HasSuffix(r.URL.Path, "/1") {
			http.Error(w, "", 403)
			return
		}
		b := make([]byte, p.size)
		for i := 0; i+417 <= len(b); i += 417 {
			copy(b[i:], []byte{0xff, 0xfb, 0x90, 0})
		}
		w.Header().Set("Content-Type", "audio/mpeg")
		http.ServeContent(w, r, "", time.Time{}, strings.NewReader(string(b)))
	})
	c := srv.Client()
	return New(slog.New(slog.DiscardHandler), c, &Kuwo{Client: c, SearchURL: srv.URL + "/ks", PlayURL: srv.URL + "/kp"},
		&Migu{Client: c, SearchURL: srv.URL + "/ms", PlayURL: srv.URL + "/mp"})
}

func kuwo(items ...string) string { return `{"abslist":[` + strings.Join(items, ",") + `]}` }
func kitem(id, title, artist string, vip int) string {
	return fmt.Sprintf(`{"DC_TARGETID":"%s","SONGNAME":"%s","ARTIST":"%s","DURATION":"200","payInfo":{"feeType":{"vip":"%d"}}}`, id, title, artist, vip)
}
func mitem(title, artist string) string {
	return fmt.Sprintf(`{"contentId":"c","copyrightId":"p","songName":"%s","duration":200,"singerList":[{"name":"%s"}]}`, title, artist)
}

const full = 200 * 16000 // 200 s at 128 kbps

func TestFind(t *testing.T) {
	t.Parallel()
	named := []Reading{{Title: "晴天", Artist: "周杰伦"}}
	for name, tc := range map[string]struct {
		p      platform
		rs     []Reading
		found  bool
		states [2]string
	}{
		"full":      {platform{kuwo: kuwo(kitem("1", "晴天&nbsp;", "周杰伦", 0)), migu: `[]`, size: full}, named, true, [2]string{StateHit, StateMiss}},
		"vip":       {platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 1)), migu: `[]`, size: full}, named, false, [2]string{StateRestricted, StateMiss}},
		"trial":     {platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0)), migu: `[]`, size: full / 5}, named, false, [2]string{StateRestricted, StateMiss}},
		"cover":     {platform{kuwo: kuwo(kitem("1", "晴天", "别人", 0), kitem("2", "晴天 (Live)", "周杰伦", 0)), migu: `[]`, size: full}, named, false, [2]string{StateMiss, StateMiss}},
		"migu-deny": {platform{kuwo: kuwo(), migu: `[` + mitem("晴天", "周杰伦") + `]`}, named, false, [2]string{StateMiss, StateRestricted}},
		"down":      {platform{kuwo: "500", migu: `[]`}, named, false, [2]string{StateError, StateMiss}},
		"timeout":   {platform{kuwo: kuwo(), migu: `[]`, slow: 2500 * time.Millisecond}, named, false, [2]string{StateTimeout, StateMiss}},
		"disagree": {platform{kuwo: kuwo(kitem("1", "学猫叫", "甲", 0)), migu: `[` + mitem("学猫叫", "乙") + `]`, size: full}, []Reading{{Title: "学猫叫"}}, true,
			[2]string{StateHit, StateSkipped}},
		"near":    {platform{kuwo: kuwo(kitem("1", "雨中的恋人们", "黄凯芹", 0)), migu: `[]`, size: full}, []Reading{{Title: "雨中的恋人"}}, true, [2]string{StateHit, StateMiss}},
		"near by": {platform{kuwo: kuwo(kitem("1", "龙卷风", "别人", 0), kitem("2", "龙卷风", "周杰伦", 0)), migu: `[]`, size: full}, []Reading{{Title: "龙卷峰", Artist: "周杰伦"}}, true, [2]string{StateHit, StateMiss}},
		"singer":  {platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0)), migu: `[]`, size: full}, []Reading{{Title: "晴天", Artist: "周结伦"}}, true, [2]string{StateHit, StateMiss}},
		"exact":   {platform{kuwo: kuwo(kitem("1", "真的爱他", "甲", 0)), migu: `[` + mitem("真的爱你", "乙") + `]`, size: full}, []Reading{{Title: "真的爱你"}}, false, [2]string{StateMiss, StateRestricted}},
		"joined":  {platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0)), migu: `[]`, size: full}, []Reading{{Title: "周杰伦晴天"}}, true, [2]string{StateHit, StateMiss}},
	} {
		t.Run(name, func(t *testing.T) {
			f, outs := tc.p.start(t).Find(context.Background(), tc.rs, "")
			if (f != nil) != tc.found || outs[0].State != tc.states[0] || outs[1].State != tc.states[1] {
				t.Fatalf("found %v, %+v", f != nil, outs)
			}
		})
	}
}

func TestChartSongFoundByNameCanBePlayedByKey(t *testing.T) {
	t.Parallel()
	mock := platform{kuwo: kuwo(kitem("21", "潮汐来信", "示例歌手", 0)), migu: `[]`, size: full}
	service := mock.start(t)
	saved := make(chan map[string]Saved, 1)
	service.Remember = func(songs map[string]Saved) { saved <- songs }

	found, err := service.Take(t.Context(), NameKey("潮汐来信", "示例歌手"))
	if err != nil {
		t.Fatal(err)
	}
	const key = "kuwo:21"
	if found.Candidate.Key != key {
		t.Fatalf("got key %q, want %q", found.Candidate.Key, key)
	}
	if _, err := service.Take(t.Context(), key); err != nil {
		t.Fatal(err)
	}
	select {
	case songs := <-saved:
		if len(songs) != 1 || songs[key].Title != "潮汐来信" {
			t.Fatalf("unexpected saved songs: %+v", songs)
		}
	case <-time.After(time.Second):
		t.Fatal("resolved song was not saved")
	}
}

func TestOpenerRenewsExpiredAddress(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: kuwo(kitem("1", "晴天", "周杰伦", 0)), migu: `[]`, size: full}
	s := p.start(t)
	f, _ := s.Find(context.Background(), []Reading{{Title: "晴天", Artist: "周杰伦"}}, "")
	p.expired = true
	resp, err := s.Opener(f)(context.Background(), "bytes=100-199")
	if err != nil || resp.StatusCode != 206 || resp.ContentLength != 100 {
		t.Fatalf("%v %v", resp, err)
	}
	resp.Body.Close()
}

func TestBreakerAndGuards(t *testing.T) {
	t.Parallel()
	p := platform{kuwo: "500", migu: `[]`}
	s := p.start(t)
	for range breakAfter {
		s.Find(context.Background(), []Reading{{Title: "x"}}, "")
	}
	if _, outs := s.Find(context.Background(), []Reading{{Title: "x"}}, ""); outs[0].State != StateOpen || outs[1].State != StateMiss {
		t.Fatalf("%+v", outs)
	}
	for _, u := range []string{"http://127.0.0.1/", "http://example.com/", "http://kuwo.cn.evil.com/", "http://localhost.kuwo.cn.:80"} {
		if resp, err := Client().Get(u); err == nil {
			resp.Body.Close()
			t.Errorf("%s was allowed", u)
		}
	}
}

func TestPageOf(t *testing.T) {
	t.Parallel()
	if n, size := pageOf(context.Background()); n != 1 || size != 15 {
		t.Fatalf("spoken requests keep the first 15: %d %d", n, size)
	}
	if n, size := pageOf(WithPage(context.Background(), 3, 30)); n != 3 || size != 30 {
		t.Fatalf("page 3: %d %d", n, size)
	}
	if n, size := pageOf(WithPage(context.Background(), 0, 999)); n != 1 || size != 50 {
		t.Fatalf("bounded: %d %d", n, size)
	}
}

func TestChooseArtistAliases(t *testing.T) {
	t.Parallel()
	// 中文简称匹配线上中英混排原唱
	cands := []Candidate{
		{ID: "1", Title: "句号", Artist: "别人"},
		{ID: "2", Title: "句号", Artist: "G.E.M.邓紫棋"},
	}
	if hs := choose(cands, []Reading{{Title: "句号", Artist: "邓紫棋"}}, "放邓紫棋的句号"); len(hs) != 1 || hs[0].c.ID != "2" {
		t.Fatalf("中文简称应命中 G.E.M.邓紫棋: %+v", hs)
	}
	// 无“的”字连读切分
	if hs := choose(cands, []Reading{{Title: "邓紫棋句号"}}, "放邓紫棋句号"); len(hs) != 1 || hs[0].c.ID != "2" {
		t.Fatalf("无空格连读应命中 G.E.M.邓紫棋: %+v", hs)
	}
	// 精确匹配永远优先于拉丁简称（Air vs 艾热AIR）
	rivals := []Candidate{
		{ID: "a", Title: "Moon", Artist: "艾热AIR"},
		{ID: "b", Title: "Moon", Artist: "Air"},
	}
	if hs := choose(rivals, []Reading{{Title: "Moon", Artist: "Air"}}, "放Air的Moon"); len(hs) != 1 || hs[0].c.ID != "b" {
		t.Fatalf("精确 Air 必须优先于 艾热AIR: %+v", hs)
	}
	// 无精确命中时，拉丁简称配合歌名交叉验证兜底命中
	ericOnly := []Candidate{
		{ID: "e", Title: "无人知晓的我", Artist: "Eric周兴哲"},
	}
	if hs := choose(ericOnly, []Reading{{Title: "无人知晓的我", Artist: "Eric"}}, "放Eric的无人知晓的我"); len(hs) != 1 || hs[0].c.ID != "e" {
		t.Fatalf("拉丁简称+歌名应命中 Eric周兴哲: %+v", hs)
	}
}

// 一家只对上英文简称、另一家有全名时，先答的那家也不能抢先放。
func TestLatinAliasYieldsToFullNameElsewhere(t *testing.T) {
	t.Parallel()
	rd := []Reading{{Title: "Moon", Artist: "Air"}}
	alias := choose([]Candidate{{ID: "a", Title: "Moon", Artist: "艾热AIR"}}, rd, "")
	full := choose([]Candidate{{ID: "b", Title: "Moon", Artist: "Air"}}, rd, "")
	hits, dropped := [][]hit{alias, full}, -1
	onlyFullNames(hits, func(i int) { dropped = i })
	if dropped != 0 || hits[0] != nil || len(hits[1]) != 1 {
		t.Fatalf("%d %+v", dropped, hits)
	}
	hits = [][]hit{alias, nil}
	if onlyFullNames(hits, func(int) { t.Fatal("没有全名时应保留简称") }); len(hits[0]) != 1 {
		t.Fatal(hits)
	}
}

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

type streamStubSource struct {
	name      string
	candidate Candidate
	audioURL  string
}

func (s *streamStubSource) Name() string { return s.name }

func (s *streamStubSource) Search(context.Context, string) ([]Candidate, error) {
	return []Candidate{s.candidate}, nil
}

func (s *streamStubSource) Resolve(context.Context, Candidate) (string, error) {
	return s.audioURL, nil
}

func fakeMP3Payload(size int) []byte {
	b := make([]byte, size)
	for i := 0; i+417 <= len(b); i += 417 {
		copy(b[i:], []byte{0xff, 0xfb, 0x90, 0})
	}
	return b
}

func serveAudioRange(req *http.Request, payload []byte) *http.Response {
	start, end := 0, len(payload)-1
	status := http.StatusOK
	if rng := req.Header.Get("Range"); strings.HasPrefix(rng, "bytes=") {
		if a, b, ok := strings.Cut(strings.TrimPrefix(rng, "bytes="), "-"); ok {
			if v, err := strconv.Atoi(a); err == nil && v >= 0 && v < len(payload) {
				start = v
			}
			if v, err := strconv.Atoi(b); err == nil && v >= start && v < len(payload) {
				end = v
			}
			status = http.StatusPartialContent
		}
	}
	slice := payload[start : end+1]
	hdr := make(http.Header)
	hdr.Set("Content-Type", "audio/mpeg")
	hdr.Set("Content-Length", strconv.Itoa(len(slice)))
	if status == http.StatusPartialContent {
		hdr.Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(payload)))
	}
	return &http.Response{
		StatusCode:    status,
		Header:        hdr,
		ContentLength: int64(len(slice)),
		Body:          io.NopCloser(bytes.NewReader(slice)),
		Request:       req,
	}
}

func TestApplyStreamHeadersNetease(t *testing.T) {
	t.Parallel()
	wantNetease := []string{
		"https://m801.music.126.net/demo.mp3",
		"https://m7.music.126.net/demo.mp3",
		"https://M701.MUSIC.126.NET/demo.mp3",
		"https://music.126.net/demo.mp3",
		"https://music.163.com/song/media/outer/url",
		"https://interface.music.163.com/eapi/song",
	}
	for _, raw := range wantNetease {
		req, err := http.NewRequest(http.MethodGet, raw, nil)
		if err != nil {
			t.Fatal(err)
		}
		applyStreamHeaders(req)
		if got := req.Header.Get("Referer"); got != "https://music.163.com/" {
			t.Fatalf("%s: got Referer %q, want %q", raw, got, "https://music.163.com/")
		}
	}

	nonNetease := []string{
		"https://sycdn.kuwo.cn/demo.mp3",
		"https://fs.open.kugou.com/demo.mp3",
		"https://evilmusic.126.net/demo.mp3",
		"http://127.0.0.1/demo.mp3",
	}
	for _, raw := range nonNetease {
		req, err := http.NewRequest(http.MethodGet, raw, nil)
		if err != nil {
			t.Fatal(err)
		}
		applyStreamHeaders(req)
		if got := req.Header.Get("Referer"); got != "" {
			t.Fatalf("%s: unexpected Referer %q", raw, got)
		}
	}
}

func TestNeteaseStreamProbeAndOpenSetsReferer(t *testing.T) {
	t.Parallel()
	payload := fakeMP3Payload(full)

	t.Run("netease direct", func(t *testing.T) {
		var refs []string
		var mu sync.Mutex
		client := &http.Client{
			CheckRedirect: redirects,
			Transport: roundTripFunc(func(req *http.Request) (*http.Response, error) {
				ref := req.Header.Get("Referer")
				mu.Lock()
				refs = append(refs, ref)
				mu.Unlock()
				if ref != "https://music.163.com/" {
					hdr := make(http.Header)
					hdr.Set("Content-Type", "audio/mpeg")
					return &http.Response{StatusCode: http.StatusForbidden, Header: hdr, Body: io.NopCloser(strings.NewReader("")), Request: req}, nil
				}
				return serveAudioRange(req, payload), nil
			}),
		}
		svc := New(slog.New(slog.DiscardHandler), client, &streamStubSource{
			name:      "netease",
			candidate: Candidate{Source: "netease", ID: "101", Title: "示例歌曲", Artist: "示例歌手", Duration: 200 * time.Second},
			audioURL:  "https://m801.music.126.net/demo.mp3",
		})
		f, outs := svc.Find(context.Background(), []Reading{{Title: "示例歌曲", Artist: "示例歌手"}}, "")
		if f == nil || len(outs) != 1 || outs[0].State != StateHit {
			t.Fatalf("Find failed: found=%v outs=%+v", f != nil, outs)
		}
		resp, err := svc.Opener(f)(context.Background(), "bytes=100-199")
		if err != nil {
			t.Fatalf("Opener failed: %v", err)
		}
		resp.Body.Close()
		if resp.StatusCode != http.StatusPartialContent || resp.ContentLength != 100 {
			t.Fatalf("unexpected resp: status=%d len=%d", resp.StatusCode, resp.ContentLength)
		}
		if len(refs) < 2 {
			t.Fatalf("expected at least 2 requests, got %d", len(refs))
		}
		for i, ref := range refs {
			if ref != "https://music.163.com/" {
				t.Fatalf("request %d: got Referer %q", i, ref)
			}
		}
	})

	t.Run("netease https to http redirect", func(t *testing.T) {
		type hop struct {
			url string
			ref string
		}
		var hops []hop
		var mu sync.Mutex
		client := &http.Client{
			CheckRedirect: redirects,
			Transport: roundTripFunc(func(req *http.Request) (*http.Response, error) {
				mu.Lock()
				hops = append(hops, hop{req.URL.String(), req.Header.Get("Referer")})
				mu.Unlock()
				if req.URL.Host == "m8.music.126.net" {
					hdr := make(http.Header)
					hdr.Set("Location", "http://m801.music.126.net/demo.mp3")
					return &http.Response{StatusCode: http.StatusFound, Header: hdr, Body: io.NopCloser(strings.NewReader("")), Request: req}, nil
				}
				if req.Header.Get("Referer") != "https://music.163.com/" {
					hdr := make(http.Header)
					hdr.Set("Content-Type", "audio/mpeg")
					return &http.Response{StatusCode: http.StatusForbidden, Header: hdr, Body: io.NopCloser(strings.NewReader("")), Request: req}, nil
				}
				return serveAudioRange(req, payload), nil
			}),
		}
		svc := New(slog.New(slog.DiscardHandler), client, &streamStubSource{
			name:      "netease",
			candidate: Candidate{Source: "netease", ID: "102", Title: "示例歌曲", Artist: "示例歌手", Duration: 200 * time.Second},
			audioURL:  "https://m8.music.126.net/old.mp3",
		})
		f, outs := svc.Find(context.Background(), []Reading{{Title: "示例歌曲", Artist: "示例歌手"}}, "")
		if f == nil || len(outs) != 1 || outs[0].State != StateHit {
			t.Fatalf("Find failed: found=%v outs=%+v", f != nil, outs)
		}
		resp, err := svc.Opener(f)(context.Background(), "bytes=100-199")
		if err != nil {
			t.Fatalf("Opener failed: %v", err)
		}
		resp.Body.Close()
		if len(hops) != 4 {
			t.Fatalf("expected 4 hops (2x redirect), got %+v", hops)
		}
		for i, h := range hops {
			if h.ref != "https://music.163.com/" {
				t.Fatalf("hop %d (%s): got Referer %q", i, h.url, h.ref)
			}
		}
	})

	t.Run("non-netease host isolation", func(t *testing.T) {
		var refs []string
		var mu sync.Mutex
		client := &http.Client{
			CheckRedirect: redirects,
			Transport: roundTripFunc(func(req *http.Request) (*http.Response, error) {
				mu.Lock()
				refs = append(refs, req.Header.Get("Referer"))
				mu.Unlock()
				return serveAudioRange(req, payload), nil
			}),
		}
		svc := New(slog.New(slog.DiscardHandler), client, &streamStubSource{
			name:      "kuwo",
			candidate: Candidate{Source: "kuwo", ID: "201", Title: "示例歌曲", Artist: "示例歌手", Duration: 200 * time.Second},
			audioURL:  "https://sycdn.kuwo.cn/demo.mp3",
		})
		f, outs := svc.Find(context.Background(), []Reading{{Title: "示例歌曲", Artist: "示例歌手"}}, "")
		if f == nil || len(outs) != 1 || outs[0].State != StateHit {
			t.Fatalf("Find failed: found=%v outs=%+v", f != nil, outs)
		}
		resp, err := svc.Opener(f)(context.Background(), "bytes=100-199")
		if err != nil {
			t.Fatalf("Opener failed: %v", err)
		}
		resp.Body.Close()
		if len(refs) < 2 {
			t.Fatalf("expected at least 2 requests, got %d", len(refs))
		}
		for i, ref := range refs {
			if ref != "" {
				t.Fatalf("request %d: unexpected Referer %q", i, ref)
			}
		}
	})
}

type delayStubSource struct {
	name       string
	cands      []Candidate
	audioURL   string
	resolveErr error
	delay      time.Duration
	preferred  bool
	label      string
}

func (s *delayStubSource) Name() string { return s.name }
func (s *delayStubSource) Search(context.Context, string) ([]Candidate, error) {
	return slices.Clone(s.cands), nil
}
func (s *delayStubSource) Resolve(ctx context.Context, _ Candidate) (string, error) {
	if s.delay > 0 {
		select {
		case <-time.After(s.delay):
		case <-ctx.Done():
			return "", ctx.Err()
		}
	}
	if s.resolveErr != nil {
		return "", s.resolveErr
	}
	return s.audioURL, nil
}
func (s *delayStubSource) Preferred() bool { return s.preferred }

type ownDelayStubSource struct {
	*delayStubSource
}

func (s *ownDelayStubSource) Label() string { return s.label }
func (s *ownDelayStubSource) Kind() string  { return "subsonic" }
func (s *ownDelayStubSource) Brand() string { return "navidrome" }

func TestPreferredNeteasePriority(t *testing.T) {
	t.Parallel()
	payload := fakeMP3Payload(full)
	client := &http.Client{
		CheckRedirect: redirects,
		Transport: roundTripFunc(func(req *http.Request) (*http.Response, error) {
			return serveAudioRange(req, payload), nil
		}),
	}
	newSvc := func(wait time.Duration, srcs ...Source) *Service {
		s := New(slog.New(slog.DiscardHandler), client, srcs...)
		s.preferWait = wait
		return s
	}
	rd := []Reading{{Title: "晴天", Artist: "周杰伦"}}
	cand := func(src, id string) []Candidate {
		return []Candidate{{Source: src, ID: id, Title: "晴天", Artist: "周杰伦", Duration: 200 * time.Second}}
	}

	t.Run("netease slower within wait wins", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		ne := &delayStubSource{name: "netease", cands: cand("netease", "n1"), audioURL: "https://m801.music.126.net/n1.mp3", delay: 60 * time.Millisecond, preferred: true}
		f, outs := newSvc(3*time.Second, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "netease" {
			t.Fatalf("应选网易云，实际 found=%+v outs=%+v", f, outs)
		}
		if outs[0].State != StateSkipped || outs[0].Detail != "先到了，等网易云会员版" {
			t.Fatalf("先到的免费源应标记等网易云: %+v", outs[0])
		}
		if outs[1].State != StateHit || outs[1].Detail != "网易云会员优先" {
			t.Fatalf("网易云应标明会员优先: %+v", outs[1])
		}
	})

	t.Run("netease exceeds wait uses first", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		ne := &delayStubSource{name: "netease", cands: cand("netease", "n1"), audioURL: "https://m801.music.126.net/n1.mp3", delay: 3 * time.Second, preferred: true}
		start := time.Now()
		f, outs := newSvc(80*time.Millisecond, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "kuwo" {
			t.Fatalf("超时后应放先到的酷我: found=%+v outs=%+v", f, outs)
		}
		if time.Since(start) > 1500*time.Millisecond {
			t.Fatalf("超时等待过长: %v", time.Since(start))
		}
		if outs[0].State != StateHit || outs[0].Detail != "网易云没来得及，放先到的" {
			t.Fatalf("超时文案不对: %+v", outs[0])
		}
	})

	t.Run("netease fails releases fallback immediately", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		ne := &delayStubSource{name: "netease", cands: cand("netease", "n1"), resolveErr: ErrTrial, delay: 40 * time.Millisecond, preferred: true}
		start := time.Now()
		f, outs := newSvc(3*time.Second, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "kuwo" {
			t.Fatalf("网易云核对失败应放酷我: found=%+v outs=%+v", f, outs)
		}
		if time.Since(start) > 1500*time.Millisecond {
			t.Fatalf("网易云失败后未立刻放行: %v", time.Since(start))
		}
		if outs[1].State != StateRestricted {
			t.Fatalf("网易云应保留受限状态: %+v", outs[1])
		}
	})

	t.Run("netease miss does not wait", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		ne := &delayStubSource{name: "netease", cands: nil, delay: 500 * time.Millisecond, preferred: true}
		start := time.Now()
		f, outs := newSvc(3*time.Second, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "kuwo" || outs[1].State != StateMiss {
			t.Fatalf("网易云没搜到应直接放酷我: found=%+v outs=%+v", f, outs)
		}
		if time.Since(start) > 1500*time.Millisecond {
			t.Fatalf("网易云没搜到不应等待: %v", time.Since(start))
		}
	})

	t.Run("netease restricted candidate does not wait", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		restricted := cand("netease", "n1")
		restricted[0].Restricted = true
		ne := &delayStubSource{name: "netease", cands: restricted, delay: 500 * time.Millisecond, preferred: true}
		start := time.Now()
		f, outs := newSvc(3*time.Second, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "kuwo" || outs[1].State != StateRestricted {
			t.Fatalf("网易云全是受限候选时应直接放酷我: found=%+v outs=%+v", f, outs)
		}
		if time.Since(start) > 1500*time.Millisecond {
			t.Fatalf("网易云全是受限候选时不应等待: %v", time.Since(start))
		}
	})

	t.Run("not preferred races as before", func(t *testing.T) {
		kuwo := &delayStubSource{name: "kuwo", cands: cand("kuwo", "k1"), audioURL: "https://sycdn.kuwo.cn/k1.mp3"}
		ne := &delayStubSource{name: "netease", cands: cand("netease", "n1"), audioURL: "https://m801.music.126.net/n1.mp3", delay: 2 * time.Second, preferred: false}
		f, _ := newSvc(300*time.Millisecond, kuwo, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "kuwo" {
			t.Fatalf("非会员或关闭开关时应先到先放: found=%+v", f)
		}
	})

	t.Run("own server does not wait for netease", func(t *testing.T) {
		own := &ownDelayStubSource{&delayStubSource{name: "subsonic-1", label: "自家曲库", cands: cand("subsonic-1", "s1"), audioURL: "https://sycdn.kuwo.cn/s1.mp3"}}
		ne := &delayStubSource{name: "netease", cands: cand("netease", "n1"), audioURL: "https://m801.music.126.net/n1.mp3", delay: 3 * time.Second, preferred: true}
		start := time.Now()
		f, _ := newSvc(3*time.Second, own, ne).Find(context.Background(), rd, "播放晴天")
		if f == nil || f.Candidate.Source != "subsonic-1" {
			t.Fatalf("自家服务器先到应直接放自家服务器: found=%+v", f)
		}
		if time.Since(start) > 1500*time.Millisecond {
			t.Fatalf("自家服务器先到不应等网易云: %v", time.Since(start))
		}
	})

	t.Run("split artists tries preferred netease first", func(t *testing.T) {
		kuwo := &delayStubSource{
			name:     "kuwo",
			cands:    []Candidate{{Source: "kuwo", ID: "k1", Title: "学猫叫", Artist: "甲", Duration: 200 * time.Second}},
			audioURL: "https://sycdn.kuwo.cn/k1.mp3",
		}
		ne := &delayStubSource{
			name:      "netease",
			cands:     []Candidate{{Source: "netease", ID: "n1", Title: "学猫叫", Artist: "乙", Duration: 200 * time.Second}},
			audioURL:  "https://m801.music.126.net/n1.mp3",
			preferred: true,
		}
		f, outs := newSvc(300*time.Millisecond, kuwo, ne).Find(context.Background(), []Reading{{Title: "学猫叫"}}, "播放学猫叫")
		if f == nil || f.Candidate.Source != "netease" {
			t.Fatalf("原唱说法不一时应优先试网易云: found=%+v outs=%+v", f, outs)
		}
		if outs[0].State != StateSkipped || outs[1].State != StateHit {
			t.Fatalf("状态不符: %+v", outs)
		}
	})
}
