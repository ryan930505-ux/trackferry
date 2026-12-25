package lists

import (
	"errors"
	"strings"
)

// filePlaylistPrefix 标记从本地音乐文件夹中 .m3u8 / .m3u 歌单文件扫描得到的只读歌单。
const filePlaylistPrefix = "m3u:"

// ErrFilePlaylist 表示尝试修改音乐文件夹里的只读 .m3u8/.m3u 歌单。
var ErrFilePlaylist = errors.New("文件夹里的 M3U 歌单只能看不能改；想改就先加进自己的歌单")

// FilePlaylistID 返回本地文件夹歌单在歌单系统中的全局 ID。
func FilePlaylistID(id string) string { return filePlaylistPrefix + id }

func filePlaylistID(id string) (string, bool) {
	v, ok := strings.CutPrefix(id, filePlaylistPrefix)
	return v, ok && v != ""
}

// filePlaylists 列出当前音乐文件夹中扫描到的 .m3u8 / .m3u 歌单（仅读取轻量摘要，不展开曲目）。
func (s *Service) filePlaylists() []List {
	if s.Lib == nil {
		return nil
	}
	pls := s.Lib.FilePlaylistSummaries()
	if len(pls) == 0 {
		return nil
	}
	out := make([]List, 0, len(pls))
	for _, p := range pls {
		out = append(out, List{
			ID:       FilePlaylistID(p.ID),
			Name:     p.Name,
			Cover:    p.Cover,
			Tracks:   p.Count,
			Kind:     "m3u",
			ReadOnly: true,
			Source:   "folder",
			From:     "音乐文件夹",
			Library:  p.Count,
		})
	}
	return out
}

// filePlaylist 返回单个音乐文件夹 .m3u8/.m3u 歌单及其曲目列表。
func (s *Service) filePlaylist(id string) (List, []Entry, error) {
	if s.Lib == nil {
		return List{}, nil, ErrNoList
	}
	p, ok := s.Lib.FilePlaylist(id)
	if !ok {
		return List{}, nil, ErrNoList
	}
	es := make([]Entry, 0, len(p.Tracks))
	for _, t := range p.Tracks {
		track := t
		es = append(es, Entry{
			Ref:        refLibrary + track.ListPath(),
			Title:      track.Title,
			Artist:     track.Artist,
			Album:      track.Album,
			DurationMS: track.DurationMS,
			State:      StateLibrary,
			Track:      &track,
		})
	}
	return List{
		ID:       FilePlaylistID(p.ID),
		Name:     p.Name,
		Cover:    p.Cover,
		Tracks:   len(es),
		Kind:     "m3u",
		ReadOnly: true,
		Source:   "folder",
		From:     "音乐文件夹",
		Library:  len(es),
	}, es, nil
}
