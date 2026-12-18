package online

import (
	"context"
	"crypto/md5"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// Lx is 洛雪音乐 (LX Music) served by a self-hosted server, spoken to over its Subsonic
// endpoint. One server fronts every platform it knows (酷我, 酷狗, QQ, 网易云, 咪咕, 汽水) and
// resolves through the sources its owner added, so songs the platforms keep for members can
// still come back in full. Trial clips are refused like anywhere else.
type Lx struct {
	BaseURL  string // the Subsonic endpoint, e.g. http://192.168.1.10:9527/rest
	User     string
	Password string
	Client   *http.Client

	// 洛雪对同一个词连问几次会自己限流，回 0 首；同一句话在点歌时又常问两三遍（模型的说法、
	// 原话、第二次搜索）。刚刚答过的词就照上次的答案给，别再问它一遍。
	mu   sync.Mutex
	seen map[string]lxSeen
}

// lxSeen is one word's last answer, kept for lxRemember.
type lxSeen struct {
	cands []Candidate
	at    time.Time
}

// lxRemember is how long an answer is reused instead of asking the server again.
const lxRemember = 3 * time.Minute

// Name implements Source.
func (*Lx) Name() string { return "lx" }

// SearchBudget implements SlowSource. 一次搜索要由服务器转给几个上游平台去问，最慢的那个常要八到
// 十几秒才回话；照公网那样两秒就放弃，每次冷搜索都会判成没答上来，点歌只能交回小爱。
func (*Lx) SearchBudget() time.Duration { return 15 * time.Second }

// HTTP implements HTTPClient: the server is usually on the same network, at a private address,
// and redirects to a platform's own address when its cache is cold.
func (l *Lx) HTTP() *http.Client { return l.Client }

// lxFormat is asked of the server for every stream. It does not transcode: what comes back is
// the platform's own file, and the platforms do not follow their own listings — a 酷我 song
// listed as MP3 arrives as an encrypted .mflac, a 酷狗 one as an MP3 under another name. Only
// what the speaker makes of it tells whether the song plays.
const lxFormat = "mp3"

// lxMaxBody bounds one answer: the server may send lyrics and covers along with songs.
const lxMaxBody = 8 << 20

// lxPlatforms are the platforms the server can search, best first, each with its own prefix in a
// Subsonic
// query. Asking one platform at a time is what makes the first answer arrive sooner: one search
// over all of them only comes back once every platform has answered.
var lxPlatforms = []string{"kw", "kg", "tx", "wy", "mg", "qs"}

// lxNames are what people call them.
var lxNames = map[string]string{
	"kw": "酷我", "kg": "酷狗", "tx": "QQ音乐", "wy": "网易云", "mg": "咪咕", "qs": "汽水",
}

// LxName is what a platform is called in the page.
func LxName(p string) string {
	if n, ok := lxNames[p]; ok {
		return n
	}
	return p
}

// lxPlatformOf reads the platform out of an id: "kw_123" is 酷我.
func lxPlatformOf(id string) string {
	p, _, _ := strings.Cut(id, "_")
	if _, ok := lxNames[p]; ok {
		return p
	}
	return ""
}

// auth adds the Subsonic credentials as a salted token, never the password. The stream address
// is handed to the speaker, written to logs and kept with a takeover run, so what it carries is
// what anyone reading those can use; a token costs nothing and can be neither replayed nor read
// back into the password.
func (l *Lx) auth(v url.Values) url.Values {
	if v == nil {
		v = url.Values{}
	}
	salt := l.newSalt()
	sum := md5.Sum([]byte(l.Password + salt))
	v.Set("u", l.User)
	v.Set("s", salt)
	v.Set("t", hex.EncodeToString(sum[:]))
	v.Set("v", "1.16.1")
	v.Set("c", "trackferry")
	v.Set("f", "json")
	return v
}

// newSalt is a new salt for one request. Each address is its own, so an address that leaks is
// worth nothing a moment later.
func (l *Lx) newSalt() string {
	var b [12]byte
	if _, err := rand.Read(b[:]); err != nil {
		// A salt that never varies is still better than sending the password.
		return fmt.Sprintf("%d", time.Now().UnixNano())
	}
	return hex.EncodeToString(b[:])
}

func (l *Lx) get(ctx context.Context, method string, v url.Values, out any) error {
	q := l.auth(v).Encode()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimSuffix(l.BaseURL, "/rest")+"/rest/"+method+"?"+q, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", userAgent)
	resp, err := l.Client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return httpError(resp.StatusCode)
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, lxMaxBody))
	if err != nil {
		return err
	}
	// Subsonic wraps every answer in "subsonic-response".
	var r struct {
		Response json.RawMessage `json:"subsonic-response"`
	}
	if err := json.Unmarshal(b, &r); err != nil || len(r.Response) == 0 {
		return errors.New("返回的内容读不懂")
	}
	if err := json.Unmarshal(r.Response, out); err != nil {
		return errors.New("返回的内容读不懂")
	}
	return nil
}

// Search implements Source. Every platform is asked at once, so none holds the others up, but
// the answers are kept in a fixed order of preference rather than whoever replies first: the
// platforms are asked best-first, and a fast platform with a cover or a live cut no longer wins
// over the original another platform has.
// lxAnswer is one platform's reply, in whatever order the platforms have it.
type lxAnswer struct {
	cands []Candidate
	err   error
}

func (l *Lx) Search(ctx context.Context, q string) ([]Candidate, error) {
	q = strings.Join(strings.Fields(q), " ")
	if c, ok := l.remembered(q); ok {
		return c, nil
	}
	out, err := l.searchAll(ctx, q)
	if len(out) == 0 && err == nil {
		// 洛雪对刚问过的词偶尔回 0 首（它自己限流）。歇一下再问一遍，别让人把歌名重说一次。
		select {
		case <-ctx.Done():
		case <-time.After(400 * time.Millisecond):
			out, err = l.searchAll(ctx, q)
		}
	}
	if len(out) > 0 {
		l.remember(q, out)
		return out, nil
	}
	return out, err
}

// remembered answers a word asked again a moment ago, instead of asking the server a second time.
func (l *Lx) remembered(q string) ([]Candidate, bool) {
	l.mu.Lock()
	defer l.mu.Unlock()
	s, ok := l.seen[strings.ToLower(q)]
	if !ok || time.Since(s.at) > lxRemember {
		return nil, false
	}
	return s.cands, true
}

// remember keeps one word's answer for a while.
func (l *Lx) remember(q string, c []Candidate) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.seen == nil {
		l.seen = map[string]lxSeen{}
	}
	for k, v := range l.seen {
		if time.Since(v.at) > lxRemember {
			delete(l.seen, k)
		}
	}
	l.seen[strings.ToLower(q)] = lxSeen{cands: c, at: time.Now()}
}

// searchAll asks every platform at once.
func (l *Lx) searchAll(ctx context.Context, q string) ([]Candidate, error) {
	cctx, cancel := context.WithCancel(ctx)
	defer cancel()
	ch := make(chan lxAnswer, len(lxPlatforms))
	for _, p := range lxPlatforms {
		go func(p string) {
			c, e := l.searchOne(cctx, p+":"+q)
			ch <- lxAnswer{c, e}
		}(p)
	}
	var out []Candidate
	var firstErr error
	for i := 0; i < len(lxPlatforms); i++ {
		select {
		case <-ctx.Done():
			// 时间到了：已经答上来的歌照样交出去，别让点歌白等。
			if len(out) > 0 {
				return out, nil
			}
			if firstErr != nil {
				return nil, firstErr
			}
			return nil, ctx.Err()
		case a := <-ch:
			if a.err != nil {
				if firstErr == nil {
					firstErr = a.err
				}
				continue
			}
			out = append(out, a.cands...)
			// 有人已经报出对得上的歌就不用再等别的平台：慢的那个平台让整次搜索多等好几秒。
			for _, c := range a.cands {
				if lxDecisive(c, q) {
					return out, nil
				}
			}
		}
	}
	if len(out) == 0 && firstErr != nil {
		return nil, firstErr
	}
	return out, nil
}

// lxDecisive 说这首歌就是问的那首：歌名和歌手都在问的话里。命中它，剩下的平台不必再等。
func lxDecisive(c Candidate, q string) bool {
	fold := func(s string) string {
		s = strings.ToLower(s)
		return strings.NewReplacer(" ", "", "　", "", "《", "", "》", "", "（", "", "）", "", "(", "", ")", "").Replace(s)
	}
	qq, title, artist := fold(q), fold(c.Title), fold(c.Artist)
	if title == "" || artist == "" || len([]rune(title)) < 2 {
		return false
	}
	return strings.Contains(qq, title) && strings.Contains(qq, artist)
}

// searchOne asks the server for one platform's songs.
func (l *Lx) searchOne(ctx context.Context, query string) ([]Candidate, error) {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
		Songs struct {
			Song []lxSong `json:"song"`
		} `json:"searchResult3"`
	}
	v := url.Values{"query": {query}, "songCount": {"15"}, "songOffset": {"0"}, "artistCount": {"0"}, "albumCount": {"0"}}
	if err := l.get(ctx, "search3", v, &r); err != nil {
		return nil, err
	}
	if r.Status != "ok" {
		if r.Error.Message != "" {
			return nil, lxError(r.Error.Message)
		}
		return nil, errors.New("搜索失败")
	}
	var out []Candidate
	for _, s := range r.Songs.Song {
		if s.ID == "" || s.IsLocal {
			continue // the library layer plays those, and plays them from disk
		}
		out = append(out, l.lxCandidate(s))
	}
	return out, nil
}

// lxSong is one song as the server answers with it.
type lxSong struct {
	ID       string `json:"id"`
	Title    string `json:"title"`
	Artist   string `json:"artist"`
	Album    string `json:"album"`
	Duration int    `json:"duration"` // seconds
	IsLocal  bool   `json:"isLocal"`
	Suffix   string `json:"suffix"`
}

// lxCandidate turns one song of the server into a candidate of the online layer.
func (l *Lx) lxCandidate(s lxSong) Candidate {
	d := time.Duration(s.Duration) * time.Second
	return Candidate{Source: "lx", ID: s.ID, Title: s.Title, Artist: s.Artist, Album: s.Album,
		Duration: d, DurationMS: d.Milliseconds(), Note: lxNote(s.ID, s.Suffix)}
}

// SearchAlbums implements AlbumSource: the server keeps an album list of its own, which is the
// only way to reach an album asked for by name — its search matches song titles, so "歌手 专辑"
// finds songs only when a song happens to be named like the album.
func (l *Lx) SearchAlbums(ctx context.Context, q string) ([]Album, error) {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
		Result struct {
			Album []struct {
				ID        string `json:"id"`
				Name      string `json:"name"`
				Title     string `json:"title"`
				Artist    string `json:"artist"`
				SongCount int    `json:"songCount"`
				Cover     string `json:"coverArt"`
			} `json:"album"`
		} `json:"searchResult3"`
	}
	v := url.Values{"query": {strings.Join(strings.Fields(q), " ")}, "songCount": {"0"}, "artistCount": {"0"}, "albumCount": {"10"}}
	if err := l.get(ctx, "search3", v, &r); err != nil {
		return nil, err
	}
	if r.Status != "ok" {
		if r.Error.Message != "" {
			return nil, lxError(r.Error.Message)
		}
		return nil, errors.New("搜索专辑失败")
	}
	var out []Album
	for _, a := range r.Result.Album {
		name := a.Name
		if name == "" {
			name = a.Title
		}
		if a.ID == "" || name == "" {
			continue
		}
		source := ""
		if rest, ok := strings.CutPrefix(a.ID, "alb_"); ok {
			source = lxPlatformOf(rest)
		}
		out = append(out, Album{Source: "lx", ID: a.ID, Name: name, Artist: a.Artist, Songs: a.SongCount, Cover: a.Cover, Platform: source})
	}
	return out, nil
}

// ArtistAlbums implements ArtistAlbumsSource: the server lists a singer's albums once its
// search has named the singer, so "歌手 专辑" can reach a whole album the phrase does not name.
func (l *Lx) ArtistAlbums(ctx context.Context, artist string) ([]Album, error) {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
		Result struct {
			Artist []struct {
				ID         string `json:"id"`
				Name       string `json:"name"`
				Title      string `json:"title"`
				AlbumCount int    `json:"albumCount"`
			} `json:"artist"`
		} `json:"searchResult3"`
	}
	v := url.Values{"query": {artist}, "songCount": {"0"}, "albumCount": {"0"}, "artistCount": {"6"}}
	if err := l.get(ctx, "search3", v, &r); err != nil {
		return nil, err
	}
	if r.Status != "ok" {
		if r.Error.Message != "" {
			return nil, lxError(r.Error.Message)
		}
		return nil, errors.New("搜索歌手失败")
	}
	var out []Album
	for _, a := range r.Result.Artist {
		name := a.Name
		if name == "" {
			name = a.Title
		}
		// 只要这位歌手本人：搜出来的还有"林俊杰u"这类别人的帐号。
		if a.ID == "" || a.AlbumCount == 0 || name != artist {
			continue
		}
		var g struct {
			Status string `json:"status"`
			Album  struct {
				Album []struct {
					ID        string `json:"id"`
					Name      string `json:"name"`
					Title     string `json:"title"`
					Artist    string `json:"artist"`
					SongCount int    `json:"songCount"`
					Cover     string `json:"coverArt"`
				} `json:"album"`
			} `json:"artist"`
		}
		if err := l.get(ctx, "getArtist", url.Values{"id": {a.ID}}, &g); err != nil {
			continue
		}
		for _, al := range g.Album.Album {
			an := al.Name
			if an == "" {
				an = al.Title
			}
			if al.ID == "" || an == "" {
				continue
			}
			source := ""
			if rest, ok := strings.CutPrefix(al.ID, "alb_"); ok {
				source = lxPlatformOf(rest)
			}
			out = append(out, Album{Source: "lx", ID: al.ID, Name: an, Artist: al.Artist, Songs: al.SongCount, Cover: al.Cover, Platform: source})
		}
	}
	return out, nil
}

// AlbumSongs implements AlbumSource: the album as the server lists it, in its own order.
func (l *Lx) AlbumSongs(ctx context.Context, a Album) ([]Candidate, error) {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
		Album struct {
			Name  string   `json:"name"`
			Songs []lxSong `json:"song"`
		} `json:"album"`
	}
	v := url.Values{"id": {a.ID}}
	if err := l.get(ctx, "getAlbum", v, &r); err != nil {
		return nil, err
	}
	if r.Status != "ok" {
		if r.Error.Message != "" {
			return nil, lxError(r.Error.Message)
		}
		return nil, errors.New("读专辑失败")
	}
	out := make([]Candidate, 0, len(r.Album.Songs))
	for _, s := range r.Album.Songs {
		if s.ID == "" || s.IsLocal {
			continue
		}
		c := l.lxCandidate(s)
		if c.Album == "" {
			c.Album = a.Name
		}
		out = append(out, c)
	}
	return out, nil
}

// lxNote is what a song of the server came from, for the page: "酷我 · flac".
func lxNote(id, suffix string) string {
	p := LxName(lxPlatformOf(id))
	if suffix != "" {
		if p != "" {
			return p + " · " + strings.ToUpper(suffix)
		}
		return strings.ToUpper(suffix)
	}
	return p
}

// Resolve implements Source. The address points back at the server, which talks to its own
// sources when the speaker fetches it. The first rate follows the chosen quality (standard
// starts at the small rate); Trust then walks the fallback ladder when that bytes are not audio.
func (l *Lx) Resolve(ctx context.Context, c Candidate) (string, error) {
	rate := ""
	if rates := lxRates(QualityOf(ctx)); len(rates) > 0 {
		rate = rates[0]
	}
	return l.ResolveAt(ctx, c, rate)
}

// ResolveAt is Resolve for a given most bit rate; an empty one asks for the platform's own
// quality, which is the best form of the song. That is the one to try first: the platforms
// break different songs at different rates, so no single rate is always right (a 酷我 song may
// be no audio as flac and fine at 320k, one on 网易云 the other way round).
func (l *Lx) ResolveAt(ctx context.Context, c Candidate, maxBitRate string) (string, error) {
	v := l.auth(url.Values{"id": {c.ID}, "format": {lxFormat}})
	if maxBitRate != "" {
		v.Set("maxBitRate", maxBitRate)
	}
	return strings.TrimSuffix(l.BaseURL, "/rest") + "/rest/stream?" + v.Encode(), nil
}

// Check asks the server who we are, so a wrong password is told apart from a wrong address.
func (l *Lx) Check(ctx context.Context) error {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
	}
	if err := l.get(ctx, "ping", nil, &r); err != nil {
		return fmt.Errorf("连不上 %s：%w", l.BaseURL, err)
	}
	if r.Status != "ok" {
		return lxError(r.Error.Message)
	}
	// ping needs no login on every build: a search proves the account and the sources too.
	if _, err := l.Search(ctx, "晴天"); err != nil {
		return err
	}
	return nil
}

// lxError turns an answer from the server into something a person can act on.
func lxError(msg string) error {
	low := strings.ToLower(msg)
	switch {
	case strings.Contains(low, "username or password"), strings.Contains(msg, "密码"), strings.Contains(msg, "账号"):
		return errors.New("洛雪不认这个账号或密码")
	}
	return errors.New(msg)
}

// LxHosts is the host a server address points at, so its client may reach it.
func LxHosts(base string) []string {
	u, err := url.Parse(base)
	if err != nil || u.Hostname() == "" {
		return nil
	}
	return []string{u.Hostname()}
}

// LxHostPort is the normalized host:port (defaulting the scheme port) of a server base URL,
// which is what AllowServer and the SSRF guard key on.
func LxHostPort(base string) string {
	u, err := url.Parse(base)
	if err != nil || u.Hostname() == "" {
		return ""
	}
	return HostPort(u)
}

// Cover fetches a song's picture from the server, which keeps one for every online song.
func (l *Lx) Cover(ctx context.Context, id, size string) (*http.Response, error) {
	v := l.auth(url.Values{"id": {id}, "size": {size}})
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, strings.TrimSuffix(l.BaseURL, "/rest")+"/rest/getCoverArt?"+v.Encode(), nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", userAgent)
	resp, err := l.Client.Do(req)
	if err != nil {
		return nil, err
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		return nil, httpError(resp.StatusCode)
	}
	return resp, nil
}

// Lyrics implements Lyricist: the words of a song a search showed, with time stamps.
func (l *Lx) Lyrics(ctx context.Context, c Candidate) (string, error) {
	return l.lyricsOf(ctx, c.ID)
}

// lyricsOf fetches a song's words by its platform id ("kw_12").
func (l *Lx) lyricsOf(ctx context.Context, id string) (string, error) {
	var r struct {
		Status string `json:"status"`
		Error  struct {
			Message string `json:"message"`
		} `json:"error"`
		Lyrics struct {
			Value string `json:"value"`
		} `json:"lyrics"`
	}
	if err := l.get(ctx, "getLyricsBySongId", url.Values{"id": {id}}, &r); err != nil {
		return "", err
	}
	if r.Status != "ok" || strings.TrimSpace(r.Lyrics.Value) == "" {
		return "", ErrNoLyrics
	}
	return strings.TrimSpace(r.Lyrics.Value), nil
}

// IsOnlineID reports whether a cover id names an online song ("kw_12") rather than a library one.
func IsOnlineID(id string) bool { return lxPlatformOf(id) != "" }

// PlatformOf is the platform code an online id belongs to ("kw" for "kw_12").
func PlatformOf(id string) string { return lxPlatformOf(id) }

// LxFile is where a server set in the page is kept: the address and the account, so it
// survives a restart.
type LxFile struct {
	URL      string `json:"url"`
	User     string `json:"user"`
	Password string `json:"password"`
}

// LoadLx reads a saved server; a missing file is not an error.
func LoadLx(path string) (LxFile, bool) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return LxFile{}, false
	}
	var f LxFile
	if json.Unmarshal(raw, &f) != nil || f.URL == "" {
		return LxFile{}, false
	}
	return f, true
}

// SaveLx writes the server for the next start.
func SaveLx(path string, f LxFile) error {
	raw, err := json.MarshalIndent(f, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err = os.WriteFile(tmp, raw, 0o600); err == nil {
		err = os.Rename(tmp, path)
	}
	return err
}

// RemoveLx forgets a saved server.
func RemoveLx(path string) error {
	if err := os.Remove(path); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}
