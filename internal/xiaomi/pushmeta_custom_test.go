package xiaomi

import (
	"context"
	"encoding/json"
	"path/filepath"
	"testing"
)

func TestMusicItemAddsDurationAndTextOnlyWithMeta(t *testing.T) {
	withMeta := WithPushMeta(context.Background(), PushMeta{
		Title: "青花瓷", Artist: "周杰伦", DurationMS: 239000,
	})
	item := musicItem(withMeta, "aid-1", "http://nas/song.mp3")

	if item["text"] != "青花瓷 - 周杰伦" {
		t.Fatalf("text = %v", item["text"])
	}
	stream, ok := item["stream"].(map[string]any)
	if !ok {
		t.Fatalf("stream type %T", item["stream"])
	}
	if stream["url"] != "http://nas/song.mp3" ||
		stream["duration_in_ms"] != int64(239000) ||
		stream["offset_in_ms"] != 0 ||
		stream["authentication"] != false {
		t.Fatalf("stream = %#v", stream)
	}

	// 无 meta（TTS/提示音）保持最小结构，不塞空 text/duration。
	plain := musicItem(context.Background(), "aid-2", "http://nas/tone.mp3")
	if _, hasText := plain["text"]; hasText {
		t.Fatalf("plain item must not carry text: %#v", plain)
	}
	plainStream := plain["stream"].(map[string]any)
	if len(plainStream) != 1 || plainStream["url"] != "http://nas/tone.mp3" {
		t.Fatalf("plain stream = %#v", plainStream)
	}
}

func TestPlayMusicPayloadCarriesPushMeta(t *testing.T) {
	f := newFake(t)
	m, _ := newManager(t, f, filepath.Join(t.TempDir(), "xiaomi.json"))
	ctx := context.Background()
	m.StartQR(ctx)
	close(f.scanned)
	waitState(t, m, QRLinked)

	musicCtx := WithPushMeta(ctx, PushMeta{Title: "青花瓷", Artist: "周杰伦", DurationMS: 239000})
	if err := m.PlayURLWithAPI(musicCtx, "d1", PlayAPIMusicType, "http://nas/song.mp3", "aid-1"); err != nil {
		t.Fatal(err)
	}
	if len(f.ubusCalls) != 1 {
		t.Fatalf("calls = %d", len(f.ubusCalls))
	}
	var msg struct {
		Music string `json:"music"`
	}
	if err := json.Unmarshal([]byte(f.ubusCalls[0].Get("message")), &msg); err != nil {
		t.Fatal(err)
	}
	var payload struct {
		Payload struct {
			Items []struct {
				Text   string `json:"text"`
				Stream struct {
					URL          string `json:"url"`
					DurationMS   int64  `json:"duration_in_ms"`
					OffsetMS     int64  `json:"offset_in_ms"`
					AuthRequired bool   `json:"authentication"`
				} `json:"stream"`
			} `json:"audio_items"`
		} `json:"payload"`
	}
	if err := json.Unmarshal([]byte(msg.Music), &payload); err != nil {
		t.Fatal(err)
	}
	if len(payload.Payload.Items) != 1 {
		t.Fatalf("items = %d", len(payload.Payload.Items))
	}
	it := payload.Payload.Items[0]
	if it.Text != "青花瓷 - 周杰伦" || it.Stream.DurationMS != 239000 ||
		it.Stream.URL != "http://nas/song.mp3" || it.Stream.AuthRequired {
		t.Fatalf("payload item = %+v", it)
	}
}
