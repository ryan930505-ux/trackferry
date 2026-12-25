package library

import (
	"io/fs"
	"os"
	"path/filepath"
)

// isRemoteFS 与 openForCheck 供单元测试注入，生产环境分别使用系统 Statfs 与 os.Open。
var (
	isRemoteFS   = isNetworkOrFusePath
	openForCheck = func(p string) error {
		f, err := os.Open(p)
		if err != nil {
			return err
		}
		return f.Close()
	}
)

// remoteFSCache 按目录缓存文件系统类型，精准识别挂载在任意子目录下的 CD2/rclone/SMB/NFS 卷，
// 避免重扫未改动文件时逐个 os.Open 触发网盘 QPS 限流或掉盘。
type remoteFSCache struct {
	dirs map[string]bool
}

func (c *remoteFSCache) isRemote(p string) bool {
	if c.dirs == nil {
		c.dirs = map[string]bool{}
	}
	dir := filepath.Dir(p)
	if v, ok := c.dirs[dir]; ok {
		return v
	}
	v := isRemoteFS(dir)
	c.dirs[dir] = v
	return v
}

// checkUnchangedReadable 在文件 size 与 mtime 均未变化时确认其仍可读：
// - 本地磁盘：执行一次 open 核验，防止仅改权限（chmod 0）未触动 mtime 时滞留无效曲目；
// - FUSE/网络挂载：跳过 open，避免重扫时向网盘发起大量打开请求引发风控，仅根据已取得的 stat 权限位兜底。
func (c *remoteFSCache) checkUnchangedReadable(p string, fi fs.FileInfo) bool {
	if c.isRemote(p) {
		if os.Getuid() != 0 && fi != nil && fi.Mode().Perm()&0o444 == 0 {
			return false
		}
		return true
	}
	return openForCheck(p) == nil
}
