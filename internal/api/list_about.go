package api

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"time"

	"trackferry/internal/lists"
	"trackferry/internal/online"
	"trackferry/internal/store"
	"trackferry/internal/takeover"
)

// listAbout says how a list came to be, where its songs come from and why they are in the
// order they are: one line under the title, the rest when it is opened. Every client shows
// these words as they are, so the web page, the phone, the television and Windows agree.
type listAbout struct {
	Summary string   `json:"summary"`
	Points  []string `json:"points,omitempty"`
}

func (s *Server) listAbout(ctx context.Context, l lists.List, es []lists.Entry, managers []store.ListManager) listAbout {
	var a listAbout
	add := func(format string, v ...any) { a.Points = append(a.Points, fmt.Sprintf(format, v...)) }
	id := l.ID
	switch {
	case id == "favorites":
		if l.Local {
			a.Summary = "你在各端点过红心的歌，存在 TrackFerry 里，新收藏的排最前"
		} else {
			a.Summary = "你在各端点过红心的歌，存在曲库服务器上，和那边的收藏是同一份"
		}
		add("网页、手机、电视、Windows 上点红心，或对小爱说「收藏这首歌」，都会收进来")
	case l.Kind == "mirror":
		what := "网易云歌单"
		if l.Liked {
			what = "网易云里「我喜欢的音乐」"
		}
		a.Summary = "从" + what + "同步来的，只读"
		add("每天自动同步一次，也可以手动同步；要增删歌请到网易云里改，下次同步带过来")
		if l.SyncedMS > 0 {
			add("上次同步：%s", agoText(l.SyncedMS))
		}
		if l.SyncError != "" {
			add("上次同步没成功：%s", l.SyncError)
		}
	case l.Kind == "chart":
		a.Summary = s.sourceLabel(l.Source) + "的榜单，按榜单名次排，只读"
		add("打开时会取最新的榜单，半小时内再打开用刚取的那份")
		if l.SyncedMS > 0 {
			add("这份榜单取于：%s", agoText(l.SyncedMS))
		}
	case l.Kind == "album" || l.Kind == "artist":
		what := "专辑"
		if l.Kind == "artist" {
			what = "歌手的歌"
		}
		a.Summary = s.sourceLabel(l.Source) + "上的" + what + "，只读"
		add("在线找来的，放的时候直接从%s取", s.sourceLabel(l.Source))
	case strings.HasPrefix(id, "libalbum:"):
		a.Summary = "曲库里的专辑" + s.albumHome(es) + "，只读"
		add("专辑信息来自曲库服务器或歌曲文件里的标签")
		add("每首都标了曲序时按碟号和曲序排，不然按文件名（曲库服务器上的歌按歌名）")
	case strings.HasPrefix(id, "libfolder:"):
		a.Summary, a.Points = s.folderAbout(strings.TrimPrefix(id, "libfolder:"))
	case l.Local:
		a.Summary = "TrackFerry 歌单，全家共用"
		add("在网页、手机、电视、Windows 上都能往里加歌，对小爱说「把这首加进%s歌单」也行", l.Name)
		if len(managers) > 0 {
			names := make([]string, 0, len(managers))
			for _, m := range managers {
				names = append(names, m.Name)
			}
			a.Summary += "，由 " + strings.Join(names, "、") + " 管理"
			add("家里其他人能听，不能改")
		} else {
			add("没有指定谁管理：家里人都能听、都能改")
		}
	default: // a playlist on a library server
		from := l.From
		if from == "" {
			from = "曲库服务器"
		}
		a.Summary = "存在" + from + "上的歌单，跟着那边变"
		add("要新建、改名或删除，到%s里操作；这里能听、能往里加歌", from)
	}

	c := lists.Count(es)
	switch {
	case c.Total == 0:
	case c.Online == 0 && c.Missing == 0:
		add("%d 首都在曲库里，放的是自己的文件", c.Total)
	default:
		parts := []string{}
		if c.Library > 0 {
			parts = append(parts, fmt.Sprintf("曲库里有 %d 首，放自己的文件", c.Library))
		}
		if c.Online > 0 {
			t := fmt.Sprintf("%d 首曲库没有，从在线平台放", c.Online)
			if c.ByName > 0 {
				t += fmt.Sprintf("（其中 %d 首原平台放不了，按歌名在别家找到的）", c.ByName)
			}
			parts = append(parts, t)
		}
		if c.Missing > 0 {
			parts = append(parts, fmt.Sprintf("%d 首哪里都找不到，显示成灰色，放的时候跳过", c.Missing))
		}
		add("%s", strings.Join(parts, "；"))
	}

	if s.Lists != nil && id != "" {
		rules := s.Lists.PlaylistListening(ctx, id)
		if rules.ByTitle {
			add("设成了按歌名排")
		}
		if rules.Ordered {
			add("设成了顺序播放：从头放到尾，放完就停")
		}
		if rules.Remember {
			add("设成了记住进度：下次从上回停下的那首、那一秒接着放，各端通用")
		}
		if fid, ok := strings.CutPrefix(id, "libfolder:"); ok {
			self, from := s.Lists.FolderRandomExcluded(ctx, fid)
			switch {
			case self:
				add("设成了不参与随机：说「随便放」时不会放到这里的歌")
			case from != nil:
				add("上级文件夹「%s」设成了不参与随机，这里跟着不参与", from.Name)
			}
		} else if s.Lists.RandomExcluded(ctx, id) {
			add("设成了不参与随机：说「随便放」时不会放到这里的歌")
		}
	}
	return a
}

// folderAbout tells which source a folder is in and the path to it.
func (s *Server) folderAbout(id string) (string, []string) {
	node, ok := s.Library.Snapshot().FolderNode(id)
	if !ok {
		return "曲库里的文件夹", nil
	}
	where := node.SourceName
	if where == "" {
		where = "曲库"
	}
	summary := where + "里的文件夹，照着真实的目录排"
	var points []string
	if node.RelPath != "" {
		points = append(points, "位置："+where+" / "+node.RelPath)
	}
	points = append(points,
		"目录来自音乐文件夹里的路径，或曲库服务器上报的文件位置",
		"同一张专辑且都标了曲序时按曲序排，不然按文件名自然排序",
		"「只放这一层」和「连子文件夹一起放」的进度分开记；对小爱说「播放"+node.Name+"文件夹」是连子文件夹一起放")
	return summary, points
}

// albumHome says where a library album's songs are, when they are all in one place.
func (s *Server) albumHome(es []lists.Entry) string {
	home := ""
	for _, e := range es {
		if e.Track == nil {
			continue
		}
		name := "音乐文件夹"
		if e.Track.GUID != "" {
			if srv := s.Library.ServerOf(e.Track.Path); srv != nil {
				name = srv.Name()
			}
		}
		if home != "" && home != name {
			return ""
		}
		home = name
	}
	if home == "" {
		return ""
	}
	return "，来自" + home
}

// sourceLabel names an online platform or an added music server as people know it.
func (s *Server) sourceLabel(src string) string {
	if name := online.PlatformName(src); name != src {
		return name
	}
	if s.Router != nil && s.Router.Online != nil {
		for _, h := range s.Router.Online.Health() {
			if h.Source == src && h.Label != "" {
				return h.Label
			}
		}
	}
	if src == "" {
		return "在线平台"
	}
	return src
}

// agoText is a time as people say it: 刚刚, 5 分钟前, 3 小时前, 2 天前.
func agoText(ms int64) string {
	d := time.Since(time.UnixMilli(ms))
	switch {
	case d < time.Minute:
		return "刚刚"
	case d < time.Hour:
		return fmt.Sprintf("%d 分钟前", int(d/time.Minute))
	case d < 24*time.Hour:
		return fmt.Sprintf("%d 小时前", int(d/time.Hour))
	}
	return fmt.Sprintf("%d 天前", int(d/(24*time.Hour)))
}

// queueAbout says how the list on a speaker came to be: who put it on and where, what Xiao AI
// heard, why the songs come in this order and what happens after the last one.
func (s *Server) queueAbout(ctx context.Context, l takeover.Listing, mode string) listAbout {
	var a listAbout
	add := func(format string, v ...any) { a.Points = append(a.Points, fmt.Sprintf(format, v...)) }
	list := l.List
	switch {
	case l.Said != "":
		a.Summary = "你对小爱说「" + l.Said + "」放起来的"
	case !l.Web:
		a.Summary = "对小爱说话放起来的"
	case l.By != "":
		a.Summary = "在「" + l.By + "」上点的"
	case list == "接力播放" || strings.HasPrefix(list, "接力"):
		a.Summary = "从别的设备接力过来的"
	default:
		a.Summary = "在 TrackFerry 里点的"
	}
	if l.StartedMS > 0 {
		a.Summary += "，" + agoText(l.StartedMS)
	}
	switch {
	case list == "接着随机放":
		add("点的那首放完后，从曲库里随机接上；设成「不参与随机」的歌单和文件夹不会抽到")
	case list == "随手翻到的":
		add("这是首页「随手翻到的」那一批歌")
	case list == "接力播放" || strings.HasPrefix(list, "接力"):
		add("顺序和进度照原来那台设备的接着放")
	case list != "":
		add("出自%s", list)
	}
	if l.Online > 0 {
		add("其中 %d 首曲库没有，轮到时从在线平台放", l.Online)
	}
	names := map[string]string{takeover.ModeOrder: "顺序播放：放完最后一首就停", takeover.ModeShuffle: "随机播放",
		takeover.ModeLoop: "顺序循环：放完从头再来", takeover.ModeOne: "单曲循环"}
	if l.ListMode != "" && l.ListMode == mode {
		add("现在是%s，这是列表自己的设置", names[mode])
	} else if n := names[mode]; n != "" {
		add("现在是%s，跟着这台音箱的播放方式，在播放列表里点一下能换", n)
	}
	if l.Drift && l.Total > 1 && list != "接着随机放" {
		add("放完以后从曲库随机接着放")
	}
	if l.PlaylistID != "" && s.Lists != nil {
		if s.Lists.PlaylistListening(ctx, l.PlaylistID).Remember {
			add("这个列表记着进度：停下以后，下次从这里接着放")
		}
	}
	if len(l.Wishes) > 0 {
		add("「下一首放」的 %d 首是手动插进来的，放完回到原来的列表", len(l.Wishes))
	}
	return a
}

// clientListAbout is only the words about a list, for a client that reads the list itself
// another way (the Windows app reads playlists and albums through its own core).
func (s *Server) clientListAbout(w http.ResponseWriter, r *http.Request) {
	if !s.hasLists(w) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	l, es, ok := s.listOf(ctx, w, r.PathValue("id"))
	if !ok {
		return
	}
	dl := s.decorateList(ctx, principalOrFamily(r.Context()), l)
	writeJSON(w, http.StatusOK, map[string]any{"about": s.listAbout(ctx, l, es, dl.Managers)})
}
