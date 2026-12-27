package library

import (
	"cmp"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"reflect"
	"slices"
	"strings"
	"sync"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/cue"
	"trackferry/internal/media"
	mediaflac "trackferry/internal/media/flac"
	"trackferry/internal/names"
	"trackferry/internal/store"
)

const maxFLACIndexCache = 16

type flacIndexEntry struct {
	idx *mediaflac.Index
	at  time.Time
}

type flacIndexCache struct {
	mu sync.Mutex
	m  map[string]*flacIndexEntry
}

func flacCacheKey(assetID string, size, modified int64) string {
	return fmt.Sprintf("%s/%d/%d", assetID, size, modified)
}

func (c *flacIndexCache) get(id string) *mediaflac.Index {
	c.mu.Lock()
	defer c.mu.Unlock()
	if e := c.m[id]; e != nil {
		e.at = time.Now()
		return e.idx
	}
	return nil
}

func (c *flacIndexCache) put(id string, idx *mediaflac.Index) {
	if id == "" || idx == nil {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.m == nil {
		c.m = make(map[string]*flacIndexEntry, 4)
	}
	c.m[id] = &flacIndexEntry{idx: idx, at: time.Now()}
	for len(c.m) > maxFLACIndexCache {
		oldKey := ""
		for k, v := range c.m {
			if oldKey == "" || v.at.Before(c.m[oldKey].at) {
				oldKey = k
			}
		}
		delete(c.m, oldKey)
	}
}

func flacTagsOf(t store.TrackRow, albumArtist, date, genre string) mediaflac.Tags {
	return mediaflac.Tags{
		Title:       t.Title,
		Artist:      t.Artist,
		Album:       t.Album,
		AlbumArtist: albumArtist,
		Date:        date,
		Genre:       genre,
		TrackNo:     t.TrackNo,
		DiscNo:      t.DiscNo,
	}
}

func virtual(p string) bool { return strings.HasPrefix(p, "@cue/") || strings.Contains(p, "/@cue/") }
func displayPath(t store.TrackRow) string {
	if t.Cue == nil || t.Cue.Local == nil {
		return t.Path
	}
	return path.Join(path.Dir(t.Cue.Local.Path), fmt.Sprintf("%02d - %s.%s", t.TrackNo, strings.NewReplacer("/", "／", "\\", "＼", ":", "：").Replace(t.Title), t.Format))
}
func (l *Library) scopeLocal(t *store.TrackRow) {
	t.ListRoot = l.ListRoot()
	if name, inside, ok := strings.Cut(t.Path, "/"); ok {
		if dir, extra := l.extraDir(name); extra {
			t.ListRoot, t.ListRel = (ExtraFolder{Dir: dir}).scope(), inside
		}
	}
}

type cueScan struct {
	l              *Library
	ctx            context.Context
	scan           int64
	rep            *Report
	root           *RootReport
	top            string
	covers         *folderCovers
	known          map[string]store.TrackRow
	previous       map[string][]store.TrackRow
	reread         bool
	note           func(rel string, unreadable bool)
	skip           map[string]bool
	restore        []store.TrackRow
	unreadableDirs map[string]bool
}

func (s *cueScan) warn(name, reason string) {
	s.l.mu.Lock()
	defer s.l.mu.Unlock()
	s.rep.skip("CUE 未分轨 · "+reason+"，已保留整轨", name)
}
func (s *cueScan) markDirUnreadable(relDir string) {
	if s.unreadableDirs == nil {
		s.unreadableDirs = map[string]bool{}
	}
	s.unreadableDirs[relDir] = true
}
func (s *cueScan) markUnreadable(relDir, rel string) {
	s.markDirUnreadable(relDir)
	if s.note != nil {
		s.note(rel, true)
	}
}
func (s *cueScan) keepUnchangedOthers(root *os.Root, relDir string, names []string, files map[string]cue.File) bool {
	for _, other := range names {
		if _, inCue := files[other]; inCue {
			continue
		}
		p := path.Join(relDir, other)
		old, ok := s.known[p]
		if !ok {
			return false
		}
		fi, err := root.Stat(other)
		if err != nil || old.Size != fi.Size() || old.MTimeMS != fi.ModTime().UnixMilli() {
			return false
		}
	}
	return true
}

// unchangedMembers 核对整轨已有部分实体单曲时的快路径条件：
// 上一轮匹配的实体单曲必须仍在当前目录中且未变更，虚拟单曲集合也必须完全一致。
func (s *cueScan) unchangedMembers(rel, relDir string, names []string, files map[string]cue.File, prev []store.TrackRow, wantTracks int) bool {
	if len(prev) == wantTracks {
		return true
	}
	whole := store.TrackRow{Path: rel, Root: s.root.Name}
	s.l.scopeLocal(&whole)
	a, err := s.l.st.CueAsset(s.ctx, whole.ListRoot, rel)
	if err != nil || a.ID == "" || len(a.Members) != wantTracks {
		return false
	}
	others := make(map[string]bool, len(names))
	for _, other := range names {
		if _, inCue := files[other]; !inCue {
			others[path.Join(relDir, other)] = true
		}
	}
	prevPaths := make(map[string]bool, len(prev))
	for _, t := range prev {
		prevPaths[t.Path] = true
	}
	virtualCount := 0
	for _, m := range a.Members {
		if virtual(m) {
			if !prevPaths[m] {
				return false
			}
			virtualCount++
		} else if !others[m] {
			return false
		}
	}
	return virtualCount == len(prev)
}
func (s *cueScan) folder(dir string, entries []fs.DirEntry) error {
	if err := s.ctx.Err(); err != nil {
		return err
	}
	relDir, _ := filepath.Rel(s.top, dir)
	relDir = path.Join(s.root.Name, filepath.ToSlash(relDir))
	var allNames []string
	var names []string
	files := map[string]cue.File{}
	var sheets []string
	for _, d := range entries {
		if skip(d.Name()) || d.IsDir() {
			continue
		}
		if !d.Type().IsRegular() && d.Type()&fs.ModeSymlink == 0 {
			continue
		}
		allNames = append(allNames, d.Name())
		switch strings.ToLower(path.Ext(d.Name())) {
		case ".wav", ".flac":
			names = append(names, d.Name())
		case ".cue":
			sheets = append(sheets, d.Name())
		}
	}
	root, err := os.OpenRoot(dir)
	if err != nil {
		s.markUnreadable(relDir, relDir)
		return nil
	}
	defer root.Close()
	infos := map[string]fs.FileInfo{}
	for _, name := range sheets {
		if err := s.ctx.Err(); err != nil {
			return err
		}
		f, err := root.Open(name)
		if err != nil {
			s.markUnreadable(relDir, path.Join(relDir, name))
			continue
		}
		info, err := f.Stat()
		if err != nil {
			f.Close()
			s.markUnreadable(relDir, path.Join(relDir, name))
			continue
		}
		if !info.Mode().IsRegular() {
			f.Close()
			continue
		}
		infos[name] = info
		b, err := io.ReadAll(io.LimitReader(f, 4<<20))
		f.Close()
		if err != nil {
			s.markUnreadable(relDir, path.Join(relDir, name))
			continue
		}
		if info.Size() > 4<<20 {
			s.warn(name, "文件过大")
			continue
		}
		if int64(len(b)) != info.Size() {
			s.markUnreadable(relDir, path.Join(relDir, name))
			continue
		}
		groups := cue.Parse(b, names)
		if len(groups) == 0 {
			s.warn(name, "缺少 FILE")
		}
		for _, g := range groups {
			if exact := cue.ExactMatch(g.Name, allNames); exact != "" {
				ext := strings.ToLower(path.Ext(exact))
				if ext != ".wav" && ext != ".flac" {
					s.warn(exact, "暂不支持该格式分轨")
					continue
				}
			}
			p := cue.Resolve(g.Name, names)
			if p == "" {
				s.warn(name, "找不到唯一对应的 WAV 或 FLAC")
				continue
			}
			g.Name = p
			if prev, ok := files[p]; ok && !reflect.DeepEqual(prev, g) {
				g.Problem = "多份 CUE 内容冲突"
			}
			files[p] = g
		}
	}
	for _, name := range names {
		if err := s.ctx.Err(); err != nil {
			return err
		}
		g, ok := files[name]
		if !ok {
			continue
		}
		if g.Problem != "" {
			s.warn(name, g.Problem)
			continue
		}
		if len(g.Tracks) == 1 && g.Tracks[0].Frame == 0 {
			continue
		}
		rel := path.Join(relDir, name)
		raw, _ := json.Marshal(g)
		signature := fmt.Sprintf("%x", sha256.Sum256(raw))
		if prev := s.previous[rel]; !s.reread && len(prev) > 0 && len(prev) <= len(g.Tracks) && s.keepUnchangedOthers(root, relDir, names, files) && s.unchangedMembers(rel, relDir, names, files, prev, len(g.Tracks)) {
			loc := prev[0].Cue.Local
			fi, err := root.Stat(name)
			if err != nil {
				s.markUnreadable(relDir, rel)
				s.skipFile(rel)
				continue
			}
			folderCover := s.covers.of(rel)
			coverOK := prev[0].Cover == localCoverID(rel) || prev[0].Cover == folderCover || (folderCover == "" && strings.HasPrefix(prev[0].Cover, NetCover))
			if loc.Sheet == signature && loc.Size == fi.Size() && loc.Modified == fi.ModTime().UnixNano() && coverOK {
				var ids []int64
				for _, t := range prev {
					ids = append(ids, t.ID)
				}
				if err = s.l.st.SaveTracks(s.ctx, s.scan, nil, ids); err != nil {
					return err
				}
				s.record(rel, len(ids), 0, 0)
				continue
			}
		}
		f, err := root.Open(name)
		if err != nil {
			s.markUnreadable(relDir, rel)
			if len(s.previous[rel]) > 0 {
				s.skipFile(rel)
			}
			continue
		}
		fi, err := f.Stat()
		if err != nil || !fi.Mode().IsRegular() {
			f.Close()
			if err != nil {
				s.markUnreadable(relDir, rel)
				if len(s.previous[rel]) > 0 {
					s.skipFile(rel)
				}
			}
			continue
		}
		infos[name] = fi
		change, flacIdx, err := s.album(f, fi, rel, g, names, files)
		f.Close()
		if err != nil {
			var bad badAlbum
			if errors.As(err, &bad) {
				s.warn(name, bad.Error())
				continue
			}
			var ioErr readAlbumErr
			if errors.As(err, &ioErr) {
				s.markUnreadable(relDir, rel)
				if len(s.previous[rel]) > 0 {
					s.skipFile(rel)
				}
				continue
			}
			return err
		}
		changedMidScan := false
		for p, old := range infos {
			now, err := root.Stat(p)
			if err != nil || !os.SameFile(old, now) || old.Size() != now.Size() || !old.ModTime().Equal(now.ModTime()) {
				changedMidScan = true
				break
			}
		}
		if changedMidScan {
			s.markUnreadable(relDir, rel)
			if len(s.previous[rel]) > 0 {
				s.skipFile(rel)
			}
			continue
		}
		for _, r := range change.Rows {
			r.Cue.Local.Sheet = signature
		}
		if err = s.l.st.PublishCue(s.ctx, s.scan, change); err != nil {
			return err
		}
		// Keep the displaced cuts available across roots of this scan, under
		// the album rather than the path now occupied by another recording.
		if old := change.Displaced; old != nil && len(s.previous[rel]) > 0 {
			s.previous[old.ParkedPath()] = s.previous[rel]
			delete(s.previous, rel)
		}
		// This scan may still come to the place the album left.
		if from := change.MovedFrom; from != "" {
			delete(s.previous, from)
			delete(s.known, from)
		}
		if flacIdx != nil && change.Asset != nil {
			s.l.flacCache.put(flacCacheKey(change.Asset.ID, change.Asset.Size, change.Asset.Modified), flacIdx)
		}
		s.record(rel, len(change.Rows), len(change.Rows), len(change.Drop))
	}
	return nil
}
func (s *cueScan) skipFile(rel string) {
	if s.skip == nil {
		s.skip = map[string]bool{}
	}
	s.skip[rel] = true
}
func (s *cueScan) record(rel string, n, added, dropped int) {
	s.skipFile(rel)
	s.l.mu.Lock()
	s.root.Tracks += n
	s.l.seen++
	s.rep.Added += added
	s.rep.Removed += int64(dropped)
	s.l.mu.Unlock()
}

type badAlbum struct{ error }
type readAlbumErr struct{ error }

func invalidAlbum(err error) error {
	if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
		return err
	}
	var pe *os.PathError
	if errors.As(err, &pe) {
		return readAlbumErr{err}
	}
	return badAlbum{err}
}

// A WAV signature excludes tags and padding. Only probe small PCM windows.
func wavKey(f *os.File, w *media.WAV) (string, error) {
	h := sha256.New()
	fmt.Fprintf(h, "%x/%d", w.Format, w.Samples)
	n := w.Align * w.Samples
	block := min(n, 32768)
	for _, start := range []int64{0, (n - block) / 2, n - block} {
		if _, err := io.CopyN(h, io.NewSectionReader(f, w.Data+start, block), block); err != nil {
			return "", err
		}
	}
	return fmt.Sprintf("%x", h.Sum(nil)), nil
}

// audioKey is the fingerprint album would give this file, "" for one that is not
// a readable WAV or FLAC. Without an MD5 the FLAC frames have to be read through.
func (s *cueScan) audioKey(rel string) (string, error) {
	f, err := os.Open(s.l.File(rel))
	if err != nil {
		return "", err
	}
	defer f.Close()
	fi, err := f.Stat()
	if err != nil {
		return "", err
	}
	var key string
	switch strings.ToLower(path.Ext(rel)) {
	case ".wav":
		var w *media.WAV
		if w, err = media.ReadWAV(f, fi.Size()); err == nil {
			key, err = wavKey(f, w)
		}
	case ".flac":
		var info mediaflac.StreamInfo
		if info, _, err = mediaflac.ReadInfo(f, fi.Size()); err == nil {
			if key = flacMD5Key(info); key == "" {
				var idx *mediaflac.Index
				if idx, err = mediaflac.BuildIndex(s.ctx, f, fi.Size()); err == nil {
					key, err = idx.Fingerprint(f)
				}
			}
		}
	}
	if err != nil && (s.ctx.Err() != nil || isAudioReadErr(err)) {
		return "", err
	}
	return key, nil
}

func flacMD5Key(info mediaflac.StreamInfo) string {
	if !info.HasMD5() || info.TotalSamples <= 0 {
		return ""
	}
	h := sha256.New()
	fmt.Fprintf(h, "flac-md5/%d/%d/%d/%d/%x", info.SampleRate, info.Channels, info.BitsPerSample, info.TotalSamples, info.MD5)
	return fmt.Sprintf("%x", h.Sum(nil))
}

// vacated: this album's audio is no longer at its recorded place. A permission or
// mount error proves nothing, and a copy still in place is in use.
func (s *cueScan) vacated(a store.CueAsset) bool {
	if a.Path == "" {
		return true
	}
	key, err := s.audioKey(a.Path)
	if err != nil {
		return errors.Is(err, fs.ErrNotExist)
	}
	return key != a.Fingerprint
}

func (s *cueScan) priorCuts(a store.CueAsset) []store.TrackRow {
	if a.Path == "" {
		return s.previous[a.ParkedPath()]
	}
	return s.previous[a.Path]
}

// identify decides which album the audio with this key is; here is the one
// recorded at its path. The audio comes first: another album known by exactly
// this key is that album, once it has left its own place. Only audio never seen
// before may be a new rip of the album here, as long as its songs, or the whole
// file standing in for them, are still indexed. aside: here must give up its path.
func (s *cueScan) identify(here store.CueAsset, scope, rel, key string) (a store.CueAsset, aside bool, err error) {
	if here.ID != "" && here.Fingerprint == key {
		return here, false, nil
	}
	same, err := s.l.st.CueAssetsByAudio(s.ctx, scope, key)
	if err != nil {
		return a, false, err
	}
	// Copies of one recording differ only in who refers to them. Prefer an album
	// whose cuts, or the whole file standing in for them, are still listed, then
	// the most recently parked one (falling back to the oldest when parked in the
	// same scan), then the oldest former copy.
	rank := func(c store.CueAsset) int {
		switch {
		case len(s.priorCuts(c)) > 0 || c.Path != "" && lentNumber(c, s.known[c.Path].ID):
			return 2
		case c.Path == "":
			return 1
		default:
			return 0
		}
	}
	better := func(cand, cur store.CueAsset) bool {
		if cur.ID == "" {
			return true
		}
		rc, ra := rank(cand), rank(cur)
		if rc != ra {
			return rc > ra
		}
		return rc == 1 && cand.ParkedScan > cur.ParkedScan
	}
	for _, c := range same {
		if better(c, a) && s.vacated(c) {
			a = c
		}
	}
	if here.ID == "" || len(same) > 0 {
		return a, here.ID != "", nil
	}
	if len(s.previous[rel]) > 0 || lentNumber(here, s.known[rel].ID) {
		return here, false, nil
	}
	return a, true, nil
}

// lentNumber: a whole file standing in for this album uses the number of a song.
func lentNumber(a store.CueAsset, id int64) bool {
	for _, n := range a.TrackIDs {
		if id > 0 && n == id {
			return true
		}
	}
	return false
}

func (s *cueScan) album(f *os.File, fi fs.FileInfo, rel string, g cue.File, names []string, groups map[string]cue.File) (store.CueChange, *mediaflac.Index, error) {
	var c store.CueChange
	whole := store.TrackRow{Path: rel, Root: s.root.Name}
	s.l.scopeLocal(&whole)
	here, err := s.l.st.CueAsset(s.ctx, whole.ListRoot, rel)
	if err != nil {
		return c, nil, err
	}
	var a store.CueAsset
	var aside bool
	ext := strings.ToLower(path.Ext(rel))
	var w *media.WAV
	var flacIdx *mediaflac.Index
	var rate, bits int
	var total int64
	var key string
	var starts []int64

	switch ext {
	case ".wav":
		w, err = media.ReadWAV(f, fi.Size())
		if err != nil {
			return c, nil, invalidAlbum(err)
		}
		rate, bits, total = w.Rate, w.Bits, w.Samples
		starts, err = g.Starts(rate, total)
		if err != nil {
			return c, nil, badAlbum{err}
		}
		key, err = wavKey(f, w)
		if err != nil {
			return c, nil, invalidAlbum(err)
		}
	case ".flac":
		info, audioStart, err := mediaflac.ReadInfo(f, fi.Size())
		if err != nil {
			return c, nil, invalidAlbum(err)
		}
		// 头文件已有总采样数时，先验 CUE 时间点，明显不匹配（如 4 分半配 37 分钟）立即拒绝，不扫整碟。
		if info.TotalSamples > 0 {
			if _, err = g.Starts(info.SampleRate, info.TotalSamples); err != nil {
				return c, nil, badAlbum{err}
			}
		}
		// 若文件未变且已有持久化帧索引（含同目录改 CUE 或带 MD5 的整体挪动目录），直接复用。
		a = here
		if md5Key := flacMD5Key(info); md5Key != "" {
			if a, _, err = s.identify(here, whole.ListRoot, rel, md5Key); err != nil {
				return c, nil, err
			}
		}
		if a.ID != "" && a.Size == fi.Size() && a.Modified == fi.ModTime().UnixNano() {
			cacheKey := flacCacheKey(a.ID, a.Size, a.Modified)
			if cached := s.l.flacCache.get(cacheKey); cached != nil && cached.AudioStart == audioStart && cached.Info == info {
				flacIdx = cached
			} else if raw, gotSize, gotMod, err := s.l.st.CueFrames(s.ctx, a.ID); err == nil && len(raw) > 0 && gotSize == a.Size && gotMod == a.Modified {
				if parsed, uerr := mediaflac.UnmarshalIndex(raw); uerr == nil && parsed.AudioStart == audioStart && parsed.Info == info {
					flacIdx = parsed
				}
			}
		}
		if flacIdx == nil {
			flacIdx, err = mediaflac.BuildIndex(s.ctx, f, fi.Size())
			if err != nil {
				return c, nil, invalidAlbum(err)
			}
			c.Frames = flacIdx.Marshal()
		}
		rate, bits, total = flacIdx.Info.SampleRate, flacIdx.Info.BitsPerSample, flacIdx.TotalSamples
		starts, err = g.Starts(rate, total)
		if err != nil {
			return c, nil, badAlbum{err}
		}
		key, err = flacIdx.Fingerprint(f)
		if err != nil {
			return c, nil, invalidAlbum(err)
		}
	default:
		return c, nil, badAlbum{errors.New("暂不支持该编码")}
	}

	if a, aside, err = s.identify(here, whole.ListRoot, rel, key); err != nil {
		return c, nil, err
	}
	prior := s.known[rel]
	c.Replace = map[string][]store.TrackRow{}
	var stands []string // where lists may still name this album as a whole
	if aside {
		// Lists naming the absent album as a whole go with it. A whole file that
		// arrived before its sheet is the new album's, so only marked entries move.
		c.Displaced, c.Vacated = &here, whole.ListPath()
		c.VacateAll = prior.ID == 0 || lentNumber(here, prior.ID)
		if len(here.TrackIDs) == 0 { // split by 1.32.0
			here.TrackIDs = map[string]int64{}
		}
		// PublishCue drops these in the parking transaction. A read error
		// elsewhere in the root may prevent DropUnseen from ever running.
		for _, t := range s.previous[rel] {
			here.TrackIDs[t.Path] = t.ID
			c.Drop = append(c.Drop, t.ID)
		}
		if lentNumber(here, prior.ID) {
			c.Drop = append(c.Drop, prior.ID)
			prior = store.TrackRow{}
		}
	}
	if a.ID == "" {
		var id [16]byte
		rand.Read(id[:])
		a.ID = fmt.Sprintf("%x", id)
	} else if a.Path == "" {
		stands = append(stands, a.ParkedPath())
	}
	old := s.priorCuts(a)
	// 先复制再删原件时，两处整轨都可能在库里。原编号在旧目录那一份上。
	if original := s.known[a.Path]; a.Path != rel && original.ID != 0 {
		if prior.ID != 0 {
			c.Drop = append(c.Drop, prior.ID)
		}
		prior = original
	}
	_, _ = f.Seek(0, io.SeekStart)
	meta, _ := audio.ReadMeta(f, ext, fi.Size())
	album := cmp.Or(g.Album, meta.Album, path.Base(path.Dir(rel)))
	if album == "." {
		album = ""
	}
	albumArtist := cmp.Or(g.Artist, meta.AlbumArtist)
	cover := s.covers.cover(whole, meta.Picture)
	parent := ""
	if whole.ListRel != "" {
		parent = s.root.Name
	}
	var members []store.TrackRow
	used := map[string]bool{}
	matched := cueMatches(a, starts)
	for i, tr := range g.Tracks {
		start, end := starts[i], starts[i+1]
		p := matched[i]
		if !virtual(p) {
			// 初次拆分仍以采样号命名。后来补入的歌不能复用曾经分配过的路径，
			// 即使原来的歌已改过起点或已经从这份 CUE 里删掉。
			name := fmt.Sprintf("%d%s", start, ext)
			if len(a.Members) > 0 {
				var id [16]byte
				rand.Read(id[:])
				name = fmt.Sprintf("%x%s", id, ext)
			}
			p = path.Join(parent, "@cue", a.ID, name)
		}
		title := cmp.Or(tr.Title, fmt.Sprintf("第 %02d 轨", tr.No))
		artist := cmp.Or(tr.Artist, g.Artist, meta.Artist)
		t := store.TrackRow{Path: p, Root: whole.Root, Format: formats[ext], Title: title, Artist: artist, Album: album, TrackNo: tr.No, DiscNo: cmp.Or(g.Disc, meta.DiscNo), Tagged: tr.Title != "", Cover: cover, SampleRate: rate, Bits: bits, DurationMS: ((end-start)*1000 + int64(rate)/2) / int64(rate), MTimeMS: fi.ModTime().UnixMilli(), AddedMS: min(fi.ModTime().UnixMilli(), time.Now().UnixMilli())}
		t.AlbumID = localAlbumID(t.Root, rel, album, albumArtist)
		if single, ok := s.single(t, rel, names, groups, used); ok {
			used[single.Path] = true
			members = append(members, single)
			continue
		}
		before := s.known[p]
		if before.ID == 0 {
			before = prior
		}
		if before.ID > 0 {
			t.Favorite = before.Favorite
			t.AddedMS = before.AddedMS
			if t.Cover == "" && strings.HasPrefix(before.Cover, NetCover) {
				t.Cover = before.Cover
			}
		}
		local := &media.Local{Path: rel, Size: fi.Size(), Modified: fi.ModTime().UnixNano(), Start: start, End: end}
		var codecTag string
		if w != nil {
			local.WAV = w
			_, t.Size = w.Slice(f, start, end)
			codecTag = "wav1"
		} else {
			local.FLAC = &media.FLACTags{AlbumArtist: albumArtist, Date: g.Date, Genre: g.Genre}
			trView, err := mediaflac.OpenTrack(f, flacIdx, start, end, flacTagsOf(t, albumArtist, g.Date, g.Genre))
			if err != nil {
				return c, nil, invalidAlbum(err)
			}
			t.Size = trView.Size()
			codecTag = "flac1"
		}
		version, _ := json.Marshal([]any{codecTag, key, local.Modified, start, end, t.Title, t.Artist, t.Album, albumArtist, t.TrackNo, t.DiscNo, g.Date, g.Genre})
		t.Cue = &media.Cue{Local: local, CacheID: a.ID, Version: fmt.Sprintf("%x", sha256.Sum256(version))}
		s.l.scopeLocal(&t)
		members = append(members, t)
		c.Rows = append(c.Rows, t)
		used[p] = true
	}
	if prior.ID > 0 {
		// 旧版整轨的编号交给首轨。临时整轨借来的编号只还给原来的单曲，
		// 前面可能有实体单曲，也可能在缺少 CUE 期间补入了新歌。
		var dest string
		if len(a.TrackIDs) == 0 && members[0].Cue != nil {
			dest = members[0].Path
		}
		for _, r := range c.Rows {
			if a.TrackIDs[r.Path] == prior.ID {
				dest = r.Path
				break
			}
		}
		if dest != "" && s.known[dest].ID == 0 {
			c.From, c.To = prior.Path, dest
		} else {
			c.Drop = append(c.Drop, prior.ID)
		}
	}
	c.Replace[whole.ListPath()] = members
	// 退回期间新加的整轨没有暂存的单曲，也要从旧路径展开。
	if a.Path != "" && a.Path != rel {
		previousWhole := store.TrackRow{Path: a.Path}
		s.l.scopeLocal(&previousWhole)
		stands = append(stands, previousWhole.ListPath())
	}
	for _, p := range stands {
		c.Replace[p] = members
	}
	for _, t := range old {
		if !used[t.Path] {
			if a.Path != "" { // parked cuts were already removed
				c.Drop = append(c.Drop, t.ID)
			}
			if idx := slices.Index(matched, t.Path); idx >= 0 {
				// 同一首改用实体单曲。
				c.Replace[t.ListPath()] = members[idx : idx+1]
			} else if len(a.Members) != len(members) {
				// 增删曲目仍按旧起点转移列表，但不挤占已经认出的歌。
				if idx := cueTrackAt(starts, a.Starts, t.Cue.Local.Start); idx >= 0 && matched[idx] == "" {
					c.Replace[t.ListPath()] = members[idx : idx+1]
				}
			}
		}
	}
	if a.Path != rel {
		c.MovedFrom = a.Path
	}
	a.Path, a.Scope, a.Size, a.Modified, a.Fingerprint, a.ParkedScan = rel, whole.ListRoot, fi.Size(), fi.ModTime().UnixNano(), key, 0
	a.Starts = starts
	a.Members = nil
	for _, t := range members {
		a.Members = append(a.Members, t.Path)
	}
	c.Asset = &a
	return c, flacIdx, nil
}

// Prefer an existing single only for a unique title and compatible recording.
func (s *cueScan) single(t store.TrackRow, rel string, candidates []string, groups map[string]cue.File, used map[string]bool) (store.TrackRow, bool) {
	var match store.TrackRow
	if !t.Tagged {
		return match, false
	}
	for _, name := range candidates {
		if _, album := groups[name]; album {
			continue
		}
		p := path.Join(path.Dir(rel), name)
		if used[p] {
			continue
		}
		r := s.known[p]
		if r.ID == 0 {
			m, err := audio.ReadFile(s.l.File(p), strings.ToLower(path.Ext(p)))
			if err != nil {
				continue
			}
			title, artist := audio.FromName(p)
			r = store.TrackRow{Path: p, Title: cmp.Or(m.Title, title), Artist: cmp.Or(m.Artist, artist), Album: m.Album, TrackNo: m.TrackNo, DurationMS: m.Duration.Milliseconds()}
			s.l.scopeLocal(&r)
		}
		if names.Norm(t.Title) != names.Norm(r.Title) || r.TrackNo > 0 && r.TrackNo != t.TrackNo || r.Artist != "" && t.Artist != "" && names.Norm(r.Artist) != names.Norm(t.Artist) || r.DurationMS <= 0 || r.DurationMS-t.DurationMS >= 2000 || t.DurationMS-r.DurationMS >= 2000 {
			continue
		}
		if match.Path != "" {
			return store.TrackRow{}, false
		}
		match = r
	}
	return match, match.Path != ""
}

// Starts 末项是整轨终点。虚拟路径是身份，路径里的采样号可能早已过时。
func cueMatches(a store.CueAsset, starts []int64) []string {
	n := len(starts) - 1
	matched := make([]string, n)
	if len(a.Starts) != len(a.Members)+1 {
		return matched
	}
	old := a.Starts[:len(a.Members)]
	for i, start := range starts[:n] {
		if j, ok := slices.BinarySearch(old, start); ok {
			matched[i] = a.Members[j]
		}
	}
	// 数量相同且新旧切点都没有碰到相邻轨的起点，才按原序号认作校正。
	if len(old) == n {
		for i, start := range starts[:n] {
			if matched[i] != "" || start >= a.Starts[i+1] || old[i] >= starts[i+1] {
				continue
			}
			if i > 0 && (start <= old[i-1] || old[i] <= starts[i-1]) {
				continue
			}
			matched[i] = a.Members[i]
		}
	}
	return matched
}

// 新区间内只有这一个旧起点时才有唯一的列表去向。
func cueTrackAt(starts, previous []int64, start int64) int {
	i, exact := slices.BinarySearch(starts, start)
	if exact || i == len(starts) || len(previous) < 2 {
		return -1
	}
	// 首轨前隙变长时，旧起点落在所有新区间之前。只有首轨终点没变，
	// 才能排除首轨被拆分或与下一首合并的情况。
	if i == 0 {
		if start == previous[0] && starts[1] == previous[1] {
			return 0
		}
		return -1
	}
	previous = previous[:len(previous)-1] // 不计整轨终点
	a, _ := slices.BinarySearch(previous, starts[i-1])
	b, _ := slices.BinarySearch(previous, starts[i])
	if b-a != 1 {
		return -1
	}
	return i - 1
}

func (s *cueScan) finish() error {
	for _, t := range s.restore {
		if s.unreadableDirs[path.Dir(t.Path)] {
			continue
		}
		rows := s.previous[t.Path]
		s.l.scopeLocal(&t)
		a, err := s.l.st.CueAsset(s.ctx, t.ListRoot, t.Path)
		if err != nil {
			return err
		}
		same := len(rows) > 0
		if same && a.ID != "" {
			key, err := s.audioKey(t.Path)
			if s.ctx.Err() != nil {
				return s.ctx.Err()
			}
			if err != nil {
				s.markUnreadable(path.Dir(t.Path), t.Path)
				continue
			}
			same = key == a.Fingerprint
		}
		c := store.CueChange{Asset: &a, Collapse: true, Rows: []store.TrackRow{t}, Replace: map[string][]store.TrackRow{}}
		slices.SortFunc(rows, func(a, b store.TrackRow) int { return cmp.Compare(a.Cue.Local.Start, b.Cue.Local.Start) })
		// 1.32.0 已经拆好的专辑描述里还没有编号，退回整轨时从现有记录补齐。
		if !same {
			if len(a.TrackIDs) == 0 {
				a.TrackIDs = make(map[string]int64, len(rows))
			}
			for _, r := range rows {
				a.TrackIDs[r.Path] = r.ID
				c.Drop = append(c.Drop, r.ID)
			}
			c.Collapse = false
			if a.ID != "" {
				c.Asset, c.Displaced, c.Vacated, c.VacateAll = nil, &a, t.ListPath(), true
			}
		} else {
			a.TrackIDs = make(map[string]int64, len(rows))
			for i, r := range rows {
				a.TrackIDs[r.Path] = r.ID
				if i == 0 {
					c.From, c.To = r.Path, t.Path
				} else {
					c.Drop = append(c.Drop, r.ID)
				}
				t.Favorite = t.Favorite || r.Favorite
				c.Replace[r.ListPath()] = []store.TrackRow{t}
			}
		}
		c.Rows[0] = t
		if err := s.l.st.PublishCue(s.ctx, s.scan, c); err != nil {
			return err
		}
		if old := c.Displaced; old != nil && len(rows) > 0 {
			s.previous[old.ParkedPath()] = rows
			delete(s.previous, t.Path)
		}
	}
	return nil
}

func (l *Library) loadFLACIndex(ctx context.Context, assetID string, size, modified int64) (*mediaflac.Index, error) {
	return l.loadFLACIndexWith(ctx, assetID, size, modified, l.st.CueFrames)
}

func (l *Library) loadFLACIndexWith(ctx context.Context, assetID string, size, modified int64, read func(context.Context, string) ([]byte, int64, int64, error)) (*mediaflac.Index, error) {
	key := flacCacheKey(assetID, size, modified)
	if idx := l.flacCache.get(key); idx != nil {
		return idx, nil
	}
	raw, gotSize, gotMod, err := read(ctx, assetID)
	if err != nil {
		return nil, err
	}
	if gotSize != size || gotMod != modified {
		return nil, errors.New("整轨已变更，请重新扫描")
	}
	idx, err := mediaflac.UnmarshalIndex(raw)
	if err != nil {
		return nil, err
	}
	l.flacCache.put(key, idx)
	return idx, nil
}

func (l *Library) openLocalFile(ctx context.Context, t store.TrackRow) (*os.File, error) {
	loc := t.Cue.Local
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	if cur, ok := l.cueAt(t.Path); !ok || cur.Cue.Version != t.Cue.Version {
		return nil, os.ErrNotExist
	}
	file := l.File(loc.Path)
	root, err := os.OpenRoot(filepath.Dir(file))
	if err != nil {
		return nil, err
	}
	defer root.Close()
	f, err := root.Open(filepath.Base(file))
	if err != nil {
		return nil, err
	}
	fi, err := f.Stat()
	if err != nil || fi.Size() != loc.Size || fi.ModTime().UnixNano() != loc.Modified {
		f.Close()
		return nil, errors.New("整轨已变更，请重新扫描")
	}
	return f, nil
}

func (l *Library) openLocalFLACTrack(ctx context.Context, t store.TrackRow) (*mediaflac.Track, *os.File, error) {
	loc := t.Cue.Local
	if loc == nil || loc.FLAC == nil {
		return nil, nil, errors.New("不是 FLAC 分轨")
	}
	idx, err := l.loadFLACIndex(ctx, t.Cue.CacheID, loc.Size, loc.Modified)
	if err != nil {
		return nil, nil, err
	}
	f, err := l.openLocalFile(ctx, t)
	if err != nil {
		return nil, nil, err
	}
	tr, err := mediaflac.OpenTrack(f, idx, loc.Start, loc.End, flacTagsOf(t, loc.FLAC.AlbumArtist, loc.FLAC.Date, loc.FLAC.Genre))
	if err != nil || tr.Size() != t.Size {
		f.Close()
		if err == nil {
			err = errors.New("分轨长度已变更")
		}
		return nil, nil, err
	}
	return tr, f, nil
}

func (l *Library) localFLACLayout(ctx context.Context, t store.TrackRow) (*media.FLACLayout, error) {
	tr, f, err := l.openLocalFLACTrack(ctx, t)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	layout := tr.Layout()
	return &media.FLACLayout{
		StreamInfo: layout.StreamInfo,
		AudioStart: layout.AudioStart,
		Sizes:      layout.Sizes,
		Samples:    layout.Samples,
	}, nil
}

func (l *Library) openLocalCue(ctx context.Context, t store.TrackRow) (media.Reader, error) {
	loc := t.Cue.Local
	if loc.FLAC != nil {
		tr, f, err := l.openLocalFLACTrack(ctx, t)
		if err != nil {
			return nil, err
		}
		return struct {
			io.ReaderAt
			io.Closer
		}{tr, f}, nil
	}
	if loc.WAV == nil {
		return nil, errors.New("不支持的本地分轨类型")
	}
	f, err := l.openLocalFile(ctx, t)
	if err != nil {
		return nil, err
	}
	r, n := loc.WAV.Slice(f, loc.Start, loc.End)
	if n != t.Size {
		f.Close()
		return nil, errors.New("分轨长度已变更")
	}
	return struct {
		io.ReaderAt
		io.Closer
	}{r, f}, nil
}

func (x *index) cueAliases(ctx context.Context, st *store.Store) error {
	albums, err := st.CueAlbums(ctx)
	if err != nil {
		return err
	}
	for _, a := range albums {
		if _, whole := x.byPath[a.Path]; whole {
			continue
		}
		scope := x.listRoot
		if top, _, ok := strings.Cut(a.Path, "/"); ok && x.extraScopes[top] != "" {
			scope = x.extraScopes[top]
		}
		if scope != a.Scope {
			continue
		}
		var ids []int
		for _, p := range a.Members {
			if i, ok := x.byPath[p]; ok {
				ids = append(ids, i)
			}
		}
		if len(ids) == len(a.Members) && len(ids) > 0 {
			if x.cuePaths == nil {
				x.cuePaths = map[string][]int{}
			}
			x.cuePaths[a.Path] = ids
		}
	}
	return nil
}
