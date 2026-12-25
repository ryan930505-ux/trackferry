//go:build linux

package library

import "syscall"

// 常见 FUSE 与网络挂载文件系统魔数（覆盖 CloudDrive2、rclone、Alist FUSE、SMB/CIFS、NFS、9P）。
// 这些文件系统上对每个未改动文件调用 os.Open 可能触发远端网盘 API 或下载流，从而引发限流或掉盘。
const (
	magicFuseSuper = 0x65735546 // FUSE_SUPER_MAGIC
	magicFuseCtl   = 0x65735543 // FUSE_CTL
	magicSMBSuper  = 0x517b     // SMB_SUPER_MAGIC
	magicSMB2      = 0xfe534d42 // SMB2_MAGIC_NUMBER
	magicCIFS      = 0xff534d42 // CIFS_MAGIC_NUMBER
	magicNFS       = 0x6969     // NFS_SUPER_MAGIC
	magic9P        = 0x01021997 // V9FS_MAGIC
)

func isNetworkOrFusePath(p string) bool {
	var st syscall.Statfs_t
	if err := syscall.Statfs(p, &st); err != nil {
		return false
	}
	switch uint64(st.Type) {
	case magicFuseSuper, magicFuseCtl, magicSMBSuper, magicSMB2, magicCIFS, magicNFS, magic9P:
		return true
	default:
		return false
	}
}
