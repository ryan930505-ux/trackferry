package library

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"trackferry/internal/names"
	"trackferry/internal/store"
)

// 视频跟着曲库扫描一起记下，存在 videos 表，再配到歌上（规则在 video_match.go）。
// 歌曲本身一个字段都不加：界面只查「哪些歌有 MV」这份清单。

// videoExts 是认得的视频后缀和它的封装。
var videoExts = map[string]string{".mp4": "mp4", ".m4v": "mp4", ".mov": "mov", ".mkv": "mkv", ".webm": "webm", ".avi": "avi",
	".ts": "ts", ".m2ts": "ts", ".mts": "ts", ".mpg": "mpeg", ".mpeg": "mpeg", ".wmv": "wmv", ".flv": "flv"}

// settingMVFolders 是音乐文件夹以外另加的「MV 文件夹」，完整路径的 JSON 列表。这里只找视频，不收歌。
const settingMVFolders = "library.mv_folders"

const maxMVFolders = 10

// ErrNoMV：这首歌没有这个 MV，或者文件不在了。
var ErrNoMV = errors.New("这首歌没有这个 MV，或者文件已经不在了")

// MV 是配给一首歌的视频。
type MV struct {
	store.VideoRow
	Auto bool // 自动配上的，不是管理员指定的
}

func (v MV) Name() string { return videoStem(v.Path) }

// mvState 是配好的结果，曲库、视频或选择变了，下次用到时重算。
type mvState struct {
	work    sync.Mutex // 同时只配一份
	table   atomic.Pointer[mvTable]
	changed atomic.Int64
	scope   atomic.Int64  // 音源或文件夹变过，不能再借用此前的清单
	wake    chan struct{} // 有文件头要读

	// 后台扫描或读文件头的进度，供设置页判断是否继续等结果。
	mu          sync.Mutex
	deployDir   string // 启动时通过环境变量或配置指定的 MV 文件夹，不写进网页保存的名单
	runner      bool   // Run 正在后台跑，已排队的扫描和读头才会被领走
	scanSeq     uint64 // 已安排的扫描序号
	scanDone    uint64 // 已结束的扫描序号
	scanning    bool   // Scan 正在执行（含 scanMVFolders）
	headsSeq    uint64 // 已安排的读头序号
	headsDone   uint64 // 已结束的读头序号
	headsActive int    // 正在执行的 ReadVideoHeads 次数
}

// MVScanning 报告后台是否正在扫描文件夹或读取视频信息。
func (l *Library) MVScanning() bool {
	l.mvs.mu.Lock()
	defer l.mvs.mu.Unlock()
	if l.mvs.scanning || l.mvs.headsActive > 0 {
		return true
	}
	if !l.mvs.runner {
		return false
	}
	return l.mvs.scanSeq != l.mvs.scanDone || l.mvs.headsSeq != l.mvs.headsDone
}

type mvTable struct {
	born, changed int64
	scope         int64
	videos        map[int64]store.VideoRow
	tracks        map[int64][]MV
	ids           []int64
	rev           string
	unread        []store.VideoRow // 名字对上了，等读文件头的
}

func (l *Library) videosChanged() {
	l.mvs.changed.Add(1)
	l.mvs.mu.Lock()
	if l.mvs.runner {
		l.mvs.headsSeq++
	}
	l.mvs.mu.Unlock()
	select {
	case l.mvs.wake <- struct{}{}:
	default:
	}
}

// 别人正在重配时先用上一份。音源或目录变过的旧清单不能再给，先返回空清单。
func (l *Library) mvTable(ctx context.Context) (*mvTable, error) {
	if !l.mvs.work.TryLock() {
		if t := l.mvs.table.Load(); t != nil {
			if t.scope != l.mvs.scope.Load() {
				return &mvTable{ids: []int64{}, rev: "0"}, nil
			}
			return t, nil
		}
		l.mvs.work.Lock()
	}
	defer l.mvs.work.Unlock()
	return l.rematch(ctx)
}

// mvTableNow 一定给最新的。
func (l *Library) mvTableNow(ctx context.Context) (*mvTable, error) {
	l.mvs.work.Lock()
	defer l.mvs.work.Unlock()
	return l.rematch(ctx)
}

// rematch 要在拿着 work 时调用。
func (l *Library) rematch(ctx context.Context) (*mvTable, error) {
	for {
		scope, changed, x := l.mvs.scope.Load(), l.mvs.changed.Load(), l.index()
		if t := l.mvs.table.Load(); t != nil && t.scope == scope && t.changed == changed && t.born == x.born {
			return t, nil
		}
		t, err := l.matchVideos(ctx, x)
		if err != nil {
			return nil, err
		}
		if scope != l.mvs.scope.Load() {
			continue // 重配过程中换过音源或目录，重新核对
		}
		t.born, t.changed, t.scope = x.born, changed, scope
		l.mvs.table.Store(t)
		return t, nil
	}
}

func (l *Library) matchVideos(ctx context.Context, x *index) (*mvTable, error) {
	t := &mvTable{videos: map[int64]store.VideoRow{}, tracks: map[int64][]MV{}, ids: []int64{}, rev: "0"}
	vs, err := l.st.Videos(ctx)
	if err != nil || len(vs) == 0 {
		return t, err
	}
	src := l.Sources(ctx)
	music, active := l.musicFolder(src.Folder), l.activeMVFolders(ctx)
	vs = slices.DeleteFunc(vs, func(v store.VideoRow) bool {
		if strings.HasPrefix(v.Root, "/") {
			return !slices.Contains(active, v.Root)
		}
		return music == "" && !l.inExtra(v.Path)
	})
	byRef := make(map[string]store.VideoRow, len(vs))
	for _, v := range vs {
		t.videos[v.ID], byRef[x.videoRef(v)] = v, v
	}
	choices, err := l.st.MVChoices(ctx)
	if err != nil {
		return nil, err
	}
	chosen := map[int]string{}
	for song, video := range choices {
		if _, here := byRef[video]; video != "" && !here {
			continue // 指定的视频现在找不到，先按自动的配；记录留着，文件回来接着用
		}
		if i, ok := x.listIndex(song); ok {
			if _, own := choices[x.rows[i].ListPath()]; !own || song == x.rows[i].ListPath() {
				chosen[i] = video
			}
		}
	}
	found := map[int][]MV{}
	waiting := map[int64]bool{}
	m := newMVMatcher(x, vs)
	for _, v := range vs {
		for _, i := range m.match(v) {
			if _, ok := chosen[i]; ok {
				continue
			}
			// 没读过文件头，还不知道是不是整场演唱会，先不给。
			if v.Head == store.HeadUnread {
				waiting[v.ID] = true
				continue
			}
			found[i] = append(found[i], MV{v, true})
		}
	}
	for i, ref := range chosen {
		if v, ok := byRef[ref]; ok {
			found[i] = []MV{{v, false}}
			if v.Head == store.HeadUnread {
				waiting[v.ID] = true
			}
		}
	}
	for id := range waiting {
		t.unread = append(t.unread, t.videos[id])
	}
	add := func(song store.TrackRow, mvs []MV) {
		// 开关已经保存，曲库索引可能还没来得及重新加载。
		if k := l.sourceOf(song); k != "" && !slices.Contains(src.Order, k) {
			return
		}
		t.tracks[song.ID] = mvs
		t.ids = append(t.ids, song.ID)
	}
	for i, mvs := range found {
		slices.SortStableFunc(mvs, compareMV)
		add(x.rows[i], mvs)
		for _, twin := range x.twins[x.rows[i].ID] { // 播放列表里可能记着另一份的编号
			add(twin, mvs)
		}
	}
	slices.Sort(t.ids)
	h := sha256.New()
	for _, id := range t.ids {
		fmt.Fprint(h, id)
		for _, v := range t.tracks[id] {
			fmt.Fprint(h, ":", v.ID, ".", v.Size, ".", v.MTimeMS, ".", v.Head)
		}
		fmt.Fprintln(h)
	}
	t.rev = fmt.Sprintf("%x", h.Sum(nil)[:8])
	return t, nil
}

// compareMV 把各端都能放的排前面，再看清晰度。客户端还会按自己能放什么重选。
func compareMV(a, b MV) int {
	easy := func(v MV) int {
		if v.Container == "mp4" && v.Video == "h264" && (v.Audio == "aac" || v.Audio == "") {
			return 1
		}
		return 0
	}
	if d := easy(b) - easy(a); d != 0 {
		return d
	}
	return b.Height - a.Height
}

// videoRef 是视频的身份，和歌的 ListPath 一样认文件夹本身：换主文件夹、另加的文件夹改了名字都不变。
func (x *index) videoRef(v store.VideoRow) string {
	if strings.HasPrefix(v.Path, "/") {
		return v.Path
	}
	t := store.TrackRow{Path: v.Path, ListRoot: x.listRoot}
	if name, inside, ok := strings.Cut(v.Path, "/"); ok && x.extraScopes[name] != "" {
		t.ListRoot, t.ListRel = x.extraScopes[name], inside
	}
	return t.ListPath()
}

// MVTracks 是有 MV 的歌和这份清单的版本。
func (l *Library) MVTracks(ctx context.Context) (rev string, ids []int64, err error) {
	t, err := l.mvTable(ctx)
	if err != nil {
		return "", nil, err
	}
	return t.rev, t.ids, nil
}

// MVOf 是一首歌的 MV，第一个是默认的。
func (l *Library) MVOf(ctx context.Context, track int64) ([]MV, error) {
	t, err := l.mvTable(ctx)
	if err != nil {
		return nil, err
	}
	return t.tracks[track], nil
}

// MVPool 按文件名找扫到的视频，最多给 limit 个；total 是一共扫到多少个。
func (l *Library) MVPool(ctx context.Context, q string, limit int) (found []MV, total int, err error) {
	t, err := l.mvTable(ctx)
	if err != nil {
		return nil, 0, err
	}
	words := strings.Fields(q)
	for i := range words {
		words[i] = names.Norm(words[i])
	}
	for _, v := range t.videos {
		mv := MV{VideoRow: v}
		name := names.Norm(mv.Name())
		if every(words, func(w string) bool { return strings.Contains(name, w) }) {
			found = append(found, mv)
		}
	}
	slices.SortFunc(found, func(a, b MV) int {
		if d := strings.Compare(a.Name(), b.Name()); d != 0 {
			return d
		}
		return int(a.ID - b.ID)
	})
	return found[:min(len(found), limit)], len(t.videos), nil
}

// SetMV 记下管理员给一首歌的选择。video 为 nil 恢复自动，0 是不要 MV。
func (l *Library) SetMV(ctx context.Context, track int64, video *int64) error {
	x := l.index()
	i, ok := x.byID[track]
	if !ok {
		return ErrNoMV
	}
	songs := []string{x.rows[i].ListPath()}
	for _, twin := range x.twins[x.rows[i].ID] {
		songs = append(songs, twin.ListPath())
	}
	var ref *string
	if video != nil {
		ref = new(string)
		if *video != 0 {
			t, err := l.mvTableNow(ctx)
			if err != nil {
				return err
			}
			v, ok := t.videos[*video]
			if !ok {
				return ErrNoMV
			}
			*ref = x.videoRef(v)
		}
	}
	if err := l.st.SetMVChoice(ctx, songs, ref); err != nil {
		return err
	}
	l.videosChanged()
	_, err := l.mvTableNow(ctx) // 接着查这首歌的，要看到刚才的选择
	return err
}

// OpenMV 打开配给这首歌的视频，id 为 0 时是默认那个。只认编号，不接受路径。
func (l *Library) OpenMV(ctx context.Context, track, id int64) (*os.File, MV, error) {
	mvs, err := l.MVOf(ctx, track)
	if err != nil {
		return nil, MV{}, err
	}
	i := slices.IndexFunc(mvs, func(v MV) bool { return id == 0 || v.ID == id })
	if i < 0 {
		return nil, MV{}, ErrNoMV
	}
	p, ok := l.videoFile(mvs[i].VideoRow)
	if !ok {
		return nil, MV{}, ErrNoMV
	}
	// 链接可以指到文件夹外面（网盘挂载常这样），但指到的也得是视频。
	real, err := filepath.EvalSymlinks(p)
	if err != nil || videoExts[strings.ToLower(filepath.Ext(real))] == "" {
		return nil, MV{}, ErrNoMV
	}
	if fi, err := os.Stat(real); err != nil || !fi.Mode().IsRegular() {
		return nil, MV{}, ErrNoMV
	}
	f, err := os.Open(real)
	if err != nil {
		return nil, MV{}, ErrNoMV
	}
	return f, mvs[i], nil
}

// videoFile 是视频在磁盘上的位置，核对过后缀，也没有越出它的文件夹。
func (l *Library) videoFile(v store.VideoRow) (string, bool) {
	inside, ok := strings.CutPrefix(v.Path, v.Root+"/")
	p := v.Path
	if !strings.HasPrefix(v.Path, "/") {
		inside, ok, p = v.Path, true, l.File(v.Path)
	}
	return p, ok && filepath.IsLocal(filepath.FromSlash(inside)) && videoExts[strings.ToLower(filepath.Ext(p))] != ""
}

// videoScan 收一次扫描里见到的视频。没变的不写数据库；一个视频都没有时什么也不做。
type videoScan struct {
	st      *store.Store
	known   map[string]store.VideoRow
	seen    map[string]bool
	partial map[string]bool // 有视频没看清的文件夹，这次不删它的
	fresh   []store.VideoRow
	music   []string        // 单独扫 MV 文件夹时跳过的音乐目录，已解析链接
	files   map[string]bool // 通过不同链接看到同一个视频，只记一份
}

func (l *Library) newVideoScan(ctx context.Context) (*videoScan, error) {
	vs, err := l.st.Videos(ctx)
	if err != nil {
		return nil, err
	}
	s := &videoScan{st: l.st, known: make(map[string]store.VideoRow, len(vs)), seen: map[string]bool{}, partial: map[string]bool{}}
	for _, v := range vs {
		s.known[v.Path] = v
	}
	return s, nil
}

// see 记下一个视频，fi 为 nil 时现取。
func (s *videoScan) see(root, rel string, d fs.DirEntry, fi fs.FileInfo) {
	if fi == nil {
		var err error
		if fi, err = d.Info(); err != nil {
			s.partial[root] = true
			return
		}
	}
	s.seen[rel] = true
	v := store.VideoRow{Path: rel, Root: root, Size: fi.Size(), MTimeMS: fi.ModTime().UnixMilli(), Container: videoExts[strings.ToLower(filepath.Ext(rel))]}
	if old, ok := s.known[rel]; !ok || old.Size != v.Size || old.MTimeMS != v.MTimeMS || old.Root != root {
		s.fresh = append(s.fresh, v)
	}
}

func (s *videoScan) save(ctx context.Context) error {
	err := s.st.SaveVideos(ctx, s.fresh)
	s.fresh = nil
	return err
}

// dropUnseen 删掉文件夹里没见到的视频。只在整个文件夹都读完时调用。
func (s *videoScan) dropUnseen(ctx context.Context, root string) error {
	if s.partial[root] {
		return nil
	}
	return s.drop(ctx, func(v store.VideoRow) bool { return v.Root == root && !s.seen[v.Path] })
}

func (s *videoScan) drop(ctx context.Context, gone func(store.VideoRow) bool) error {
	var ids []int64
	for _, v := range s.known {
		if gone(v) {
			ids = append(ids, v.ID)
		}
	}
	return s.st.DropVideos(ctx, ids)
}

func (s *videoScan) holds(root string) bool {
	for _, v := range s.known {
		if v.Root == root {
			return true
		}
	}
	return false
}

// inMusicFolder 报告主文件夹里有没有记着的视频。
func (s *videoScan) inMusicFolder(l *Library) bool {
	for p := range s.known {
		if !strings.HasPrefix(p, "/") && !l.inExtra(p) {
			return true
		}
	}
	return false
}

// walk 走一个文件夹，把里面的视频记到 root 名下，路径以 as 开头；整个读完了才删没见到的。
// flat：只看这一层，下面的另外走。
func (s *videoScan) walk(ctx context.Context, top, skipReal, root, as string, flat bool) error {
	err := walkDirFollowSymlinks(top, skipReal, func(p string, d fs.DirEntry, werr error) error {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if werr != nil {
			s.partial[root] = true
			return fs.SkipDir
		}
		if p != top && (skip(d.Name()) || flat && d.IsDir()) {
			if d.IsDir() {
				return fs.SkipDir
			}
			return nil
		}
		if d.IsDir() || videoExts[strings.ToLower(filepath.Ext(p))] == "" {
			return nil
		}
		var fi fs.FileInfo
		if !d.Type().IsRegular() {
			if fi, werr = os.Stat(p); werr != nil || !fi.Mode().IsRegular() {
				return nil
			}
		}
		if s.files != nil {
			real := realDir(p)
			if insideAny(real, s.music) || s.files[real] {
				return nil
			}
			s.files[real] = true
		}
		rel, _ := filepath.Rel(top, p)
		s.see(root, path.Join(as, filepath.ToSlash(rel)), d, fi)
		return nil
	}, s.music...)
	if err != nil && !errors.Is(err, fs.SkipDir) {
		return err
	}
	if err := s.save(ctx); err != nil {
		return err
	}
	return s.dropUnseen(ctx, root)
}

// musicFolder 是现在能找 MV 的主文件夹，没有就是空的。没当曲库用时也找，但只限真的配置过或挂载进来的：
// Docker 没挂载、飞牛没设置的不算，也不碰系统目录。
func (l *Library) musicFolder(source bool) string {
	dir := l.Dir()
	if source {
		return dir
	}
	if l.FolderBlock != nil {
		if why := l.FolderBlock(); why != "" && why != FolderNotDocker { // 直接安装的可以在配置里写
			return ""
		}
	}
	for _, d := range []string{dir, realDir(dir)} {
		if clean, err := ValidateFolderDir(d); err != nil || clean == "" {
			return ""
		}
	}
	return dir
}

// emptyVideos 报告一个空了的文件夹要不要先留着它的视频：可能是网络共享掉线。
// 按完整路径计时，和歌曲的分开，互不影响。
func (l *Library) emptyVideos(ctx context.Context, dir string, known bool) (bool, error) {
	return l.keepEmptyExtra(ctx, ExtraFolder{Name: dir, Dir: dir}, known, false, time.Now())
}

// scanMVFolders 在歌曲以外单独找视频：「MV 文件夹」，和没当曲库用的音乐文件夹。
func (l *Library) scanMVFolders(ctx context.Context) error {
	s, err := l.newVideoScan(ctx)
	if err != nil {
		return err
	}
	src := l.Sources(ctx)
	switch {
	case src.Folder: // 视频跟着歌曲一起扫过了
		err = l.clearEmptyVideos(ctx)
	case len(src.Order) > 0: // 音源全关着时没有歌可配
		err = l.scanMusicVideos(ctx, s, l.musicFolder(false))
	}
	if err != nil {
		return err
	}
	active := l.activeMVFolders(ctx)
	if err := s.drop(ctx, func(v store.VideoRow) bool { return strings.HasPrefix(v.Root, "/") && !slices.Contains(active, v.Root) }); err != nil {
		return err
	}
	if len(active) == 0 {
		return nil
	}
	main := l.musicFolder(src.Folder)
	if main != "" {
		s.music = append(s.music, realDir(main))
	}
	for _, f := range l.ExtraFolders() {
		s.music = append(s.music, realDir(f.Dir))
	}
	s.files = map[string]bool{}
	// 音乐文件夹里也可能有指向外面视频的链接。
	for p := range s.known {
		if err := ctx.Err(); err != nil {
			return err
		}
		if !s.seen[p] && !strings.HasPrefix(p, "/") && (main != "" || l.inExtra(p)) {
			s.files[realDir(l.File(p))] = true
		}
	}
	for p := range s.seen {
		if err := ctx.Err(); err != nil {
			return err
		}
		s.files[realDir(l.File(p))] = true
	}
	for _, dir := range active {
		if held, err := l.emptyVideos(ctx, dir, s.holds(dir)); err != nil {
			return err
		} else if held {
			continue
		}
		if err := s.walk(ctx, dir, "", dir, dir, false); err != nil {
			return err
		}
	}
	return nil
}

// scanMusicVideos 找没当曲库用的音乐文件夹里的视频。只记视频，不碰歌曲和同步结果。
// 路径和当曲库用时一样，来回切换时编号和管理员的选择都不变。
func (l *Library) scanMusicVideos(ctx context.Context, s *videoScan, main string) error {
	extras := l.ExtraFolders()
	for _, f := range extras {
		if held, err := l.emptyVideos(ctx, f.Dir, s.holds(f.Name)); err != nil {
			return err
		} else if held {
			continue
		}
		if err := s.walk(ctx, f.Dir, "", f.Name, f.Name, false); err != nil {
			return err
		}
	}
	if main == "" {
		return nil
	}
	entries, err := os.ReadDir(main)
	if err != nil {
		return nil // 读不到的什么都不删，设置页会说原因
	}
	if held, err := l.emptyVideos(ctx, main, s.inMusicFolder(l)); err != nil || held {
		return err
	}
	if len(entries) == 0 && folderTrouble(main) != "empty" {
		return nil // 刚恢复，下次再读
	}
	roots, _ := topFolders(main, entries, extras)
	for _, root := range roots {
		skipReal := ""
		if root != "" {
			skipReal = realDir(main)
		}
		if err := s.walk(ctx, filepath.Join(main, root), skipReal, root, root, root == ""); err != nil {
			return err
		}
	}
	return s.drop(ctx, func(v store.VideoRow) bool {
		return !strings.HasPrefix(v.Root, "/") && !l.inExtra(v.Path) && !slices.Contains(roots, v.Root)
	})
}

// clearEmptyVideos 在音乐文件夹当曲库用时清掉单独的计时，以后再切回来重新算起。
func (l *Library) clearEmptyVideos(ctx context.Context) error {
	dirs := []string{l.Dir()}
	for _, f := range l.ExtraFolders() {
		dirs = append(dirs, f.Dir)
	}
	for _, dir := range dirs {
		key := settingEmptySince + "." + dir
		if v, err := l.st.Setting(ctx, key); err != nil {
			return err
		} else if v == "" {
			continue
		}
		if err := l.st.SetSetting(ctx, key, ""); err != nil {
			return err
		}
	}
	return nil
}

func (l *Library) mvFolders(ctx context.Context) ([]string, error) {
	dirs := []string{}
	v, err := l.st.Setting(ctx, settingMVFolders)
	if err != nil || v == "" {
		return dirs, err
	}
	if err := json.Unmarshal([]byte(v), &dirs); err != nil {
		return nil, fmt.Errorf("MV 文件夹的记录读不出来: %w", err)
	}
	return dirs, nil
}

// inLibrary 只认音乐文件夹本身和它的子目录，上级目录里还可能有别的视频。
func (l *Library) inLibrary(ctx context.Context, dir string) bool {
	main := l.musicFolder(l.Sources(ctx).Folder)
	return main != "" && within(dir, main) || slices.ContainsFunc(l.ExtraFolders(), func(f ExtraFolder) bool { return within(dir, f.Dir) })
}

func (l *Library) deployMVDir() string {
	l.mvs.mu.Lock()
	defer l.mvs.mu.Unlock()
	return l.mvs.deployDir
}

// SetDeployMVDir 记下启动时指定的 MV 文件夹（如 TRACKFERRY_MV_DIR）。
// 传空字符串表示未指定；目录不存在、不可读或路径不合法时返回错误，不启用它。
func (l *Library) SetDeployMVDir(raw string) error {
	var dir string
	if strings.TrimSpace(raw) != "" {
		var err error
		dir, err = readableDir(raw)
		if err != nil {
			return err
		}
	}
	l.mvs.mu.Lock()
	changed := l.mvs.deployDir != dir
	l.mvs.deployDir = dir
	l.mvs.mu.Unlock()
	if changed {
		l.mvs.scope.Add(1)
		l.videosChanged()
	}
	return nil
}

func (l *Library) activeMVFolders(ctx context.Context) []string {
	dirs, err := l.mvFolders(ctx)
	if err != nil {
		l.log.Warn("MV　" + err.Error())
	}
	deploy := l.deployMVDir()
	active := make([]string, 0, len(dirs)+1)
	if deploy != "" && !l.inLibrary(ctx, deploy) {
		active = append(active, deploy)
	}
	for _, dir := range dirs {
		if (deploy != "" && within(dir, deploy)) || l.inLibrary(ctx, dir) {
			continue
		}
		active = append(active, dir)
	}
	return active
}

// MVFolder 是一个「MV 文件夹」和它现在能不能读。
type MVFolder struct {
	Dir    string `json:"dir"`
	Videos int    `json:"videos"`
	Error  string `json:"error,omitempty"`  // missing、denied、empty，covered：在自动找的音乐文件夹内
	Deploy bool   `json:"deploy,omitempty"` // 安装或启动配置里指定的，网页上不能直接移除
}

// MVFolders 列出「MV 文件夹」，和不用添加、自动会找的音乐文件夹。
func (l *Library) MVFolders(ctx context.Context) (added, auto []MVFolder, err error) {
	dirs, err := l.mvFolders(ctx)
	if err != nil {
		return nil, nil, err
	}
	t, err := l.mvTable(ctx)
	if err != nil {
		return nil, nil, err
	}
	extras := l.ExtraDirs()
	music := l.musicFolder(l.Sources(ctx).Folder)
	count := map[string]int{}
	for _, v := range t.videos {
		if dir := extras[v.Root]; strings.HasPrefix(v.Root, "/") {
			count[v.Root]++
		} else if dir != "" {
			count[dir]++
		} else {
			count[music]++
		}
	}
	added, auto = []MVFolder{}, []MVFolder{}
	deploy := l.deployMVDir()
	if deploy != "" {
		f := MVFolder{Dir: deploy, Videos: count[deploy], Deploy: true}
		if f.Error = folderTrouble(deploy); l.inLibrary(ctx, deploy) {
			f.Error = "covered"
		}
		added = append(added, f)
	}
	for _, dir := range dirs {
		if dir == deploy {
			continue
		}
		f := MVFolder{Dir: dir, Videos: count[dir]}
		if f.Error = folderTrouble(dir); l.inLibrary(ctx, dir) || (deploy != "" && within(dir, deploy)) {
			f.Error = "covered"
		}
		added = append(added, f)
	}
	why := ""
	if l.FolderBlock != nil {
		why = l.FolderBlock()
	}
	switch main := (MVFolder{Dir: music, Videos: count[music]}); {
	case music == "" && why == FolderMissing && l.Dir() != "":
		auto = append(auto, MVFolder{Dir: l.Dir(), Error: "missing"}) // 没挂载，或者设好的不见了
	case music != "":
		main.Error = folderTrouble(music)
		// 默认的 /music 不在，而它本来就用不上：直接安装没配置过，或者只用另加的文件夹。
		if music != "/music" || main.Error != "missing" || why == "" && len(extras) == 0 {
			auto = append(auto, main)
		}
	}
	for _, f := range l.ExtraFolders() {
		auto = append(auto, MVFolder{Dir: f.Dir, Videos: count[f.Dir], Error: folderTrouble(f.Dir)})
	}
	return added, auto, nil
}

// SetMVFolders 换掉「MV 文件夹」的整份名单，然后重新扫描。原来就有的不再检查，网盘临时掉线也能改别的。
// covered 是不用单独保存的：在自动找的音乐文件夹内，或者在名单里另一个的里面。
func (l *Library) SetMVFolders(ctx context.Context, raw []string) (covered []string, err error) {
	had, err := l.mvFolders(ctx)
	if err != nil {
		l.log.Warn("MV　" + err.Error()) // 坏了的记录整份换掉
	}
	deploy := l.deployMVDir()
	dirs, covered := []string{}, []string{}
	// 同路径只显示安装项，客户端保存时会略过它。被安装目录覆盖的子目录
	// 仍有移除按钮，留在提交名单里的才保留。新加的重叠目录照常去掉。
	if deploy != "" {
		for _, dir := range had {
			if dir == deploy || (slices.Contains(raw, dir) && within(dir, deploy)) {
				dirs = append(dirs, dir)
			}
		}
	}
	for _, r := range raw {
		dir := r
		if !slices.Contains(had, r) {
			if dir, err = readableDir(r); err != nil {
				return nil, err
			}
		}
		switch {
		case slices.Contains(dirs, dir):
		case l.inLibrary(ctx, dir), deploy != "" && within(dir, deploy), slices.ContainsFunc(dirs, func(d string) bool { return within(dir, d) }):
			covered = append(covered, dir)
		default:
			dirs = slices.DeleteFunc(dirs, func(d string) bool {
				if !within(d, dir) {
					return false
				}
				covered = append(covered, d)
				return true
			})
			dirs = append(dirs, dir)
		}
	}
	if len(dirs) > maxMVFolders {
		return nil, ErrSourceRule(fmt.Sprintf("最多添加 %d 个 MV 文件夹。", maxMVFolders))
	}
	unlock := l.pauseScan()
	defer unlock()
	if err := l.saveJSON(ctx, settingMVFolders, dirs); err != nil {
		return nil, err
	}
	l.mvs.scope.Add(1)
	l.videosChanged()
	return covered, nil
}

// runVideoHeads 在后台读文件头，不挡住扫描。
func (l *Library) runVideoHeads(ctx context.Context) {
	for {
		select {
		case <-ctx.Done():
			return
		case <-l.mvs.wake:
			l.mvs.mu.Lock()
			seq := l.mvs.headsSeq
			l.mvs.headsActive++
			l.mvs.mu.Unlock()
			err := l.guardedHeads(ctx)
			l.mvs.mu.Lock()
			l.mvs.headsActive--
			if seq > l.mvs.headsDone {
				l.mvs.headsDone = seq
			}
			l.mvs.mu.Unlock()
			if err != nil && ctx.Err() == nil {
				l.log.Warn("MV　视频信息没有读完，下次扫描再读", "原因", err)
			}
		}
	}
}

// guardedHeads 让一个古怪的文件最多耽误 MV，不会带倒整个服务。
func (l *Library) guardedHeads(ctx context.Context) (err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("程序出错：%v", p)
		}
	}()
	return l.ReadVideoHeads(ctx)
}

// ReadVideoHeads 读配上了歌的视频，每个只读一次。网盘上的不打开，免得触发限流。
func (l *Library) ReadVideoHeads(ctx context.Context) error {
	l.mvs.mu.Lock()
	l.mvs.headsActive++
	l.mvs.mu.Unlock()
	defer func() {
		l.mvs.mu.Lock()
		l.mvs.headsActive--
		l.mvs.mu.Unlock()
	}()
	remote := &remoteFSCache{}
	shown := time.Now()
	for {
		t, err := l.mvTableNow(ctx)
		if err != nil || len(t.unread) == 0 {
			return err
		}
		for batch := range slices.Chunk(t.unread, 50) {
			part := slices.Clone(batch)
			for i := range part {
				if ctx.Err() != nil {
					return ctx.Err()
				}
				v := &part[i]
				p, ok := l.videoFile(*v)
				if ok { // 链接指向网盘的也不打开，先看清指到哪里
					var err error
					p, err = filepath.EvalSymlinks(p)
					ok = err == nil
				}
				switch {
				case !ok:
					v.Head = store.HeadBroken
				case remote.isRemote(p):
					v.Head = store.HeadSkipped
				case readVideoHead(p, v) != nil:
					v.Head = store.HeadBroken
				default:
					v.Head = store.HeadRead
				}
			}
			if err := l.st.SaveVideoHeads(ctx, part); err != nil {
				return err
			}
			if time.Since(shown) > 30*time.Second { // 视频多时分批出现，又不必每批重配一遍
				l.mvs.changed.Add(1)
				shown = time.Now()
			}
		}
		l.mvs.changed.Add(1)
	}
}
