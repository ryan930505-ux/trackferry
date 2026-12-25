package xiaomi

// 定制：让小爱/小米官方 App 在播放 TrackFerry 推送的在线音频时也能显示真实曲目。
//
// 背景：player_get_play_status 只回传 audio_id/进度，不回歌名；而直推 URL 时使用的固定
// 占位 audio_id 在小米曲库里查不到，官方 App 只能显示“音频 未知 / 0:00”。
// 这里在真正走 player_play_music 之前，按“歌名 + 歌手”去小米 /music/search 匹配曲库
// 里的真实 audio_id（与 xiaomusic 的做法一致）。任何失败、超时、匹配不到都返回空串，
// 由调用方回退到原来的封面/占位 audio_id，绝不影响起播与接管守护。

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
	"unicode"
)

// MusicSong 是小米曲库搜索结果中用于匹配的最小字段集。
type MusicSong struct {
	AudioID string
	Name    string
	Artist  string
}

const (
	musicIDPositiveTTL = 12 * time.Hour
	musicIDNegativeTTL = 3 * time.Minute
	musicSearchTimeout = 2500 * time.Millisecond
	musicSearchCount   = "10"
)

type musicIDCacheEntry struct {
	id string
	at time.Time
}

// musicIDCache 为进程内缓存：同一首歌（歌名+首位歌手）短时间内不重复请求小米。
// 正结果缓存较久，负结果只缓存几分钟，避免小米接口偶发异常时长时间无法恢复。
var musicIDCache = struct {
	sync.Mutex
	pos map[string]musicIDCacheEntry
	neg map[string]time.Time
}{
	pos: map[string]musicIDCacheEntry{},
	neg: map[string]time.Time{},
}

func musicIDCacheKey(title, artist string) string {
	return normMusicName(title) + "|" + normMusicArtist(artist)
}

func cachedMusicID(key string) (string, bool) {
	musicIDCache.Lock()
	defer musicIDCache.Unlock()
	if e, ok := musicIDCache.pos[key]; ok && time.Since(e.at) < musicIDPositiveTTL {
		return e.id, true
	}
	if at, ok := musicIDCache.neg[key]; ok && time.Since(at) < musicIDNegativeTTL {
		return "", true // 明确缓存过“无匹配/失败”，调用方按空结果快速回退
	}
	return "", false
}

func storeMusicID(key, id string) {
	musicIDCache.Lock()
	defer musicIDCache.Unlock()
	now := time.Now()
	if id == "" {
		musicIDCache.neg[key] = now
		delete(musicIDCache.pos, key)
		return
	}
	musicIDCache.pos[key] = musicIDCacheEntry{id: id, at: now}
	delete(musicIDCache.neg, key)
}

// ResolveMusicAudioID 返回与歌名/歌手匹配的小米曲库 audio_id；不可用时返回 ""。
// deviceID 仅用于生成与音箱一致的 User-Agent，会话仍是账号级的。
func (m *Manager) ResolveMusicAudioID(ctx context.Context, deviceID, title, artist string) string {
	title = strings.TrimSpace(title)
	if title == "" || m == nil {
		return ""
	}
	key := musicIDCacheKey(title, artist)
	if id, ok := cachedMusicID(key); ok {
		return id
	}

	query := buildMusicSearchQuery(title, artist)
	searchCtx, cancel := context.WithTimeout(ctx, musicSearchTimeout)
	defer cancel()

	var songs []MusicSong
	err := m.withSession(searchCtx, func(s Session) error {
		var e error
		songs, e = m.client.MusicSearch(searchCtx, s, deviceID, query)
		return e
	})
	if err != nil {
		// 不缓存网络/鉴权类错误太久，便于下一首或重试时恢复；这里按负结果短缓存。
		storeMusicID(key, "")
		if m.log != nil {
			m.log.Warn("小米曲目ID　搜索失败，回退默认 audio_id", "歌名", title, "原因", describeMusicErr(err))
		}
		return ""
	}

	id := PickMusicID(songs, title, artist)
	storeMusicID(key, id)
	if m.log != nil {
		if id != "" {
			m.log.Info("小米曲目ID　已匹配", "歌名", title, "歌手", artist, "audio_id", id)
		} else {
			m.log.Info("小米曲目ID　未匹配到精确歌曲，沿用默认 audio_id", "歌名", title, "歌手", artist, "候选", len(songs))
		}
	}
	return id
}

func describeMusicErr(err error) string {
	if err == nil {
		return ""
	}
	return err.Error()
}

// buildMusicSearchQuery 组合搜索词：歌名为主，歌手取第一位用于消歧。
func buildMusicSearchQuery(title, artist string) string {
	q := strings.TrimSpace(title)
	if a := firstMusicArtist(artist); a != "" {
		q += " " + a
	}
	return q
}

// MusicSearch 调用 Mina 的 /music/search（与 /remote/ubus 同源、同 Cookie 鉴权）。
func (c *Client) MusicSearch(ctx context.Context, s Session, deviceID, query string) ([]MusicSong, error) {
	form := url.Values{}
	form.Set("query", query)
	form.Set("queryType", "1")
	form.Set("offset", "0")
	form.Set("count", musicSearchCount)
	form.Set("timestamp", fmt.Sprintf("%d", time.Now().UnixMicro()))
	form.Set("requestId", "app_ios_"+NewDeviceID()[:30])

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, c.ep.Mina+"/music/search", strings.NewReader(form.Encode()))
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", userAgent(deviceID))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Cookie", "userId="+s.UserID+"; serviceToken="+s.ServiceToken)

	resp, err := c.http.Do(req)
	if err != nil {
		return nil, errf(KindNetwork, "music search: %v", err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil, errf(KindNetwork, "music search read: %v", err)
	}
	if resp.StatusCode == http.StatusUnauthorized {
		return nil, ErrUnauthorized
	}
	if resp.StatusCode >= 400 {
		return nil, errf(KindUpstream, "music search HTTP %d", resp.StatusCode)
	}

	var out struct {
		Code    int    `json:"code"`
		Message string `json:"message"`
		Data    struct {
			SongList []musicSearchItem `json:"songList"`
		} `json:"data"`
	}
	dec := json.NewDecoder(strings.NewReader(string(body)))
	dec.UseNumber()
	if err := dec.Decode(&out); err != nil {
		return nil, errf(KindProtocol, "music search unreadable reply")
	}
	songs := make([]MusicSong, 0, len(out.Data.SongList))
	for _, it := range out.Data.SongList {
		id := strings.TrimSpace(it.AudioID.String())
		if id == "" || id == "0" {
			continue
		}
		artist := strings.TrimSpace(it.Artist.Name)
		if artist == "" && len(it.Artists) > 0 {
			artist = strings.TrimSpace(it.Artists[0].Name)
		}
		songs = append(songs, MusicSong{
			AudioID: id,
			Name:    strings.TrimSpace(it.Name),
			Artist:  artist,
		})
	}
	return songs, nil
}

type musicSearchItem struct {
	AudioID json.Number `json:"audioID"`
	Name    string      `json:"name"`
	Artist  struct {
		Name string `json:"name"`
	} `json:"artist"`
	Artists []struct {
		Name string `json:"name"`
	} `json:"artists"`
}

// PickMusicID 在搜索结果中挑选最匹配的 audio_id。
// 只在“归一化后歌名相同”的候选里选择：歌手匹配者优先，否则取第一个歌名精确项；
// 没有歌名精确项时返回空串（不拿不相关的第一首硬凑，避免官方 App 显示错误曲目）。
func PickMusicID(songs []MusicSong, title, artist string) string {
	wantTitle := normMusicName(title)
	if wantTitle == "" {
		return ""
	}
	wantArtist := normMusicArtist(artist)

	var exact []MusicSong
	for _, so := range songs {
		if normMusicName(so.Name) != wantTitle || strings.TrimSpace(so.AudioID) == "" {
			continue
		}
		exact = append(exact, so)
	}
	if len(exact) == 0 {
		return ""
	}
	if wantArtist != "" {
		for _, so := range exact {
			got := normMusicArtist(so.Artist)
			if got == "" {
				continue
			}
			if strings.Contains(got, wantArtist) || strings.Contains(wantArtist, got) {
				return so.AudioID
			}
		}
	}
	return exact[0].AudioID
}

// firstMusicArtist 取多歌手字符串中的第一位。
func firstMusicArtist(artist string) string {
	for _, sep := range []string{";", "；", ",", "，", "&", "、", "/", "|"} {
		artist = strings.ReplaceAll(artist, sep, "|")
	}
	if i := strings.Index(artist, "|"); i >= 0 {
		artist = artist[:i]
	}
	return strings.TrimSpace(artist)
}

// normMusicArtist 归一化歌手名（取第一位、去空白标点、转小写）。
func normMusicArtist(artist string) string {
	return compactMusicRunes(firstMusicArtist(artist))
}

// normMusicName 归一化歌名：转小写、删除括号内版本标注（Live/伴奏/Bonus 等）与标点空白，
// 只保留中文、字母、数字，提高“同一首歌不同版本后缀”的命中率。
func normMusicName(name string) string {
	s := strings.ToLower(strings.TrimSpace(name))
	pairs := [][2]string{
		{"(", ")"}, {"（", "）"}, {"[", "]"}, {"【", "】"}, {"{", "}"},
	}
	for _, p := range pairs {
		for {
			i := strings.Index(s, p[0])
			j := strings.Index(s, p[1])
			if i < 0 || j <= i {
				break
			}
			s = s[:i] + " " + s[j+len(p[1]):]
		}
	}
	return compactMusicRunes(s)
}

func compactMusicRunes(s string) string {
	var b strings.Builder
	for _, r := range s {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			b.WriteRune(r)
		}
	}
	return b.String()
}
