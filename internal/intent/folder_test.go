package intent

import "testing"

func TestFolderRequests(t *testing.T) {
	t.Parallel()
	for q, want := range map[string]Intent{
		"播放华语文件夹":         {Kind: KindList, Control: ListFolder, Title: "华语"},
		"播放文件夹华语":         {Kind: KindList, Control: ListFolder, Title: "华语"},
		"放一下华语文件夹里的歌":     {Kind: KindList, Control: ListFolder, Title: "华语"},
		"我想听华语目录":         {Kind: KindList, Control: ListFolder, Title: "华语"},
		"播放曲库里的儿歌文件夹":     {Kind: KindList, Control: ListFolder, Title: "儿歌"},
		"打开周杰伦的文件夹":       {Kind: KindList, Control: ListFolder, Title: "周杰伦"},
		"小爱同学播放2019年 文件夹": {Kind: KindList, Control: ListFolder, Title: "2019年"},
		"播放这个文件夹":         {Kind: KindList, Control: ListFolder, Follow: true},
		"播放当前目录":          {Kind: KindList, Control: ListFolder, Follow: true},
		"播放这首歌所在的文件夹":     {Kind: KindList, Control: ListFolder, Follow: true},
		"播放这首歌所在的目录":      {Kind: KindList, Control: ListFolder, Follow: true},
		"播放文件夹里的歌":        {Kind: KindList, Control: ListFolder, Follow: true},
		"随机播放华语文件夹":       {Kind: KindList, Control: ListFolder, Title: "华语"},
		"顺序播放华语文件夹":       {Kind: KindList, Control: ListFolder, Title: "华语", InOrder: true},
		"循环播放这个文件夹":       {Kind: KindList, Control: ListFolder, Follow: true, InOrder: true},
	} {
		if got := Parse(q); got != want {
			t.Errorf("%s: %+v, want %+v", q, got, want)
		}
	}
	// Without 文件夹 or 目录, or with a bare 目录 that may be a song's name, nothing changes.
	for _, q := range []string{"播放目录", "播放晴天", "播放范特西专辑", "播放这张专辑", "播放测试歌单", "放点音乐", "播放本地音乐"} {
		if got := Parse(q); got.Control == ListFolder {
			t.Errorf("%s became a folder: %+v", q, got)
		}
	}
}
