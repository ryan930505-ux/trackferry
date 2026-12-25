// Package listrules 由 design/generate_list_rules.py 从 design/list-rules.json 生成，不要手改。
package listrules

const (
	// Page：「接下来」一次显示多少首，点「更多」再加这么多
	Page = 60
	// LibraryPage：「全部歌曲」一页多少首，各端一样
	LibraryPage = 50
	// Follow：单曲开播时一次跟上多少首随机歌；之后按播放模式往下放，不再零碎续加
	Follow = 500
	// PushMost：把不在曲库里的一串在线歌推到音箱或电视时，从选中那首起最多带多少首
	PushMost = 200
	// MaxQueue：把整份列表发给设备自己放时最多多少首；网页本机、音箱和投屏的列表留在服务端，不受它限制
	MaxQueue = 20000
)

// WrapModes：「接下来」先列当前之后的歌；只有列表循环时，才把当前之前的歌接在后面。随机放完一轮会重新打乱，所以不接。
var WrapModes = []string{"loop"}

// Upcoming 是「接下来」按顺序列出的位置：count 首、正放第 pos 首、播放模式 mode。
func Upcoming(count, pos int, mode string) []int {
	out, _ := UpcomingPage(count, pos, mode, 0, max(count, 0))
	return out
}

// UpcomingPage 是「接下来」从第 from 个起的 limit 个位置和总数，不展开整份。
func UpcomingPage(count, pos int, mode string, from, limit int) (out []int, total int) {
	out = []int{}
	if count <= 0 || pos >= count {
		return out, 0
	}
	next := max(pos+1, 0)
	after := count - next
	total = after
	for _, m := range WrapModes {
		if m == mode {
			total += max(pos, 0)
			break
		}
	}
	from = min(max(from, 0), total)
	for i := from; i < from+min(limit, total-from); i++ {
		if i < after {
			out = append(out, next+i)
		} else {
			out = append(out, i-after)
		}
	}
	return out, total
}

// Case 是各端共用的一条核对用例。
type Case struct {
	Count, Pos int
	Mode       string
	Want       []int
}

// Cases 各端测试都要逐条跑过。
var Cases = []Case{
	{0, 0, "loop", []int{}},
	{1, 0, "loop", []int{}},
	{5, 2, "loop", []int{3, 4, 0, 1}},
	{5, 2, "shuffle", []int{3, 4}},
	{5, 2, "one", []int{3, 4}},
	{5, 2, "order", []int{3, 4}},
	{5, 4, "loop", []int{0, 1, 2, 3}},
	{5, 4, "order", []int{}},
	{3, -1, "loop", []int{0, 1, 2}},
	{3, 7, "loop", []int{}},
}
