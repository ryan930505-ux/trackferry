package takeover

// 定制：推送音乐时按歌名/歌手匹配小米曲库 audio_id，并让接管守护的“期望 audio_id”
// 与最近一次实际下发保持一致。详见 internal/xiaomi/musicid_custom.go。
//
// 本文件只做接线与状态记录，不改变选歌、队列和结束判定；匹配不到时一切沿用原 audio_id。

import (
	"context"
	"strings"
	"sync"

	"trackferry/internal/store"
	"trackferry/internal/xiaomi"
)

// MusicIDResolver 由 xiaomi.Manager 实现：返回小米曲库匹配到的真实 audio_id，失败为 ""。
type MusicIDResolver interface {
	ResolveMusicAudioID(ctx context.Context, deviceID, title, artist string) string
}

type musicMetaKey struct{}

type musicMeta struct {
	title  string
	artist string
}

// withMusicMeta 把本次推送对应的曲目挂到 ctx 上；只有真正的音乐推送入口会挂，
// TTS、插话、提示音等路径不挂，因此不会为它们去搜索曲库 ID。
func withMusicMeta(ctx context.Context, song *store.Song) context.Context {
	if song == nil || strings.TrimSpace(song.Title) == "" {
		return ctx
	}
	ctx = context.WithValue(ctx, musicMetaKey{}, musicMeta{title: song.Title, artist: song.Artist})
	// 同时把时长带给小米推送报文（duration_in_ms），封面因需鉴权且小米云端无法访问内网，暂不下发。
	return xiaomi.WithPushMeta(ctx, xiaomi.PushMeta{
		Title:      song.Title,
		Artist:     song.Artist,
		DurationMS: song.DurationMS,
	})
}

func musicMetaFromCtx(ctx context.Context) (title, artist string) {
	if ctx == nil {
		return "", ""
	}
	m, _ := ctx.Value(musicMetaKey{}).(musicMeta)
	return m.title, m.artist
}

// audioIDMemory 记录每台音箱最近一次实际下发的 audio_id。
// 守护判断“音箱是否在放别的”时必须以它为准：音乐推送可能使用按曲匹配的动态 ID，
// 而不是请求里那个固定的封面/占位 ID。
type audioIDMemory struct {
	mu   sync.Mutex
	sent map[string]string
}

func (m *audioIDMemory) note(deviceID, audioID string) {
	if deviceID == "" {
		return
	}
	audioID = xiaomi.EffectiveAudioID(audioID)
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.sent == nil {
		m.sent = map[string]string{}
	}
	m.sent[deviceID] = audioID
}

func (m *audioIDMemory) last(deviceID string) string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.sent[deviceID]
}

// resolvePushAudioID 在走 player_play_music 且本次是带曲目信息的音乐推送时，
// 尝试把 audio_id 换成小米曲库 ID；其余情况（url 接口、TTS、无曲目、匹配失败）原样返回。
func (e *Engine) resolvePushAudioID(ctx context.Context, deviceID, playAPI, audioID string) string {
	if e == nil || e.MusicIDs == nil || !xiaomi.UsesMusicAPIFor(playAPI) {
		return audioID
	}
	title, artist := musicMetaFromCtx(ctx)
	if strings.TrimSpace(title) == "" {
		return audioID
	}
	if rid := strings.TrimSpace(e.MusicIDs.ResolveMusicAudioID(ctx, deviceID, title, artist)); rid != "" {
		return rid
	}
	return audioID
}

func (e *Engine) noteAudioID(deviceID, audioID string) {
	if e == nil {
		return
	}
	e.audioIDs.note(deviceID, audioID)
}

// ExpectedAudioID 返回守护比对应使用的 audio_id：优先最近实际下发值，否则回退请求配置。
func (e *Engine) ExpectedAudioID(deviceID, fallback string) string {
	if e != nil {
		if id := e.audioIDs.last(deviceID); id != "" {
			return id
		}
	}
	return xiaomi.EffectiveAudioID(fallback)
}
