package online

import "testing"

func TestNormFollowTitle(t *testing.T) {
	cases := map[string]string{
		"爱拼才会赢 (Live)":            "爱拼才会赢",
		"爱拼才会赢（伴奏）":               "爱拼才会赢",
		"Love Song feat. Someone": "lovesong",
		"  爱 拼 才 会 赢 ":            "爱拼才会赢",
	}
	for in, want := range cases {
		if got := normFollowTitle(in); got != want {
			t.Errorf("normFollowTitle(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestFollowQueriesPriority(t *testing.T) {
	// 歌手优先；风格列表作为第二查询。
	got := followQueries(FollowQuery{Title: "爱拼才会赢", Artist: "叶启田", List: "闽南歌曲"})
	if len(got) != 2 || got[0] != "叶启田" || got[1] != "闽南歌曲" {
		t.Fatalf("unexpected queries: %#v", got)
	}

	// 没有有效歌手时用风格名；系统队列名不能当关键词。
	got = followQueries(FollowQuery{Title: "爱拼才会赢", Artist: "未知歌手", List: "接着随机放"})
	if len(got) != 1 || got[0] != "爱拼才会赢" {
		t.Fatalf("title fallback failed: %#v", got)
	}

	// “叶启田的歌”与歌手重复，只保留一个。
	got = followQueries(FollowQuery{Artist: "叶启田", List: "叶启田的歌"})
	if len(got) != 1 || got[0] != "叶启田" {
		t.Fatalf("artist list dedupe failed: %#v", got)
	}

	// 全空。
	if got := followQueries(FollowQuery{}); len(got) != 0 {
		t.Fatalf("empty seed should yield no query, got %#v", got)
	}
}

func TestPickFollowCandidatesDedupesVersions(t *testing.T) {
	cands := []Candidate{
		{Key: "k1", Title: "爱拼才会赢", Artist: "叶启田"},       // 与种子同名，排除
		{Key: "k2", Title: "爱拼才会赢(Live)", Artist: "叶启田"}, // 括号归一后仍同名
		{Key: "k3", Title: "爱拼才会赢", Artist: "翻唱歌手"},      // 翻唱也排除
		{Key: "k4", Title: "浪子的心情", Artist: "叶启田"},       // 保留
		{Key: "k5", Title: "浪子的心情 (DJ版)", Artist: "叶启田"}, // 与 k4 同歌名，去重
		{Key: "", Title: "无 Key"},                        // 无 key 排除
		{Key: "k6", Title: "杯中影", Artist: "叶启田"},         // 保留
	}
	got := PickFollowCandidates(cands, "爱拼才会赢", 40)
	if len(got) != 2 {
		t.Fatalf("want 2 distinct songs, got %d: %#v", len(got), got)
	}
	if got[0].Key != "k4" || got[1].Key != "k6" {
		t.Fatalf("unexpected order/keys: %#v", got)
	}

	// 限量。
	if got := PickFollowCandidates(cands, "爱拼才会赢", 1); len(got) != 1 {
		t.Fatalf("limit failed: %d", len(got))
	}
}
