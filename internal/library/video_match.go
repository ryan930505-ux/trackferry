package library

import (
	"path"
	"regexp"
	"slices"
	"strings"

	"golang.org/x/text/width"

	"trackferry/internal/audio"
	"trackferry/internal/names"
	"trackferry/internal/store"
)

// 视频配歌，宁可不配也不配错。依次试四条，前一条对上就停：
// 和歌同目录同名；在歌旁边的 MV 子目录里同名；「歌手 - 歌名」或反过来；上级文件夹是歌手。
// 每条都要版本一致，长度也要合理。只有歌名、没写歌手的不配，差一个字的也不配。
// 歌名、歌手、中间多出来的一段都要核对版本。配给别处的歌还要看上级文件夹。

// 文件名里和歌名无关的字样。
var videoNoise = regexp.MustCompile(`(?i)\bofficial\s*(?:music\s*|lyrics?\s*|hd\s*|4k\s*)?(?:video|mv)\b|\b(?:music|lyrics?)\s+video\b|\bofficial\b|\bmv\b|` +
	`官方|完整版|高清|超清|蓝光|字幕版?|中字|` +
	`\b\d{3,4}x\d{3,4}\b|\b\d{3,4}[pi]\b|\b[248]k\b|\b\d{2,3}\s?fps\b|\b(?:u|f)?hd\b|\bhdr(?:10)?\b|` +
	`\b[hx]\.?26[45]\b|\b(?:hevc|avc|av1|vp9|aac|e?ac3|dts|flac|10bit|web-?dl|web-?rip|blu-?ray)\b`)

// 有这些字样才可能碰上 videoNoise。几万首歌的文件夹里绝大多数名字没有，不必跑那条正则。
var noiseHints = []string{"官方", "完整版", "高清", "超清", "蓝光", "字幕", "中字", "official", "video", "mv", "fps", "hd", "26",
	"hevc", "avc", "av1", "vp9", "aac", "ac3", "dts", "flac", "10bit", "web", "ray"}

func maybeNoisy(s string) bool {
	s = strings.ToLower(s)
	for i := 1; i < len(s); i++ {
		if s[i-1] >= '0' && s[i-1] <= '9' && strings.IndexByte("xpik", s[i]) >= 0 { // 1920x1080、1080p、4k
			return true
		}
	}
	return slices.ContainsFunc(noiseHints, func(h string) bool { return strings.Contains(s, h) })
}

// KTV 文件名的尾巴：歌手-歌名-国语-流行。
var ktvTail = regexp.MustCompile(`-\s*(?:流行|摇滚|民谣|民歌|舞曲|经典|影视|对唱)(?:歌曲)?\s*$`)

var emptyBrackets = regexp.MustCompile(`[(\[{【《「]\s*[)\]}】》」]`)

var dashes = strings.NewReplacer("_", "-", "–", "-", "—", "-")

// tidyName 去掉无关字样，各种横线写成一种。
func tidyName(s string) string {
	if s = dashes.Replace(width.Narrow.String(s)); maybeNoisy(s) {
		s = videoNoise.ReplaceAllString(s, " ")
	}
	for emptyBrackets.MatchString(s) {
		s = emptyBrackets.ReplaceAllString(s, " ")
	}
	return strings.Trim(strings.Join(strings.Fields(s), " "), " -")
}

// tidyStems 是文件名的两种读法：原样，和去掉开头曲号的。911、365 这样的歌手和歌名看着也像曲号。
func tidyStems(stem string) []string {
	tidy := func(s string) string {
		if s = tidyName(s); strings.Contains(s, "-") {
			s = strings.TrimRight(ktvTail.ReplaceAllString(s, ""), " -")
		}
		return s
	}
	out := []string{tidy(stem)}
	if cut := audio.StripTrackNo(out[0]); cut != out[0] {
		out = append(out, tidy(cut))
	}
	return out
}

// 同一种版本的几种说法。
var versionAlias = map[string]string{"现场": "live", "演唱会": "live", "翻唱": "cover", "翻自": "cover", "钢琴": "piano", "混音": "remix",
	"instrumental": "伴奏", "karaoke": "伴奏", "卡拉ok": "伴奏", "消音": "伴奏"}

// 不是歌本身的视频，当作另一种版本。
var clipWords = []string{"预告", "花絮", "幕后", "彩排", "采访", "teaser", "trailer"}

// versionWords 找出版本词。英文的要单独成词，Discovery 里的 cover、Demons 里的 demo 不算。
func versionWords(s string) []string {
	s = strings.ToLower(width.Narrow.String(s))
	letter := func(i int) bool {
		return i >= 0 && i < len(s) && (s[i] >= 'a' && s[i] <= 'z' || s[i] >= '0' && s[i] <= '9')
	}
	words := names.Versions(s)
	for _, w := range clipWords {
		if strings.Contains(s, w) {
			words = append(words, w)
		}
	}
	return slices.DeleteFunc(words, func(w string) bool {
		if w[0] >= 0x80 {
			return false
		}
		for i := 0; ; {
			j := strings.Index(s[i:], w)
			if j < 0 {
				return true
			}
			if i += j; !letter(i-1) && !letter(i+len(w)) {
				return false
			}
			i += len(w)
		}
	})
}

// versionList 是一段文字的版本，写法统一，排好序。
func versionList(s string) []string {
	ws := versionWords(s)
	for i, w := range ws {
		if one := versionAlias[w]; one != "" {
			ws[i] = one
		}
	}
	slices.Sort(ws)
	return slices.Compact(ws)
}

// versionsOf 把版本拼成一个键。
func versionsOf(s string) string { return strings.Join(versionList(s), ",") }

var languages = map[string]string{"国语": "国", "普通话": "国", "华语": "国", "粤语": "粤", "广东话": "粤", "闽南语": "闽", "台语": "闽",
	"英语": "英", "英文": "英", "日语": "日", "日文": "日", "韩语": "韩", "韩文": "韩"}

// songTitle 是拆开的歌名：说的是哪首、哪个版本、什么语言，rest 是括号里认不得的字。
type songTitle struct {
	core, rest, versions, lang string
}

// credits 是括号里不改变歌曲本身的说明。
var credits = regexp.MustCompile(`(?i)^\s*(?:feat|ft|with)\b|主题曲|片头曲|片尾曲|插曲|推广曲|宣传曲`)

// known 报告一小段是不是版本、语言这类认得的说明，顺便记下语言。
func (t *songTitle) known(s string) bool {
	left := strings.ToLower(width.Narrow.String(s))
	for _, w := range versionWords(s) {
		left = strings.ReplaceAll(left, w, " ")
	}
	left = names.Norm(left)
	for _, tail := range []string{"version", "ver", "版"} {
		left = strings.TrimSuffix(left, tail)
	}
	if lang := languages[left]; lang != "" {
		t.lang = lang
		return true
	}
	return left == ""
}

func readTitle(s string) songTitle {
	s = tidyName(s)
	t := songTitle{versions: versionsOf(s)}
	plain, extra := splitBrackets(s)
	for _, e := range extra {
		if !credits.MatchString(e) && !t.known(e) {
			t.rest += names.Norm(e)
		}
	}
	for _, feat := range []string{" feat. ", " feat ", " ft. ", " ft "} {
		if i := strings.Index(strings.ToLower(plain), feat); i > 0 && i < len(plain) {
			plain = plain[:i]
		}
	}
	// 「后来 钢琴版」「晴天 - Live」：版本写在末尾，没有括号。
	words := strings.FieldsFunc(plain, func(r rune) bool { return r == ' ' || r == '-' })
	for len(words) > 1 && t.known(words[len(words)-1]) {
		words = words[:len(words)-1]
	}
	t.core = names.Norm(strings.Join(words, ""))
	return t
}

// splitBrackets 把括号里的几段拿出来。开头就是括号的，括号里才是歌名。
func splitBrackets(s string) (plain string, extra []string) {
	const open, shut = "([{【《「", ")]}】》」"
	var p, e strings.Builder
	depth := 0
	for _, r := range s {
		switch {
		case strings.ContainsRune(open, r) && (depth > 0 || strings.TrimSpace(p.String()) != ""):
			depth++
		case strings.ContainsRune(shut, r) && depth > 0:
			if depth--; depth == 0 {
				extra = append(extra, e.String())
				e.Reset()
			}
		case depth > 0:
			e.WriteRune(r)
		default:
			p.WriteRune(r)
		}
	}
	if depth > 0 {
		extra = append(extra, e.String())
	}
	return p.String(), extra
}

// 谁都可能是的署名，同名歌多半不是同一首。
var anyone = map[string]bool{"": true, "群星": true, "华语群星": true, "未知": true, "未知歌手": true, "未知艺术家": true, "佚名": true,
	"variousartists": true, "various": true, "va": true, "unknown": true, "unknownartist": true}

// mvDirs 是歌旁边放视频的文件夹名。
var mvDirs = map[string]bool{"mv": true, "mvs": true, "video": true, "videos": true, "视频": true, "musicvideo": true, "musicvideos": true}

type songFile struct {
	i    int // 在 index.rows 里的位置
	stem string
}

// songFolder 是一个文件夹里的歌，按文件名建好索引，不必每个视频都把全部文件名过一遍。
type songFolder struct {
	files []songFile
	exact map[string][]songFile // 文件名原样，只统一大小写
	tidy  map[string][]songFile // 去掉无关字样的，有曲号的两种读法都在
}

func (f *songFolder) named(stem string) []songFile {
	if f.exact == nil {
		f.exact = make(map[string][]songFile, len(f.files))
		for _, s := range f.files {
			k := strings.ToLower(s.stem)
			f.exact[k] = append(f.exact[k], s)
		}
	}
	return f.exact[strings.ToLower(stem)]
}

func (f *songFolder) tidied(key string) []songFile {
	if f.tidy == nil {
		f.tidy = make(map[string][]songFile, len(f.files))
		for _, s := range f.files {
			had := ""
			for _, one := range tidyStems(s.stem) {
				if k := names.Norm(one); k != "" && k != had {
					f.tidy[k] = append(f.tidy[k], s)
					had = k
				}
			}
		}
	}
	return f.tidy[key]
}

// mvMatcher 用现成的曲库索引配歌，不另建整份表。
type mvMatcher struct {
	x      *index
	beside map[string]*songFolder // 视频所在的和上一级的目录里有哪些歌
	titles map[int]songTitle
	cores  map[string][]int // 曲库索引按歌名查不到的：版本或 feat. 写在括号外面
}

func newMVMatcher(x *index, vs []store.VideoRow) *mvMatcher {
	m := &mvMatcher{x: x, beside: map[string]*songFolder{}, titles: map[int]songTitle{}}
	for _, v := range vs {
		if !strings.HasPrefix(v.Path, "/") {
			dir := path.Dir(v.Path)
			m.beside[dir] = &songFolder{}
			if mvDirs[names.Norm(path.Base(dir))] {
				m.beside[path.Dir(dir)] = &songFolder{}
			}
		}
	}
	if len(m.beside) == 0 {
		return m
	}
	add := func(i int, t store.TrackRow) {
		if t.Remote() {
			return
		}
		if f := m.beside[path.Dir(displayPath(t))]; f != nil {
			f.files = append(f.files, songFile{i, audio.StripMediaExt(path.Base(displayPath(t)))})
		}
	}
	for i, t := range x.rows {
		add(i, t)
		for _, twin := range x.twins[t.ID] {
			add(i, twin)
		}
	}
	return m
}

// titled 找歌名是 core 的歌，不管版本写在哪里。
func (m *mvMatcher) titled(core string) []int {
	if m.cores == nil {
		m.cores = map[string][]int{}
		for i, t := range m.x.rows {
			if !strings.ContainsAny(t.Title, " \u3000-_–—－") {
				continue // 没有隔开的几段，索引里的就是歌名
			}
			full, _, _ := strings.Cut(m.x.hay[i], "\x00")
			if c := readTitle(t.Title).core; c != full {
				m.cores[c] = append(m.cores[c], i)
			}
		}
	}
	return slices.Concat(m.x.byTitle[core], m.cores[core])
}

func videoStem(p string) string {
	base := path.Base(p)
	return strings.TrimSuffix(base, path.Ext(base))
}

// match 返回视频配上的歌，是 index.rows 里的位置。
func (m *mvMatcher) match(v store.VideoRow) []int {
	if v.Head == store.HeadRead && v.Video == "" {
		return nil // 只有声音
	}
	stem := videoStem(v.Path)
	dir := path.Dir(v.Path)
	parent := dir
	if mvDirs[names.Norm(path.Base(dir))] {
		parent = path.Dir(dir)
	}
	folder, above := tidyName(path.Base(parent)), tidyName(path.Base(path.Dir(parent)))
	folders := above + " " + folder
	hits := m.sameName(dir, stem, folders)
	if len(hits) == 0 && parent != dir {
		hits = m.sameName(parent, stem, folders)
	}
	tidy := tidyStems(stem)
	if len(hits) == 0 {
		hits = m.credited(tidy, folders)
	}
	if len(hits) == 0 {
		who := albumFolder(folder)
		who.folders = above
		hits = m.sungAny(who, tidy)
	}
	if len(hits) == 0 { // 歌手/专辑/歌名
		hits = m.sungAny(readSinger(above+" - "+folder, " - "), tidy)
	}
	return slices.DeleteFunc(hits, func(i int) bool { return !lengthFits(v.DurationMS, m.x.rows[i].DurationMS) })
}

// lengthFits：太短多半是预告，太长多半是整场。不知道长度的不拦。
func lengthFits(video, song int64) bool {
	if video <= 0 {
		return true
	}
	return video*2 >= song && video <= max(song*3, 15*60*1000)
}

// sameName 找目录里和视频同名的歌，再带上这首歌的其他几份。
func (m *mvMatcher) sameName(dir, stem, folders string) []int {
	songs := m.beside[dir]
	if songs == nil {
		return nil
	}
	version := versionsOf(stem)
	fit := func(files []songFile) (hits []int) {
		for _, f := range files {
			if versionsOf(m.x.rows[f.i].Title+" "+f.stem) == version {
				hits = append(hits, f.i)
			}
		}
		return hits
	}
	hits := fit(songs.named(stem))
	if len(hits) == 0 {
		for _, one := range tidyStems(stem) { // 连曲号都一样的优先
			if hits = fit(songs.tidied(names.Norm(one))); len(hits) > 0 {
				break
			}
		}
		if !m.oneSong(hits) {
			return nil // 「01 后来」「09 后来」是两个人唱的
		}
	}
	// 旁边的同名文件共用目录里的版本词。配给其他副本时要逐份核对，免得现场配到录音室版。
	checkFolders := len(hits) > 0 && len(versionList(folders)) > 0
	out := slices.Clone(hits)
	for _, i := range hits {
		for _, j := range m.copies(i) {
			if !checkFolders || m.sameVersion(j, version, "", folders) {
				out = append(out, j)
			}
		}
	}
	slices.Sort(out)
	return slices.Compact(out)
}

// copies 是同一首歌的其他几份：歌名、版本、歌手都一样。
func (m *mvMatcher) copies(i int) []int {
	a := m.x.rows[i]
	if anyone[names.Norm(a.Artist)] {
		return nil
	}
	var out []int
	for _, j := range m.titled(m.title(i).core) {
		b := m.x.rows[j]
		if m.title(i) == m.title(j) && names.SameArtist(a.Artist, b.Artist) && singers(a.Artist) == singers(b.Artist) {
			out = append(out, j)
		}
	}
	return out
}

func singers(credit string) (n int) {
	for range names.ArtistCredits(credit) {
		n++
	}
	return n
}

// title 是曲库里一首歌拆开的歌名。现场专辑里的歌常常只在专辑名上写着现场，也算现场。
func (m *mvMatcher) title(i int) songTitle {
	t, ok := m.titles[i]
	if !ok {
		title := m.x.rows[i].Title
		if strings.Contains(versionsOf(m.x.rows[i].Album), "live") {
			title += " (live)"
		}
		t = readTitle(title)
		m.titles[i] = t
	}
	return t
}

// oneSong 报告这些是不是同一首歌：歌名相同，唱的是同一位。
func (m *mvMatcher) oneSong(hits []int) bool {
	if len(hits) < 2 {
		return true
	}
	artists := make([]string, len(hits))
	for n, i := range hits {
		if m.title(i).core != m.title(hits[0]).core {
			return false
		}
		artists[n] = m.x.rows[i].Artist
	}
	return len(names.GroupSingers(artists)) <= 1
}

// singer 是文件名或文件夹名里写歌手的那一段，拆开看里面还说了什么。
type singer struct {
	whole   string
	parts   []string // 横线隔开的几段，去掉了只写版本或语言的
	folders string   // 还要核对版本的上级目录
	lang    string
	folder  bool // 文件夹名，除了歌手还可以写别的
}

func readSinger(s, sep string) singer {
	who, said := singer{whole: s}, songTitle{}
	for _, p := range strings.Split(s, sep) {
		if p = strings.Trim(p, " -"); p != "" && !said.known(p) {
			who.parts = append(who.parts, p)
		}
	}
	who.lang = said.lang
	return who
}

// albumFolder 读上级文件夹。「歌手 - 专辑」很常见，专辑名对不上也行，但里面的版本要算。
func albumFolder(name string) singer {
	who := readSinger(name, " - ")
	who.folder = true
	return who
}

// nobody 报告这一段没有写明是谁。
func (s singer) nobody() bool {
	return names.Norm(s.whole) == "" || anyone[names.Norm(s.whole)] || slices.ContainsFunc(s.parts, func(p string) bool {
		plain, _ := splitBrackets(p)
		return anyone[names.Norm(plain)]
	})
}

// sings 报告这一段写的就是这首歌的歌手。多出来的一段只能是它的专辑，认不得的不算。
func (s singer) sings(t store.TrackRow) bool {
	if names.ArtistMatchExact(t.Artist, s.whole) {
		return true
	}
	if s.folder {
		return names.SameArtist(t.Artist, s.whole)
	}
	found, odd := false, false
	for _, p := range s.parts {
		if names.SameArtist(t.Artist, p) {
			found = true
		} else if album := names.Norm(t.Album); album == "" || names.Norm(p) != album {
			odd = true
		}
	}
	if !odd {
		return found
	}
	// 「A-Lin-歌名」：歌手名自己带横线，拆开就认不出了。
	found = false
	for p := range names.ArtistCredits(strings.Join(s.parts, "-")) {
		if strings.Contains(p, "-") {
			if !names.ArtistMatchExact(t.Artist, p) {
				// A-Lin(黄丽玲)：只去末尾的一对括号，横线两边仍须完整对上。
				plain, alias, ok := strings.Cut(p, "(")
				if !ok || !strings.HasSuffix(alias, ")") || strings.ContainsAny(strings.TrimSuffix(alias, ")"), "()") || !names.ArtistMatchExact(t.Artist, plain) {
					return false
				}
			}
			found = true
		}
	}
	return found
}

// 这些字样写在文件夹上多半是分类，不是说里面的歌都是另一个版本。
var folderKinds = map[string]bool{"抖音": true, "女声": true, "男声": true, "原唱": true, "3d": true}

// credited 按「歌手 - 歌名」和「歌名 - 歌手」读文件名。名字里可能带横线，每个位置都试。
func (m *mvMatcher) credited(stems []string, folders string) []int {
	var hits []int
	for _, stem := range stems {
		sep := "-"
		if strings.Contains(stem, " - ") {
			sep = " - " // 各段用带空格的横线隔开，紧挨着的横线是名字里的
		}
		for i, r := range stem {
			if r == '-' {
				a, b := strings.TrimSpace(stem[:i]), strings.TrimSpace(stem[i+1:])
				for _, c := range [][2]string{{a, b}, {b, a}} {
					who := readSinger(c[0], sep)
					who.folders = folders
					hits = append(hits, m.sung(who, c[1])...)
				}
			}
		}
	}
	return m.settle(hits) // 两种读法是两首歌的不配
}

func (m *mvMatcher) sungAny(who singer, titles []string) []int {
	var hits []int
	for _, title := range titles {
		hits = append(hits, m.sung(who, title)...)
	}
	return m.settle(hits)
}

// settle 去掉重复的；不是同一首歌就都不要。
func (m *mvMatcher) settle(hits []int) []int {
	slices.Sort(hits)
	if hits = slices.Compact(hits); !m.oneSong(hits) {
		return nil
	}
	return hits
}

// sameVersion 核对歌名、署名和上两级文件夹里的版本。
// 先去掉歌手名本身，再找版本词，免得 DJ小鱼 和 DJ小鱼 (DJ) 看起来一样。
func (m *mvMatcher) sameVersion(i int, title, credit, folders string) bool {
	song := m.x.rows[i]
	for name := range names.ArtistCredits(song.Artist) {
		if len(versionWords(name)) != 0 {
			name = strings.ToLower(width.Narrow.String(name))
			credit = strings.ReplaceAll(strings.ToLower(credit), name, " ")
			folders = strings.ReplaceAll(strings.ToLower(folders), name, " ")
		}
	}
	said := versionList(credit)
	for _, w := range versionList(folders) {
		if !folderKinds[w] {
			said = append(said, w)
		}
	}
	got := m.title(i).versions
	if len(said) == 0 {
		return title == got
	}
	has := func(list, w string) bool { return slices.Contains(strings.Split(list, ","), w) }
	album := versionsOf(song.Album)
	for _, w := range said {
		if !has(title, w) && (has(got, w) || !has(album, w)) {
			title += "," + w
		}
	}
	words := strings.Split(strings.TrimPrefix(title, ","), ",")
	slices.Sort(words)
	return strings.Join(words, ",") == got
}

// sung 找这位歌手唱的这首歌。
func (m *mvMatcher) sung(who singer, title string) []int {
	if who.nobody() || names.Norm(title) == "" {
		return nil
	}
	want := readTitle(title)
	if want.lang == "" {
		want.lang = who.lang
	}
	rows := m.titled(want.core)
	if full := names.Norm(title); full != want.core {
		rows = append(rows, m.x.byTitle[full]...)
	}
	slices.Sort(rows)
	var hits []int
	for _, i := range slices.Compact(rows) {
		got := m.title(i)
		if got.core == want.core && got.rest == want.rest && m.sameVersion(i, want.versions, who.whole, who.folders) &&
			(got.lang == "" || want.lang == "" || got.lang == want.lang) && who.sings(m.x.rows[i]) {
			hits = append(hits, i)
		}
	}
	if len(who.parts) > 1 { // 靠专辑名认出的，别的专辑里的同一首也算
		for _, i := range slices.Clone(hits) {
			hits = append(hits, m.copies(i)...)
		}
		slices.Sort(hits)
		hits = slices.Compact(hits)
	}
	hits = m.sameLanguage(hits, want.lang)
	if !m.oneSong(hits) { // 「小鱼」可能是 DJ小鱼，也可能是 MC小鱼：只要名字一字不差的
		hits = slices.DeleteFunc(hits, func(i int) bool { return !names.ArtistMatchExact(m.x.rows[i].Artist, strings.Join(who.parts, " - ")) })
		if !m.oneSong(hits) {
			return nil
		}
	}
	return hits
}

// sameLanguage 处理一首歌有几种语言的：写法完全一样的优先；分不清就不配。
func (m *mvMatcher) sameLanguage(hits []int, lang string) []int {
	langs := map[string]bool{}
	for _, i := range hits {
		langs[m.title(i).lang] = true
	}
	if len(langs) < 2 {
		return hits
	}
	return slices.DeleteFunc(hits, func(i int) bool { return m.title(i).lang != lang })
}
