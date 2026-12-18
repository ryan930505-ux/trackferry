package routing

import "testing"

func TestVagueAlbumWantsAName(t *testing.T) {
	for _, s := range []string{"", "最后一张", "最新一张", "林俊杰最后一张", "新专辑", "上一张", "那张"} {
		if !vagueAlbum(s) {
			t.Errorf("%q 应该算没说专辑名", s)
		}
	}
	for _, s := range []string{"最伟大的作品", "重拾_快乐", "第二天堂", "范特西"} {
		if vagueAlbum(s) {
			t.Errorf("%q 已经是专辑名，不该再问", s)
		}
	}
}
