package takeover

import (
	"context"
	"testing"

	"trackferry/internal/store"
	"trackferry/internal/xiaomi"
)

type fakeMusicIDs struct {
	gotTitle  string
	gotArtist string
	calls     int
	returnID  string
}

func (f *fakeMusicIDs) ResolveMusicAudioID(_ context.Context, _, title, artist string) string {
	f.calls++
	f.gotTitle, f.gotArtist = title, artist
	return f.returnID
}

func TestWithMusicMeta(t *testing.T) {
	if ctx := withMusicMeta(context.Background(), nil); ctx == context.Background() {
		// nil song 应原样返回（无法用 == 比较父 ctx 之外的值时，至少不应带值）。
		if title, _ := musicMetaFromCtx(ctx); title != "" {
			t.Fatal("nil song 不应写入 meta")
		}
	}
	ctx := withMusicMeta(context.Background(), &store.Song{Title: "  ", Artist: "x"})
	if title, _ := musicMetaFromCtx(ctx); title != "" {
		t.Fatal("空白歌名不应写入 meta")
	}
	ctx = withMusicMeta(context.Background(), &store.Song{Title: "晴天", Artist: "周杰伦"})
	title, artist := musicMetaFromCtx(ctx)
	if title != "晴天" || artist != "周杰伦" {
		t.Fatalf("meta 读取错误: %q %q", title, artist)
	}
}

func TestResolvePushAudioID(t *testing.T) {
	fake := &fakeMusicIDs{returnID: "real-123"}
	e := &Engine{MusicIDs: fake}
	ctx := withMusicMeta(context.Background(), &store.Song{Title: "晴天", Artist: "周杰伦"})

	// music 接口 + 曲目：使用匹配 ID。
	if got := e.resolvePushAudioID(ctx, "dev", xiaomi.PlayAPIMusic, "cover"); got != "real-123" {
		t.Fatalf("music 应替换为真实 ID，得到 %q", got)
	}
	if fake.calls != 1 || fake.gotTitle != "晴天" {
		t.Fatalf("resolver 调用参数错误: %+v", fake)
	}

	// music_type 同样生效。
	if got := e.resolvePushAudioID(ctx, "dev", xiaomi.PlayAPIMusicType, "cover"); got != "real-123" {
		t.Fatalf("music_type 应替换，得到 %q", got)
	}

	// url 接口不支持 audio_id，不发起搜索。
	before := fake.calls
	if got := e.resolvePushAudioID(ctx, "dev", xiaomi.PlayAPIURL, "cover"); got != "cover" {
		t.Fatalf("url 应保持原 ID，得到 %q", got)
	}
	if fake.calls != before {
		t.Fatal("url 接口不应调用 resolver")
	}

	// 无曲目 meta（TTS/插话）不搜索。
	if got := e.resolvePushAudioID(context.Background(), "dev", xiaomi.PlayAPIMusic, "speech"); got != "speech" {
		t.Fatalf("无 meta 应保持原 ID，得到 %q", got)
	}

	// 匹配返回空时回退原 ID。
	fake.returnID = ""
	if got := e.resolvePushAudioID(ctx, "dev", xiaomi.PlayAPIMusic, "cover"); got != "cover" {
		t.Fatalf("匹配为空应回退，得到 %q", got)
	}

	// 未装配 resolver 时安全回退。
	e2 := &Engine{}
	if got := e2.resolvePushAudioID(ctx, "dev", xiaomi.PlayAPIMusic, "cover"); got != "cover" {
		t.Fatalf("无 resolver 应回退，得到 %q", got)
	}
}

func TestExpectedAudioIDFollowsLastSent(t *testing.T) {
	e := &Engine{}

	// 从未推送：回退请求配置；空配置回退到小米固定 ID。
	if got := e.ExpectedAudioID("dev", "cover-id"); got != "cover-id" {
		t.Fatalf("应使用 fallback，得到 %q", got)
	}
	if got := e.ExpectedAudioID("dev", ""); got != xiaomi.OurAudioID {
		t.Fatalf("空 fallback 应回退 OurAudioID，得到 %q", got)
	}

	// 实际下发动态 ID 后，守护期望以它为准（foreign 比对一致）。
	e.noteAudioID("dev", "real-999")
	if got := e.ExpectedAudioID("dev", "cover-id"); got != "real-999" {
		t.Fatalf("note 后应使用最近下发 ID，得到 %q", got)
	}

	// 不同设备互不影响。
	if got := e.ExpectedAudioID("other", "c2"); got != "c2" {
		t.Fatalf("其他设备应仍用 fallback，得到 %q", got)
	}
}
