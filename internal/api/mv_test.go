package api

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"testing"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/store"
	"trackferry/internal/stream"
	"trackferry/internal/tv"
)

const mvSize = 64 << 20

type mvFixture struct {
	*Server
	admin, member, client, screen string // 固定令牌、纯听成员的网页会话、手机令牌、电视令牌
	song, other                   int64
	video, spare                  int64 // 配给 song 的；没配给谁的
	root                          string
}

func newMV(t *testing.T) *mvFixture {
	t.Helper()
	ctx := t.Context()
	s, admin := newServer(t)
	setupAdminUser(t, s, "AdminPass123!")
	f := &mvFixture{Server: s, admin: admin, member: "member-session", client: "client-token", screen: strings.Repeat("5a", 32), root: t.TempDir()}
	for _, name := range []string{"歌手甲 - 远山.mp3", "歌手乙 - 夜路.mp3", "随手拍.mp4"} {
		if err := os.WriteFile(filepath.Join(f.root, name), []byte("demo"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	// 稀疏文件，几乎不占磁盘；开头几个字节用来核对分段。
	v, err := os.Create(filepath.Join(f.root, "歌手甲 - 远山.mp4"))
	if err != nil {
		t.Fatal(err)
	}
	fmt.Fprint(v, "0123456789")
	if err := v.Truncate(mvSize); err != nil {
		t.Fatal(err)
	}
	v.Close()
	s.Library = library.New(f.root, s.Store, s.Log)
	if err := s.Library.Scan(ctx); err != nil {
		t.Fatal(err)
	}
	if err := s.Library.ReadVideoHeads(ctx); err != nil {
		t.Fatal(err)
	}
	f.song, f.other = s.Library.Song("远山", "", "").Matches[0].ID, s.Library.Song("夜路", "", "").Matches[0].ID
	pool, total, err := s.Library.MVPool(ctx, "", 50)
	if err != nil || total != 2 {
		t.Fatal(pool, err)
	}
	for _, mv := range pool {
		if mv.Name() == "随手拍" {
			f.spare = mv.ID
		} else {
			f.video = mv.ID
		}
	}

	cred, err := clientAdminCredential()
	if err != nil {
		t.Fatal(err)
	}
	user, err := s.Store.CreateMemberWithPolicy(ctx, "listener", "听众", cred, store.LocalOnly)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Store.CreateSessionForUser(ctx, user.ID, f.member, time.Now().Add(time.Hour), "网页"); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256([]byte(f.client))
	if err := s.Store.CreateClientDevice(ctx, store.ClientDevice{ID: "phone", UserID: user.ID, Platform: store.PlatformPhone}, sum[:]); err != nil {
		t.Fatal(err)
	}
	_, pin, err := tv.Identity(filepath.Join(t.TempDir(), "tv-key.der"))
	if err != nil {
		t.Fatal(err)
	}
	s.TV = tv.NewPairer(pin, "测试", s.Store)
	sum = sha256.Sum256([]byte(f.screen))
	if _, err := s.Store.AddTV(ctx, "screen", "客厅", time.Now().UTC().Format(time.RFC3339), sum[:]); err != nil {
		t.Fatal(err)
	}
	return f
}

// mvDoor 是读取 MV 的一个入口：网页、原生端或电视。
type mvDoor struct {
	name, base string
	auth       http.Header
}

func (f *mvFixture) doors() []mvDoor {
	return []mvDoor{
		{"网页", "/api/mv", http.Header{"Cookie": {sessionCookie + "=" + f.member}}},
		{"原生端", clientAPI + "/mv", http.Header{"Authorization": {"Bearer " + f.client}}},
		{"电视", tvAPI + "/mv", http.Header{"Authorization": {"Bearer " + f.screen}}},
	}
}

func mvCall(h http.Handler, method, path string, auth http.Header, body string, extra ...string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	for k, v := range auth {
		r.Header[k] = v
	}
	r.Header.Set(csrfHeader, csrfValue)
	for i := 0; i+1 < len(extra); i += 2 {
		r.Header.Set(extra[i], extra[i+1])
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

// squeeze 只去掉 JSON 字符串外的空白。
func squeeze(w *httptest.ResponseRecorder) string {
	var buf bytes.Buffer
	if err := json.Compact(&buf, w.Body.Bytes()); err != nil {
		return w.Body.String()
	}
	return buf.String()
}

func TestMVReading(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	h := f.Handler()
	for _, d := range f.doors() {
		get := func(path string, want int, extra ...string) *httptest.ResponseRecorder {
			t.Helper()
			w := mvCall(h, "GET", d.base+path, d.auth, "", extra...)
			if w.Code != want {
				t.Fatalf("%s GET %s = %d，应是 %d：%s", d.name, path, w.Code, want, w.Body)
			}
			return w
		}
		w := get("", 200)
		var list struct {
			Rev    string  `json:"rev"`
			Tracks []int64 `json:"tracks"`
		}
		if err := json.Unmarshal(w.Body.Bytes(), &list); err != nil || len(list.Tracks) != 1 || list.Tracks[0] != f.song || list.Rev == "" {
			t.Fatal(d.name, w.Body)
		}
		if got := w.Header().Get("Cache-Control"); got != "private, no-cache" {
			t.Fatal(d.name, "浏览器不会留着清单再来核对", got)
		}
		get("", 304, "If-None-Match", w.Header().Get("ETag"))
		w = get(fmt.Sprintf("/%d", f.song), 200)
		var one struct {
			Items []mvView `json:"items"`
		}
		if err := json.Unmarshal(w.Body.Bytes(), &one); err != nil || len(one.Items) != 1 || one.Items[0].Name != "歌手甲 - 远山" || one.Items[0].Size != mvSize || !one.Items[0].Auto {
			t.Fatal(d.name, w.Body)
		}
		if strings.Contains(w.Body.String(), f.root) || strings.Contains(w.Body.String(), ".mp4") {
			t.Fatal("带出了路径", w.Body)
		}
		if w = get(fmt.Sprintf("/%d", f.other), 200); !strings.Contains(squeeze(w), `"items":[]`) {
			t.Fatal(w.Body)
		}
		get("/99999", 404)

		stream := fmt.Sprintf("/%d/stream", f.song)
		w = get(stream, 206, "Range", "bytes=2-5")
		if w.Body.String() != "2345" || w.Header().Get("Content-Range") != fmt.Sprintf("bytes 2-5/%d", mvSize) ||
			w.Header().Get("Content-Type") != "video/mp4" || w.Header().Get("X-Accel-Buffering") != "no" {
			t.Fatal(d.name, w.Header())
		}
		etag := w.Header().Get("ETag")
		if w = get(fmt.Sprintf("%s?v=%d", stream, f.video), 206, "Range", "bytes=8-9", "If-Range", etag); w.Body.String() != "89" {
			t.Fatal(w.Body.Len())
		}
		get(stream, 200, "Range", "bytes=8-9", "If-Range", `"old"`) // 文件换过了，从头给
		get(stream, 304, "If-None-Match", etag)
		get(stream, 416, "Range", fmt.Sprintf("bytes=%d-", mvSize+1))
		if w = mvCall(h, "HEAD", d.base+stream, d.auth, ""); w.Code != 200 || w.Header().Get("Content-Length") != fmt.Sprint(mvSize) || w.Body.Len() != 0 {
			t.Fatal(w.Code, w.Header())
		}

		// 没配给这首歌的、不存在的编号和路径都取不到。
		get(fmt.Sprintf("%s?v=%d", stream, f.spare), 404)
		get(stream+"?v=99999", 404)
		get(stream+"?v=../x.mp4", 400)
		get(stream+"?v=0", 400)
		get(fmt.Sprintf("/%d/stream", f.other), 404)
		get(fmt.Sprintf("/%d/stream?v=%d", f.other, f.video), 404)

		for _, path := range []string{"", fmt.Sprintf("/%d", f.song), stream} {
			if w := mvCall(h, "GET", d.base+path, nil, ""); w.Code != 401 {
				t.Fatal(d.name, path, w.Code)
			}
		}
	}
	if w := mvCall(h, "GET", clientAPI+"/ping", nil, ""); !strings.Contains(squeeze(w), `"mv":true`) {
		t.Fatal(w.Body)
	}
}

func TestMVFolderLogCount(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	var buf bytes.Buffer
	f.Log = slog.New(slog.NewJSONHandler(&buf, nil))
	dir := t.TempDir()
	body, _ := json.Marshal(map[string][]string{"folders": {dir, dir, f.root}})
	admin := http.Header{"Authorization": {"Bearer " + f.admin}}
	w := mvCall(f.Handler(), "PUT", "/api/mv/folders", admin, string(body))
	if w.Code != 200 {
		t.Fatal(w.Code, w.Body)
	}
	var reply struct{ Folders []library.MVFolder }
	if err := json.Unmarshal(w.Body.Bytes(), &reply); err != nil || len(reply.Folders) != 1 {
		t.Fatal(err, w.Body)
	}
	dec := json.NewDecoder(&buf)
	for dec.More() {
		var entry struct {
			Count *int `json:"个数"`
		}
		if err := dec.Decode(&entry); err != nil {
			t.Fatal(err)
		}
		if entry.Count != nil {
			if *entry.Count != len(reply.Folders) {
				t.Fatalf("日志记了 %d 个，保存了 %d 个", *entry.Count, len(reply.Folders))
			}
			return
		}
	}
	t.Fatal("没有记录保存个数")
}

func TestMVChanges(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	h := f.Handler()
	admin := http.Header{"Authorization": {"Bearer " + f.admin}}
	one := fmt.Sprintf("/api/mv/%d", f.song)
	folder := filepath.Join(t.TempDir(), "MV folder")
	if err := os.Mkdir(folder, 0o700); err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string][]string{"folders": {folder}})

	// 纯听成员能看不能改；全功能成员也不能改。
	if err := f.Store.CreateSession(t.Context(), "admin-session", time.Now().Add(time.Hour), "网页"); err != nil {
		t.Fatal(err)
	}
	cred, err := clientAdminCredential()
	if err != nil {
		t.Fatal(err)
	}
	full, err := f.Store.CreateMemberWithPolicy(t.Context(), "family", "家人", cred, store.Switchable)
	if err != nil {
		t.Fatal(err)
	}
	if err := f.Store.CreateSessionForUser(t.Context(), full.ID, "family-session", time.Now().Add(time.Hour), "网页"); err != nil {
		t.Fatal(err)
	}
	for _, who := range []http.Header{f.doors()[0].auth, f.doors()[1].auth, {"Cookie": {sessionCookie + "=family-session"}}} {
		for _, c := range [][3]string{{"PUT", one, `{"video":0}`}, {"GET", "/api/mv/pool", ""}, {"GET", "/api/mv/folders", ""}, {"PUT", "/api/mv/folders", string(body)}} {
			if w := mvCall(h, c[0], c[1], who, c[2]); w.Code != 403 {
				t.Fatal(c, w.Code, w.Body)
			}
		}
	}

	do := func(method, path, body string, want int) string {
		t.Helper()
		w := mvCall(h, method, path, admin, body)
		if w.Code != want {
			t.Fatalf("%s %s %s = %d，应是 %d：%s", method, path, body, w.Code, want, w.Body)
		}
		return squeeze(w)
	}
	if got := do("GET", "/api/mv/pool?q=随手", "", 200); !strings.Contains(got, `"total":2`) || !strings.Contains(got, "随手拍") || strings.Contains(got, "远山") {
		t.Fatal(got)
	}
	if got := do("PUT", one, fmt.Sprintf(`{"video":%d}`, f.spare), 200); !strings.Contains(got, "随手拍") || !strings.Contains(got, `"auto":false`) {
		t.Fatal(got)
	}
	do("GET", fmt.Sprintf("%s/stream?v=%d", one, f.video), "", 404) // 换掉以后，原来那个不再属于这首歌
	do("GET", one+"/stream", "", 200)
	if got := do("PUT", one, `{"video":0}`, 200); strings.Contains(got, `"name"`) {
		t.Fatal(got)
	}
	do("GET", one+"/stream", "", 404)
	if got := do("PUT", one, `{"video":null}`, 200); !strings.Contains(got, "远山") {
		t.Fatal(got)
	}
	do("PUT", one, `{}`, 400)
	do("PUT", one, `{"video":"x"}`, 400)
	do("PUT", one, `{"video":-1}`, 400)
	do("PUT", one, `{"video":99999}`, 404)
	do("PUT", "/api/mv/99999", `{"video":0}`, 404)

	do("PUT", "/api/mv/folders", `{"folders":["/etc"]}`, 400)
	do("PUT", "/api/mv/folders", `{}`, 400)
	if got := do("PUT", "/api/mv/folders", string(body), 200); !strings.Contains(got, `"error":"empty"`) {
		t.Fatal(got)
	}
	auto := fmt.Sprintf(`"auto":[{"dir":"%s","videos":2}]`, f.root)
	if got := do("GET", "/api/mv/folders", "", 200); !strings.Contains(got, folder) || !strings.Contains(got, auto) || strings.Contains(got, "covered") {
		t.Fatal(got)
	}
	// 已经会自动找的不用存，告诉网页是哪个。
	both, _ := json.Marshal(map[string][]string{"folders": {f.root, folder}})
	if got := do("PUT", "/api/mv/folders", string(both), 200); !strings.Contains(got, fmt.Sprintf(`"covered":["%s"]`, f.root)) || !strings.Contains(got, `"folders":[{"dir":"`+folder) {
		t.Fatal(got)
	}
	do("PUT", "/api/mv/folders", `{"folders":[]}`, 200)
}

// 原生端的管理接口：管理员设备令牌能用，普通成员 403，字段和网页一致。
func TestMVClientAdminEndpoints(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	ctx := t.Context()
	adminUser, err := f.Store.AdminUser(ctx)
	if err != nil {
		t.Fatal(err)
	}
	const adminToken = "mv-admin-phone"
	adminSum := sha256.Sum256([]byte(adminToken))
	if err := f.Store.CreateClientDevice(ctx, store.ClientDevice{ID: "mv-admin-phone", UserID: adminUser.ID, Platform: store.PlatformPhone}, adminSum[:]); err != nil {
		t.Fatal(err)
	}
	cred, err := clientAdminCredential()
	if err != nil {
		t.Fatal(err)
	}
	family, err := f.Store.CreateMemberWithPolicy(ctx, "mv-family", "家人", cred, store.Switchable)
	if err != nil {
		t.Fatal(err)
	}
	const familyToken = "mv-family-phone"
	familySum := sha256.Sum256([]byte(familyToken))
	if err := f.Store.CreateClientDevice(ctx, store.ClientDevice{ID: "mv-family-phone", UserID: family.ID, Platform: store.PlatformPhone}, familySum[:]); err != nil {
		t.Fatal(err)
	}

	h := f.Handler()
	folder := filepath.Join(t.TempDir(), "MV")
	if err := os.Mkdir(folder, 0o700); err != nil {
		t.Fatal(err)
	}
	body, _ := json.Marshal(map[string][]string{"folders": {folder}})
	member := http.Header{"Authorization": {"Bearer " + familyToken}}
	for _, c := range [][3]string{
		{"PUT", fmt.Sprintf("%s/mv/%d", clientAPI, f.song), fmt.Sprintf(`{"video":%d}`, f.spare)},
		{"GET", clientAPI + "/mv/pool", ""},
		{"GET", clientAPI + "/mv/folders", ""},
		{"PUT", clientAPI + "/mv/folders", string(body)},
	} {
		w := mvCall(h, c[0], c[1], member, c[2])
		if w.Code != http.StatusForbidden || !strings.Contains(squeeze(w), `"error":"forbidden"`) {
			t.Fatalf("成员 %s %s：%d %s", c[0], c[1], w.Code, w.Body)
		}
	}

	admin := http.Header{"Authorization": {"Bearer " + adminToken}}
	do := func(method, path, payload string, want int) string {
		t.Helper()
		w := mvCall(h, method, path, admin, payload)
		if w.Code != want {
			t.Fatalf("%s %s = %d，应是 %d：%s", method, path, w.Code, want, w.Body)
		}
		return squeeze(w)
	}
	if got := do("GET", clientAPI+"/mv/folders", "", 200); !strings.Contains(got, `"folders":[]`) || !strings.Contains(got, fmt.Sprintf(`"auto":[{"dir":"%s","videos":2}]`, f.root)) {
		t.Fatal(got)
	}
	if got := do("GET", clientAPI+"/mv/pool?q=随手", "", 200); !strings.Contains(got, `"total":2`) || !strings.Contains(got, "随手拍") {
		t.Fatal(got)
	}
	if got := do("PUT", fmt.Sprintf("%s/mv/%d", clientAPI, f.song), fmt.Sprintf(`{"video":%d}`, f.spare), 200); !strings.Contains(got, "随手拍") || !strings.Contains(got, `"auto":false`) {
		t.Fatal(got)
	}
	if got := do("PUT", clientAPI+"/mv/folders", string(body), 200); !strings.Contains(got, `"folders":[{"dir":"`+folder+`"`) {
		t.Fatal(got)
	}
	if got := do("GET", clientAPI+"/mv/folders", "", 200); !strings.Contains(got, `"folders":[{"dir":"`+folder+`"`) {
		t.Fatal(got)
	}
}

// 真连接、很短的读写超时：慢慢看不能断；边读边发，不整份进内存。
func TestMVOutlivesTimeouts(t *testing.T) {
	f := newMV(t)
	srv := httptest.NewUnstartedServer(f.Handler())
	srv.Config.ReadTimeout, srv.Config.WriteTimeout = 100*time.Millisecond, 200*time.Millisecond
	srv.Start()
	defer srv.Close()
	defer func(d time.Duration) { mvRecheck = d }(mvRecheck)
	mvRecheck = 50 * time.Millisecond

	for _, d := range f.doors() {
		resp := openMV(t, srv.URL, d, f.song)
		var before, after runtime.MemStats
		runtime.ReadMemStats(&before)
		var got int64
		for range 5 {
			time.Sleep(100 * time.Millisecond)
			n, err := io.CopyN(io.Discard, resp.Body, 1<<20)
			if got += n; err != nil {
				t.Fatal(d.name, "看到一半断了", got, err)
			}
		}
		n, err := io.Copy(io.Discard, resp.Body)
		if got += n; err != nil || got != mvSize {
			t.Fatal(d.name, got, err)
		}
		resp.Body.Close()
		runtime.ReadMemStats(&after)
		if used := after.TotalAlloc - before.TotalAlloc; used > 16<<20 {
			t.Fatal("内存用多了", used)
		}
	}
}

func openMV(t *testing.T, url string, d mvDoor, song int64) *http.Response {
	t.Helper()
	r, _ := http.NewRequest("GET", fmt.Sprintf("%s%s/%d/stream", url, d.base, song), nil)
	r.Header = d.auth.Clone()
	resp, err := http.DefaultClient.Do(r)
	if err != nil || resp.StatusCode != 200 {
		t.Fatal(d.name, resp, err)
	}
	return resp
}

// 退出、踢下线、解除配对以后，新的请求取不到，正在传的也停下。
func TestMVStopsAfterLogout(t *testing.T) {
	f := newMV(t)
	srv := httptest.NewServer(f.Handler())
	defer srv.Close()
	defer func(d time.Duration) { mvRecheck = d }(mvRecheck)
	mvRecheck = 20 * time.Millisecond

	leave := []func(d mvDoor) error{
		func(d mvDoor) error {
			if w := mvCall(f.Handler(), "POST", "/api/logout", d.auth, ""); w.Code >= 300 {
				return fmt.Errorf("退出 %d", w.Code)
			}
			return nil
		},
		func(mvDoor) error { return f.Store.RevokeClientDevice(t.Context(), "phone", time.Now()) },
		func(mvDoor) error { return f.Store.RevokeTV(t.Context(), "screen") },
	}
	for i, d := range f.doors() {
		resp := openMV(t, srv.URL, d, f.song)
		if _, err := io.ReadFull(resp.Body, make([]byte, 10)); err != nil {
			t.Fatal(err)
		}
		if err := leave[i](d); err != nil {
			t.Fatal(d.name, err)
		}
		time.Sleep(50 * time.Millisecond)
		if n, err := io.Copy(io.Discard, resp.Body); err == nil {
			t.Fatal(d.name, "退出以后还传完了", n)
		}
		resp.Body.Close()
		if w := mvCall(f.Handler(), "GET", fmt.Sprintf("%s/%d/stream", d.base, f.song), d.auth, "", "Range", "bytes=0-1"); w.Code != 401 {
			t.Fatal(d.name, w.Code)
		}
	}
}

// 手机令牌失效了，请求里另带的网页登录再有效也不能接着放。
func TestMVKeepsToOneLogin(t *testing.T) {
	f := newMV(t)
	srv := httptest.NewServer(f.Handler())
	defer srv.Close()
	defer func(d time.Duration) { mvRecheck = d }(mvRecheck)
	mvRecheck = 20 * time.Millisecond
	d := f.doors()[1]
	d.auth = d.auth.Clone()
	d.auth.Set("Cookie", sessionCookie+"="+f.member)
	resp := openMV(t, srv.URL, d, f.song)
	defer resp.Body.Close()
	if _, err := io.ReadFull(resp.Body, make([]byte, 10)); err != nil {
		t.Fatal(err)
	}
	if err := f.Store.RevokeClientDevice(t.Context(), "phone", time.Now()); err != nil {
		t.Fatal(err)
	}
	time.Sleep(50 * time.Millisecond)
	if n, err := io.Copy(io.Discard, resp.Body); err == nil {
		t.Fatal("换成另一个登录传完了", n)
	}
}

// 文件在扫描之后没了：说明白，不是 500。
func TestMVFileGone(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	h, d := f.Handler(), f.doors()[0]
	if err := os.Remove(filepath.Join(f.root, "歌手甲 - 远山.mp4")); err != nil {
		t.Fatal(err)
	}
	if w := mvCall(h, "GET", fmt.Sprintf("/api/mv/%d/stream", f.song), d.auth, ""); w.Code != 404 || !bytes.Contains(w.Body.Bytes(), []byte("no_mv")) {
		t.Fatal(w.Code, w.Body)
	}
}

// 很多人开着 MV、有的还暂停着，音箱照样马上取到歌：两边没有共用的名额和锁。
func TestMVDoesNotHoldUpSpeakers(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	f.Stream = stream.New("http://nas", f.root)
	srv := httptest.NewServer(f.Handler())
	defer srv.Close()
	for i := range 30 {
		resp := openMV(t, srv.URL, f.doors()[i%3], f.song)
		defer resp.Body.Close()
	}
	h, err := f.Stream.File("歌手甲 - 远山.mp3", "")
	if err != nil {
		t.Fatal(err)
	}
	client := http.Client{Timeout: 5 * time.Second}
	resp, err := client.Get(srv.URL + h.Path)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if b, err := io.ReadAll(resp.Body); err != nil || string(b) != "demo" {
		t.Fatal(string(b), err)
	}
}

type blockingMVServer struct {
	library.Server
	mu      sync.Mutex
	entered chan struct{}
	release chan struct{}
}

func (*blockingMVServer) Kind() string   { return library.KindNavidrome }
func (*blockingMVServer) Name() string   { return "Navidrome" }
func (*blockingMVServer) Prefix() string { return "nd:" }
func (*blockingMVServer) Linked() bool   { return true }
func (b *blockingMVServer) hold() (entered <-chan struct{}, release func()) {
	b.mu.Lock()
	b.entered = make(chan struct{})
	b.release = make(chan struct{})
	ent, rel := b.entered, b.release
	b.mu.Unlock()
	var once sync.Once
	return ent, func() { once.Do(func() { close(rel) }) }
}
func (b *blockingMVServer) Rows(ctx context.Context, page, _ int) ([]library.Row, int, error) {
	if page > 1 {
		return nil, -1, nil
	}
	b.mu.Lock()
	ent, rel := b.entered, b.release
	b.mu.Unlock()
	if ent != nil {
		select {
		case <-ent:
		default:
			close(ent)
		}
		select {
		case <-rel:
		case <-ctx.Done():
			return nil, 0, ctx.Err()
		}
	}
	return []library.Row{{Track: store.TrackRow{Path: "nd:a", GUID: "a", Title: "云海", Artist: "歌手丙", Format: "flac", Tagged: true, DurationMS: 200000}}}, -1, nil
}

// /api/mv/folders 的 scanning 字段：扫描中为 true，扫完（有视频、无视频）或中止后不再为 true。
func TestMVFoldersScanning(t *testing.T) {
	t.Parallel()
	f := newMV(t)
	srv := &blockingMVServer{}
	f.Library.Servers = []library.Server{srv}
	if err := f.Library.Linked(t.Context(), library.KindNavidrome); err != nil {
		t.Fatal(err)
	}
	runCtx, cancelRun := context.WithCancel(t.Context())
	runDone := make(chan struct{})
	started, releaseStart := srv.hold()
	go func() {
		defer close(runDone)
		f.Library.Run(runCtx)
	}()
	defer func() {
		cancelRun()
		<-runDone
	}()
	select {
	case <-started:
	case <-time.After(3 * time.Second):
		releaseStart()
		t.Fatal("初始扫描未启动")
	}
	releaseStart()

	h := f.Handler()
	admin := http.Header{"Authorization": {"Bearer " + f.admin}}
	type foldersReply struct {
		Folders  []library.MVFolder `json:"folders"`
		Auto     []library.MVFolder `json:"auto"`
		Scanning bool               `json:"scanning"`
	}
	call := func(method string, body string) foldersReply {
		t.Helper()
		w := mvCall(h, method, "/api/mv/folders", admin, body)
		if w.Code != 200 {
			t.Fatalf("%s /api/mv/folders = %d：%s", method, w.Code, w.Body)
		}
		var out foldersReply
		if err := json.Unmarshal(w.Body.Bytes(), &out); err != nil {
			t.Fatal(err, w.Body)
		}
		return out
	}
	waitDone := func() foldersReply {
		t.Helper()
		deadline := time.Now().Add(5 * time.Second)
		for time.Now().Before(deadline) {
			r := call("GET", "")
			if !r.Scanning {
				return r
			}
			time.Sleep(20 * time.Millisecond)
		}
		t.Fatal("等待扫描结束超时")
		return foldersReply{}
	}
	// 等启动后的首次扫描结束。
	waitDone()

	// 1. 添加带视频的文件夹：扫描中 scanning=true，扫完后 scanning=false 且个数和配歌已更新。
	mvDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(mvDir, "歌手丙 - 云海.mp4"), []byte("bad-head"), 0o600); err != nil {
		t.Fatal(err)
	}
	entered, release := srv.hold()
	body, _ := json.Marshal(map[string][]string{"folders": {mvDir}})
	putRes := call("PUT", string(body))
	if !putRes.Scanning {
		release()
		t.Fatalf("保存后应处于扫描中：%+v", putRes)
	}
	select {
	case <-entered:
	case <-time.After(3 * time.Second):
		release()
		t.Fatal("后台扫描未启动")
	}
	if mid := call("GET", ""); !mid.Scanning {
		release()
		t.Fatalf("扫描中 GET 应带 scanning=true：%+v", mid)
	}
	release()
	done := waitDone()
	if len(done.Folders) != 1 || done.Folders[0].Dir != mvDir || done.Folders[0].Videos != 1 {
		t.Fatalf("扫完后视频数不对：%+v", done)
	}
	song := f.Library.Song("云海", "", "").Matches[0].ID
	if w := mvCall(h, "GET", "/api/mv", admin, ""); w.Code != 200 || !strings.Contains(squeeze(w), fmt.Sprint(song)) {
		t.Fatalf("扫完后 /api/mv 应已包含新配上的歌：%d %s", w.Code, w.Body)
	}

	// 2. 换成没有视频的普通目录：扫描中 scanning=true，扫完后 scanning=false 且视频数为 0。
	noVideoDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(noVideoDir, "readme.txt"), []byte("hi"), 0o600); err != nil {
		t.Fatal(err)
	}
	entered, release = srv.hold()
	body, _ = json.Marshal(map[string][]string{"folders": {noVideoDir}})
	if r := call("PUT", string(body)); !r.Scanning {
		release()
		t.Fatalf("更换目录后应处于扫描中：%+v", r)
	}
	<-entered
	release()
	emptyDone := waitDone()
	if len(emptyDone.Folders) != 1 || emptyDone.Folders[0].Videos != 0 || emptyDone.Folders[0].Error != "" {
		t.Fatalf("扫完为空结果不对：%+v", emptyDone)
	}

	// 3. 扫描中途被取消/中止时，不能一直显示 scanning=true。
	entered, release = srv.hold()
	body, _ = json.Marshal(map[string][]string{"folders": {mvDir}})
	_ = call("PUT", string(body))
	<-entered
	cancelRun()
	release()
	<-runDone
	if after := call("GET", ""); after.Scanning {
		t.Fatalf("中止后不应一直 scanning=true：%+v", after)
	}
}
