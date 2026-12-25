package xiaomi

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestPickMusicID(t *testing.T) {
	songs := []MusicSong{
		{AudioID: "1", Name: "披星戴月的想你", Artist: "告五人"},
		{AudioID: "2", Name: "披星戴月的想你", Artist: "别的歌手"},
		{AudioID: "3", Name: "唯一", Artist: "告五人"},
	}

	// 歌名精确且歌手匹配，选 1。
	if got := PickMusicID(songs, "披星戴月的想你", "告五人"); got != "1" {
		t.Fatalf("歌手匹配应选 1，得到 %q", got)
	}

	// 多歌手字符串取第一位也能匹配。
	if got := PickMusicID(songs, "披星戴月的想你", "告五人, 别人"); got != "1" {
		t.Fatalf("多歌手首位匹配应选 1，得到 %q", got)
	}

	// 没有歌手信息时取第一个歌名精确项。
	if got := PickMusicID(songs, "披星戴月的想你", ""); got != "1" {
		t.Fatalf("无歌手时应取首个精确项 1，得到 %q", got)
	}

	// 版本后缀（括号内容）在归一化后视为同一歌名。
	live := []MusicSong{{AudioID: "9", Name: "披星戴月的想你 (Live)", Artist: "告五人"}}
	if got := PickMusicID(live, "披星戴月的想你 (Bonus track)", "告五人"); got != "9" {
		t.Fatalf("去括号版本应匹配 9，得到 %q", got)
	}

	// 没有精确歌名时不允许拿不相关的第一首硬凑。
	if got := PickMusicID(songs, "根本不存在的歌", "告五人"); got != "" {
		t.Fatalf("无精确歌名应返回空，得到 %q", got)
	}

	// 空歌名 / 空 audio_id 安全处理。
	if got := PickMusicID(songs, "", ""); got != "" {
		t.Fatalf("空歌名应返回空，得到 %q", got)
	}
	noID := []MusicSong{{AudioID: "", Name: "唯一", Artist: "告五人"}}
	if got := PickMusicID(noID, "唯一", ""); got != "" {
		t.Fatalf("空 audio_id 应跳过，得到 %q", got)
	}
}

func TestNormMusicName(t *testing.T) {
	cases := map[string]string{
		"披星戴月的想你 (Bonus track)": "披星戴月的想你",
		"  晴天 [Live] ":               "晴天",
		"Hello，World！":              "helloworld",
	}
	for in, want := range cases {
		if got := normMusicName(in); got != want {
			t.Errorf("normMusicName(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestMusicSearchParse(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/music/search" {
			t.Errorf("unexpected path %q", r.URL.Path)
		}
		_ = r.ParseForm()
		if r.Form.Get("query") == "" {
			t.Error("query 不能为空")
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"code":0,
			"data":{"songList":[
				{"audioID":1732418460076477549,"name":"披星戴月的想你","artist":{"name":"告五人"}},
				{"audioID":"123","name":"唯一","artists":[{"name":"告五人"}]}
			]}
		}`))
	}))
	defer srv.Close()

	c := NewClient(Endpoints{Mina: srv.URL})
	songs, err := c.MusicSearch(context.Background(), Session{UserID: "u", ServiceToken: "tok"}, "dev1", "披星戴月的想你 告五人")
	if err != nil {
		t.Fatalf("MusicSearch 报错: %v", err)
	}
	if len(songs) != 2 {
		t.Fatalf("应解析 2 首，得到 %d: %+v", len(songs), songs)
	}
	if songs[0].AudioID != "1732418460076477549" || songs[0].Artist != "告五人" {
		t.Fatalf("第一首解析错误: %+v", songs[0])
	}
	if songs[1].AudioID != "123" || songs[1].Artist != "告五人" {
		t.Fatalf("第二首 artists 数组解析错误: %+v", songs[1])
	}
}
