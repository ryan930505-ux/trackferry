package api

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/online"
)

func (s *Server) neteaseAccount(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, s.Netease.Account())
}

func (s *Server) neteaseStart(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	u, err := s.Netease.StartQR(ctx)
	if err != nil {
		s.Log.Warn("网易云　二维码没有取到")
		writeError(w, http.StatusBadGateway, "netease", "连不上网易云，过一会儿再试")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"url": u})
}

func (s *Server) neteaseQR(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	state, err := s.Netease.QR(ctx)
	if errors.Is(err, online.ErrNoQR) {
		writeError(w, http.StatusNotFound, "no_qr", err.Error())
		return
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, "netease", online.Describe(err))
		return
	}
	if state == online.QRDone {
		s.Log.Info("网易云　已登录")
	}
	writeJSON(w, http.StatusOK, map[string]any{"state": state, "account": s.Netease.Account()})
}

func (s *Server) neteaseCancel(w http.ResponseWriter, _ *http.Request) {
	s.Netease.CancelQR()
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) neteaseLogout(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	if err := s.Netease.Logout(ctx); err != nil {
		writeError(w, http.StatusInternalServerError, "internal", "登录凭据没能删掉")
		return
	}
	s.Log.Info("网易云　已退出")
	writeJSON(w, http.StatusOK, s.Netease.Account())
}

func (s *Server) neteaseSendSMS(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Phone       string `json:"phone"`
		CountryCode string `json:"countrycode"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	body.Phone = strings.TrimSpace(body.Phone)
	if body.Phone == "" {
		writeError(w, http.StatusBadRequest, "netease", "请先填手机号")
		return
	}
	if body.CountryCode == "" {
		body.CountryCode = "86"
	}
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	if err := s.Netease.SendSMS(ctx, body.Phone, body.CountryCode); err != nil {
		writeError(w, http.StatusBadGateway, "netease", online.Describe(err))
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) neteasePhoneLogin(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Phone       string `json:"phone"`
		CountryCode string `json:"countrycode"`
		Code        string `json:"code"`
		Password    string `json:"password"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	body.Phone = strings.TrimSpace(body.Phone)
	if body.Phone == "" {
		writeError(w, http.StatusBadRequest, "netease", "请先填手机号")
		return
	}
	if body.Code == "" && body.Password == "" {
		writeError(w, http.StatusBadRequest, "netease", "请填验证码或密码")
		return
	}
	if body.CountryCode == "" {
		body.CountryCode = "86"
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	var acc online.NeteaseAccount
	var err error
	if body.Code != "" {
		acc, err = s.Netease.LoginSMS(ctx, body.Phone, strings.TrimSpace(body.Code), body.CountryCode)
	} else {
		acc, err = s.Netease.LoginPassword(ctx, body.Phone, body.Password, body.CountryCode)
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, "netease", online.Describe(err))
		return
	}
	s.Log.Info("网易云　已登录")
	writeJSON(w, http.StatusOK, acc)
}

func (s *Server) neteaseSignIn(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Cookie string `json:"cookie"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	if err := s.Netease.SignIn(ctx, body.Cookie); err != nil {
		writeError(w, http.StatusBadGateway, "netease", online.Describe(err))
		return
	}
	s.Log.Info("网易云　已登录")
	writeJSON(w, http.StatusOK, s.Netease.Account())
}

const neteasePreferVIPSetting = "netease.prefer_vip"

func (s *Server) neteasePrefer(w http.ResponseWriter, r *http.Request) {
	var body struct {
		PreferVIP bool `json:"prefer_vip"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	v := "off"
	if body.PreferVIP {
		v = "on"
	}
	if s.Store != nil {
		if err := s.Store.SetSetting(r.Context(), neteasePreferVIPSetting, v); err != nil {
			writeError(w, http.StatusInternalServerError, "internal", err.Error())
			return
		}
	}
	s.Netease.SetPreferVIP(body.PreferVIP)
	writeJSON(w, http.StatusOK, s.Netease.Account())
}
