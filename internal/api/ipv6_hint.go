package api

import (
	"context"
	"net"
	"net/url"
	"strings"
	"time"

	"trackferry/internal/config"
)

// lookupIP resolves an away address's host; tests replace it.
var lookupIP = net.DefaultResolver.LookupIPAddr

// ipv6Hint explains, on a server listening on IPv4 only, why an address reachable only over IPv6
// (an IPv6 DDNS name, a bare IPv6 address) cannot work and how to turn IPv6 on. "" when it can.
func (s *Server) ipv6Hint(ctx context.Context, raw string) string {
	if raw == "" || config.ListenNetwork(s.Config.Listen) != "tcp4" {
		return ""
	}
	if !strings.Contains(raw, "://") {
		raw = "http://" + raw
	}
	u, err := url.Parse(raw)
	if err != nil || u.Hostname() == "" {
		return ""
	}
	host := u.Hostname()
	if ip := net.ParseIP(host); ip != nil {
		if ip.To4() != nil {
			return ""
		}
	} else {
		ctx, cancel := context.WithTimeout(ctx, 1500*time.Millisecond)
		defer cancel()
		addrs, err := lookupIP(ctx, host)
		if err != nil || len(addrs) == 0 {
			return ""
		}
		for _, a := range addrs {
			if a.IP.To4() != nil {
				return ""
			}
		}
	}
	if s.Packaged {
		return "这个地址只能走 IPv6（像 IPv6 DDNS 域名），但 TrackFerry 现在只在 IPv4 上监听，在外面用它连不上。" +
			"要用的话：飞牛「应用中心 → TrackFerry → 应用设置」，在「网络」一步把「IPv6 访问」选成打开并保存，应用会自己重启。" +
			"打开后 18561、18562 两个端口会直接暴露在公网 IPv6 上，任何人都能访问到登录页：请设一个足够长的管理密码，" +
			"最好在路由器或光猫的 IPv6 防火墙里只放行这两个端口。更稳妥的是用带 https 的反向代理，填它的地址。"
	}
	return "这个地址只能走 IPv6（像 IPv6 DDNS 域名），但 TrackFerry 现在只在 IPv4 上监听（TRACKFERRY_LISTEN 写的是 0.0.0.0），在外面用它连不上。" +
		"要用的话：把 TRACKFERRY_LISTEN 改成 [::]:18561、TRACKFERRY_TV_LISTEN 改成 [::]:18562 后重启，Docker 还要让容器能用 IPv6（用 host 网络最省事）。" +
		"打开后端口会直接暴露在公网 IPv6 上：请设一个足够长的管理密码，并在路由器防火墙里只放行需要的端口；更稳妥的是用带 https 的反向代理。"
}
