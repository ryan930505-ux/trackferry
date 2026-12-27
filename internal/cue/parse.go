// Package cue reads external sheets. Times are absolute CD frames within each FILE.
package cue

import (
	"fmt"
	"path"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"

	"golang.org/x/text/unicode/norm"
)

type Track struct {
	No            int
	Title, Artist string
	Frame         int64
	PregapFrame   int64
	MaxSubFrame   int64
}
type File struct {
	Name, Album, Artist, Date, Genre string
	Disc                             int
	Tracks                           []Track
	Problem                          string
}

func split(s string) (string, string) {
	s = strings.TrimSpace(s)
	i := strings.IndexAny(s, " \t")
	if i < 0 {
		return s, ""
	}
	return s[:i], strings.TrimSpace(s[i:])
}
func cleanText(s string) string {
	s = strings.Map(func(r rune) rune {
		if r == 0 || r == utf8.RuneError || unicode.IsControl(r) {
			return -1
		}
		return r
	}, s)
	s = strings.TrimSpace(s)
	if rs := []rune(s); len(rs) > 300 {
		s = string(rs[:300])
	}
	return s
}
func value(s string) string {
	if len(s) >= 2 && s[0] == '"' && s[len(s)-1] == '"' {
		s = s[1 : len(s)-1]
	}
	return cleanText(strings.ReplaceAll(s, "\\\"", "\""))
}
func frames(s string) int64 {
	parts := strings.Split(s, ":")
	if len(parts) != 3 {
		return -1
	}
	var out int64
	for i, p := range parts {
		n, e := strconv.ParseUint(p, 10, 32)
		if e != nil || n >= [3]uint64{100000, 60, 75}[i] {
			return -1
		}
		out += int64(n) * [3]int64{4500, 75, 1}[i]
	}
	return out
}
func parse(s string) []File {
	var album File
	var files []File
	var f *File
	var t *Track
	s = strings.ReplaceAll(s, "\r\n", "\n")
	for line, raw := range strings.Split(strings.ReplaceAll(s, "\r", "\n"), "\n") {
		k, v := split(raw)
		a, b := split(v)
		bad := func(why string) {
			if f != nil && f.Problem == "" {
				f.Problem = fmt.Sprintf("第 %d 行%s", line+1, why)
			}
		}
		switch strings.ToUpper(k) {
		case "REM":
			switch strings.ToUpper(a) {
			case "DISCNUMBER":
				d, _ := strconv.Atoi(value(b))
				album.Disc = d
				if f != nil && t == nil {
					f.Disc = d
				}
			case "DATE":
				date := value(b)
				album.Date = date
				if f != nil && t == nil {
					f.Date = date
				}
			case "GENRE":
				genre := value(b)
				album.Genre = genre
				if f != nil && t == nil {
					f.Genre = genre
				}
			}
		case "TITLE":
			val := value(v)
			if t != nil {
				t.Title = val
			} else {
				album.Album = val
				if f != nil {
					f.Album = val
				}
			}
		case "PERFORMER":
			val := value(v)
			if t != nil {
				t.Artist = val
			} else {
				album.Artist = val
				if f != nil {
					f.Artist = val
				}
			}
		case "FILE":
			if i := strings.LastIndexAny(v, " \t"); i >= 0 && !strings.HasSuffix(v, "\"") {
				v = strings.TrimSpace(v[:i])
			}
			files = append(files, album)
			f = &files[len(files)-1]
			f.Name = value(v)
			t = nil
		case "TRACK":
			if f == nil {
				continue
			}
			no, _ := strconv.Atoi(a)
			if no <= 0 || !strings.EqualFold(b, "AUDIO") {
				bad("不是有效音轨")
			}
			f.Tracks = append(f.Tracks, Track{No: no, Frame: -1, PregapFrame: -1, MaxSubFrame: -1})
			t = &f.Tracks[len(f.Tracks)-1]
		case "INDEX":
			if t == nil {
				bad("音轨跨文件或缺少 TRACK")
				continue
			}
			idxNo, err := strconv.Atoi(a)
			if err != nil || idxNo < 0 || idxNo > 99 {
				bad("索引编号无效")
				continue
			}
			pos := frames(b)
			if pos < 0 {
				bad("时间无效")
				continue
			}
			switch idxNo {
			case 0:
				t.PregapFrame = pos
			case 1:
				if t.Frame >= 0 {
					bad("重复的 INDEX 01")
				}
				t.Frame = pos
			default:
				if pos > t.MaxSubFrame {
					t.MaxSubFrame = pos
				}
			}
		}
	}
	return files
}

func foldName(s string) string { return strings.ToLower(norm.NFC.String(s)) }

// ExactMatch 在同目录候选文件名中按精确或大小写/Unicode 规范化匹配，不替换扩展名。
func ExactMatch(name string, names []string) string {
	name = strings.TrimPrefix(strings.ReplaceAll(name, "\\", "/"), "./")
	if strings.ContainsAny(name, "/:") || name == "" {
		return ""
	}
	wanted := foldName(name)
	match := ""
	for _, p := range names {
		if p == name {
			return p
		}
		if foldName(p) == wanted {
			if match != "" {
				return ""
			}
			match = p
		}
	}
	return match
}

func Resolve(name string, names []string) string {
	name = strings.TrimPrefix(strings.ReplaceAll(name, "\\", "/"), "./")
	if strings.ContainsAny(name, "/:") || name == "" {
		return ""
	}
	stem := func(s string) string { return strings.TrimSuffix(s, path.Ext(s)) }
	wanted := foldName(name)
	match := ""
	best := 0
	for _, p := range names {
		if p == name {
			return p
		}
		rank := 0
		if foldName(p) == wanted {
			rank = 2
		} else if stem(foldName(p)) == stem(wanted) {
			rank = 1
		}
		if rank > best {
			best, match = rank, p
		} else if rank == best {
			match = ""
		}
	}
	return match
}

func (f File) Starts(rate int, total int64) ([]int64, error) {
	if f.Problem != "" {
		return nil, fmt.Errorf("%s", f.Problem)
	}
	if rate <= 0 || total <= 0 {
		return nil, fmt.Errorf("音频参数无效")
	}
	if len(f.Tracks) == 0 {
		return nil, fmt.Errorf("没有音轨")
	}
	starts := make([]int64, len(f.Tracks)+1)
	starts[len(f.Tracks)] = total
	tol := 2 * int64(rate)
	for i, t := range f.Tracks {
		if t.Frame < 0 {
			return nil, fmt.Errorf("第 %d 首缺少 INDEX 01", t.No)
		}
		if t.PregapFrame >= 0 && t.PregapFrame > t.Frame {
			return nil, fmt.Errorf("第 %d 首 INDEX 00 晚于 INDEX 01", t.No)
		}
		if i > 0 && t.PregapFrame >= 0 && t.PregapFrame < f.Tracks[i-1].Frame {
			return nil, fmt.Errorf("第 %d 首 INDEX 00 早于上一首起点", t.No)
		}
		s := (t.Frame*int64(rate) + 37) / 75
		if s >= total {
			sec := total / int64(rate)
			return nil, fmt.Errorf("第 %d 首起点为 %02d:%02d，音频实际只有 %02d:%02d", t.No, t.Frame/4500, t.Frame/75%60, sec/60, sec%60)
		}
		if i > 0 && s <= starts[i-1] {
			return nil, fmt.Errorf("第 %d 首起点重复或倒退", t.No)
		}
		if t.MaxSubFrame >= 0 {
			if t.MaxSubFrame < t.Frame {
				return nil, fmt.Errorf("第 %d 首子索引早于起点", t.No)
			}
			sub := (t.MaxSubFrame*int64(rate) + 37) / 75
			// 末尾子索引超出实际结尾不到 2 秒的按音频实际结尾收，超出 2 秒及以上视为不匹配。
			if sub >= total+tol {
				sec := total / int64(rate)
				return nil, fmt.Errorf("第 %d 首时间点为 %02d:%02d，音频实际只有 %02d:%02d", t.No, t.MaxSubFrame/4500, t.MaxSubFrame/75%60, sec/60, sec%60)
			}
		}
		starts[i] = s
	}
	return starts, nil
}
