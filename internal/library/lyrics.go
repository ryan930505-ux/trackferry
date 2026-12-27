package library

import (
	"bytes"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"unicode/utf8"

	"golang.org/x/text/encoding/simplifiedchinese"

	"golang.org/x/text/encoding/unicode"
	"trackferry/internal/audio"
)

const maxLyricBytes = 512 << 10

var sidecarLyricsExts = []string{".lrc", ".LRC", ".Lrc"}

// Lyrics of a song of the music folder: prefer timed words, then the .lrc next to it.
func (l *Library) Lyrics(trackPath string) (string, error) {
	sidecar, err := l.SidecarLyrics(trackPath)
	if virtual(trackPath) || err != nil || audio.HasTimedLyrics(sidecar) {
		return sidecar, err
	}
	rel := filepath.FromSlash(trackPath)
	ext := strings.ToLower(filepath.Ext(rel))
	if !filepath.IsLocal(rel) || formats[ext] == "" {
		return sidecar, nil
	}
	text, err := audio.Lyrics(l.File(trackPath), ext)
	if err != nil || len(text) > maxLyricBytes || strings.TrimSpace(sidecar) != "" && !audio.HasTimedLyrics(text) {
		return sidecar, nil
	}
	return strings.TrimPrefix(text, "\ufeff"), nil
}

func (l *Library) SidecarLyrics(trackPath string) (string, error) {
	if virtual(trackPath) {
		t, ok := l.cueAt(trackPath)
		if !ok || t.Cue.Local == nil {
			return "", nil
		}
		trackPath = displayPath(t)
	}
	rel := filepath.FromSlash(trackPath)
	if !filepath.IsLocal(rel) || filepath.Ext(rel) == "" {
		return "", nil
	}
	// 将 OpenRoot 锚定到歌曲所在的真实目录：既支持通过软链挂载的 CD2/网盘子目录，
	// 又能严格阻止单曲同目录内的恶意 .lrc 符号链接逃逸读取外部文件。
	songDir := filepath.Dir(l.File(trackPath))
	root, err := os.OpenRoot(songDir)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return "", nil
		}
		return "", err
	}
	defer root.Close()
	name := filepath.Base(rel)
	base := strings.TrimSuffix(name, filepath.Ext(name))
	bases := []string{base}
	if strings.EqualFold(filepath.Ext(name), ".strm") {
		if stripped := audio.StripMediaExt(name); stripped != base && stripped != "" {
			bases = append(bases, stripped)
		}
	}
	for _, b := range bases {
		for _, ext := range sidecarLyricsExts {
			info, err := root.Stat(b + ext)
			if errors.Is(err, os.ErrNotExist) {
				continue
			}
			if err != nil {
				return "", err
			}
			if !info.Mode().IsRegular() || info.Size() > maxLyricBytes {
				return "", nil
			}
			file, err := root.Open(b + ext)
			if err != nil {
				return "", err
			}
			raw, err := io.ReadAll(io.LimitReader(file, maxLyricBytes+1))
			file.Close()
			if err != nil {
				return "", err
			}
			if len(raw) > maxLyricBytes {
				return "", nil
			}
			switch {
			case bytes.HasPrefix(raw, []byte{0xff, 0xfe}), bytes.HasPrefix(raw, []byte{0xfe, 0xff}):
				raw, err = unicode.UTF16(unicode.LittleEndian, unicode.UseBOM).NewDecoder().Bytes(raw)
			case !utf8.Valid(raw):
				raw, err = simplifiedchinese.GB18030.NewDecoder().Bytes(raw)
			}
			return strings.TrimPrefix(string(raw), "\ufeff"), err
		}
	}
	return "", nil
}
