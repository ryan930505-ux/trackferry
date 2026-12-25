package mediasrv

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"path/filepath"
	"strings"
	"time"
	"unicode/utf8"

	tags "trackferry/internal/audio"
)

const maxLyricBytes = 512 << 10

// Emby exposes lyrics as subtitle streams. Ask for them only when lyrics are
// requested, not for every song during a library scan.
func (j *Jellyfin) embyLyrics(ctx context.Context, guid string) (string, error) {
	a, err := j.account()
	if err != nil {
		return "", err
	}
	// Leave time for the usual online lookup if the optional lyrics are missing.
	ctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	type streamInfo struct {
		Type, Codec string
		Index       *int
	}
	type source struct {
		ID, Container string
		Size          int64
		MediaStreams  []streamInfo
	}
	var song struct {
		Container, Path string
		MediaStreams    []streamInfo
		MediaSources    []source
	}
	path := "/Users/" + url.PathEscape(a.UserID) + "/Items/" + url.PathEscape(guid)
	q := url.Values{"Fields": {"MediaSources,MediaStreams,Path"}}
	if err := j.call(ctx, a, http.MethodGet, path, q, nil, &song); err != nil {
		var status statusError
		if errors.As(err, &status) && (status == http.StatusUnauthorized || status == http.StatusForbidden) {
			return "", err
		}
		return "", nil
	}

	// The top-level streams describe the first source. Some servers only
	// populate that list, others return both copies.
	if len(song.MediaSources) == 0 {
		song.MediaSources = []source{{}}
	}
	first := &song.MediaSources[0]
	first.MediaStreams = append(first.MediaStreams, song.MediaStreams...)
	var plain string
	seen := map[string]bool{}
	// Prefer synchronized lyrics, even if a plain text stream comes first.
	for _, lrc := range []bool{true, false} {
		for _, src := range song.MediaSources {
			id := cmp.Or(src.ID, guid)
			for _, st := range src.MediaStreams {
				if !strings.EqualFold(st.Type, "Subtitle") || st.Index == nil || *st.Index < 0 {
					continue
				}
				if strings.EqualFold(st.Codec, "lrc") != lrc {
					continue
				}
				path := fmt.Sprintf("/Items/%s/%s/Subtitles/%d/Stream.js", url.PathEscape(guid), url.PathEscape(id), *st.Index)
				if seen[path] || len(seen) >= 4 {
					continue
				}
				seen[path] = true
				text := j.embySubtitle(ctx, a, path)
				if tags.HasTimedLyrics(text) {
					return text, nil
				}
				if plain == "" {
					plain = text
				}
			}
		}
	}

	// Older libraries may have the tag in the original file but no subtitle
	// stream. Reuse the music folder's tag reader, skipping covers and mdat.
	container, _, _ := strings.Cut(cmp.Or(first.Container, song.Container), ",")
	ext := strings.ToLower(cmp.Or(filepath.Ext(song.Path), "."+container))
	if ext == "." && plain == "" {
		return "", nil
	}
	return j.tagLyrics(ctx, a, guid, plain, ext, first.Size), nil
}

// Read from the same account that supplied the song, even if the user relinks mid-request.
func (j *Jellyfin) tagLyrics(ctx context.Context, a Account, guid, text, ext string, size int64) string {
	got, _ := tags.LyricsWithRemoteTags(ctx, text, ext, size, func(ctx context.Context, rng string) (*http.Response, error) {
		return j.request(ctx, a, http.MethodGet, "/Audio/"+url.PathEscape(guid)+"/stream", url.Values{"static": {"true"}}, nil, rng)
	})
	return got
}

func (j *Jellyfin) embySubtitle(ctx context.Context, a Account, path string) string {
	resp, err := j.request(ctx, a, http.MethodGet, path, nil, nil, "")
	if err != nil {
		return ""
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return ""
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, maxLyricBytes+1))
	if err != nil || len(b) > maxLyricBytes || !utf8.Valid(b) {
		return ""
	}
	text := strings.TrimSpace(strings.TrimPrefix(string(b), "\ufeff"))
	if !strings.HasPrefix(text, "{") {
		// Some servers deliver the LRC or plain text itself. Don't display
		// HTML error pages or JSON in place of lyrics.
		mime, _, _ := strings.Cut(resp.Header.Get("Content-Type"), ";")
		plain := mime == "text/plain" || mime == "text/vtt" || mime == "application/x-subrip"
		if (plain || strings.HasPrefix(text, "[")) && !strings.HasPrefix(text, "<") && !json.Valid([]byte(text)) {
			return text
		}
		return ""
	}
	var sub struct {
		TrackEvents []struct {
			StartPositionTicks *int64
			Text               string
		}
	}
	if json.Unmarshal([]byte(text), &sub) != nil {
		return ""
	}
	// A single untimed verse can be delivered as one multiline event at zero.
	// Leave any timestamps inside its text alone.
	timed := len(sub.TrackEvents) == 1 && !strings.Contains(sub.TrackEvents[0].Text, "\n")
	for _, e := range sub.TrackEvents {
		if e.StartPositionTicks != nil && *e.StartPositionTicks > 0 {
			timed = true
			break
		}
	}
	var out strings.Builder
	hasWords := false
	for _, event := range sub.TrackEvents {
		stamp := ""
		if t := event.StartPositionTicks; timed && t != nil && *t >= 0 {
			ms := *t / 10000
			stamp = fmt.Sprintf("[%02d:%02d.%03d]", ms/60000, ms/1000%60, ms%1000)
		}
		for line := range strings.SplitSeq(strings.TrimSpace(event.Text), "\n") {
			line = strings.TrimSpace(line)
			hasWords = hasWords || line != ""
			out.WriteString(stamp)
			out.WriteString(line)
			out.WriteByte('\n')
		}
	}
	if !hasWords {
		return ""
	}
	return strings.TrimSpace(out.String())
}
