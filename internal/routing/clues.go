package routing

import (
	"context"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"trackferry/internal/intent"
	"trackferry/internal/names"
)

// Clue is a song or an album a phrase may mean, as a model reads it.
type Clue struct {
	Title  string
	Artist string
	Album  string
}

// clueWait bounds asking the model, as 图2's 语义判定 does: the reading must come fast, since
// Xiao AI is answering meanwhile, and a slow one is worth less than the words as heard.
const clueWait = 6 * time.Second

// modelKey marks a request the model has already read.
type modelKey struct{}

// albumName turns a phrase that points at an album into its name, with the model's help: what
// was heard may be "周杰伦最后一张" or a name misheard by a character, and the album search
// needs the real one.
func (r *Router) albumName(ctx context.Context, in intent.Intent) (name, artist string, took time.Duration, said string) {
	name, artist = strings.TrimSpace(in.Title), strings.TrimSpace(in.Artist)
	if r.Clues == nil {
		return name, artist, 0, ""
	}
	heard := strings.TrimSpace(in.Artist + " " + name)
	start := time.Now()
	clues, _ := r.clues(ctx, heard)
	took = time.Since(start).Round(100 * time.Millisecond)
	for _, c := range clues {
		a := strings.TrimSpace(c.Album)
		if a == "" || a == name {
			continue
		}
		if artist == "" {
			artist = strings.TrimSpace(c.Artist)
		}
		r.Log.Info("点歌　大模型认出专辑", "听到", heard, "专辑", a, "歌手", artist, "耗时", took)
		return a, artist, took, a
	}
	return name, artist, took, ""
}

// SaidSong is the song Xiao AI says she is putting on: "好的，一起听慌啥子嘛 试听版，手机打开…"
// → 慌啥子嘛. Her spoken answer is often what the owner actually said, while the transcript the
// speaker reports back may be a different song altogether ("刘老根" for "慌傻子吗").
func SaidSong(answer string) string {
	s := strings.TrimSpace(answer)
	if s == "" {
		return ""
	}
	found := false
	for _, lead := range []string{"一起听", "为你播放", "为您播放", "为你放", "给您放", "送上一首", "送上", "放一首", "来听", "播放"} {
		if i := strings.Index(s, lead); i >= 0 {
			s, found = s[i+len(lead):], true
			break
		}
	}
	if !found {
		return ""
	}
	for _, cut := range []string{"，", "。", "！", "？", ",", "!", "?", "；", ";", "\n", "试听", "完整版", "超清", "无损", "（", "(", "手机", "开通"} {
		if i := strings.Index(s, cut); i >= 0 {
			s = s[:i]
		}
	}
	s = strings.TrimSpace(strings.Trim(s, "《》「」\"'“” "))
	if n := utf8.RuneCountInString(s); n < 2 || n > 20 {
		return ""
	}
	if strings.ContainsAny(s, "会员开通小爱") {
		return ""
	}
	return s
}

// errSlowModel is what a model that did not answer in time is reported as: the page says
// it in words, since "context deadline exceeded" would tell the owner nothing.
var errSlowModel = errors.New("模型 6 秒没回话")

// clues asks the model what a phrase may mean, under the wait this package allows.
func (r *Router) clues(ctx context.Context, heard string) ([]Clue, error) {
	if r.Clues == nil || strings.TrimSpace(heard) == "" {
		return nil, nil
	}
	start := time.Now()
	c, cancel := context.WithTimeout(ctx, clueWait)
	defer cancel()
	out, err := r.Clues(c, heard)
	took := time.Since(start).Round(time.Millisecond)
	if err != nil {
		r.Log.Warn("点歌　大模型没能判定", "听到", heard, "耗时", took, "原因", err)
	} else {
		r.Log.Info("点歌　大模型判定", "听到", heard, "候选", len(out), "耗时", took)
	}
	if err != nil && (errors.Is(err, context.DeadlineExceeded) || c.Err() == context.DeadlineExceeded) {
		return out, errSlowModel
	}
	return out, err
}

// asksMusic reports whether a command is one where the model's reading of the words helps:
// a song, a singer, an album, or a list asked for by name.
func asksMusic(in intent.Intent) bool {
	switch in.Kind {
	case intent.KindSong, intent.KindArtist:
		return true
	case intent.KindList:
		return in.Control == "" || in.Control == intent.ListAlbum
	}
	return false
}

// fromClues turns the model's reading into commands, the album first when it gave one.
func fromClues(clues []Clue, in intent.Intent) []intent.Intent {
	var out []intent.Intent
	for i, c := range clues {
		if i == maxClues {
			break
		}
		title, artist, album := strings.TrimSpace(c.Title), strings.TrimSpace(c.Artist), strings.TrimSpace(c.Album)
		if artist == "" {
			artist = strings.TrimSpace(in.Artist)
		}
		switch {
		case album != "":
			out = append(out, intent.Intent{Kind: intent.KindList, Control: intent.ListAlbum, Title: album, Artist: artist})
			fallthrough
		case title != "":
			if album != "" && names.Norm(title) == names.Norm(album) {
				continue
			}
			if title != "" {
				out = append(out, intent.Intent{Kind: intent.KindSong, Title: title, Artist: artist})
			}
		}
	}
	return out
}

// maxClues is how many of the model's guesses are read from its answer.
const maxClues = 3

// modelTries is how many of them are looked up before the words as heard are tried instead:
// every lookup is a search on every platform, and 小爱 answers meanwhile.
const modelTries = 2

// label names a command in words, for the page's 为什么这样.
func label(in intent.Intent) string {
	switch in.Kind {
	case intent.KindList:
		return strings.TrimSpace(in.Artist + " 《" + in.Title + "》这张专辑")
	case intent.KindSong:
		return strings.TrimSpace(in.Artist + " 《" + in.Title + "》")
	}
	return strings.TrimSpace(in.Artist + " " + in.Title)
}
