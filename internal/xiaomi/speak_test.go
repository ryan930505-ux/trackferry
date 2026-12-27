package xiaomi

import (
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// 米家命令优先；确定没出声才退回原接口，可能已经出声就不再说第二遍。
func TestSpeakToPrefersMiHomeAndNeverRepeats(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name, hardware, did, home string
		status                    int
		mina                      int32
		how                       string
		fails                     bool
	}{
		{"works", "l05b", "9", `{"code":0,"result":{"code":0}}`, 200, 0, "米家命令", false},
		{"speaker refuses", "L05B", "9", `{"code":0,"result":{"code":-704040005}}`, 200, 1, "音箱拒收 -704040005", false},
		{"Mi Home refuses", "L05B", "9", `{"code":-8,"message":"no"}`, 200, 1, "小米返回 -8", false},
		{"no answer in time", "L05B", "9", `{"code":0,"result":{"code":-704083036}}`, 200, 0, "没有回执", false},
		{"broken gateway", "L05B", "9", `oops`, 502, 0, "米家命令", true},
		{"unknown model", "ZZZ", "9", ``, 200, 1, "型号", false},
		{"no Mi Home id", "L05B", "", ``, 200, 1, "编号", false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var mina atomic.Int32
			var said string
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				_ = r.ParseForm()
				if r.URL.Path == "/remote/ubus" {
					mina.Add(1)
					_, _ = w.Write([]byte(`{"code":0,"data":{"code":0}}`))
					return
				}
				var data struct {
					Params struct {
						Siid, Aiid int
						In         []string
					}
				}
				_ = json.Unmarshal([]byte(r.PostForm.Get("data")), &data)
				if data.Params.Siid != 5 || data.Params.Aiid != 3 {
					t.Error(data)
				}
				said = strings.Join(data.Params.In, "|")
				w.WriteHeader(tc.status)
				_, _ = w.Write([]byte(tc.home))
			}))
			defer srv.Close()
			m, err := NewManager(NewClient(Endpoints{Account: srv.URL, Mina: srv.URL, Miot: srv.URL}), filepath.Join(t.TempDir(), "x.json"),
				func(context.Context, []Device) error { return nil }, slog.New(slog.NewTextHandler(io.Discard, nil)))
			if err != nil {
				t.Fatal(err)
			}
			s := Session{UserID: "1", PassToken: "P", ServiceToken: "T", SSecurity: "AAECAwQFBgcICQoLDA0ODw==", ObtainedAt: time.Now()}
			m.sess, m.miot = &s, &s
			how, err := m.SpeakTo(t.Context(), "d1", tc.hardware, tc.did, "你好 世界")
			if (err != nil) != tc.fails || mina.Load() != tc.mina || !strings.Contains(how, tc.how) {
				t.Fatalf("how=%s err=%v mina=%d", how, err, mina.Load())
			}
			if said != "" && said != "你好，世界" {
				t.Fatal(said)
			}
		})
	}
}

// 米家登录失败后歇一阵，不让每句话都先等它。
func TestSpeakToRestsAfterMiHomeLoginFailed(t *testing.T) {
	t.Parallel()
	var logins atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/remote/ubus" {
			_, _ = w.Write([]byte(`{"code":0,"data":{"code":0}}`))
			return
		}
		logins.Add(1)
		_, _ = w.Write([]byte(`&&&START&&&{"code":70016}`))
	}))
	defer srv.Close()
	m, err := NewManager(NewClient(Endpoints{Account: srv.URL, Mina: srv.URL, Miot: srv.URL}), filepath.Join(t.TempDir(), "x.json"),
		func(context.Context, []Device) error { return nil }, slog.New(slog.NewTextHandler(io.Discard, nil)))
	if err != nil {
		t.Fatal(err)
	}
	m.sess = &Session{UserID: "1", PassToken: "P", ServiceToken: "T", ObtainedAt: time.Now()}
	for range 2 {
		if how, err := m.SpeakTo(t.Context(), "d1", "L05B", "9", "你好"); err != nil || !strings.HasPrefix(how, "原接口") {
			t.Fatal(how, err)
		}
	}
	if logins.Load() != 1 {
		t.Fatal(logins.Load())
	}
}

func TestUnansweredTellsAMissingReceiptFromARefusal(t *testing.T) {
	t.Parallel()
	reply := ""
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { _, _ = w.Write([]byte(reply)) }))
	defer srv.Close()
	c := NewClient(Endpoints{Mina: srv.URL})
	for body, want := range map[string]bool{
		`{"code":101,"message":"x","data":{"device_data":{"code":3012}}}`:     true,
		`{"code":101,"message":"x","data":{"device_data":"{\"code\":3012}"}}`: true,
		`{"code":0,"data":{"code":3012}}`:                                     true,
		`{"code":101,"message":"offline"}`:                                    false,
		`{"code":0,"data":{"code":-32768}}`:                                   false,
	} {
		reply = body
		if err := c.Speak(t.Context(), Session{}, "d1", "你好"); err == nil || Unanswered(err) != want {
			t.Errorf("%s: %v", body, err)
		}
	}
}
