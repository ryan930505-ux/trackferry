package mediasrv

import "testing"

func TestEmbyUnprobedSTRMNotSkipped(t *testing.T) {
	t.Parallel()
	j, err := NewEmby(t.TempDir(), "test")
	if err != nil {
		t.Fatal(err)
	}

	// 1. 双后缀 .flac.strm 未 probe：应识别为 flac 而非跳过。
	r1 := j.row(item{
		ID:        "strm-1",
		Name:      "晴天",
		Artists:   []string{"周杰伦"},
		Container: "strm",
		Path:      "/cloud/周杰伦/晴天.flac.strm",
	})
	if r1.Skip != "" || r1.Track.Format != "flac" {
		t.Fatalf("double-ext strm row = %+v", r1)
	}

	// 2. 裸 .strm 且无 MediaSources/Container：应兜底识别为 strm 而非 Skip: "format"。
	r2 := j.row(item{
		ID:      "strm-2",
		Name:    "夜曲",
		Artists: []string{"周杰伦"},
		Path:    "/cloud/周杰伦/夜曲.strm",
	})
	if r2.Skip != "" || r2.Track.Format != "strm" {
		t.Fatalf("bare strm row = %+v", r2)
	}
}
