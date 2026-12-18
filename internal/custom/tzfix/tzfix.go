// Package tzfix 固定飞牛 fpk / 裸机进程的本地时区。
//
// 容器和部分 NAS 环境默认 UTC，会让音乐闹钟、静默时段按错误的小时触发。
// 仅当外部没有显式设置 TZ 时回落到北京时间；一旦设置了 TZ，则完全尊重
// 用户的选择。通过空白导入启用，init 早于 main 执行，因此在任何时间计算前生效。
package tzfix

import (
	"os"
	"time"
	_ "time/tzdata" // 精简运行环境可能没有 zoneinfo，内嵌 IANA 时区数据
)

// FallbackTZ 是未显式指定 TZ 时使用的默认时区。
const FallbackTZ = "Asia/Shanghai"

func init() {
	Apply()
}

// Apply 设置进程本地时区。已存在 TZ 环境变量时不干预。
// 单独导出是为了让非 serve 子命令和测试也能显式调用。
func Apply() {
	if tz := os.Getenv("TZ"); tz != "" {
		return
	}
	loc, err := time.LoadLocation(FallbackTZ)
	if err != nil {
		return
	}
	time.Local = loc
	_ = os.Setenv("TZ", FallbackTZ)
}
