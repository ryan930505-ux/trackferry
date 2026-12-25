package xiaomi

// 定制：音乐主推送时，把曲目展示信息与时长随 ctx 带到 player_play_music 报文。
//
// 小米 AudioItemV1 的 stream.duration_in_ms 在官方协议里是必填项；第三方取流地址
// 只放 url 时，部分固件/小米音箱 App 会显示 0:00 与“未知”。这里仅在真正的音乐推送
// （takeover 挂了 PushMeta）上补字段；TTS、提示音、插话等不带 meta，报文保持原样。

import (
	"context"
	"strings"
)

type pushMetaKey struct{}

// PushMeta 是一次音乐推送可随音频项下发的展示/时长信息。
type PushMeta struct {
	Title      string
	Artist     string
	DurationMS int64
}

// WithPushMeta 把本次音乐推送的元数据挂到 ctx；空值不挂，避免污染非音乐路径。
func WithPushMeta(ctx context.Context, m PushMeta) context.Context {
	if ctx == nil {
		ctx = context.Background()
	}
	if strings.TrimSpace(m.Title) == "" && strings.TrimSpace(m.Artist) == "" && m.DurationMS <= 0 {
		return ctx
	}
	return context.WithValue(ctx, pushMetaKey{}, m)
}

// PushMetaFromCtx 返回音乐推送元数据（仅内部组装报文使用）。
func PushMetaFromCtx(ctx context.Context) (PushMeta, bool) {
	if ctx == nil {
		return PushMeta{}, false
	}
	m, ok := ctx.Value(pushMetaKey{}).(PushMeta)
	return m, ok
}

// pushDisplayText 生成 AudioItemV1.text：歌名 - 歌手。
func pushDisplayText(m PushMeta) string {
	title := strings.TrimSpace(m.Title)
	if title == "" {
		return ""
	}
	artist := strings.TrimSpace(m.Artist)
	if artist == "" {
		return title
	}
	return title + " - " + artist
}

// musicItem 组装 player_play_music 的单个 audio_item。带音乐元数据时补齐官方
// Stream 必填字段与展示文本；没有元数据（TTS/提示音）时保持最小结构不变。
func musicItem(ctx context.Context, audioID, audioURL string) map[string]any {
	stream := map[string]any{"url": audioURL}
	item := map[string]any{
		"item_id": map[string]any{
			"audio_id": audioID,
			"cp": map[string]any{
				"album_id":      "-1",
				"episode_index": 0,
				"id":            musicCPID,
				"name":          "xiaowei",
			},
		},
		"stream": stream,
	}
	if meta, ok := PushMetaFromCtx(ctx); ok {
		stream["authentication"] = false
		stream["offset_in_ms"] = 0
		stream["duration_in_ms"] = meta.DurationMS
		if text := pushDisplayText(meta); text != "" {
			item["text"] = text
		}
	}
	return item
}
