package library

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
)

// The library comes from music servers (飞牛音乐, Navidrome, Jellyfin, Emby) and the music
// folder, any of them at once. The choice is kept in the database, so it survives a reload, a
// restart and another device. The rules:
//   - nothing may be on: the library is then empty;
//   - the sources on are kept in order, the first preferred: a song several of them hold is
//     shown once, and plays from the first that has it (see Load);
//   - a server can be on only while an account is linked; linking turns it on;
//   - the folder can be on only where a music folder was really handed in (see FolderAllowed).
const (
	SettingOrder     = "library.order"  // the sources on, the first preferred, by comma; "none": none
	SettingServer    = "library.server" // before several could be on: the kind of the one on, or "off"
	SettingFeiniuOn  = "library.feiniu" // before servers were many: 飞牛音乐's own switch
	SettingFolderOn  = "library.folder"
	SettingFolderDir = "library.folder_dir" // 飞牛应用包等环境下在应用设置中指定的音乐文件夹路径
)

// SourceFiles stands for the music folder in the order of the sources.
const SourceFiles = "files"

// Sources is what the switches say, and what each of them may do now.
type Sources struct {
	Server        string        `json:"server,omitempty"` // the kind of the first server on
	Order         []string      `json:"order"`            // the sources on, the first preferred: server kinds and "files"
	Servers       []ServerState `json:"servers"`
	Feiniu        bool          `json:"feiniu"`         // 飞牛音乐 provides the library
	Folder        bool          `json:"folder"`         // the music folder provides it
	Linked        bool          `json:"linked"`         // an account of 飞牛音乐 is linked
	FolderAllowed bool          `json:"folder_allowed"` // the folder may be switched on at all
	FolderWhy     string        `json:"folder_why,omitempty"`
}

// ServerState is one server as the switches see it.
type ServerState struct {
	Kind   string `json:"kind"`
	Name   string `json:"name"`
	Linked bool   `json:"linked"`
	On     bool   `json:"on"`
}

// Why the folder may not be switched on.
const (
	FolderPackaged     = "packaged"     // 兼容旧常量：无可用目录时的打包标识
	FolderUnconfigured = "unconfigured" // 飞牛应用包尚未配置音乐文件夹路径
	FolderNotDocker    = "not_docker"   // not the Docker image: there is no compose to mount a folder with
	FolderMissing      = "missing"      // 目录不存在，或 Docker 未挂入 /music
)

// Sources reads the switches. Never set, they follow the old ones: one server, else the folder.
func (l *Library) Sources(ctx context.Context) Sources {
	var s Sources
	if l.FolderBlock != nil {
		s.FolderWhy = l.FolderBlock()
	}
	s.FolderAllowed = s.FolderWhy == ""
	on := map[string]bool{}
	for _, k := range l.order(ctx) {
		switch srv := l.ServerKind(k); {
		case k == SourceFiles && !s.FolderAllowed, k != SourceFiles && (srv == nil || !srv.Linked()), on[k]:
			continue
		}
		on[k] = true
		s.Order = append(s.Order, k)
	}
	if s.Order == nil {
		s.Order = []string{}
	}
	s.Servers = []ServerState{}
	for _, srv := range l.Servers {
		st := ServerState{Kind: srv.Kind(), Name: srv.Name(), Linked: srv.Linked(), On: on[srv.Kind()]}
		if st.Kind == KindFeiniu {
			s.Linked, s.Feiniu = st.Linked, st.On
		}
		s.Servers = append(s.Servers, st)
	}
	for _, k := range s.Order {
		if k != SourceFiles {
			s.Server = k
			break
		}
	}
	s.Folder = on[SourceFiles]
	return s
}

// order is the order as kept, sources not ready included.
func (l *Library) order(ctx context.Context) []string {
	v, _ := l.st.Setting(ctx, SettingOrder)
	switch v = strings.TrimSpace(v); v {
	case "none":
		return nil
	case "":
	default:
		return strings.Split(v, ",")
	}
	// Kept before several could be on: one server, or the folder when none was.
	want, _ := l.st.Setting(ctx, SettingServer)
	want = strings.TrimSpace(want)
	if want == "" {
		if fv, _ := l.st.Setting(ctx, SettingFeiniuOn); strings.TrimSpace(fv) != "off" {
			want = KindFeiniu
		}
	}
	if srv := l.ServerKind(want); srv != nil && srv.Linked() {
		return []string{want}
	}
	if dv, _ := l.st.Setting(ctx, SettingFolderOn); strings.TrimSpace(dv) != "off" {
		return []string{SourceFiles}
	}
	return nil
}

func (l *Library) keepOrder(ctx context.Context, order []string) error {
	v := strings.Join(order, ",")
	if v == "" {
		v = "none"
	}
	if err := l.st.SetSetting(ctx, SettingOrder, v); err != nil {
		return err
	}
	l.Restart()
	return nil
}

// toggle puts a source in the order, last, or takes it out.
func (l *Library) toggle(ctx context.Context, kind string, on bool) error {
	order := slices.DeleteFunc(slices.Clone(l.Sources(ctx).Order), func(k string) bool { return k == kind })
	if on {
		order = append(order, kind)
	}
	return l.keepOrder(ctx, order)
}

// ErrSourceRule is a switch the rules do not allow; its text is for the page.
type ErrSourceRule string

func (e ErrSourceRule) Error() string { return string(e) }

// SetServer switches a server. Switched on it joins the others, last in the order.
func (l *Library) SetServer(ctx context.Context, kind string, on bool) error {
	srv := l.ServerKind(kind)
	if srv == nil {
		return ErrSourceRule("没有这种曲库。")
	}
	if on && !srv.Linked() {
		return ErrSourceRule("还没连上" + srv.Name() + "，先填账号连一次。")
	}
	return l.toggle(ctx, kind, on) // a server logged out leaves its songs behind until the next scan
}

// SetFeiniu switches 飞牛音乐.
func (l *Library) SetFeiniu(ctx context.Context, on bool) error {
	return l.SetServer(ctx, KindFeiniu, on)
}

// SetFolder switches the music folder. It refuses where no folder was handed in.
func (l *Library) SetFolder(ctx context.Context, on bool) error {
	if on {
		s := l.Sources(ctx)
		switch {
		case s.FolderWhy == FolderPackaged:
			return ErrSourceRule("飞牛应用包还没有可用的音乐文件夹，请先在下方填写目录路径并在飞牛「应用设置 → 授权目录」授权只读权限。")
		case s.FolderWhy == FolderUnconfigured:
			return ErrSourceRule("还没有设置音乐文件夹路径，请先在下方填写路径并完成飞牛「应用设置 → 授权目录」只读授权。")
		case s.FolderWhy == FolderNotDocker:
			return ErrSourceRule("音乐文件夹只在 Docker 部署或飞牛应用包里能用。")
		case !s.FolderAllowed:
			return ErrSourceRule("音乐文件夹不存在或尚未挂载，请检查路径后再打开。")
		}
	}
	return l.toggle(ctx, SourceFiles, on)
}

// SetOrder puts the sources on in a new order, the first preferred. It must name each of
// them once, and nothing else.
func (l *Library) SetOrder(ctx context.Context, order []string) error {
	cur := l.Sources(ctx).Order
	if len(order) != len(cur) {
		return ErrSourceRule("曲库的来源刚变过，刷新后再排。")
	}
	for _, k := range order {
		if !slices.Contains(cur, k) {
			return ErrSourceRule("曲库的来源刚变过，刷新后再排。")
		}
	}
	return l.keepOrder(ctx, order)
}

// Linked is called after an account of a server is linked: it joins the sources on.
func (l *Library) Linked(ctx context.Context, kind string) error {
	return l.SetServer(ctx, kind, true)
}

// ValidateFolderDir 校验管理员在设置中填写的音乐文件夹路径，防止误扫系统目录。
func ValidateFolderDir(raw string) (string, error) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return "", nil
	}
	if !strings.HasPrefix(s, "/") {
		return "", ErrSourceRule("请填写以 / 开头的完整绝对路径，例如 /vol1/1000/Music")
	}
	clean := filepath.Clean(s)
	blockedExact := []string{"/", "/bin", "/boot", "/dev", "/etc", "/lib", "/lib64", "/proc", "/root", "/run", "/sbin", "/sys", "/tmp", "/usr", "/var"}
	if slices.Contains(blockedExact, clean) {
		return "", ErrSourceRule("不能把系统目录设为音乐文件夹，请填写存放音乐的具体子目录。")
	}
	for _, prefix := range []string{"/proc/", "/sys/", "/dev/"} {
		if strings.HasPrefix(clean, prefix) {
			return "", ErrSourceRule("不能把系统虚拟目录设为音乐文件夹。")
		}
	}
	return clean, nil
}

// FolderCheck is the usual FolderBlock.
// Docker 镜像检查 /music 是否真实挂载；飞牛应用包检查是否已配置有效音乐目录（配置且存在即放行）。
func FolderCheck(dir string, packaged bool) func() string {
	return FolderCheckFunc(func() string { return dir }, packaged)
}

// FolderCheckFunc 动态读取当前音乐文件夹路径进行可用性判断。
func FolderCheckFunc(dir func() string, packaged bool) func() string {
	return func() string {
		d := ""
		if dir != nil {
			d = strings.TrimSpace(dir())
		}
		if packaged {
			if d == "" {
				return FolderUnconfigured
			}
			fi, err := os.Stat(d)
			if err != nil {
				if errors.Is(err, os.ErrNotExist) {
					if d == "/music" {
						return FolderUnconfigured
					}
					return FolderMissing
				}
				// 权限不足等情况说明路径存在，允许界面提示用户去飞牛「授权目录」放行读取权限。
				return ""
			}
			if !fi.IsDir() {
				return FolderMissing
			}
			return ""
		}
		switch {
		case !InDocker():
			return FolderNotDocker
		case d == "":
			return FolderMissing
		}
		if _, err := os.Stat(d); err != nil || !Mounted(d) {
			return FolderMissing
		}
		return ""
	}
}

// InDocker reports whether this is the Docker image: the image sets TRACKFERRY_DOCKER; Docker
// itself leaves /.dockerenv, which also covers images built from older Dockerfiles.
func InDocker() bool {
	if os.Getenv("TRACKFERRY_DOCKER") != "" {
		return true
	}
	_, err := os.Stat("/.dockerenv")
	return err == nil
}

// Mounted reports whether something is mounted at path or under it (several folders may be
// mounted as /music/A, /music/B), from /proc/self/mountinfo. Where that cannot be read it
// reports false: nothing proves a mount.
func Mounted(path string) bool {
	raw, err := os.ReadFile("/proc/self/mountinfo")
	if err != nil {
		return false
	}
	return mountedIn(string(raw), path)
}

// mountedIn reads mountinfo text: the fifth field of each line is the mount point.
// 同时兼容：挂载点正好是 path、挂载点在 path 之下（多目录挂载），以及 path 位于非根挂载卷之内（如 CD2 网盘子目录）。
func mountedIn(mountinfo, path string) bool {
	want, err := filepath.Abs(path)
	if err != nil {
		return false
	}
	want = filepath.Clean(want)
	for _, line := range strings.Split(mountinfo, "\n") {
		if f := strings.Fields(line); len(f) >= 5 {
			mp := filepath.Clean(f[4])
			if mp == want || strings.HasPrefix(mp, want+"/") || (mp != "/" && strings.HasPrefix(want, mp+"/")) {
				return true
			}
		}
	}
	return false
}
