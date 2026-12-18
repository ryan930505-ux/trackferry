package routing

import (
	"context"
	"strings"

	"trackferry/internal/store"
)

// sourceOrderSetting 保存在线音源被询问/展示的先后（逗号分隔的源名）。
const sourceOrderSetting = "play.source_order"

// SetSourceOrder 立即重排在线音源并持久化。
// 曲库始终先于这些在线源被询问，这里只决定在线源彼此之间的顺序。
func (r *Router) SetSourceOrder(ctx context.Context, st *store.Store, names []string) error {
	if r.Online != nil {
		r.Online.SetOrder(names)
	}
	if st == nil {
		return nil
	}
	return st.SetSetting(ctx, sourceOrderSetting, strings.Join(names, ","))
}

// loadSourceOrder 在启动时恢复保存的音源顺序；没有记录或读取失败时沿用注册顺序。
func (r *Router) loadSourceOrder(ctx context.Context, st *store.Store) {
	if r.Online == nil || st == nil {
		return
	}
	v, err := st.Setting(ctx, sourceOrderSetting)
	if err != nil || strings.TrimSpace(v) == "" {
		return
	}
	r.Online.SetOrder(strings.Split(v, ","))
}
