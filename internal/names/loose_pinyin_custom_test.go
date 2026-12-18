package names

import "testing"

func TestLooseTitle(t *testing.T) {
	cases := []struct {
		name string
		a, b string
		want bool
	}{
		{"谐音听错且有相同字", "慌啥子嘛", "荒傻子吗", true},
		{"完全相同不算近似", "晴天多云", "晴天多云", false},
		{"差异字不同音", "晴天多云", "阴天多云", false},
		{"长度不足四字", "慌啥", "荒傻", false},
		{"长度不同", "晴天", "晴天多云", false},
		{"非汉字不按谐音", "abcd", "efgh", false},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := LooseTitle(tc.a, tc.b); got != tc.want {
				t.Fatalf("LooseTitle(%q,%q)=%v, want %v", tc.a, tc.b, got, tc.want)
			}
		})
	}
}
