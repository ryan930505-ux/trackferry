// Package library indexes the read-only music directory and answers "which file is this
// song". The directory may hold several roots (one per mounted library); each is scanned
// and reported separately, so a folder the service may not read shows up as exactly that
// instead of as missing songs.
package library

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log/slog"
	"maps"
	"os"
	"path"
	"path/filepath"
	"runtime/debug"
	"slices"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"trackferry/internal/audio"
	"trackferry/internal/names"
	"trackferry/internal/store"
)

// Playable formats by extension; anything else speakers cannot decode and is not indexed.
var formats = map[string]string{".mp3": "mp3", ".flac": "flac", ".m4a": "m4a", ".aac": "aac", ".ogg": "ogg", ".wav": "wav", ".strm": "strm"}

func isM3UExt(ext string) bool {
	return ext == ".m3u8" || ext == ".m3u"
}

func isScannableExt(ext string) bool {
	return formats[ext] != "" || isM3UExt(ext)
}

// RootReport is one root's share of a scan.
type RootReport struct {
	Name       string   `json:"name"` // "" = files directly in the music directory
	Tracks     int      `json:"tracks"`
	ByName     int      `json:"by_name"`    // no tags: named after the file
	Unreadable int      `json:"unreadable"` // files or folders without permission
	Damaged    int      `json:"damaged"`    // unrecognised contents; indexed by name when possible
	Error      string   `json:"error,omitempty"`
	Samples    []string `json:"samples"` // a few unreadable or damaged paths
	done       bool
}

// Report describes a scan.
type Report struct {
	StartedMS  int64  `json:"started_ms"`
	FinishedMS int64  `json:"finished_ms,omitempty"`
	Error      string `json:"error,omitempty"`
	Added      int    `json:"added"` // new or changed files read
	Removed    int64  `json:"removed"`
	Source     string `json:"source,omitempty"` // a server's kind | files | off
	Total      int    `json:"total,omitempty"`  // songs the server reports
	CuePending int    `json:"cue_pending,omitempty"`
	Skipped    int    `json:"skipped,omitempty"` // formats or CUE parts speakers cannot play
	// SkippedBy counts them by why: cue, format, dts, broken; SkippedSome names a few of each.
	SkippedBy   map[string]int      `json:"skipped_by,omitempty"`
	SkippedSome map[string][]string `json:"skipped_some,omitempty"`
	Roots       []RootReport        `json:"roots"`
	// Parts are the servers read, one report each, when the library has more than one
	// source; the counts above add them up.
	Parts []*Report `json:"parts,omitempty"`
}

// clone copies a report being written, to read it outside the lock.
func (r *Report) clone() *Report {
	c := *r
	c.Roots = append([]RootReport{}, r.Roots...)
	c.SkippedBy, c.SkippedSome = maps.Clone(r.SkippedBy), maps.Clone(r.SkippedSome)
	c.Parts = make([]*Report, 0, len(r.Parts))
	for _, p := range r.Parts {
		c.Parts = append(c.Parts, p.clone())
	}
	return &c
}

// Status is the library as a whole.
type Status struct {
	Running  bool    `json:"running"`
	Seen     int     `json:"seen"` // files looked at by the running scan
	Tracks   int     `json:"tracks"`
	Artists  int     `json:"artists"`
	Last     *Report `json:"last"`
	Progress *Report `json:"progress,omitempty"`
	// EmptySince is when the music folder was first read empty while tracks were still indexed
	// (ms); they go after EmptyGrace of empty reads, or when asked.
	EmptySince int64 `json:"empty_since,omitempty"`
}

// EmptyGrace is how long the music folder must keep reading empty before its tracks leave the
// index: a network share that drops for a while still shows the folder, with nothing in it.
const EmptyGrace = 24 * time.Hour

const settingEmptySince = "library.empty_since"

// Server prefix → IDs missing from one uncertain scan.
type missingByServer map[string]map[int64]bool

// Library is safe for concurrent use.
type Library struct {
	dir    string
	extras []ExtraFolder // read besides dir, see extra.go
	st     *store.Store
	log    *slog.Logger
	// Servers are the music servers that may provide the library; the one switched on does,
	// and the music directory is then not scanned.
	Servers       []Server
	CueCache      CueCache
	cueJobs       chan *cueBatch
	cueGeneration atomic.Uint64
	// FolderBlock says why the music folder cannot serve ("" when it can); nil: it always can.
	FolderBlock func() string

	mu                    sync.RWMutex
	scanMu                sync.Mutex
	missing               missingByServer // mu guards replacement, scanMu guards the contents
	loadMu                sync.Mutex
	idx                   *index
	formatPrefs           FormatPrefs
	marks                 map[string]bool // favourites kept here, by path; nil: each song's own
	favoriteDone          map[int64]bool  // favourite versions saved but not yet reached: an earlier one is still on its way
	combinedMarks         bool
	onLoad                func(context.Context) // 每次 Load 完成后重算本地收藏等派生标记
	randomExcluded        map[string]bool       // paths excluded from automatic music
	randomExcludedFolders map[string][]string   // scoped folder key to last known members
	randomRevision        uint64
	randomCache           struct {
		index    *index
		revision uint64
		blocked  map[int]bool
	}
	round struct {
		mu             sync.Mutex // 只串行算这一轮，不占曲库锁
		born           int64
		revision, seed uint64
		ids            []int64
	}
	loaded  bool // idx is what the database holds
	running bool
	seen    int
	cur     *Report
	last    *Report
	trigger chan struct{}
	retimed chan struct{}      // the interval was changed
	cancel  context.CancelFunc // stops the running scan
	loadAt  time.Time          // when a running scan last refreshed the index
	empty   time.Time          // the folder read empty from then on, tracks still indexed
	forget  bool               // the next scan drops the tracks of an empty folder at once

	mvs mvState // which songs have videos, see video.go

	thumbs      string // where small covers are kept
	thumbsGrew  func()
	thumbWrites atomic.Int64

	flacCache flacIndexCache // 仅在打开本地 FLAC 分轨时按需填充，无 CUE 曲库不占内存
}

// New returns a Library over dir. Call Run to load the index and keep it fresh.
func New(dir string, st *store.Store, log *slog.Logger) *Library {
	return &Library{dir: dir, st: st, log: log, idx: newIndex(nil), trigger: make(chan struct{}, 1), retimed: make(chan struct{}, 1),
		cueJobs: make(chan *cueBatch, 1), missing: make(missingByServer), mvs: mvState{wake: make(chan struct{}, 1)}}
}

// Dir 返回当前生效的音乐文件夹路径。
func (l *Library) Dir() string {
	l.mu.RLock()
	defer l.mu.RUnlock()
	return l.dir
}

const settingIndexedRoot = "library.indexed_root"
const settingOriginalRoot = "library.original_root"
const rootAliasPrefix = "library.moved_root."

// The first music root owns legacy relative references. Further roots get
// a private namespace. Reopening a previously used directory restores its references.
func (l *Library) listRoot(ctx context.Context, dir string) (string, error) {
	original, err := l.st.Setting(ctx, settingOriginalRoot)
	if err != nil {
		return "", err
	}
	if original == "" {
		original, err = l.st.Setting(ctx, settingIndexedRoot)
		if err != nil {
			return "", err
		}
		if original == "" {
			original = rootSignature(l.Dir())
		}
		if err = l.st.SetSetting(ctx, settingOriginalRoot, original); err != nil {
			return "", err
		}
	}
	sig := rootSignature(dir)
	if alias, err := l.st.Setting(ctx, rootAliasPrefix+sig); err != nil {
		return "", err
	} else if alias != "" {
		sig = alias
	}
	if original == sig {
		return "", nil
	}
	return sig, nil
}

func (l *Library) ListRoot() string    { return l.index().listRoot }
func (l *Library) IndexVersion() int64 { return l.index().version }

func rootSignature(dir string) string {
	return fmt.Sprintf("%x", sha256.Sum256([]byte(filepath.Clean(dir))))
}

// BindMusicRoot also handles a changed mount configured outside the web UI: it is
// taken as the same music moved. Switching to other music is done in the page.
func (l *Library) BindMusicRoot(ctx context.Context) error {
	if _, err := l.listRoot(ctx, l.Dir()); err != nil {
		return err
	}
	prev, err := l.st.Setting(ctx, settingIndexedRoot)
	if err != nil {
		return err
	}
	sig := rootSignature(l.Dir())
	if prev == sig {
		return nil
	}
	settings := map[string]string{settingIndexedRoot: sig}
	if existing, err := l.st.Setting(ctx, rootAliasPrefix+sig); err != nil {
		return err
	} else if existing == "" {
		// A path changed outside the page (a new mount point, the fnOS wizard) is
		// usually the same music moved: keep its favourites and rules, as before.
		source := sig
		if original, err := l.st.Setting(ctx, settingOriginalRoot); err != nil {
			return err
		} else if prev != "" && sig != original {
			source = prev
			if alias, err := l.st.Setting(ctx, rootAliasPrefix+prev); err != nil {
				return err
			} else if alias != "" {
				source = alias
			}
		}
		settings[rootAliasPrefix+sig] = source
	}
	if prev != "" {
		settings[settingEmptySince] = ""
	}
	_, err = l.st.SwitchMusicRoot(ctx, settings, prev != "", -1)
	return err
}

// SwitchDir serializes a root change with scans and background index reloads.
// Validate before saving. A missing default mount is allowed when clearing an override.
func (l *Library) SwitchDir(ctx context.Context, override, dir string, setStream func(string)) error {
	return l.ChangeMusicDir(ctx, override, dir, false, setStream)
}

// A move preserves the original root identity only when explicitly requested.
func (l *Library) ChangeMusicDir(ctx context.Context, override, dir string, move bool, setStream func(string)) error {
	if override != "" || dir != "/music" {
		if fi, err := os.Stat(dir); err != nil || !fi.IsDir() {
			return ErrSourceRule("目录不存在或没有读取权限，请核对路径和授权后重试。")
		}
		f, err := os.Open(dir)
		if err != nil {
			return ErrSourceRule("目录不存在或没有读取权限，请核对路径和授权后重试。")
		}
		_, err = f.Readdirnames(1)
		f.Close()
		if err != nil && !errors.Is(err, io.EOF) {
			return ErrSourceRule("请选择可读取的音乐文件夹。")
		}
		for _, f := range l.ExtraFolders() {
			if overlap(dir, f.Dir) {
				return ErrSourceRule("和另外添加的 " + f.Dir + " 是同一个或互相包含，先移除那一个再换。")
			}
		}
	}
	l.mu.RLock()
	cancel := l.cancel
	l.mu.RUnlock()
	if cancel != nil {
		cancel()
	}
	l.scanMu.Lock()
	defer l.scanMu.Unlock()
	defer l.Rescan()
	l.loadMu.Lock()
	defer l.loadMu.Unlock()
	settings := map[string]string{SettingFolderDir: override, settingIndexedRoot: rootSignature(dir)}
	changed := filepath.Clean(dir) != filepath.Clean(l.Dir())
	var next *index
	expected := int64(-1)
	if changed {
		sig := rootSignature(dir)
		existing, err := l.st.Setting(ctx, rootAliasPrefix+sig)
		if err != nil {
			return err
		}
		if move {
			if override == "" {
				return ErrSourceRule("搬迁时请填写新目录")
			}
			source := l.ListRoot()
			original, err := l.st.Setting(ctx, settingOriginalRoot)
			if err != nil {
				return err
			}
			if source == "" {
				source = original
			}
			if source == "" || (existing != "" && existing != source) || (sig == original && source != original) {
				return ErrSourceRule("目标目录已有独立记录，请按切换曲库处理")
			}
			settings[rootAliasPrefix+sig] = source
		} else if existing == "" {
			settings[rootAliasPrefix+sig] = sig
		}
		rows, version, err := l.st.TrackSnapshot(ctx)
		if err != nil {
			return err
		}
		rows = slices.DeleteFunc(rows, func(t store.TrackRow) bool { return !t.Remote() })
		expected = version
		next, err = l.prepareIndex(ctx, rows, version, dir, settings)
		if err != nil {
			return err
		}
		if move {
			next.listRoot = l.ListRoot()
		}
		settings[settingEmptySince] = ""
	}
	published, err := l.st.SwitchMusicRoot(ctx, settings, changed, expected)
	if err != nil {
		return err
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	if changed {
		next.version = published
		if l.marks != nil {
			next.mark(l.marks, l.combinedMarks)
		}
		l.randomCache.index = nil
		l.idx, l.empty, l.forget, l.last, l.seen = next, time.Time{}, false, nil, 0
		l.mvs.scope.Add(1)
		l.reachFavorites()
	}
	l.dir, l.loaded = dir, false
	if setStream != nil {
		setStream(dir)
	}
	return nil
}

// SetLoadHook 注册每次曲库索引加载完成后的回调，用于按最新索引刷新本地收藏红心。
func (l *Library) SetLoadHook(fn func(context.Context)) {
	l.mu.Lock()
	l.onLoad = fn
	l.mu.Unlock()
}

// Load fills the in-memory index from the database.
func (l *Library) Load(ctx context.Context) error {
	l.loadMu.Lock()
	defer l.loadMu.Unlock()
	for attempt := 0; ; attempt++ {
		err := l.loadSnapshot(ctx)
		if !errors.Is(err, store.ErrSnapshotChanged) || attempt >= 2 {
			if err == nil {
				l.mu.RLock()
				hook := l.onLoad
				l.mu.RUnlock()
				if hook != nil {
					hook(ctx)
				}
			}
			return err
		}
	}
}

func (l *Library) loadSnapshot(ctx context.Context) error {
	rows, version, err := l.st.TrackSnapshot(ctx)
	if err != nil {
		return err
	}
	idx, err := l.prepareIndex(ctx, rows, version, l.Dir(), nil)
	if err != nil {
		return err
	}
	var empty time.Time
	if v, _ := l.st.Setting(ctx, settingEmptySince); v != "" {
		if ms, err := strconv.ParseInt(v, 10, 64); err == nil {
			empty = time.UnixMilli(ms)
		}
	}
	l.mu.Lock()
	if l.marks != nil {
		idx = idx.mark(l.marks, l.combinedMarks)
	}
	l.randomCache.index = nil
	if l.idx.version > idx.version {
		l.mu.Unlock()
		return store.ErrSnapshotChanged
	}
	l.idx, l.loaded, l.empty = idx, true, empty
	l.reachFavorites()
	l.mu.Unlock()
	return nil
}

func (l *Library) prepareIndex(ctx context.Context, rows []store.TrackRow, version int64, dir string, switching map[string]string) (*index, error) {
	// Disabled sources stay in SQLite, hidden from playback.
	src := l.Sources(ctx)
	rank := rankOf(src.Order)
	cueScope := ""
	if l.CueCache != nil {
		cueScope = l.CueCache.Scope()
	}
	rows = slices.DeleteFunc(rows, func(t store.TrackRow) bool {
		k := l.sourceOf(t)
		_, on := rank[k]
		return k != "" && !on || t.Cue != nil && t.Cue.Local == nil && t.Cue.Source.Scope != cueScope
	})
	extras := extraScopes(l.ExtraFolders())
	scope, err := l.listRoot(ctx, dir)
	if err != nil {
		return nil, err
	}
	for i := range rows {
		if !rows[i].Remote() {
			rows[i].ListRoot = scope
			// Songs of an extra folder belong to that folder: they stay the same songs when the
			// music folder is changed, and are never taken for another's under the same name.
			if name, inside, ok := strings.Cut(rows[i].Path, "/"); ok && extras[name] != "" {
				rows[i].ListRoot, rows[i].ListRel = extras[name], inside
			}
		}
	}
	sourcePaths := make(map[string]bool)
	paths, settings, err := l.logicalPaths(ctx, rows, sourcePaths)
	if err != nil {
		return nil, err
	}
	var singles, refs map[string]string
	if _, on := rank[KindFeiniu]; on && cueScope != "" {
		files, err := l.st.FeiniuCueFiles(ctx, cueScope)
		if err != nil {
			return nil, err
		}
		singles, refs = feiniuSingles(rows, files)
	}
	rows, twins := l.twin(rows, rank)
	sources := make([]FolderSourceInfo, 0, len(src.Order))
	for _, k := range src.Order {
		name := defaultSourceName(k)
		if srv := l.ServerKind(k); srv != nil {
			name = srv.Name()
		}
		sources = append(sources, FolderSourceInfo{Kind: k, Name: name})
	}
	idx := newIndex(rows).join(twins)
	idx.feiniu = feiniuCues{cueScope, singles, refs}
	idx.version = version
	idx.listRoot, idx.extraScopes = scope, extras
	idx.folderPaths = paths
	for _, source := range sources {
		if available, seen := sourcePaths[source.Kind]; seen && !available {
			idx.missingFolderSources = append(idx.missingFolderSources, source.Name)
		}
	}
	idx.withFolders(sources, l.sourceOf)
	if src.Folder {
		if err := idx.cueAliases(ctx, l.st); err != nil {
			return nil, err
		}
	}
	if src.Folder {
		if plRows, perr := l.st.FolderPlaylists(ctx); perr == nil && len(plRows) > 0 {
			idx.withFilePlaylists(plRows)
		}
	}
	if switching != nil {
		maps.Copy(switching, settings)
		switching[settingFolderScope] = folderScopeSignature(src.Order, twins)
	} else if idx.version, err = l.publishFolderScope(ctx, src.Order, twins, settings, len(paths) > 0, version); err != nil {
		return nil, err
	}
	return idx, nil
}

// How often the library is read again, in minutes. 0: only when asked, and at the start.
const (
	settingEvery = "library.every_minutes"
	DefaultEvery = 6 * 60
)

// Minutes lists what may be set.
var Minutes = []int{0, 5, 15, 30, 60, 180, 360, 720, 1440}

// Every is how often the library is read again, in minutes.
func (l *Library) Every(ctx context.Context) int {
	v, _ := l.st.Setting(ctx, settingEvery)
	if n, err := strconv.Atoi(v); err == nil && slices.Contains(Minutes, n) {
		return n
	}
	return DefaultEvery
}

// SetEvery changes it.
func (l *Library) SetEvery(ctx context.Context, minutes int) error {
	if err := l.st.SetSetting(ctx, settingEvery, strconv.Itoa(minutes)); err != nil {
		return err
	}
	select {
	case l.retimed <- struct{}{}:
	default:
	}
	return nil
}

// until is the wait until the next scan; nil: none is due.
func (l *Library) until(ctx context.Context, since time.Time, retry time.Duration) <-chan time.Time {
	wait := retry
	if m := l.Every(ctx); m > 0 {
		every := time.Duration(m) * time.Minute
		if retry == 0 || every < retry {
			wait = every
		}
	}
	if wait == 0 {
		return nil
	}
	return time.After(time.Until(since.Add(wait)))
}

// Run loads the index, scans once, then again every interval or when asked.
func (l *Library) Run(ctx context.Context) {
	if raw, err := l.st.LastScan(ctx); err == nil && raw != "" {
		var r Report
		if json.Unmarshal([]byte(raw), &r) == nil {
			l.mu.Lock()
			l.last = &r
			l.mu.Unlock()
		}
	}
	if err := l.Load(ctx); err != nil {
		l.log.Warn("曲库　索引读不出来", "原因", err)
	}
	l.mvs.mu.Lock()
	l.mvs.runner = true
	l.mvs.mu.Unlock()
	defer func() {
		l.mvs.mu.Lock()
		l.mvs.runner = false
		l.mvs.scanDone = l.mvs.scanSeq
		l.mvs.headsDone = l.mvs.headsSeq
		l.mvs.mu.Unlock()
	}()
	// A stopped library must no longer publish tracks or report active scans.
	var workers sync.WaitGroup
	defer workers.Wait()
	workers.Go(func() { l.runVideoHeads(ctx) })
	if l.CueCache != nil {
		workers.Go(func() { l.runCues(ctx) })
	}
	failed := 0
	for {
		sctx, cancel := context.WithCancel(ctx)
		l.mu.Lock()
		l.cancel = cancel
		l.mu.Unlock()
		retry := time.Duration(0)
		if err := l.guarded(sctx); err != nil && sctx.Err() == nil {
			l.log.Warn("曲库　同步失败", "原因", err)
			// 飞牛 may simply not be up yet: it starts along with us.
			retry = retryAfter << min(failed, 6)
			failed++
		} else {
			failed = 0
		}
		cancel()
		for since, due := time.Now(), false; !due; {
			select {
			case <-ctx.Done():
				return
			case <-l.until(ctx, since, retry):
				due = true
			case <-l.trigger:
				due = true
			case <-l.retimed:
			}
		}
	}
}

// retryAfter is the wait after a first failed scan; it doubles with every further one.
const retryAfter = time.Minute

// guarded is Scan, except that a fault in it is an error.
func (l *Library) guarded(ctx context.Context) (err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("程序出错：%v", p)
			l.log.Error("曲库　程序出错", "原因", fmt.Sprint(p), "位置", string(debug.Stack()))
		}
	}()
	return l.Scan(ctx)
}

func (l *Library) queueScan() {
	l.mvs.mu.Lock()
	if l.mvs.runner {
		l.mvs.scanSeq++
	}
	l.mvs.mu.Unlock()
	select {
	case l.trigger <- struct{}{}:
	default:
	}
}

// Rescan asks Run to scan now. It reports false when a scan is already running.
func (l *Library) Rescan() bool {
	l.mu.RLock()
	running := l.running
	l.mu.RUnlock()
	if running {
		return false
	}
	l.queueScan()
	return true
}

// Restart drops the running scan and starts over (the library's source changed).
func (l *Library) Restart() {
	l.cueGeneration.Add(1)
	l.mu.Lock()
	cancel := l.cancel
	l.loaded = false                  // the next scan reads the index again under the new switches
	l.missing = make(missingByServer) // a running scan can only update its old map
	l.mvs.scope.Add(1)
	l.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	l.queueScan()
}

// Status reports counts and the last or running scan.
func (l *Library) Status() Status {
	l.mu.RLock()
	defer l.mu.RUnlock()
	st := Status{Running: l.running, Seen: l.seen, Tracks: len(l.idx.rows), Artists: len(l.idx.byArtist), Last: l.last}
	if st.Last != nil && st.Last.CuePending > 0 {
		st.Last = st.Last.clone()
	}
	if !l.empty.IsZero() && len(l.idx.rows) > 0 {
		st.EmptySince = l.empty.UnixMilli()
	}
	if l.cur != nil {
		st.Progress = l.cur.clone()
	}
	return st
}

// Size is the number of indexed tracks.
func (l *Library) Size() int {
	l.mu.RLock()
	defer l.mu.RUnlock()
	return len(l.idx.rows)
}

func every[T any](s []T, f func(T) bool) bool {
	for _, v := range s {
		if !f(v) {
			return false
		}
	}
	return true
}

const batch = 200

// Scan reads the library, then the MV folders, which never hold up or fail the songs.
func (l *Library) Scan(ctx context.Context) error {
	l.scanMu.Lock()
	defer l.scanMu.Unlock()
	l.mvs.mu.Lock()
	seq := l.mvs.scanSeq
	l.mvs.scanning = true
	l.mvs.mu.Unlock()
	defer func() {
		l.mvs.mu.Lock()
		l.mvs.scanning = false
		if ctx.Err() == nil && seq > l.mvs.scanDone {
			l.mvs.scanDone = seq
		}
		l.mvs.mu.Unlock()
	}()
	err := l.scan(ctx)
	if ctx.Err() == nil {
		if verr := l.scanMVFolders(ctx); verr != nil && ctx.Err() == nil {
			l.log.Warn("MV　文件夹没有读完，下次再读", "原因", verr)
		}
	}
	l.videosChanged()
	return err
}

// scan walks the music directory once. Unchanged files (same size and time) are not reopened.
func (l *Library) scan(ctx context.Context) (err error) {
	started := time.Now()
	id, err := l.st.StartScan(ctx, started)
	if err != nil {
		return err
	}
	l.mu.RLock()
	loaded, missing := l.loaded, l.missing
	l.mu.RUnlock()
	if !loaded { // a scan cut short wrote what is not in memory yet
		if err := l.Load(ctx); err != nil {
			return err
		}
	}
	rep := &Report{StartedMS: started.UnixMilli(), Source: "files", Roots: []RootReport{}}
	l.mu.Lock()
	work := &cueBatch{scanID: id, generation: l.cueGeneration.Add(1), report: rep}
	l.running, l.seen, l.cur = true, 0, rep
	l.mu.Unlock()
	defer func() {
		bg := context.WithoutCancel(ctx)
		state := "done"
		l.mu.Lock()
		rep.FinishedMS = time.Now().UnixMilli()
		if err != nil {
			state, rep.Error = "failed", err.Error()
			l.loaded = false
		}
		raw, _ := json.Marshal(rep)
		l.running, l.cur, l.last = false, nil, rep
		l.mu.Unlock()
		if e := l.st.FinishScan(bg, id, state, string(raw), time.Now()); e != nil {
			l.log.Warn("曲库　同步结果没有存上", "原因", e)
		}
		if len(work.tracks) > 0 && ctx.Err() == nil {
			// Only the latest scan may publish. The worker also checks generation before writing.
			select {
			case <-l.cueJobs:
			default:
			}
			l.cueJobs <- work
		}
		l.log.Info("曲库　同步结束", "状态", state, "用时ms", time.Since(started).Milliseconds(), "新增", rep.Added, "移除", rep.Removed, "共", l.Size())
	}()

	src := l.Sources(ctx)
	for _, srv := range l.Servers {
		if !srv.Linked() { // logged out: its tracks go; only switched off, they stay hidden
			delete(missing, srv.Prefix())
			if err := l.st.DropServer(ctx, srv.Prefix()); err != nil {
				return err
			}
		}
	}
	if len(src.Order) == 0 {
		l.mu.Lock()
		rep.Source = "off" // no source is on: the library is empty, the folder is not read
		l.mu.Unlock()
		return l.Load(ctx)
	}
	var servers []Server
	for _, k := range src.Order {
		if srv := l.ServerKind(k); srv != nil {
			servers = append(servers, srv)
		}
	}
	l.mu.Lock()
	switch {
	case len(src.Order) > 1:
		rep.Source = "many"
	case len(servers) == 1:
		rep.Source = servers[0].Kind()
	}
	l.mu.Unlock()
	// One server that cannot be reached does not keep the others from syncing: its songs stay
	// as they were, and its card says why. The scan fails only when nothing could be read.
	var failed error
	for _, srv := range servers {
		part := rep
		if len(src.Order) > 1 {
			part = &Report{StartedMS: time.Now().UnixMilli(), Source: srv.Kind(), Roots: []RootReport{}}
			l.mu.Lock()
			rep.Parts = append(rep.Parts, part)
			l.mu.Unlock()
		}
		err := l.sync(ctx, id, part, srv, missing, work)
		l.mu.Lock()
		part.FinishedMS = time.Now().UnixMilli()
		if part != rep {
			rep.Total += part.Total
			rep.CuePending += part.CuePending
			rep.Added += part.Added
			rep.Removed += part.Removed
			rep.Skipped += part.Skipped
			for why, n := range part.SkippedBy {
				if rep.SkippedBy == nil {
					rep.SkippedBy, rep.SkippedSome = map[string]int{}, map[string][]string{}
				}
				rep.SkippedBy[why] += n
				rep.SkippedSome[why] = append(rep.SkippedSome[why], part.SkippedSome[why]...)
			}
			if err != nil {
				part.Error = err.Error()
				if part.Added > 0 || part.Removed > 0 {
					l.loaded = false // other servers may succeed without reloading these changes
				}
			}
		}
		l.mu.Unlock()
		switch {
		case ctx.Err() != nil:
			return ctx.Err()
		case err != nil && len(src.Order) == 1:
			return err
		case err != nil:
			l.log.Warn("曲库　"+srv.Name()+"这次没有同步上", "原因", err)
			if failed == nil {
				failed = err
			}
		}
	}
	if !src.Folder {
		if failed != nil && len(rep.Parts) > 0 && every(rep.Parts, func(p *Report) bool { return p.Error != "" }) {
			return failed
		}
		return nil
	}
	l.mu.RLock()
	known := make(map[string]store.TrackRow)
	var previous map[string][]store.TrackRow
	rememberCue := func(t store.TrackRow) {
		if t.Cue != nil && t.Cue.Local != nil {
			if previous == nil {
				previous = map[string][]store.TrackRow{}
			}
			p := t.Cue.Local.Path
			previous[p] = append(previous[p], t)
		}
	}
	for i, t := range l.idx.rows {
		if t.Remote() {
			continue
		}
		if o, ok := l.idx.stored[i]; ok {
			t = o // compared with what is saved, not with how it is read
		}
		rememberCue(t)
		known[t.Path] = t
	}
	for _, ts := range l.idx.twins {
		for _, t := range ts {
			if !t.Remote() {
				rememberCue(t)
				known[t.Path] = t
			}
		}
	}
	l.mu.RUnlock()
	dir := l.Dir()
	extras := l.ExtraFolders()
	entries, err := os.ReadDir(dir)
	var mainErr error
	if err != nil && !errors.Is(err, os.ErrNotExist) { // the folder is optional
		if len(extras) == 0 {
			return err
		}
		mainErr = err // the other folders are read all the same
	}
	format, _ := l.st.Setting(ctx, settingFilesFormat)
	reread := format != filesFormat
	videos, err := l.newVideoScan(ctx)
	if err != nil {
		return err
	}
	roots, clash := topFolders(dir, entries, extras)
	l.mu.RLock()
	forget := l.forget
	l.mu.RUnlock()
	held := map[string]bool{}
	for _, f := range extras {
		roots = append(roots, f.Name)
		if held[f.Name], err = l.keepEmptyExtra(ctx, f, holdsFolder(known, f.Name) || videos.holds(f.Name), forget, started); err != nil {
			return err
		}
	}
	knownPL := map[string]store.FolderPlaylistRow{}
	if plRows, perr := l.st.FolderPlaylists(ctx); perr == nil {
		for _, r := range plRows {
			knownPL[r.Path] = r
		}
	}
	l.mu.Lock()
	for _, r := range roots {
		rep.Roots = append(rep.Roots, RootReport{Name: r, Samples: []string{}})
	}
	if mainErr != nil {
		rep.Roots = append(rep.Roots, RootReport{Name: dir, Error: explain(mainErr), Unreadable: 1, Samples: []string{}})
	}
	for _, name := range clash {
		rep.Roots = append(rep.Roots, RootReport{Name: path.Join(dir, name), Error: "和另外添加的文件夹重名，没有读。给它改个名字就行", Samples: []string{}})
	}
	l.mu.Unlock()
	for i := range roots {
		if held[roots[i]] {
			l.mu.Lock()
			rep.Roots[i].Error = "现在是空的，可能是网络共享掉线，歌先留着"
			l.mu.Unlock()
			continue
		}
		if err := l.scanRoot(ctx, id, rep, &rep.Roots[i], known, knownPL, videos, reread, previous); err != nil {
			return err
		}
	}
	for i := range rep.Roots {
		// Only a fully read root may lose tracks.
		if rr := &rep.Roots[i]; rr.done && rr.Unreadable == 0 && rr.Error == "" {
			n, err := l.st.DropUnseen(ctx, id, rr.Name)
			if err != nil {
				return err
			}
			if err := l.st.DropUnseenFolderPlaylists(ctx, id, rr.Name); err != nil {
				return err
			}
			if err := videos.dropUnseen(ctx, rr.Name); err != nil {
				return err
			}
			l.mu.Lock()
			rep.Removed += int64(n)
			l.mu.Unlock()
		}
	}
	if mainErr == nil {
		if err := l.dropGone(ctx, rep, roots, len(entries) == 0, known, videos, started); err != nil {
			return err
		}
	}
	if reread {
		whole := true
		for _, rr := range rep.Roots {
			// A folder that stays unreadable must not make every scan read the whole library
			// again: what could be read was, and anything unreadable is read when it becomes new.
			whole = whole && rr.done && rr.Error == ""
		}
		if whole {
			if err := l.st.SetSetting(ctx, settingFilesFormat, filesFormat); err != nil {
				return err
			}
		}
	}
	return l.Load(ctx)
}

// topFolders lists the roots of the music folder: its folders, "" for what lies loose in it. clash
// are those made after an extra folder took the name.
func topFolders(dir string, entries []fs.DirEntry, extras []ExtraFolder) (roots, clash []string) {
	roots = []string{}
	loose := false
	for _, e := range entries {
		if skip(e.Name()) {
			continue
		}
		isDir := e.IsDir()
		isRegular := e.Type().IsRegular()
		// 兼容符号链接及 FUSE/CD2 挂载中 d_type 未知的目录与音频文件。
		if !isDir && !isRegular {
			if fi, serr := os.Stat(filepath.Join(dir, e.Name())); serr == nil {
				isDir = fi.IsDir()
				isRegular = fi.Mode().IsRegular()
			}
		}
		if isDir {
			if slices.ContainsFunc(extras, func(f ExtraFolder) bool { return f.Name == e.Name() }) {
				clash = append(clash, e.Name())
				continue
			}
			roots = append(roots, e.Name())
		} else if ext := strings.ToLower(filepath.Ext(e.Name())); isRegular && (isScannableExt(ext) || videoExts[ext] != "") {
			loose = true
		}
	}
	sort.Strings(roots)
	if loose {
		roots = append([]string{""}, roots...)
	}
	return roots, clash
}

// dropGone drops the tracks of folders no longer there. A folder read empty while tracks are
// indexed may be a share that dropped: its tracks stay until it has read empty for EmptyGrace,
// or until ForgetEmpty asks.
func (l *Library) dropGone(ctx context.Context, rep *Report, roots []string, empty bool, known map[string]store.TrackRow, videos *videoScan, now time.Time) error {
	n := 0 // songs of the music folder itself
	for p, t := range known {
		if !t.Remote() && !l.inExtra(p) {
			n++
		}
	}
	indexed := n > 0 || videos.inMusicFolder(l)
	l.mu.Lock()
	forget := l.forget
	l.forget = false
	since := l.empty
	l.mu.Unlock()
	mark := func(t time.Time) error {
		v := ""
		if !t.IsZero() {
			v = strconv.FormatInt(t.UnixMilli(), 10)
		}
		if err := l.st.SetSetting(ctx, settingEmptySince, v); err != nil {
			return err
		}
		l.mu.Lock()
		l.empty = t
		l.mu.Unlock()
		return nil
	}
	if !empty || !indexed {
		if !since.IsZero() {
			if err := mark(time.Time{}); err != nil {
				return err
			}
		}
		if !empty {
			if err := l.st.DropFolderPlaylistsExceptRoots(ctx, roots); err != nil {
				return err
			}
			return l.st.DropRootsExcept(ctx, roots)
		}
		return nil
	}
	if since.IsZero() {
		since = now
		if err := mark(now); err != nil {
			return err
		}
		l.log.Warn("曲库　音乐文件夹是空的，曲目先留着", "满多久清掉", EmptyGrace.String())
	}
	if !forget && now.Sub(since) < EmptyGrace {
		return nil
	}
	// roots now holds only the extra folders: the music folder has no entries.
	if err := l.st.DropFolderPlaylistsExceptRoots(ctx, roots); err != nil {
		return err
	}
	if err := l.st.DropRootsExcept(ctx, roots); err != nil {
		return err
	}
	l.mu.Lock()
	rep.Removed += int64(n)
	l.mu.Unlock()
	l.log.Info("曲库　音乐文件夹一直是空的，清掉了旧曲目", "首", n)
	return mark(time.Time{})
}

// ForgetEmpty drops at once the tracks of a music folder that reads empty, by scanning now.
// It reports false when a scan is already running.
func (l *Library) ForgetEmpty() bool {
	l.mu.Lock()
	if l.running {
		l.mu.Unlock()
		return false
	}
	l.forget = true
	l.mu.Unlock()
	return l.Rescan()
}

func skip(name string) bool {
	return strings.HasPrefix(name, ".") || strings.HasPrefix(name, "@") || strings.HasPrefix(name, "#")
}

// readAudioFile 默认调用 audio.ReadFile，仅用于测试注入 EIO/ESTALE 等底层读错。
var readAudioFile = audio.ReadFile

func isAudioReadErr(err error) bool {
	var pe *os.PathError
	var errno syscall.Errno
	return errors.As(err, &pe) || errors.As(err, &errno)
}

func (l *Library) scanRoot(ctx context.Context, id int64, rep *Report, rr *RootReport, known map[string]store.TrackRow, knownPL map[string]store.FolderPlaylistRow, videos *videoScan, reread bool, previous map[string][]store.TrackRow) error {
	dir := l.Dir()
	covers := &folderCovers{file: l.File, known: map[string]string{}}
	fsCache := &remoteFSCache{}
	var changed []store.TrackRow
	var seen []int64
	var changedPL []store.FolderPlaylistRow
	var seenPL []string
	flush := func() error {
		if len(changed)+len(seen) > 0 {
			if err := l.st.SaveTracks(ctx, id, changed, seen); err != nil {
				return err
			}
			changed, seen = changed[:0], seen[:0]
		}
		if len(changedPL)+len(seenPL) > 0 {
			if err := l.st.SaveFolderPlaylists(ctx, id, changedPL, seenPL); err != nil {
				return err
			}
			changedPL, seenPL = changedPL[:0], seenPL[:0]
		}
		return nil
	}
	note := func(p string, denied bool) {
		l.mu.Lock()
		defer l.mu.Unlock()
		if denied {
			rr.Unreadable++
		} else {
			rr.Damaged++
		}
		if len(rr.Samples) < 5 {
			rr.Samples = append(rr.Samples, p)
		}
	}
	top := filepath.Join(dir, rr.Name)
	rootReal := ""
	if extra, ok := l.extraDir(rr.Name); ok {
		top = extra
	} else if rr.Name != "" {
		if r, e := filepath.EvalSymlinks(dir); e == nil {
			rootReal = r
		}
	}
	cs := cueScan{l: l, ctx: ctx, scan: id, rep: rep, root: rr, top: top, covers: covers, known: known, previous: previous, reread: reread, note: note}
	noteDenied := func(p, relDir string) {
		cs.markDirUnreadable(relDir)
		note(p, true)
	}
	err := walkMusic(top, rootReal, cs.folder, func(p string, d fs.DirEntry, werr error) error {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		rel, _ := filepath.Rel(top, p)
		rel = path.Join(rr.Name, filepath.ToSlash(rel))
		if werr != nil {
			if p == top {
				l.mu.Lock()
				rr.Error = explain(werr)
				l.mu.Unlock()
			}
			if (d != nil && d.IsDir()) || p == top {
				noteDenied(rel, rel)
			} else {
				noteDenied(rel, path.Dir(rel))
			}
			if d != nil && d.IsDir() {
				return fs.SkipDir
			}
			return nil
		}
		if p != top && skip(d.Name()) {
			if d.IsDir() {
				return fs.SkipDir
			}
			return nil
		}
		if d.IsDir() {
			if rr.Name == "" && p != top {
				return fs.SkipDir // other roots are scanned on their own
			}
			return nil
		}
		if cs.skip != nil && cs.skip[rel] {
			return nil
		}
		ext := strings.ToLower(filepath.Ext(p))
		format := formats[ext]
		m3uFile := isM3UExt(ext)
		// 兼容符号链接与 FUSE/CD2 挂载：当 DirEntry 非普通文件类型时，通过 Stat 核验目标文件。
		var fi fs.FileInfo
		if !d.Type().IsRegular() {
			statInfo, serr := os.Stat(p)
			if serr != nil || !statInfo.Mode().IsRegular() {
				return nil
			}
			fi = statInfo
		}
		if format == "" && !m3uFile {
			if videoExts[ext] != "" {
				videos.see(rr.Name, rel, d, fi)
				return nil
			}
			if why := localSkipReason(ext); why != "" {
				l.mu.Lock()
				rep.Skipped++
				if rep.SkippedBy == nil {
					rep.SkippedBy, rep.SkippedSome = map[string]int{}, map[string][]string{}
				}
				rep.SkippedBy[why]++
				if len(rep.SkippedSome[why]) < 3 {
					rep.SkippedSome[why] = append(rep.SkippedSome[why], path.Base(rel))
				}
				l.mu.Unlock()
			}
			return nil
		}
		if fi == nil {
			var err error
			fi, err = d.Info()
			if err != nil {
				noteDenied(rel, path.Dir(rel))
				return nil
			}
		}
		if m3uFile {
			// .m3u8 / .m3u 智能双模式：先判断未改动的缓存（HLS 单曲或普通歌单），避免 FUSE/CD2 重复读取。
			if old, ok := known[rel]; ok && !reread && old.Size == fi.Size() && old.MTimeMS == fi.ModTime().UnixMilli() {
				if !fsCache.checkUnchangedReadable(p, fi) {
					noteDenied(rel, path.Dir(rel))
					return nil
				}
				l.mu.Lock()
				l.seen++
				l.mu.Unlock()
				if c := covers.of(old.Path); old.Cover != localCoverID(old.Path) && c != old.Cover && !(c == "" && strings.HasPrefix(old.Cover, NetCover)) {
					old.Cover = c
					changed = append(changed, old)
				} else {
					seen = append(seen, old.ID)
				}
				l.count(rr, old.Tagged)
				if len(changed)+len(seen)+len(changedPL)+len(seenPL) >= batch {
					return flush()
				}
				return nil
			}
			if oldPL, okPL := knownPL[rel]; okPL && !reread && oldPL.Size == fi.Size() && oldPL.MTimeMS == fi.ModTime().UnixMilli() {
				if !fsCache.checkUnchangedReadable(p, fi) {
					noteDenied(rel, path.Dir(rel))
					return nil
				}
				seenPL = append(seenPL, rel)
				if len(changed)+len(seen)+len(changedPL)+len(seenPL) >= batch {
					return flush()
				}
				return nil
			}
			parsed, perr := audio.ParseM3U(p)
			if perr != nil {
				if errors.Is(perr, fs.ErrPermission) || errors.Is(perr, fs.ErrNotExist) {
					noteDenied(rel, path.Dir(rel))
				} else {
					note(rel, false)
				}
				return nil
			}
			if parsed.Kind == audio.M3UKindPlaylist {
				relDir := path.Dir(rel)
				refs := make([]string, 0, len(parsed.Entries))
				for _, e := range parsed.Entries {
					if norm := audio.NormalizePlaylistRef(relDir, e.Location); norm != "" {
						refs = append(refs, norm)
					}
				}
				name := strings.TrimSuffix(path.Base(rel), path.Ext(rel))
				changedPL = append(changedPL, store.FolderPlaylistRow{
					Path:    rel,
					Root:    rr.Name,
					Name:    name,
					Size:    fi.Size(),
					MTimeMS: fi.ModTime().UnixMilli(),
					Entries: refs,
				})
				if len(changed)+len(seen)+len(changedPL)+len(seenPL) >= batch {
					return flush()
				}
				return nil
			}
			// HLS 音频流：作为单曲收录进曲库和文件夹视图。
			l.mu.Lock()
			l.seen++
			l.mu.Unlock()
			old, ok := known[rel]
			title, artist := audio.FromName(rel)
			if title == "" {
				title = path.Base(rel)
			}
			t := store.TrackRow{
				Path:       rel,
				Root:       rr.Name,
				Size:       fi.Size(),
				MTimeMS:    fi.ModTime().UnixMilli(),
				Title:      title,
				Artist:     artist,
				DurationMS: parsed.Duration.Milliseconds(),
				Format:     "m3u8",
				Tagged:     false,
			}
			t.AlbumID = localAlbumID(rr.Name, rel, "", "")
			t.Cover = covers.cover(t, false)
			if t.Cover == "" && ok && strings.HasPrefix(old.Cover, NetCover) {
				t.Cover = old.Cover
			}
			t.AddedMS = min(fi.ModTime().UnixMilli(), time.Now().UnixMilli())
			if ok {
				t.Favorite, t.GUID = old.Favorite, old.GUID
				if old.AddedMS > 0 {
					t.AddedMS = old.AddedMS
				}
			}
			changed = append(changed, t)
			l.count(rr, false)
			l.mu.Lock()
			rep.Added++
			l.mu.Unlock()
			if len(changed)+len(seen)+len(changedPL)+len(seenPL) >= batch {
				return flush()
			}
			return nil
		}
		l.mu.Lock()
		l.seen++
		l.mu.Unlock()
		old, ok := known[rel]
		if ok && !reread && old.Size == fi.Size() && old.MTimeMS == fi.ModTime().UnixMilli() {
			// 本地磁盘仍核验 open 权限；FUSE/CD2/网络盘跳过 open，避免重扫引发网盘风控。
			if !fsCache.checkUnchangedReadable(p, fi) {
				noteDenied(rel, path.Dir(rel))
				return nil
			}
			// A folder image may have come or gone; a song's own picture stays with it.
			// A cover found online stays until the folder has one of its own.
			if c := covers.of(old.Path); old.Cover != localCoverID(old.Path) && c != old.Cover && !(c == "" && strings.HasPrefix(old.Cover, NetCover)) {
				old.Cover = c
				changed = append(changed, old)
			} else {
				seen = append(seen, old.ID)
			}
			l.count(rr, old.Tagged)
		} else if ext == ".strm" {
			// .strm 只读取本地首行文本目标，绝不联网探测音频头，保证零网盘风控。
			strm, serr := audio.ParseSTRM(p)
			if serr != nil {
				if errors.Is(serr, fs.ErrPermission) || errors.Is(serr, fs.ErrNotExist) {
					noteDenied(rel, path.Dir(rel))
				} else {
					note(rel, false)
				}
				return nil
			}
			title, artist := audio.FromName(rel)
			if title == "" {
				title = path.Base(rel)
			}
			t := store.TrackRow{
				Path:    rel,
				Root:    rr.Name,
				Size:    fi.Size(),
				MTimeMS: fi.ModTime().UnixMilli(),
				Title:   title,
				Artist:  artist,
				Format:  audio.STRMFormat(rel, strm.Target),
				Tagged:  false,
			}
			t.AlbumID = localAlbumID(rr.Name, rel, "", "")
			t.Cover = covers.cover(t, false)
			if t.Cover == "" && ok && strings.HasPrefix(old.Cover, NetCover) {
				t.Cover = old.Cover
			}
			t.AddedMS = min(fi.ModTime().UnixMilli(), time.Now().UnixMilli())
			if ok {
				t.Favorite, t.GUID = old.Favorite, old.GUID
				if old.AddedMS > 0 {
					t.AddedMS = old.AddedMS
				}
			}
			changed = append(changed, t)
			l.count(rr, false)
			l.mu.Lock()
			rep.Added++
			l.mu.Unlock()
		} else {
			m, err := readAudioFile(p, ext)
			if err != nil && (errors.Is(err, fs.ErrPermission) || errors.Is(err, fs.ErrNotExist) || len(previous[rel]) > 0 && isAudioReadErr(err)) {
				noteDenied(rel, path.Dir(rel))
				return nil
			}
			if err != nil {
				note(rel, false)
			}
			t := store.TrackRow{Path: rel, Root: rr.Name, Size: fi.Size(), MTimeMS: fi.ModTime().UnixMilli(), Title: m.Title, Artist: m.Artist,
				Album: m.Album, DurationMS: m.Duration.Milliseconds(), Format: format, SampleRate: m.SampleRate, Bits: m.Bits, Tagged: m.Title != "",
				TrackNo: max(m.TrackNo, 0), DiscNo: max(m.DiscNo, 0)}
			t.AlbumID = localAlbumID(rr.Name, rel, m.Album, m.AlbumArtist)
			t.Cover = covers.cover(t, m.Picture)
			if t.Cover == "" && ok && strings.HasPrefix(old.Cover, NetCover) {
				t.Cover = old.Cover
			}
			// When it came: kept across rereads; a new file counts from its own time, never later than now.
			t.AddedMS = min(fi.ModTime().UnixMilli(), time.Now().UnixMilli())
			if ok {
				t.Favorite, t.GUID = old.Favorite, old.GUID
				if old.AddedMS > 0 {
					t.AddedMS = old.AddedMS
				}
			}
			if t.Title == "" {
				var a string
				t.Title, a = audio.FromName(rel)
				if t.Artist == "" {
					t.Artist = a
				}
			} else if t.Artist == "" {
				if title, a := audio.FromName(rel); names.Norm(title) == names.Norm(t.Title) {
					t.Artist = a
				}
			}
			if t.Title == "" {
				t.Title = path.Base(rel)
			}
			if previous != nil && len(previous[rel]) > 0 {
				cs.restore = append(cs.restore, t)
			} else {
				changed = append(changed, t)
			}
			l.count(rr, t.Tagged)
			l.mu.Lock()
			rep.Added++
			l.mu.Unlock()
		}
		if len(changed)+len(seen)+len(changedPL)+len(seenPL) >= batch {
			if err := flush(); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return err
	}
	if err := flush(); err != nil {
		return err
	}
	if rr.Error == "" {
		if err := cs.finish(); err != nil {
			return err
		}
	}
	if err := videos.save(ctx); err != nil {
		return err
	}
	l.mu.Lock()
	rr.done = true
	l.mu.Unlock()
	// A finished root becomes searchable, but a library of many roots is not reloaded after
	// each one: the whole index is rebuilt at most every half minute, and at the end.
	if time.Since(l.loadAt) < 30*time.Second {
		return nil
	}
	l.loadAt = time.Now()
	return l.Load(ctx)
}

func (l *Library) count(rr *RootReport, tagged bool) {
	l.mu.Lock()
	rr.Tracks++
	if !tagged {
		rr.ByName++
	}
	l.mu.Unlock()
}

func explain(err error) string {
	if errors.Is(err, fs.ErrPermission) {
		return "没有读取权限"
	}
	return err.Error()
}

type namedDirEntry struct {
	fs.DirEntry
	name string
}

func (n namedDirEntry) Name() string { return n.name }

// walkDirFollowSymlinks 遍历目录并跟随指向真实目录的符号链接（兼容 CD2/rclone 挂载软链），内置 realpath 防循环。
func walkDirFollowSymlinks(root, skipReal string, fn fs.WalkDirFunc, exclude ...string) error {
	return walkMusic(root, skipReal, nil, fn, exclude...)
}
func walkMusic(root, skipReal string, folder func(string, []fs.DirEntry) error, fn fs.WalkDirFunc, exclude ...string) error {
	visited := map[string]bool{}
	if skipReal != "" {
		visited[skipReal] = true
	}
	var walk func(p string, d fs.DirEntry) error
	walk = func(p string, d fs.DirEntry) error {
		if d.IsDir() {
			real := realDir(p)
			if visited[real] || insideAny(real, exclude) {
				return nil
			}
			visited[real] = true
		}
		if err := fn(p, d, nil); err != nil {
			if err == fs.SkipDir && d.IsDir() {
				return nil
			}
			return err
		}
		if !d.IsDir() {
			return nil
		}
		entries, err := os.ReadDir(p)
		if err != nil {
			if werr := fn(p, d, err); werr != nil && werr != fs.SkipDir {
				return werr
			}
			return nil
		}
		if folder != nil {
			for _, e := range entries {
				name := e.Name()
				if len(name) > 4 && strings.EqualFold(name[len(name)-4:], ".cue") && !e.IsDir() && (e.Type().IsRegular() || e.Type()&fs.ModeSymlink != 0) && !skip(name) {
					if err := folder(p, entries); err != nil {
						return err
					}
					break
				}
			}
		}
		for _, e := range entries {
			childPath := filepath.Join(p, e.Name())
			entry := e
			// 符号链接或 FUSE 返回未知类型时，通过 Stat 判断是否指向目录，并保留原条目名。
			if !e.IsDir() && !e.Type().IsRegular() {
				if fi, serr := os.Stat(childPath); serr == nil && fi.IsDir() {
					entry = namedDirEntry{DirEntry: fs.FileInfoToDirEntry(fi), name: e.Name()}
				}
			}
			if err := walk(childPath, entry); err != nil {
				if err == fs.SkipDir {
					break
				}
				return err
			}
		}
		return nil
	}
	info, err := os.Stat(root)
	if err != nil {
		return fn(root, nil, err)
	}
	return walk(root, namedDirEntry{DirEntry: fs.FileInfoToDirEntry(info), name: filepath.Base(root)})
}

func localSkipReason(ext string) string {
	switch ext {
	case ".dts":
		return "dts"
	case ".ape", ".dsf", ".dff", ".wma", ".wv", ".opus", ".aiff", ".aif", ".mpc":
		return "format"
	default:
		return ""
	}
}
