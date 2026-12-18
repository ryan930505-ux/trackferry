package online

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"
)

// 测试用的真实容器开头字节。AudioHead 只看魔数，构造最小但合法的标记即可。
func qaFlacHead() []byte {
	b := []byte("fLaC\x00\x00\x00\x22\x10\x00\x10\x00\x00\x00\x10\x00")
	return append(b, make([]byte, 34)...)
}

func qaMP3Head() []byte {
	b := []byte("ID3\x03\x00\x00\x00\x00\x00\x35")
	b = append(b, make([]byte, 0x35)...)
	return append(b, 0xff, 0xfb, 0xe0, 0x64)
}

// qaRateServer 只应答 stream，并记录每次请求的 maxBitRate（空串表示平台自有最佳形式）。
// bodies 按码率给响应体，"*" 是未单独指定时的兜底。
func qaRateServer(t *testing.T, bodies map[string][]byte) (*httptest.Server, *[]string) {
	t.Helper()
	var asked []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/rest/stream" {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		rate := r.URL.Query().Get("maxBitRate")
		asked = append(asked, rate)
		b, ok := bodies[rate]
		if !ok {
			b = bodies["*"]
		}
		w.Header().Set("Content-Length", strconv.Itoa(len(b)))
		_, _ = w.Write(b)
	}))
	return srv, &asked
}

func qaLx(srv *httptest.Server) *Lx {
	return &Lx{BaseURL: srv.URL + "/rest", User: "u", Password: "p", Client: srv.Client()}
}

func qaCandidate() Candidate {
	return Candidate{
		Source:   "lx",
		ID:       "kw_1",
		Title:    "雨中的恋人",
		Artist:   "曼丽",
		Duration: 294 * time.Second,
	}
}

// 最佳形式是加密文件时，回退到第一个能播的码率，并在选中后停止。
func TestLxTrustFallsToARateThatPlays(t *testing.T) {
	encrypted := []byte{0x29, 0x17, 0x55, 0x67, 0x33, 0x46, 0x79, 0x6e}
	srv, asked := qaRateServer(t, map[string][]byte{
		"":    encrypted,
		"320": qaFlacHead(),
		"128": qaFlacHead(),
	})
	defer srv.Close()

	l := qaLx(srv)
	st, ok := l.Trust(context.Background(), "", qaCandidate())
	if !ok {
		t.Fatal("expected a playable rate to be trusted")
	}
	if !strings.Contains(st.URL, "maxBitRate=320") {
		t.Fatalf("selected URL = %q, want the 320 rate", st.URL)
	}
	if st.Duration != 294*time.Second {
		t.Fatalf("duration = %v, want listing duration", st.Duration)
	}
	if got, want := strings.Join(*asked, ","), ",320"; got != want {
		t.Fatalf("asked rates [%s], want [%s]", got, want)
	}
}

// 最佳形式本身就是音频时直接采用，不再问更低码率。
func TestLxTrustTakesBestWhenItPlays(t *testing.T) {
	srv, asked := qaRateServer(t, map[string][]byte{"*": qaFlacHead()})
	defer srv.Close()

	l := qaLx(srv)
	st, ok := l.Trust(context.Background(), "", qaCandidate())
	if !ok {
		t.Fatal("expected the best form to be trusted")
	}
	if strings.Contains(st.URL, "maxBitRate=") {
		t.Fatalf("best-form URL should carry no maxBitRate, got %q", st.URL)
	}
	if got, want := strings.Join(*asked, ","), ""; got != want {
		t.Fatalf("asked rates [%s], want only the empty best rate", got)
	}
}

// 所有码率都是假音频时不信任任何一档，交由上游按无音频跳过，而不是把静音发给音箱。
func TestLxTrustRefusesWhenNoRatePlays(t *testing.T) {
	srv, asked := qaRateServer(t, map[string][]byte{
		"*": {0x29, 0x17, 0x55, 0x67, 0x33, 0x46},
	})
	defer srv.Close()

	l := qaLx(srv)
	if _, ok := l.Trust(context.Background(), "", qaCandidate()); ok {
		t.Fatal("should not trust a stream whose every rate is encrypted")
	}
	if got, want := strings.Join(*asked, ","), ",320,128"; got != want {
		t.Fatalf("asked rates [%s], want the full ladder [%s]", got, want)
	}
}

// 标准音质只请求小码率一档，不沿高音质阶梯逐级回退。
func TestLxTrustStandardAsksSmallRateOnly(t *testing.T) {
	srv, asked := qaRateServer(t, map[string][]byte{"128": qaFlacHead()})
	defer srv.Close()

	ctx := context.WithValue(context.Background(), qualityKey{}, Standard)
	l := qaLx(srv)
	if _, ok := l.Trust(ctx, "", qaCandidate()); !ok {
		t.Fatal("expected the 128k rate to be trusted")
	}
	if got, want := strings.Join(*asked, ","), "128"; got != want {
		t.Fatalf("asked rates [%s], want [%s]", got, want)
	}
}

// Resolve（Trust 之外的直接取址）也要按所选音质给出首档码率。
func TestLxResolveFollowsQuality(t *testing.T) {
	srv, _ := qaRateServer(t, nil)
	defer srv.Close()
	l := qaLx(srv)
	c := qaCandidate()

	high, err := l.Resolve(context.WithValue(context.Background(), qualityKey{}, High), c)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(high, "maxBitRate=") {
		t.Fatalf("high quality should start at the platform's own best form, got %q", high)
	}

	std, err := l.Resolve(context.WithValue(context.Background(), qualityKey{}, Standard), c)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(std, "maxBitRate=128") {
		t.Fatalf("standard quality URL = %q, want maxBitRate=128", std)
	}
}

// 经 Service.resolveOne 走完整 tryAt 接线：Trust 成功时直接返回，不再跑只认 MP3 的 check。
func TestLxResolveOneUsesTrust(t *testing.T) {
	srv, asked := qaRateServer(t, map[string][]byte{"*": qaFlacHead()})
	defer srv.Close()

	l := qaLx(srv)
	svc := New(slog.New(slog.NewTextHandler(io.Discard, nil)), srv.Client(), l)
	st, err := svc.resolveOne(context.Background(), l, qaCandidate())
	if err != nil {
		t.Fatalf("resolveOne: %v", err)
	}
	if !strings.Contains(st.URL, "/rest/stream") {
		t.Fatalf("unexpected stream URL %q", st.URL)
	}
	if got, want := len(*asked), 1; got != want {
		t.Fatalf("probed %d times, want %d (Trust must skip the generic MP3 check): %v", got, want, *asked)
	}
}

// 所有码率都不可播时，resolveOne 最终给出 ErrNoAudio，供上层跳过该候选。
func TestLxResolveOneRefusesFakeAudio(t *testing.T) {
	srv, _ := qaRateServer(t, map[string][]byte{
		"*": {0x29, 0x17, 0x55, 0x67, 0x33, 0x46},
	})
	defer srv.Close()

	l := qaLx(srv)
	svc := New(slog.New(slog.NewTextHandler(io.Discard, nil)), srv.Client(), l)
	_, err := svc.resolveOne(context.Background(), l, qaCandidate())
	if !errors.Is(err, ErrNoAudio) {
		t.Fatalf("err = %v, want ErrNoAudio", err)
	}
}

func TestAudioHead(t *testing.T) {
	for _, tc := range []struct {
		name string
		head []byte
		want bool
	}{
		{"flac", qaFlacHead(), true},
		{"mp3", qaMP3Head(), true},
		{"ogg", []byte("OggS\x00\x02"), true},
		{"wav", []byte("RIFF\x00\x00\x00\x00WAVE"), true},
		{"aiff", []byte("FORM\x00\x00\x00\x00AIFF"), true},
		{"mp4", []byte("\x00\x00\x00\x20ftypmp42"), true},
		{"bare frame", []byte{0xff, 0xfb, 0xe0, 0x64}, true},
		{"encrypted", []byte{0x29, 0x17, 0x55, 0x67}, false},
		{"empty", nil, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if got := AudioHead(tc.head); got != tc.want {
				t.Fatalf("AudioHead = %v, want %v", got, tc.want)
			}
		})
	}
}
