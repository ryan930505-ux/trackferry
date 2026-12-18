package routing

import "testing"

// Xiao AI's own answer names the song she is about to put on, which is often the one the owner
// said, while the transcript reported back says another song entirely.
func TestSaidSong(t *testing.T) {
	cases := map[string]string{
		"好的，一起听慌啥子嘛 试听版，手机打开小米音箱APP，开通音乐会员听全曲。": "慌啥子嘛",
		"为你播放晴天": "晴天",
		"好的":     "",
		"小爱音箱为你播放《海阔天空》": "海阔天空",
		"一起听开通会员":        "",
	}
	for answer, want := range cases {
		if got := SaidSong(answer); got != want {
			t.Errorf("SaidSong(%q) = %q, want %q", answer, got, want)
		}
	}
}
