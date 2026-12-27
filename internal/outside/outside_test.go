package outside

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"strings"
	"testing"
	"time"
)

func mp3(frames int) []byte {
	b := make([]byte, 417*frames)
	for i := 0; i < len(b); i += 417 {
		copy(b[i:], []byte{0xff, 0xfb, 0x90, 0})
	}
	return b
}

func TestClassify(t *testing.T) {
	t.Parallel()
	for ip, want := range map[string]class{
		"8.8.8.8": public, "2606:4700::1111": public, "192.168.1.1": home, "10.0.0.8": home, "172.20.0.1": home, "fd00::1": home,
		"100.100.1.1": home, "127.0.0.1": never, "::1": never, "::ffff:127.0.0.1": never, "::ffff:192.168.1.1": home, "169.254.169.254": never,
		"0.0.0.0": never, "0.1.2.3": never, "fe80::1": never, "224.0.0.1": never, "64:ff9b::c0a8:101": home, "64:ff9b::7f00:1": never,
	} {
		if got := classify(netip.MustParseAddr(ip)); got != want {
			t.Errorf("%s: %d, want %d", ip, got, want)
		}
	}
}

// The test servers are on loopback, which is refused whatever is allowed.
func TestLoopbackIsNeverOpened(t *testing.T) {
	t.Parallel()
	asked := false
	srv := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { asked = true }))
	defer srv.Close()
	f := New(func(string) bool { return true })
	for _, u := range []string{srv.URL, strings.Replace(srv.URL, "127.0.0.1", "localhost", 1)} {
		if _, err := f.Open(context.Background(), u, ""); !errors.Is(err, ErrPrivate) {
			t.Fatal(u, err)
		}
	}
	if asked {
		t.Fatal("the server was asked")
	}
}

func asHome(netip.Addr) class { return home }

func TestRedirectToAnotherHomeAddressIsRefused(t *testing.T) {
	t.Parallel()
	asked := false
	inner := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { asked = true }))
	defer inner.Close()
	outer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { http.Redirect(w, r, inner.URL, http.StatusFound) }))
	defer outer.Close()
	f := newWith(func(hp string) bool { return "http://"+hp == outer.URL }, asHome)
	if _, err := f.Open(context.Background(), outer.URL+"/a.mp3?key=secret", ""); !errors.Is(err, ErrPrivate) || strings.Contains(err.Error(), "secret") {
		t.Fatal(err)
	}
	if asked {
		t.Fatal("the router was asked")
	}
}

func TestLookAndClip(t *testing.T) {
	t.Parallel()
	song := mp3(500)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/page":
			w.Header().Set("Content-Type", "text/html")
			w.Write([]byte("<html>"))
		case "/junk":
			w.Header().Set("Content-Type", "application/octet-stream")
			w.Write([]byte(strings.Repeat("junk ", 100)))
		case "/big":
			w.Header().Set("Content-Type", "audio/mpeg")
			for range 25 {
				w.Write(song[:len(song)/417*417])
				w.Write(make([]byte, 300<<10))
			}
		case "/gone":
			w.WriteHeader(http.StatusNotFound)
		default:
			w.Header().Set("Content-Type", "binary/octet-stream")
			http.ServeContent(w, r, "", time.Time{}, strings.NewReader(string(song)))
		}
	}))
	defer srv.Close()
	f := newWith(func(string) bool { return true }, asHome)
	ctx := context.Background()
	in, err := f.Look(ctx, srv.URL+"/a")
	if err != nil || in.Format != "mp3" || in.Size != int64(len(song)) || in.Duration.Seconds() < 12 || in.Duration.Seconds() > 14 {
		t.Fatal(in, err)
	}
	b, in, err := f.Clip(ctx, srv.URL+"/a")
	if err != nil || len(b) != len(song) || in.Duration == 0 {
		t.Fatal(len(b), in, err)
	}
	for path, want := range map[string]error{"/page": ErrNotAudio, "/junk": ErrNotAudio, "/big": ErrTooBig, "/gone": StatusError(404)} {
		if _, _, err := f.Clip(ctx, srv.URL+path); !errors.Is(err, want) {
			t.Errorf("%s: %v", path, err)
		}
	}
	for _, u := range []string{"file:///etc/passwd", "ftp://example.com/a.mp3", "a.mp3", "http://"} {
		if _, err := f.Open(ctx, u, ""); !errors.Is(err, ErrURL) {
			t.Errorf("%s: %v", u, err)
		}
	}
}

func TestHost(t *testing.T) {
	t.Parallel()
	for in, want := range map[string]string{"192.168.1.10": "192.168.1.10:80", "https://NAS.local/x": "nas.local:443", " ha.local:8123 ": "ha.local:8123"} {
		if got, err := Host(in); got != want || err != nil {
			t.Errorf("%s: %s %v", in, got, err)
		}
	}
	for _, in := range []string{"", "127.0.0.1:80", "http://a:b@nas", "ftp://nas", "[::1]:80"} {
		if got, err := Host(in); err == nil {
			t.Errorf("%s: took %s", in, got)
		}
	}
}
