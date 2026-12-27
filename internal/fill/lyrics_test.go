package fill

import (
	"context"
	"path/filepath"
	"testing"

	"trackferry/internal/online"
	"trackferry/internal/store"
)

type lyricSource struct {
	online.Source
	name, text string
	cancel     context.CancelFunc
}

func (s lyricSource) Name() string { return s.name }
func (s lyricSource) Search(context.Context, string) ([]online.Candidate, error) {
	return []online.Candidate{{Source: s.name, ID: "test", Title: "山", Artist: "海"}}, nil
}
func (s lyricSource) Lyrics(context.Context, online.Candidate) (string, error) {
	if s.cancel != nil {
		s.cancel()
	}
	return s.text, nil
}

func TestLookLyrics(t *testing.T) {
	t.Parallel()
	const timed = "[0:1,25]风"
	for _, tc := range []struct{ name, first, second, want, from string }{
		{"同步在前", timed, "云", timed, "甲"},
		{"同步在后", "云", timed, timed, "乙"},
		{"纯文本", "雨", "云", "雨", "甲"},
		{"无结果", "", "", "", ""},
		{"中途取消", "雨", timed, "雨", "甲"},
		{"无效时间", "[00:76]雨", timed, timed, "乙"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			ctx, cancel := context.WithCancel(t.Context())
			defer cancel()
			a := lyricSource{name: "甲", text: tc.first}
			if tc.name == "中途取消" {
				a.cancel = cancel
			}
			f := Filler{Online: online.New(nil, nil, a, lyricSource{name: "乙", text: tc.second})}
			if got, from := f.LookLyrics(ctx, "山", "海", 0, ""); got != tc.want || from != tc.from {
				t.Errorf("得到 %q %s", got, from)
			}
		})
	}
}

func TestFillerLyricsTimeoutPlainNotStored(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	st, err := store.Open(ctx, filepath.Join(t.TempDir(), "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.SaveTracks(ctx, 1, []store.TrackRow{
		{Path: "a.mp3", Title: "山", Artist: "海"},
		{Path: "b.mp3", Title: "山", Artist: "海"},
	}, nil); err != nil {
		t.Fatal(err)
	}

	// 1. 超时提前结束且只有纯文本：返回给用户但不存库，下次能查到同步歌词
	reqCtx, cancel := context.WithCancel(ctx)
	f := New(nil, st, online.New(nil, nil,
		lyricSource{name: "甲", text: "纯文本", cancel: cancel},
		lyricSource{name: "乙", text: "[00:01.00]同步歌词"},
	), nil)
	got, from := f.Lyrics(reqCtx, store.TrackRow{ID: 1, Title: "山", Artist: "海"})
	if got != "纯文本" || from != "甲" {
		t.Fatalf("超时拿到纯文本应返回给用户，实际 %q %q", got, from)
	}
	kept, err := st.TrackFill(ctx, 1)
	if err != nil {
		t.Fatal(err)
	}
	if kept.Lyrics != "" || !kept.LyricsTried.IsZero() {
		t.Fatalf("超时仅得纯文本不应存库，实际 %+v", kept)
	}
	// 下次不超时应查到同步歌词并存库
	f2 := New(nil, st, online.New(nil, nil,
		lyricSource{name: "甲", text: "纯文本"},
		lyricSource{name: "乙", text: "[00:01.00]同步歌词"},
	), nil)
	if got, from = f2.Lyrics(ctx, store.TrackRow{ID: 1, Title: "山", Artist: "海"}); got != "[00:01.00]同步歌词" || from != "乙" {
		t.Fatalf("下次应找到同步歌词，实际 %q %q", got, from)
	}

	// 2. 正常问完各家只有纯文本：照旧保存
	fPlain := New(nil, st, online.New(nil, nil,
		lyricSource{name: "甲", text: "纯文本甲"},
		lyricSource{name: "乙", text: "纯文本乙"},
	), nil)
	if got, from = fPlain.Lyrics(ctx, store.TrackRow{ID: 2, Title: "山", Artist: "海"}); got != "纯文本甲" || from != "甲" {
		t.Fatalf("正常问完纯文本得到 %q %q", got, from)
	}
	kept2, err := st.TrackFill(ctx, 2)
	if err != nil || kept2.Lyrics != "纯文本甲" {
		t.Fatalf("正常问完只有纯文本应照旧保存，实际 %+v %v", kept2, err)
	}
}
