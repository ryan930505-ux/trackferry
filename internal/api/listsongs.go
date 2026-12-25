package api

import (
	"context"
	"iter"
	"net/http"
	"slices"
	"time"

	"trackferry/internal/library"
	"trackferry/internal/listrules"
	"trackferry/internal/lists"
	"trackferry/internal/online"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
)

func (s *Server) playlistScope(r *http.Request, source, id, only string) (key string, rules lists.Listening) {
	if s.Lists == nil || id == "" {
		return
	}
	switch source {
	case "playlist":
		key = s.Lists.PlaylistKey(r.Context(), id)
	case "album":
		key = lists.AlbumKey(id)
	case "folder":
		node, ok := s.Library.Snapshot().FolderNode(id)
		if !ok {
			return
		}
		key = lists.FolderPlaybackKey(node.ID, folderRecursive(node, only))
	default:
		return
	}
	rules = s.Lists.PlaylistListening(r.Context(), key)
	return
}

func folderRecursive(node library.FolderNode, only string) bool {
	return only == "recursive" || only == "" && node.DirectTracks == 0
}

func checkFolderQueue(w http.ResponseWriter, node library.FolderNode, recursive bool) bool {
	return checkQueue(w, node.Count(recursive))
}

// checkQueue refuses a list too long to hand over whole, with what is needed to show every song
// of it, to a device that plays it itself.
func checkQueue(w http.ResponseWriter, songs int) bool {
	if songs > listrules.MaxQueue {
		writeError(w, 400, "large_queue", "一次最多播放 20,000 首，请选择子目录或较小的歌单")
		return false
	}
	return true
}

// listSong is one song of something played through: a song of the library (ID) or an online one
// (Online, with its title and artist to find it elsewhere when its own copy cannot be had).
type listSong struct {
	takeover.Item
	Ref        string // what the list calls it, so a song not in the library can be started from
	Source     string // the platform an online song is from
	Origin     string // Subsonic 服务器条目的来源分类标识
	Album      string
	Cover      string
	DurationMS int64
}

// collectSongs lists what plays through, in its order: for a playlist, a chart or the favourites,
// the songs of the library and the online ones together, as the list shows them. A song neither
// the library nor any platform has is left out. Every output — this browser, a speaker, a
// television — plays the same list from this. only "library" keeps the library's songs of it.
// kept: the list stays here, for a speaker or a cast device, so it may be of any length.
func (s *Server) collectSongs(w http.ResponseWriter, r *http.Request, source, id, name string, picks []int64, only, order string, kept bool) (string, []listSong, bool) {
	list, songs, _, ok := s.collectList(w, r, source, id, name, picks, only, order, kept)
	return list, songs, ok
}

// listSource is the list a queue was made of, for saying where it came from.
type listSource struct {
	list    lists.List
	entries []lists.Entry
}

// collectList is collectSongs that also gives the list played through, when it is one.
func (s *Server) collectList(w http.ResponseWriter, r *http.Request, source, id, name string, picks []int64, only, order string, kept bool) (list string, songs []listSong, from *listSource, ok bool) {
	var es []lists.Entry
	switch {
	case source == "playlist":
		if !s.hasLists(w) {
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
		defer cancel()
		l, all, err := s.Lists.Playlist(ctx, id)
		if err != nil {
			listError(w, err)
			return
		}
		list = l.Title()
		es = all
		from = &listSource{l, all}
	case source == "favorites" && s.Lists != nil:
		all, _, err := s.Lists.FavoritesView(r.Context(), id)
		if err != nil {
			listError(w, err)
			return
		}
		slices.Reverse(all)
		list, es = "我的收藏", all
		from = &listSource{lists.List{ID: "favorites", Local: s.Lists.Home() == lists.HomeLocal}, all}
	case source == "folder" || source == "library":
		name, n, rows, ok := s.libraryRows(w, r, source, id, only, order, kept)
		if !ok {
			return "", nil, nil, false
		}
		songs = make([]listSong, 0, n)
		for t := range rows {
			x := listSong{Item: takeover.Item{ID: t.ID, Title: t.Title, Artist: t.Artist}, Album: t.Album, Cover: t.Cover, DurationMS: t.DurationMS}
			if source == "folder" {
				x.Ref = "lib:" + t.ListPath()
			}
			songs = append(songs, x)
		}
		if source == "folder" {
			node, _ := s.Library.Snapshot().FolderNode(id)
			from = &listSource{list: lists.List{ID: lists.FolderKey(node.ID)}}
		}
		return name, songs, from, true
	default:
		var ids []int64
		if list, ids, ok = s.collect(w, r, source, id, name, picks, order); !ok {
			return
		}
		var albumEntries []lists.Entry
		for _, id := range ids {
			if t, ok := s.Library.Track(id); ok {
				songs = append(songs, listSong{Item: takeover.Item{ID: t.ID, Title: t.Title, Artist: t.Artist}, Album: t.Album, Cover: t.Cover, DurationMS: t.DurationMS})
				if source == "album" {
					albumEntries = append(albumEntries, lists.Entry{State: lists.StateLibrary, Track: &t})
				}
			}
		}
		if source == "album" && id != "" {
			from = &listSource{lists.List{ID: lists.AlbumKey(id)}, albumEntries}
		}
		return list, songs, from, len(songs) > 0
	}
	if only == "library" {
		list += "里曲库有的"
	}
	songs, ok = s.entrySongs(w, r, list, es, only)
	return list, songs, from, ok
}

// libraryRows goes through the songs of a folder or of the whole library in the order they play,
// without holding them all: there may be as many as the library has. n is how many there are.
func (s *Server) libraryRows(w http.ResponseWriter, r *http.Request, source, id, only, order string, kept bool) (list string, n int, rows iter.Seq[store.TrackRow], ok bool) {
	view := s.Library.Snapshot()
	if source == "library" { // every song, as 「全部歌曲」 pages through them
		if order != "" && order != "added" && order != "name" {
			writeError(w, 400, "bad_order", "全部歌曲只能按最近收录或歌名排")
			return
		}
		if !kept && !checkQueue(w, view.Len()) {
			return
		}
		if view.Len() == 0 {
			writeError(w, http.StatusNotFound, "empty", "曲库里还没有歌")
			return
		}
		return "全部歌曲", view.Len(), view.CatalogRows(order), true
	}
	if only != "" && only != "direct" && only != "recursive" {
		writeError(w, 400, "bad_scope", "请选择本层歌曲或包含子目录")
		return
	}
	node, found := view.FolderNode(id)
	if !found {
		writeError(w, 404, "no_folder", "找不到这个文件夹")
		return
	}
	recursive := folderRecursive(node, only)
	if !kept && !checkFolderQueue(w, node, recursive) {
		return
	}
	if order == "" && s.Lists != nil && s.Lists.PlaylistListening(r.Context(), lists.FolderKey(node.ID)).ByTitle {
		order = "title"
	}
	list = "文件夹“" + node.Name + "”"
	if node.Count(recursive) == 0 {
		writeError(w, http.StatusNotFound, "empty", list+"里没有可放的歌")
		return
	}
	return list, node.Count(recursive), view.FolderRows(node.ID, recursive, order), true
}

// entrySongs are the songs of a list that play, in its order, each once.
func (s *Server) entrySongs(w http.ResponseWriter, r *http.Request, list string, es []lists.Entry, only string) (songs []listSong, ok bool) {
	// What the list keeps of its online songs is what finds them when their turn comes.
	s.Lists.Prepare(context.WithoutCancel(r.Context()), es)
	seenID, seenKey := map[int64]bool{}, map[string]bool{}
	for _, e := range es {
		switch {
		case e.State == lists.StateLibrary && e.Track != nil:
			t := *e.Track
			if seenID[t.ID] {
				continue
			}
			seenID[t.ID] = true
			songs = append(songs, listSong{Item: takeover.Item{ID: t.ID, Title: t.Title, Artist: t.Artist}, Ref: e.Ref, Album: t.Album, Cover: t.Cover, DurationMS: t.DurationMS})
		case e.State == lists.StateOnline && e.Key != "" && only != "library":
			if seenKey[e.Key] {
				continue
			}
			seenKey[e.Key] = true
			songs = append(songs, listSong{Item: takeover.Item{Online: e.Key, Title: e.Title, Artist: e.Artist}, Ref: e.Ref, Source: e.Source, Origin: e.Origin, Album: e.Album, Cover: e.Cover, DurationMS: e.DurationMS})
		}
	}
	if s.Router != nil && s.Router.Online != nil {
		order := make([]online.Want, 0, len(songs))
		for _, x := range songs {
			if x.Online != "" {
				order = append(order, online.Want{Key: x.Online, Title: x.Title, Artist: x.Artist})
			} else {
				order = append(order, online.Want{}) // a library song: nothing to get ready
			}
		}
		s.Router.Online.Follow(order)
	}
	if len(songs) == 0 {
		writeError(w, http.StatusNotFound, "empty", list+"里没有可放的歌")
		return nil, false
	}
	return songs, true
}

// startOf is where a list starts: the song named by its ref or its library id; -1 when neither
// was given. ok is false when the song named is no longer there.
func startOf(songs []listSong, ref string, track int64) (int, bool) {
	if ref == "" && track == 0 {
		return -1, true
	}
	for i, x := range songs {
		if ref != "" && x.Ref == ref || ref == "" && track != 0 && x.ID == track {
			return i, true
		}
	}
	if ref != "" && track != 0 { // the list was read again since: the library's copy still names it
		for i, x := range songs {
			if x.ID == track {
				return i, true
			}
		}
	}
	return 0, false
}

func (s *Server) resumeOf(ctx context.Context, key string, rules lists.Listening, songs []listSong) *lists.Resume {
	if s.Lists == nil || key == "" || !rules.Remember {
		return nil
	}
	return s.Lists.ResumeEntries(ctx, key, func(yield func(lists.Entry) bool) {
		var track store.TrackRow
		for _, song := range songs {
			e := lists.Entry{Ref: song.Ref, Title: song.Title, Key: song.Online, State: lists.StateOnline}
			if song.ID > 0 {
				e.State = lists.StateLibrary
				track.ID = song.ID
				e.Track = &track
			}
			if !yield(e) {
				return
			}
		}
	})
}

func resumeStart(songs []listSong, resume *lists.Resume) (int, int64, bool) {
	if resume == nil {
		return -1, 0, false
	}
	if resume.Index >= 0 && resume.Index < len(songs) {
		song := songs[resume.Index]
		if resume.TrackID > 0 && song.ID == resume.TrackID || resume.Online != "" && song.Online == resume.Online {
			return resume.Index, resume.Position, true
		}
	}
	if at, found := startOf(songs, resume.Ref, resume.TrackID); found && at >= 0 {
		return at, resume.Position, true
	}
	if resume.Online != "" {
		for i, song := range songs {
			if song.Online == resume.Online {
				return i, resume.Position, true
			}
		}
	}
	return -1, 0, false
}

func itemsOf(songs []listSong) []takeover.Item {
	out := make([]takeover.Item, len(songs))
	for i, x := range songs {
		out[i] = x.Item
	}
	return out
}
