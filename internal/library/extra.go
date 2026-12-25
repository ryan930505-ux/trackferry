package library

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"time"

	"trackferry/internal/store"
)

// The library may read more folders than the music folder itself. Each one shows as a top-level
// folder of the library under its own name, as if it were mounted inside the music folder: its
// songs have the path "<name>/...". A folder taken out and added again gets its old name back,
// unless the music folder has one of that name by then. What is kept of a song (favourites, lists,
// progress, rules) therefore names the folder itself (scope) and the place inside it: it finds the
// song again, and never one of another folder.
const (
	settingExtraFolders = "library.extra_folders" // the folders in use, a JSON list
	settingFolderNames  = "library.folder_names"  // every folder ever added -> its name
)

// maxExtraFolders bounds what a scan has to walk.
const maxExtraFolders = 50

// ExtraFolder is a folder read besides the music folder.
type ExtraFolder struct {
	Name string `json:"name"`
	Dir  string `json:"dir"`
}

// scope is the ListRoot of the folder's songs. Never that of the same folder as the music folder,
// where the paths are other ones.
func (f ExtraFolder) scope() string { return "x" + rootSignature(f.Dir) }

// ExtraState is an extra folder and whether it can be read now.
type ExtraState struct {
	ExtraFolder
	Readable bool   `json:"readable"`
	Error    string `json:"error,omitempty"` // "missing", "denied" or "empty"
}

// LoadExtraFolders reads the folders added in the page. Call it before the first scan.
func (l *Library) LoadExtraFolders(ctx context.Context) error {
	v, err := l.st.Setting(ctx, settingExtraFolders)
	if err != nil || v == "" {
		return err
	}
	var all, use []ExtraFolder
	if err := json.Unmarshal([]byte(v), &all); err != nil {
		return fmt.Errorf("另加的音乐文件夹记录读不出来: %w", err)
	}
	for _, f := range all {
		// The music folder may have been changed outside the page to one that holds this folder:
		// its songs would then be there twice.
		if overlap(l.Dir(), f.Dir) {
			l.log.Warn("曲库　另加的文件夹和主文件夹重叠，这次不单独读", "文件夹", f.Dir, "主文件夹", l.Dir())
			continue
		}
		use = append(use, f)
	}
	l.setExtraFolders(use)
	return nil
}

// ExtraFolders lists the folders read besides the music folder.
func (l *Library) ExtraFolders() []ExtraFolder {
	l.mu.RLock()
	defer l.mu.RUnlock()
	return slices.Clone(l.extras)
}

// ExtraStates says which extra folders can be read now.
func (l *Library) ExtraStates() []ExtraState {
	out := []ExtraState{}
	for _, f := range l.ExtraFolders() {
		s := ExtraState{ExtraFolder: f, Error: folderTrouble(f.Dir)}
		s.Readable = s.Error == "" || s.Error == "empty"
		out = append(out, s)
	}
	return out
}

// folderTrouble says why a folder gives nothing: "missing", "denied", "empty"; "" when it is fine.
func folderTrouble(dir string) string {
	switch some, err := peek(dir); {
	case errors.Is(err, os.ErrNotExist):
		return "missing"
	case err != nil:
		return "denied"
	case !some:
		return "empty"
	}
	return ""
}

// ExtraDirs maps the name of each extra folder to where it is.
func (l *Library) ExtraDirs() map[string]string {
	out := map[string]string{}
	for _, f := range l.ExtraFolders() {
		out[f.Name] = f.Dir
	}
	return out
}

// FolderCheck is FolderCheckFunc for this library: with folders added, the music folder itself
// may be absent.
func (l *Library) FolderCheck(packaged bool) func() string {
	main := FolderCheckFunc(l.Dir, packaged)
	return func() string {
		why := main()
		if why != FolderNotDocker && len(l.ExtraFolders()) > 0 {
			return ""
		}
		return why
	}
}

func (l *Library) extraDir(name string) (string, bool) {
	l.mu.RLock()
	defer l.mu.RUnlock()
	for _, f := range l.extras {
		if f.Name == name {
			return f.Dir, true
		}
	}
	return "", false
}

// inExtra reports whether a library path is of an extra folder.
func (l *Library) inExtra(rel string) bool {
	name, _, ok := strings.Cut(rel, "/")
	if !ok {
		return false
	}
	_, ok = l.extraDir(name)
	return ok
}

// Place splits the library path of a local song into the folder that holds it and the path
// inside that folder.
func (l *Library) Place(rel string) (root, inside string) {
	if name, rest, ok := strings.Cut(rel, "/"); ok {
		if dir, ok := l.extraDir(name); ok {
			return dir, rest
		}
	}
	return l.Dir(), rel
}

// File is where the file of a library path is on disk. rel must be local (filepath.IsLocal).
func (l *Library) File(rel string) string {
	root, inside := l.Place(rel)
	return filepath.Join(root, filepath.FromSlash(inside))
}

// peek reads one entry of a folder: whether it can be read, and holds anything.
func peek(dir string) (some bool, err error) {
	fi, err := os.Stat(dir)
	if err != nil {
		return false, err
	}
	if !fi.IsDir() {
		return false, os.ErrNotExist
	}
	f, err := os.Open(dir)
	if err != nil {
		return false, err
	}
	defer f.Close()
	names, err := f.Readdirnames(1)
	if err != nil && !errors.Is(err, io.EOF) {
		return false, err
	}
	return len(names) > 0, nil
}

func realDir(dir string) string {
	if r, err := filepath.EvalSymlinks(dir); err == nil {
		return r
	}
	return filepath.Clean(dir)
}

// overlap reports whether one folder is the other, or holds it.
func overlap(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	return within(a, b) || within(b, a)
}

// within reports whether a folder is dir, or inside it.
func within(p, dir string) bool {
	return insideAny(realDir(p), []string{realDir(dir)})
}

// insideAny 只比较已经解析过链接的路径，遍历时不用反复解析每个根目录。
func insideAny(p string, roots []string) bool {
	return slices.ContainsFunc(roots, func(dir string) bool {
		return p == dir || strings.HasPrefix(p, strings.TrimSuffix(dir, "/")+"/")
	})
}

// readableDir checks a folder picked in the page: a full path, not of the system, readable.
func readableDir(raw string) (string, error) {
	dir, err := ValidateFolderDir(raw)
	if err != nil {
		return "", err
	}
	if dir == "" {
		return "", ErrSourceRule("请填写要添加的文件夹。")
	}
	if _, err := ValidateFolderDir(realDir(dir)); err != nil { // a link must not lead to a system folder
		return "", err
	}
	switch _, err := peek(dir); {
	case errors.Is(err, os.ErrNotExist):
		return "", ErrSourceRule("没有这个文件夹，请核对路径。")
	case err != nil:
		return "", ErrSourceRule("没有读取权限，请先给 TrackFerry 授权这个文件夹。")
	}
	return dir, nil
}

// AddFolder adds a folder to the library and starts a scan.
func (l *Library) AddFolder(ctx context.Context, raw string) (ExtraFolder, error) {
	var none ExtraFolder
	dir, err := readableDir(raw)
	if err != nil {
		return none, err
	}
	unlock := l.pauseScan()
	defer unlock()
	extras := l.ExtraFolders()
	if len(extras) >= maxExtraFolders {
		return none, ErrSourceRule(fmt.Sprintf("最多添加 %d 个文件夹。", maxExtraFolders))
	}
	if overlap(dir, l.Dir()) {
		return none, ErrSourceRule("和主文件夹 " + l.Dir() + " 是同一个或互相包含，歌会重复，不用再加。")
	}
	for _, f := range extras {
		if overlap(dir, f.Dir) {
			return none, ErrSourceRule("和已添加的 " + f.Dir + " 是同一个或互相包含，歌会重复。")
		}
	}
	names, err := l.folderNames(ctx)
	if err != nil {
		return none, err
	}
	name := l.folderName(dir, names)
	names[dir] = name
	add := ExtraFolder{Name: name, Dir: dir}
	extras = append(extras, add)
	if err := l.saveJSON(ctx, settingFolderNames, names); err != nil {
		return none, err
	}
	if err := l.saveJSON(ctx, settingExtraFolders, extras); err != nil {
		return none, err
	}
	l.setExtraFolders(extras)
	return add, nil
}

// 服务器曲库没有歌曲变化时，扫描不会重建索引。同步换掉文件夹映射，
// 让刚加进来或换了显示名的文件夹立刻按自己的身份记录手选 MV。
func (l *Library) setExtraFolders(extras []ExtraFolder) {
	l.loadMu.Lock()
	defer l.loadMu.Unlock()
	l.mu.Lock()
	defer l.mu.Unlock()
	l.extras = extras
	x := *l.idx
	x.extraScopes = extraScopes(extras)
	l.idx = &x
	l.mvs.scope.Add(1)
}

func extraScopes(extras []ExtraFolder) map[string]string {
	out := make(map[string]string, len(extras))
	for _, f := range extras {
		out[f.Name] = f.scope()
	}
	return out
}

// RemoveFolder takes a folder out of the library. Its files stay as they are.
func (l *Library) RemoveFolder(ctx context.Context, name string) error {
	unlock := l.pauseScan()
	defer unlock()
	extras := l.ExtraFolders()
	i := slices.IndexFunc(extras, func(f ExtraFolder) bool { return f.Name == name })
	if i < 0 {
		return ErrSourceRule("这个文件夹已经移除了，刷新后再看。")
	}
	extras = slices.Delete(extras, i, i+1)
	if err := l.saveJSON(ctx, settingExtraFolders, extras); err != nil {
		return err
	}
	l.setExtraFolders(extras)
	if err := l.st.SetSetting(ctx, settingEmptySince+"."+name, ""); err != nil {
		return err
	}
	// No scan has the id -1: everything of the folder goes.
	if _, err := l.st.DropUnseen(ctx, -1, name); err != nil {
		return err
	}
	if err := l.st.DropUnseenFolderPlaylists(ctx, -1, name); err != nil {
		return err
	}
	if err := l.st.DropVideoRoot(ctx, name); err != nil {
		return err
	}
	return l.Load(ctx)
}

// pauseScan stops a running scan and keeps others out until the returned func, which starts
// a new one.
func (l *Library) pauseScan() func() {
	l.mu.RLock()
	cancel := l.cancel
	l.mu.RUnlock()
	if cancel != nil {
		cancel()
	}
	l.scanMu.Lock()
	return func() {
		l.scanMu.Unlock()
		l.Rescan()
	}
}

func (l *Library) saveJSON(ctx context.Context, key string, v any) error {
	raw, err := json.Marshal(v)
	if err != nil {
		return err
	}
	return l.st.SetSetting(ctx, key, string(raw))
}

func (l *Library) folderNames(ctx context.Context) (map[string]string, error) {
	names := map[string]string{}
	v, err := l.st.Setting(ctx, settingFolderNames)
	if err != nil || v == "" {
		return names, err
	}
	if err := json.Unmarshal([]byte(v), &names); err != nil || names == nil {
		return nil, errors.New("另加的音乐文件夹名字记录读不出来")
	}
	return names, nil
}

// folderName picks the name a folder shows under: the one it had, else its own, told apart from
// the folders of the music folder and from every name given before.
func (l *Library) folderName(dir string, given map[string]string) string {
	taken := map[string]bool{}
	if entries, err := os.ReadDir(l.Dir()); err == nil {
		for _, e := range entries {
			taken[strings.ToLower(e.Name())] = true
		}
	}
	for _, t := range l.index().rows { // the music folder may be offline now
		if t.GUID == "" {
			taken[strings.ToLower(t.Root)] = true
		}
	}
	if had := given[dir]; had != "" && !taken[strings.ToLower(had)] {
		return had
	}
	for _, n := range given {
		taken[strings.ToLower(n)] = true
	}
	base := strings.TrimLeft(filepath.Base(dir), ".@#")
	if base == "" {
		base = "音乐"
	}
	if !taken[strings.ToLower(base)] {
		return base
	}
	volume, _, _ := strings.Cut(strings.TrimPrefix(dir, "/"), "/")
	name := base + "（" + volume + "）"
	for i := 2; taken[strings.ToLower(name)]; i++ {
		name = fmt.Sprintf("%s（%s %d）", base, volume, i)
	}
	return name
}

// keepEmptyExtra reports whether the songs of an extra folder that reads empty must stay for
// now: a share that dropped reads the same as a folder that was emptied (see EmptyGrace).
// indexed: songs or videos of it are known.
func (l *Library) keepEmptyExtra(ctx context.Context, f ExtraFolder, indexed, forget bool, now time.Time) (bool, error) {
	key := settingEmptySince + "." + f.Name
	v, err := l.st.Setting(ctx, key)
	if err != nil {
		return false, err
	}
	some, perr := peek(f.Dir)
	if perr != nil {
		return false, nil // the scan says why, and drops nothing
	}
	if some || !indexed || forget {
		if v != "" {
			return false, l.st.SetSetting(ctx, key, "")
		}
		return false, nil
	}
	ms, _ := strconv.ParseInt(v, 10, 64)
	if ms == 0 {
		l.log.Warn("曲库　另加的文件夹是空的，曲目先留着", "文件夹", f.Dir, "满多久清掉", EmptyGrace.String())
		return true, l.st.SetSetting(ctx, key, strconv.FormatInt(now.UnixMilli(), 10))
	}
	if now.Sub(time.UnixMilli(ms)) < EmptyGrace {
		return true, nil
	}
	return false, l.st.SetSetting(ctx, key, "")
}

// holdsFolder reports whether songs of an extra folder are known.
func holdsFolder(known map[string]store.TrackRow, name string) bool {
	for p, t := range known {
		if t.GUID == "" && strings.HasPrefix(p, name+"/") {
			return true
		}
	}
	return false
}

// Browse lists the folders inside dir, for picking one in the page. Only folder names are
// told, and never those of the system.
func Browse(dir string) ([]FolderChoice, error) {
	clean := filepath.Clean(dir)
	if clean != "/" {
		for _, d := range []string{clean, realDir(clean)} {
			if _, err := ValidateFolderDir(d); err != nil {
				return nil, err
			}
			if hiddenTop[topOf(d)] {
				return nil, ErrSourceRule("系统目录里不放音乐，请选别的文件夹。")
			}
		}
	}
	return foldersIn(clean)
}

func foldersIn(clean string) ([]FolderChoice, error) {
	entries, err := os.ReadDir(clean)
	if errors.Is(err, os.ErrNotExist) {
		return nil, ErrSourceRule("没有这个文件夹。")
	} else if err != nil {
		return nil, ErrSourceRule("没有权限查看这个文件夹。已经授权了里面的某个文件夹时，直接填它的完整路径。")
	}
	out := []FolderChoice{}
	for _, e := range entries {
		if skip(e.Name()) || clean == "/" && hiddenTop[e.Name()] {
			continue
		}
		p := path.Join(clean, e.Name())
		if !e.IsDir() {
			if e.Type().IsRegular() {
				continue
			}
			if fi, err := os.Stat(p); err != nil || !fi.IsDir() {
				continue
			}
		}
		out = append(out, FolderChoice{Name: e.Name(), Path: p})
		if len(out) >= maxBrowse {
			break
		}
	}
	return out, nil
}

const maxBrowse = 2000

// FolderChoice is a folder that may be picked.
type FolderChoice struct {
	Name string `json:"name"`
	Path string `json:"path"`
}

func topOf(p string) string {
	top, _, _ := strings.Cut(strings.TrimPrefix(p, "/"), "/")
	return top
}

// hiddenTop are the top-level folders of the system.
var hiddenTop = map[string]bool{"bin": true, "boot": true, "dev": true, "etc": true, "lib": true, "lib32": true, "lib64": true, "libx32": true,
	"lost+found": true, "proc": true, "root": true, "run": true, "sbin": true, "sys": true, "tmp": true, "usr": true, "var": true}
