// 本文件是定制功能：转存到用户单独指定的音乐库文件夹（飞牛上需在「授权目录」放行）。
// 尽量不改动上游 acquire.go 的主流程，只在位置选择与状态汇总处留几个 CUSTOM 钩子。
package acquire

import (
	"context"
	"errors"
	"path/filepath"
	"strings"
)

const (
	// SettingCustomDir 是自定义转存目录在 settings 表里的键。
	SettingCustomDir = "acquire.custom_dir"
	// CustomPlaceID 是这个位置在 Places 与 acquire.place 设置里的编号。
	CustomPlaceID = "custom"
)

// CustomDirError 表示用户填写的目录不合法；Code 供 API 映射错误码。
type CustomDirError struct {
	Code string
	Msg  string
}

func (e *CustomDirError) Error() string { return e.Msg }

// customSystemRoots 是不允许作为转存目录的系统路径（等于或位于其下都拒绝）。
var customSystemRoots = []string{
	"/bin", "/sbin", "/etc", "/usr", "/boot", "/dev", "/proc", "/sys",
	"/lib", "/lib32", "/lib64", "/libx32", "/var", "/run", "/snap",
}

// NormalizeCustomDir 校验并规范化用户填写的绝对目录；返回空串表示清除该目录。
// 只做路径形态与系统目录校验，是否可写由 probe 在运行时判断（飞牛授权可能后补）。
func NormalizeCustomDir(raw string) (string, error) {
	d := strings.TrimSpace(raw)
	if d == "" {
		return "", nil
	}
	// 允许把 Windows 复制来的反斜杠写法统一成正斜杠（飞牛仍是 Linux 路径）。
	d = strings.ReplaceAll(d, "\\", "/")
	if !strings.HasPrefix(d, "/") {
		return "", &CustomDirError{Code: "bad_custom_dir", Msg: "请填以 / 开头的完整路径，例如 /vol1/1000/Music"}
	}
	if len(d) > 4096 {
		return "", &CustomDirError{Code: "bad_custom_dir", Msg: "路径太长了，请换一个短一点的文件夹"}
	}
	// 显式拒绝 .. 段，避免绕到被授权目录之外。
	for _, seg := range strings.Split(d, "/") {
		if seg == ".." {
			return "", &CustomDirError{Code: "bad_custom_dir", Msg: "路径里不能包含 .."}
		}
	}
	d = filepath.Clean(d)
	if d == "/" {
		return "", &CustomDirError{Code: "bad_custom_dir", Msg: "不能直接用存储根目录，请选它下面的音乐文件夹"}
	}
	for _, r := range customSystemRoots {
		if d == r || strings.HasPrefix(d, r+"/") {
			return "", &CustomDirError{Code: "bad_custom_dir", Msg: "这是系统目录，不能用来转存歌曲；请选存储空间里的音乐文件夹"}
		}
	}
	return d, nil
}

// sameDir 判断两个路径规范化后是否同一个目录（Linux 区分大小写，不做 EvalSymlinks：目录可能还没建）。
func sameDir(a, b string) bool {
	if a == "" || b == "" {
		return false
	}
	return filepath.Clean(a) == filepath.Clean(b)
}

// customPlace 构造“指定的音乐库”位置。Make=true：父目录存在且可写时允许直接建出目标目录。
func customPlace(dir string) *Place {
	return &Place{
		ID:    CustomPlaceID,
		Label: "指定的音乐库",
		Root:  dir,
		Make:  true,
		Says:  "直接存到这个音乐库文件夹，写好标签和封面，曲库扫描后就能在飞牛音乐里看到",
		ReadOnlyFix: "去飞牛「应用设置 → 授权目录」把这个文件夹添加为读写，必要时重启应用；" +
			"Docker 部署请确认该目录已经挂载进容器且可写。",
	}
}

// CustomDir 读取当前持久化的自定义转存目录；未设置或值已不合法时返回空串。
func (s *Service) CustomDir(ctx context.Context) string {
	if s.Store == nil {
		return ""
	}
	v, _ := s.Store.Setting(ctx, SettingCustomDir)
	d, err := NormalizeCustomDir(v)
	if err != nil {
		return ""
	}
	return d
}

// SetCustomDir 保存或清除自定义目录。use 为真且目录非空时，同时把当前转存位置切到它。
//
// 目录暂时不可写不作为参数错误：先把合法路径存下来，由状态接口提示去飞牛授权，
// 授权（或重启）后 probe 自然恢复，无需重新填写。
func (s *Service) SetCustomDir(ctx context.Context, raw string, use bool) (Settings, error) {
	d, err := NormalizeCustomDir(raw)
	if err != nil {
		return Settings{}, err
	}
	if s.Store == nil {
		return Settings{}, errors.New("设置存储不可用")
	}
	if err := s.Store.SetSetting(ctx, SettingCustomDir, d); err != nil {
		return Settings{}, err
	}
	switch {
	case d == "":
		// 清除目录时，若当前正选着它，把位置交还给默认选择（空 place）。
		if s.Settings(ctx).Place == CustomPlaceID {
			if err := s.Store.SetSetting(ctx, settingPlace, ""); err != nil {
				return Settings{}, err
			}
		}
	case use:
		if err := s.Store.SetSetting(ctx, settingPlace, CustomPlaceID); err != nil {
			return Settings{}, err
		}
	}
	s.invalidateDirStats()
	return s.Settings(ctx), nil
}
