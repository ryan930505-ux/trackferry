package api

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"trackferry/internal/library"
	"trackferry/internal/online"
	"trackferry/internal/routing"
)

func TestNeteasePreferVIPSetting(t *testing.T) {
	t.Parallel()
	s, tok := newServer(t)
	s.Library = &library.Library{}
	s.Router = &routing.Router{}
	s.Netease = &online.Netease{}
	h := s.Handler()

	// 默认开启
	rec, body := do(t, h, "/api/sources/netease/account", tok)
	if rec.Code != http.StatusOK || body["prefer_vip"] != true {
		t.Fatalf("默认应开启会员优先: code=%d body=%v", rec.Code, body)
	}

	// 关闭并检查落库
	req := httptest.NewRequest(http.MethodPut, "/api/sources/netease/prefer", strings.NewReader(`{"prefer_vip":false}`))
	req.Header.Set("Authorization", "Bearer "+tok)
	req.Header.Set("Content-Type", "application/json")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("关闭失败: code=%d body=%s", rec.Code, rec.Body.String())
	}
	var acc online.NeteaseAccount
	if err := json.Unmarshal(rec.Body.Bytes(), &acc); err != nil || acc.PreferVIP {
		t.Fatalf("响应应为关闭状态: err=%v acc=%+v", err, acc)
	}
	if s.Netease.PreferVIP() {
		t.Fatal("内存状态应同步关闭")
	}
	if v, err := s.Store.Setting(context.Background(), neteasePreferVIPSetting); err != nil || v != "off" {
		t.Fatalf("数据库应持久化 off: v=%q err=%v", v, err)
	}

	// 重新打开
	req = httptest.NewRequest(http.MethodPut, "/api/sources/netease/prefer", strings.NewReader(`{"prefer_vip":true}`))
	req.Header.Set("Authorization", "Bearer "+tok)
	req.Header.Set("Content-Type", "application/json")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || !s.Netease.PreferVIP() {
		t.Fatalf("重新打开失败: code=%d prefer=%v", rec.Code, s.Netease.PreferVIP())
	}
	if v, err := s.Store.Setting(context.Background(), neteasePreferVIPSetting); err != nil || v != "on" {
		t.Fatalf("数据库应持久化 on: v=%q err=%v", v, err)
	}
}
