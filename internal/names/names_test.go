package names

import "testing"

func TestVersionPenalty3DAndSurround(t *testing.T) {
	t.Parallel()
	if VersionPenalty("晴天 (3D环绕)", "播放晴天") == 0 {
		t.Fatal("应扣分：3D环绕版本")
	}
	if VersionPenalty("晴天 (3D音效)", "播放晴天") == 0 {
		t.Fatal("应扣分：3D音效版本")
	}
	if VersionPenalty("晴天 (全景环绕音)", "播放晴天") == 0 {
		t.Fatal("应扣分：环绕音版本")
	}
	if VersionPenalty("晴天 (3D环绕)", "播放晴天3D") != 0 {
		t.Fatal("点歌明确说了 3D 时不应扣分")
	}
	if VersionPenalty("晴天 (全景环绕音)", "播放晴天环绕音") != 0 {
		t.Fatal("点歌明确说了环绕音时不应扣分")
	}
	if VersionPenalty("环绕地球", "播放环绕地球") != 0 {
		t.Fatal("普通歌名含“环绕”不应误伤")
	}
}

func TestNormTraditionalToSimplified(t *testing.T) {
	t.Parallel()
	if Norm("紅蓮華") != Norm("红莲华") {
		t.Fatalf("繁体“紅蓮華”应归一化为简体“红莲华”：%q != %q", Norm("紅蓮華"), Norm("红莲华"))
	}
}
