package api

import (
	"strings"
	"testing"
	"time"

	"trackferry/internal/lists"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
)

func TestListAboutSaysWhereAListComesFrom(t *testing.T) {
	t.Parallel()
	s := &Server{}
	ctx := t.Context()
	track := store.TrackRow{ID: 1, Title: "晨光"}
	es := []lists.Entry{
		{State: lists.StateLibrary, Track: &track},
		{State: lists.StateOnline, ByName: true},
		{State: lists.StateMissing},
	}
	hour := time.Now().Add(-3 * time.Hour).UnixMilli()
	for _, tc := range []struct {
		name     string
		list     lists.List
		managers []store.ListManager
		summary  string
		points   []string
	}{
		{"收藏", lists.List{ID: "favorites", Local: true}, nil, "存在 TrackFerry 里", []string{"收藏这首歌"}},
		{"网易云", lists.List{ID: "mirror:3", Kind: "mirror", Liked: true, SyncedMS: hour, SyncError: "网易云要求稍后再试"}, nil,
			"我喜欢的音乐", []string{"3 小时前", "网易云要求稍后再试"}},
		{"榜单", lists.List{ID: "chart:kugou:hot", Kind: "chart", Source: "kugou"}, nil, "酷狗的榜单", []string{"半小时"}},
		{"自建", lists.List{ID: "lst:2", Name: "跑步", Local: true}, []store.ListManager{{ID: 1, Name: "示例家人"}}, "全家共用，由 示例家人 管理",
			[]string{"不能改"}},
		{"服务器", lists.List{ID: "navidrome~x", From: "Navidrome"}, nil, "存在Navidrome上", []string{"到Navidrome里操作"}},
	} {
		a := s.listAbout(ctx, tc.list, es, tc.managers)
		joined := strings.Join(a.Points, "\n")
		if !strings.Contains(a.Summary, tc.summary) {
			t.Errorf("%s summary: %q", tc.name, a.Summary)
		}
		for _, p := range append(tc.points, "曲库里有 1 首", "1 首曲库没有", "按歌名在别家找到", "1 首哪里都找不到") {
			if !strings.Contains(joined, p) {
				t.Errorf("%s: no %q in\n%s", tc.name, p, joined)
			}
		}
	}
	a := s.listAbout(ctx, lists.List{ID: "lst:3", Local: true}, es[:1], nil)
	if !strings.Contains(strings.Join(a.Points, "\n"), "1 首都在曲库里") || !strings.Contains(strings.Join(a.Points, "\n"), "都能改") {
		t.Errorf("all in the library: %+v", a)
	}
}

func TestQueueAboutSaysHowTheListStarted(t *testing.T) {
	t.Parallel()
	s := &Server{}
	ctx := t.Context()
	started := time.Now().Add(-5 * time.Minute).UnixMilli()
	for _, tc := range []struct {
		name    string
		l       takeover.Listing
		mode    string
		summary string
		points  []string
	}{
		{"小爱", takeover.Listing{List: "歌单“跑步”", Said: "播放跑步歌单", StartedMS: started, Total: 9, Online: 2, ListMode: takeover.ModeOrder},
			takeover.ModeOrder, "你对小爱说「播放跑步歌单」放起来的，5 分钟前", []string{"出自歌单“跑步”", "2 首曲库没有", "列表自己的设置"}},
		{"网页", takeover.Listing{List: "专辑“潮汐”", Web: true, By: "客厅平板", Total: 3, Wishes: []takeover.Wish{{ID: 1}}},
			takeover.ModeShuffle, "在「客厅平板」上点的", []string{"跟着这台音箱的播放方式", "手动插进来的"}},
		{"随机", takeover.Listing{List: "接着随机放", Web: true, Drift: true, Total: 20}, takeover.ModeLoop, "在 TrackFerry 里点的",
			[]string{"随机接上"}},
	} {
		a := s.queueAbout(ctx, tc.l, tc.mode)
		joined := strings.Join(a.Points, "\n")
		if a.Summary != tc.summary {
			t.Errorf("%s summary: %q", tc.name, a.Summary)
		}
		for _, p := range tc.points {
			if !strings.Contains(joined, p) {
				t.Errorf("%s: no %q in\n%s", tc.name, p, joined)
			}
		}
	}
}
