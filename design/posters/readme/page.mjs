// README 的内容清单：每张图画什么、链接到哪里、排在哪一段。
import { marks } from './marks.mjs'
import { pal, trio, svg, button, starButton, icon, chevron, box, hair, T, M, W, mid, n } from './kit.mjs'
import { panels, height, topology } from './panels.mjs'

const REPO = 'https://github.com/madrays/trackferry'
const DIR = 'docs/images/readme'

// ── 首屏 ─────────────────────────────────────────
const nav = [
  ['start', '快速开始', '#快速开始', '跳到本页「快速开始」，飞牛应用中心或 Docker 三条命令'],
  ['docs', '文档', 'docs/README.md', '打开文档目录，部署、使用和排查'],
  ['download', '下载', REPO + '/releases/latest', '打开最新发布页，安卓、Windows 和电视安装包'],
  ['star', '点个星标', REPO, '打开 GitHub 仓库，右上角点 Star'],
]
const stack = [
  ['go', 'go', 'Go', 'internal/', '服务端', 21], ['sqlite', 'sqlite', 'SQLite', 'docs/architecture.md', '曲库索引与数据'],
  ['web', 'react', 'React · TypeScript', 'web/', '网页'], ['rust', 'rust', 'Rust', 'native-core/', '安卓与 Windows 共用核心'],
  ['kotlin', 'kotlin', 'Kotlin · Compose', 'android-native/', '安卓手机与电视'], ['dotnet', 'dotnet', 'WinUI 3 · .NET 8', 'windows-native/', 'Windows 客户端', 24],
  ['docker', 'docker', 'Docker', 'Dockerfile', '部署'], ['ha', 'homeassistant', 'Home Assistant', 'docs/homeassistant.md', '智能家居集成'],
]
const TAGLINE = '家里会出声的东西，从今天起听同一个人的。'

// ── 功能 ─────────────────────────────────────────
// full 占整行，其余两张一行。shots 是界面局部，m 是手机上换的裁法；没有 shots 的画 panels 里的文字排版。
// names 是旧版标题留下的锚点，别处可能还链着，不能删。
const whole = (from, crop, keep) => [{ from, crop, at: [0, 0, 404], keep }]
const inset = (from, crop, w, y = 20, keep) => [{ from, crop, at: [(404 - w) / 2, y, w], r: 10, keep }]
const features = [
  { id: 'find', cards: [
    { id: 'say', full: true, title: '语音点歌', desc: '点歌手、专辑、收藏、歌单、文件夹或榜单，也能换版本、纠正听错的字。', href: 'docs/usage.md#能听懂的说法', names: ['&#xfe0f;-开口点歌'],
      shots: [{ from: 'frame-d-say', crop: [214, 326, 1346, 656], at: [0, 0, 816] }], m: whole('frame-d-say', [740, 432, 800, 400]) },
    { id: 'merge', title: '合并曲库', desc: '自定来源顺序，首选连不上就换另一家的同一录音。', href: 'docs/usage.md#曲库从哪来', names: ['-几家曲库一个曲库'], shots: whole('frame-d-library', [150, 280, 800, 400]) },
    { id: 'online', title: '在线补歌', desc: 'Subsonic、酷我、酷狗、咪咕、网易云分别开关。登录自己的网易云，会员能听的也能放。', href: 'docs/usage.md#在线补歌', names: ['-在线补歌'], shots: inset('frame-m-search', [312, 212, 576, 300], 372, 14) },
    { id: 'charts', full: true, title: '榜单与网易云歌单', desc: '四家平台各四张榜，可只听曲库已有的歌。网易云歌单每天同步。', href: 'docs/usage.md#榜单和网易云歌单', names: ['-榜单', '&#xfe0f;-网易云歌单'],
      shots: [{ from: 'frame-d-charts', crop: [254, 226, 1490, 725], at: [0, 0, 816] }], m: whole('frame-m-charts', [303, 672, 588, 294]) },
    { id: 'fav', title: '收藏和歌单', desc: '合并收藏，指定写入位置，批量加歌、改名、换封面。', href: 'docs/usage.md#收藏和歌单', names: ['&#xfe0f;-收藏和歌单'], shots: whole('frame-t-home', [150, 810, 640, 317]) },
    { id: 'move', title: '歌单搬家', desc: '导入前先看匹配结果，自建歌单和收藏可以一起打包。', href: 'docs/usage.md#导入和导出歌单', names: ['-歌单搬家'] },
  ] },
  { id: 'play', cards: [
    { id: 'xiaoai', full: true, title: '小爱音箱', desc: '逐台选模式，三种办法压住回答，聊完接着唱。', href: 'docs/usage.md#压住小爱的回答', names: ['-压住小爱', '-多台音箱'],
      h: 324,
      shots: [{ from: 'frame-d-speakers', crop: [170, 232, 1660, 660], at: [0, 0, 816] }], m: whole('frame-m-speakers', [303, 676, 594, 297], 'mute') },
    { id: 'tv', title: '电视', desc: '遥控器搜歌看词。', href: 'android-tv/README.md#用法', names: ['-电视端'], shots: whole('frame-t-play', [190, 330, 1140, 570]) },
    { id: 'cast', title: '投放', desc: 'DLNA、Chromecast 交给服务器控制，掉线重连，不抢别的应用。', href: 'docs/configuration.md#投放到-dlna--chromecast', names: ['-投放'] },
    { id: 'relay', title: '接力', desc: '把歌曲、进度、队列和播放方式带到下一台设备。', href: 'docs/usage.md#切换输出', names: ['-接力', '-从手机继续到电视'], shots: inset('frame-m-output', [316, 958, 568, 400], 372) },
    { id: 'queue', title: '连续播放', desc: '插到下一首、整单连播、随机接歌。', href: 'docs/usage.md#连续播放', names: ['-连续播放'], shots: inset('frame-m-queue', [316, 620, 568, 300], 372, 0) },
    { id: 'quality', title: '实际音质', desc: '看格式和码率，原地换版本。', href: 'docs/usage.md#音质和版本', names: ['&#xfe0f;-真实音质'],
      shots: whole('frame-d-now-dark', [774, 212, 606, 303], true), light: whole('frame-d-now-light', [774, 212, 606, 303], true) },
    { id: 'mp3', title: '无损转 MP3', desc: '音箱放不了无损，可转 MP3。', href: 'docs/configuration.md#无损转-mp3', shots: inset('frame-d-speaker', [762, 640, 476, 232], 316, 24), m: inset('frame-d-speaker', [762, 640, 476, 232], 356, 15) },
    { id: 'clients', full: true, title: '安卓和 Windows', desc: '自动发现服务器，后台播放，锁屏和耳机控制。', href: 'docs/usage.md#安装与更新原生客户端', names: ['-原生客户端'],
      shots: [{ from: 'frame-w-library', crop: [98, 76, 1804, 1050], at: [24, 28, 640], r: 6 }, { from: 'frame-a-now', crop: [226, 92, 748, 1100], at: [560, 64, 232], r: 16 }],
      m: [{ from: 'frame-w-library', crop: [98, 76, 1100, 620], at: [16, 20, 300], r: 6 }, { from: 'frame-a-now', crop: [226, 92, 748, 1100], at: [262, 44, 126], r: 10 }] },
    { id: 'story', title: '记住进度', desc: '故事按集数记住进度，从昨天那一集接着听。', href: 'docs/usage.md#睡前故事从昨天那一集接着听' },
    { id: 'away', title: '在外面听', desc: '安卓、Windows 和电视自动换地址，在家在外分开选音质。', href: 'docs/usage.md#在外面也想听', names: ['-在家在外都能听'], shots: inset('frame-m-settings', [316, 1018, 568, 262], 372, 15, 'mute') },
  ] },
  { id: 'family', cards: [
    { id: 'home', full: true, title: '智能家居', desc: '翻曲库、点歌、播报，给 Music Assistant 当播放器。', href: 'docs/homeassistant.md#能做什么', names: ['-home-assistant'] },
    { id: 'family', title: '家庭成员', desc: '各自登录，共用收藏和歌单，分配歌单管理者和闹钟权限。', href: 'docs/usage.md#家庭成员与权限', names: ['-家庭成员'] },
    { id: 'alarm', title: '音乐闹钟', desc: '用单曲、收藏、歌单或榜单叫醒你，认工作日和调休。', href: 'docs/usage.md#音乐闹钟', names: ['-音乐闹钟'] },
    { id: 'intercom', title: '传声', desc: '按住说「吃饭了」，让几台音箱都播一遍。', href: 'docs/usage.md#传声', names: ['&#xfe0f;-传声'] },
    { id: 'ai', title: 'AI 问答', tag: '实验性', desc: '可接自己的模型，聊天或凭歌词猜歌。', href: 'docs/usage.md#ai-问答实验性', names: ['-ai-问答实验性'], shots: [{ from: 'frame-m-speakers', crop: [329, 387, 542, 245], at: [23, 20, 358], r: 19, keep: 'mute' }] },
    { id: 'push', full: true, title: '事件推送', desc: '把播放、缺歌等消息发到群里或 Webhook。', href: 'docs/usage.md#事件推送', names: ['-事件推送'] },
    { id: 'cache', title: '缓存与空间', desc: '线上歌、转码和封面共用上限，默认 4 GB，可分类清空。', href: 'docs/usage.md#缓存与空间', names: ['-缓存与空间'] },
    { id: 'update', title: '更新与退回', desc: '支持页面更新的版本会验签，新程序起不来会自动退回。', href: 'docs/deployment.md#更新与退回', names: ['&#xfe0f;-一键更新'] },
  ] },
]
const all = features.flatMap(g => g.cards)

// ── 列表 ─────────────────────────────────────────
// 装法两张并排，装好以后的五件事一行一条
const start = [
  { id: 'fnos', icon: 'box', title: '飞牛 fnOS', desc: '在应用中心安装 TrackFerry，点桌面图标就能看到初始化码。', href: 'fnos-app/README.md#安装和首次打开' },
  { id: 'docker', icon: 'code', title: 'Docker', desc: '在 NAS 上下载部署文件、启动服务，从日志里取初始化码。', href: 'docs/deployment.md#第一步放好文件' },
]
const more = [
  { id: 'folder', icon: 'save', title: '音乐文件夹和端口', desc: '把 NAS 上的文件夹挂成曲库，也能改端口、换缓存盘。', href: 'docs/usage.md#用几个音乐文件夹' },
  { id: 'takeover', icon: 'ear', title: '接管和没声音', desc: '先观察再接管小爱音箱，没声音时按症状排查。', href: 'docs/usage.md#音箱的三种模式' },
  { id: 'devices', icon: 'phone', title: '装到各端和功放', desc: '手机、电脑、电视各有装法，功放和音响走投放。', href: 'docs/usage.md#装到手机或电脑桌面' },
  { id: 'upgrade', icon: 'loop', title: '更新', desc: 'Docker 在页面里点一下或用命令，飞牛走应用中心。', href: 'docs/deployment.md#更新与退回' },
  { id: 'source', icon: 'code', title: '从源码构建', desc: '想自己修改，或拉不到镜像时，用源码构建并启动。', href: 'docs/deployment.md#从源码构建' },
]
const use = [
  ['deploy', 'ship', '部署教程', 'Docker、端口、备份', 'docs/deployment.md'], ['usage', 'say', '使用说明', '点歌、播放、曲库', 'docs/usage.md'],
  ['phone', 'phone', '装到手机', '加到主屏或桌面', 'docs/usage.md#装到手机或电脑桌面'], ['tv', 'tv', '电视端', '配对和用法', 'android-tv/README.md'],
  ['native', 'app', '原生客户端', '安卓、Windows', 'docs/usage.md#安装与更新原生客户端'], ['ha', 'home', '接入 Home Assistant', '集成和卡片', 'docs/homeassistant.md'],
  ['config', 'gear', '配置', '设置项和环境变量', 'docs/configuration.md'], ['fix', 'heal', '问题排查', '没记录、没接管、没声音', 'docs/troubleshooting.md'],
  ['privacy', 'lock', '隐私与安全', '存了什么、连到哪里', 'docs/security.md'], ['away', 'pin', '在外面也想听', '在家和在外地址', 'docs/usage.md#在外面也想听'],
  ['move', 'box', '导入和导出歌单', 'M3U8、CSV、TXT', 'docs/usage.md#导入和导出歌单'], ['library', 'disc', '曲库从哪来', '来源和先后顺序', 'docs/usage.md#曲库从哪来'],
  ['charts', 'rank', '榜单和网易云歌单', '四家榜单', 'docs/usage.md#榜单和网易云歌单'], ['story', 'docs', '故事歌单与跨设备进度', '按集接着听', 'docs/usage.md#睡前故事从昨天那一集接着听'],
]
const know = [
  ['arch', 'flow', '架构', 'docs/architecture.md'], ['api', 'plug', '接口', 'docs/api.md'], ['tvdesign', 'tv', '电视端设计', 'docs/android-tv.md'],
  ['fnos', 'box', '飞牛应用包', 'fnos-app/README.md'], ['join', 'code', '参与贡献', 'CONTRIBUTING.md'], ['modes', 'ear', '音箱的三种模式', 'docs/usage.md#音箱的三种模式'],
  ['loop', 'loop', '连续播放', 'docs/usage.md#连续播放'], ['alarm', 'clock', '音乐闹钟', 'docs/usage.md#音乐闹钟'], ['fav', 'heart', '收藏和歌单', 'docs/usage.md#收藏和歌单'],
  ['ai', 'chat', 'AI 问答（实验性）', 'docs/usage.md#ai-问答实验性'], ['push', 'bell', '事件推送', 'docs/api.md#事件推送'], ['backup', 'save', '备份和诊断', 'docs/usage.md#备份和诊断'],
  ['rollback', 'back', '更新与退回', 'docs/deployment.md#更新与退回'], ['log', 'list', '更新记录', 'CHANGELOG.md'], ['credits', 'star', '致谢', 'docs/credits.md'],
]

// 小按钮：[文字, 图标, 目标, 说明]
const pills = {
  flow: ['流转', 'flow', 'docs/usage.md#一首歌怎么选出来', '看一首歌怎么选出来'],
  order: ['先放哪一份', 'disc', 'docs/usage.md#曲库从哪来', '曲库从哪来'],
  lyrics: ['换歌词或校准时间', 'pen', 'docs/usage.md#歌词格式和选用顺序', '歌词格式和选用顺序'],
  observe: ['观察', 'ear', 'docs/usage.md#音箱的三种模式', '音箱的三种模式'],
  output: ['切换输出', 'loop', 'docs/usage.md#切换输出', '怎么把歌交给下一台设备'],
  missing: ['缺歌清单', 'list', 'docs/usage.md#榜单和网易云歌单', '榜单和网易云歌单'],
  theme: ['挑好日间和夜间主题', 'sun', 'docs/usage.md#日间和夜间主题', '日间和夜间主题'],
  brand: ['让它陪全家听歌', 'heart', 'docs/usage.md#界面形象', '界面形象'],
  ha: ['Home Assistant', 'home', 'docs/homeassistant.md#打开', '接入 Home Assistant'],
  push: ['推送一段音频', 'bell', 'docs/usage.md#推送音频', '推送音频'],
  phrases: ['看看还能怎么说', 'say', 'docs/usage.md#能听懂的说法', '能听懂的说法'],
  process: ['TrackFerry 点歌流程', 'flow', 'docs/architecture.md#点歌流程', '架构里的点歌流程'],
  android: ['安卓手机', 'phone', 'android-native/README.md', '安卓手机客户端说明'],
  windows: ['Windows', 'app', 'windows-native/README.md', 'Windows 客户端说明'],
  androidtv: ['Android TV', 'tv', 'android-tv/README.md', 'Android TV 客户端说明'],
  index: ['项目首页', 'home', '../README.md', '回到项目首页'],
  quick: ['快速开始', 'start', '../README.md#快速开始', '首页的快速开始'],
  server: ['服务端', 'disc', 'docs/architecture.md', '架构说明'],
  core: ['Rust 核心', 'gear', 'native-core/README.md', '安卓和 Windows 共用的核心'],
  tvdesign: ['电视端', 'tv', 'docs/android-tv.md', '电视端设计说明'],
  fpk: ['手动安装 FPK', 'box', 'fnos-app/README.md#安装和首次打开', '飞牛应用包的安装步骤'],
  manual: ['使用手册', 'docs', 'README.md', '文档首页'],
  gphone: ['手机网页', 'phone', '#手机网页', '跳到手机网页截图'],
  gdesktop: ['电脑网页', 'app', '#电脑网页', '跳到电脑网页截图'],
  next: ['下一篇 · 部署', 'docs', 'deployment.md', '部署教程'],
}

// ── 出图 ─────────────────────────────────────────
const PH = 202, FULL = 397
// 半行的图高：同排两张的说明都只有一行，就少留一行
const tall = c => {
  const row = features.find(g => g.cards.includes(c)).cards.filter(x => !x.full), i = row.indexOf(c) & ~1
  return PH + (row.slice(i, i + 2).some(x => W(x.desc, 15, 400, 396).length > 1) ? 110 : 88)
}
// 标题加说明，左对齐。手机上字号按 358 宽排
const words = (c, x, y, room, p, [a, b] = [18, 15]) => {
  const ls = W(c.desc, b, 400, room), tw = M(c.title, a, 640)
  return [T(c.title, x, y, a, 640, p.ink) + (c.tag ? T(c.tag, x + tw + 8, y, 13, 440, p.sub) : '') + ls.map((l, i) => T(l, x, y + 25 + i * 22, b, 400, p.sub)).join(''), y + 25 + (ls.length - 1) * 22]
}
const caption = (c, p, m) => { const w = m ? 358 : 824, [b, end] = words(c, m ? 0 : 4, 32, m ? 350 : 800, p); return [w, end + (m ? 30 : 36), b, m ? 412 : w] }

export function images() {
  const f = {}
  for (const [id, name, , to] of nav) Object.assign(f, trio('nav-' + id, `${name}：${to}`, (p, m) => {
    const opt = m ? { main: id === 'start', top: 8, w: 164, fs: 16, p } : { main: id === 'start', p }
    return id === 'star' ? starButton(name, opt) : button(name, id, opt)
  }))
  for (const [id, mk, name, , where, size = 18] of stack) Object.assign(f, trio('stack-' + id, `${name}：${where}`, (p, m) => {
    const ls = m ? name.split(id === 'ha' ? ' ' : ' · ') : [name], w = m ? 82 : Math.ceil(M(name, 12, 420)) + 30
    return [w, m ? 62 : 46, `<path transform="translate(${n(w / 2 - size / 2)} ${n(11 - size / 2)}) scale(${n(size / 24)})" fill="${p.mark}" d="${marks[mk]}"/>` + ls.map((l, k) => T(l, w / 2, 38 + k * 14, m ? 11.5 : 12, 420, p.sub, 'middle')).join('')]
  }))
  for (const c of all) {
    const alt = `${c.title}：${c.desc}`
    if (c.shots) {
      if (c.full) Object.assign(f, trio('cap-' + c.id, alt, (p, m) => caption(c, p, m)))
      else f[`cap-${c.id}-m.svg`] = svg(...(([w, h, b, shown]) => [w, h, alt, b, { auto: true, shown }])(caption(c, pal.auto, true)))
      continue
    }
    Object.assign(f, trio('card-' + c.id, alt, (p, m) => {
      const [dh, mh] = height[c.id] || [PH, 186], w = m ? 358 : c.full ? 816 : 404, h = m ? mh : dh, x = m ? 0 : 4
      const [b, end] = words(c, x, h + 32, m ? 350 : w - 8, p)
      return [w + x * 2, m ? end + 30 : c.full ? h + 93 : tall(c), box(x, 0, w, h, p.fill) + `<g transform="translate(${x} 0)">${panels[c.id](w, h, p, m)}</g>` + b, m ? 412 : w + 8]
    }))
  }
  for (const c of start) Object.assign(f, trio('start-' + c.id, `${c.title}：${c.desc}`, (p, m) => {
    const w = m ? 358 : 404, x = m ? 0 : 4, h = 144
    const [b] = words(c, x + 20, 76, w - 44, p, [20, 15])
    return [w + x * 2, h + 12, box(x, 0, w, h, p.fill) + icon(c.icon, x + 30, 30, 20, p.sub) + chevron(x + w - 20, 30, p) + b, m ? 412 : 412]
  }))
  for (const c of more) Object.assign(f, trio('more-' + c.id, `${c.title}：${c.desc}`, (p, m) => {
    if (!m) return [824, 64, box(4, 0, 816, 56, p.fill) + icon(c.icon, 34, 28, 18, p.sub) + T(c.title, 60, mid(28, 16), 16, 560, p.ink) + T(c.desc, 784, mid(28, 14), 14, 400, p.sub, 'end') + chevron(804, 28, p)]
    const ls = W(c.desc, 14, 400, 270), h = 60 + ls.length * 20
    return [358, h + 8, box(0, 0, 358, h, p.fill) + icon(c.icon, 28, 31, 18, p.sub) + T(c.title, 52, 37, 16, 560, p.ink) + ls.map((l, i) => T(l, 52, 60 + i * 20, 14, 400, p.sub)).join('') + chevron(342, h / 2, p), 412]
  }))
  for (const [id, ic, title, sub] of use) Object.assign(f, trio('use-' + id, `${title}：${sub}`, (p, m) => {
    const w = m ? 358 : 404, x = m ? 0 : 4
    return [w + x * 2, 56, box(x, 0, w, 48, p.fill) + icon(ic, x + 25, 24, 16, p.sub) + T(title, x + 46, mid(24, 15), 15, 540, p.ink) + T(sub, x + w - 32, mid(24, 13), 13, 400, p.sub, 'end') + chevron(x + w - 15, 24, p), 412]
  }))
  for (const [id, ic, title] of know) Object.assign(f, trio('know-' + id, title, (p, m) => {
    const w = m ? 358 : 274, x = m ? 0 : 4
    return [w, 46, icon(ic, x + 13, 22, 16, p.sub) + T(title, x + 34, mid(22, 15), 15, 480, p.ink) + chevron(w - x - 6, 22, p) + hair(x, 45.5, w - x * 2, p), m ? 412 : w]
  }))
  for (const [id, [name, ic]] of Object.entries(pills)) for (const t of ['dark', 'light']) {
    const [w, h, b] = button(name, ic, { h: 38, pad: 15, fs: 14, gap: 8, p: pal[t] })
    f[`btn-${id}-${t}.svg`] = svg(w, h, name, b)
  }
  f['blank.svg'] = '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"/>\n'
  return f
}

// 界面局部。宽屏半行图把标题说明画进图里，两张并排时才对得齐；手机图只有画面，文字另放一张 SVG。
export function photos() {
  const f = {}, dark = '#1a1d20'
  for (const k of ['dark', 'light', 'm']) {
    // 手机图没法跟随深浅，用深色面板，面板外的箭头和落款取两种底色上都看得清的灰
    const m = k === 'm', [w, h, body] = topology(m ? { ...pal.dark, out: '#7a848d' } : pal[k], m)
    f[`topology-${k}.webp`] = { w, h, parts: [], over: svg(w, h, '整体结构', body) }
  }
  for (const c of all) if (c.shots) {
    const panel = (x, w, h) => ({ x, w, h, fill: dark })
    if (c.full) f[`card-${c.id}.webp`] = { w: 816, h: c.h || FULL, bg: panel(0, 816, c.h || FULL), parts: c.shots }
    else for (const t of ['dark', 'light']) {
      const over = svg(412, tall(c), c.title, words(c, 4, PH + 32, 396, pal[t])[0])
      f[`card-${c.id}-${t}.webp`] = { w: 412, h: tall(c), bg: panel(4, 404, PH), parts: t === 'light' && c.light || c.shots, over }
    }
    f[`card-${c.id}-m.webp`] = { w: 404, h: PH, bg: panel(0, 404, PH), parts: c.m || c.shots, shown: 358 / 404 }
  }
  return f
}

// ── 写回文档 ──────────────────────────────────────
// 图片之间不留空白，免得 GitHub 把相邻图片挤到下一行。
const link = (href, inner) => `<a href="${href}">${inner}</a>`
const center = s => `<p align="center">${s}</p>`
const DARK = 'media="(prefers-color-scheme: dark)"', PHONE = 'media="(max-width: 767px)"'
// 不能把宽度和深浅写进同一个 media：GitHub 固定主题时会让手机图出现在宽屏上。
const pic = (base, alt, { m = true, ext = 'svg', attr = '', dir = DIR } = {}) =>
  `<picture>${m ? `<source ${PHONE} srcset="${dir}/${base}-m.${ext}">` : ''}<source ${DARK} srcset="${dir}/${base}-dark.${ext}"><img src="${dir}/${base}-light.${ext}"${attr} align="top" alt="${alt}"></picture>`

const card = c => {
  const alt = `${c.title}${c.tag ? `（${c.tag}）` : ''}：${c.desc.replace(/。$/, '')}。点开看说明`
  let img
  if (!c.shots) img = pic('card-' + c.id, alt)
  else if (c.full) img = `<picture><source ${PHONE} srcset="${DIR}/card-${c.id}-m.webp"><img src="${DIR}/card-${c.id}.webp" width="816" align="top" alt="${alt}"></picture>` + pic('cap-' + c.id, '')
  // 占位图在宽屏上占 1 像素，截图就写 411，合起来仍是半行
  else img = pic('card-' + c.id, alt, { ext: 'webp', attr: ' width="411"' }) + `<picture><source ${PHONE} srcset="${DIR}/cap-${c.id}-m.svg"><img src="${DIR}/blank.svg" align="top" alt=""></picture>`
  return (c.names || []).map(a => `<a name="${a}"></a>`).join('') + link(c.href, img)
}
const list = (kind, rows) => center(rows.map(r => link(r.at(-1), pic(`${kind}-${r[0]}`, `${r[2]}：打开文档`))).join(''))
const strips = (kind, rows) => center(rows.map(c => link(c.href, pic(`${kind}-${c.id}`, `${c.title}：${c.desc.replace(/。$/, '')}。点开看说明`))).join(''))
// 同一个按钮要换目标时写成 [图名, 目标, 说明]
const btn = (ids, dir = DIR) => center(ids.map(x => {
  const [id, href2, to2] = [x].flat(), [name, , href1, to1] = pills[id]
  return link(href2 || href1, pic('btn-' + id, `${name}：${to2 || to1}`, { m: false, dir }))
}).join(''))

// 徽章由 shieldcn 实时出数字，它的字体没有中文，所以标签用英文。
function badges() {
  const one = (path, label, logo, color, href, alt) => {
    const url = t => `https://shieldcn.dev/${path}.svg?mode=${t}&amp;height=34&amp;fontSize=14&amp;iconSize=16&amp;padX=12&amp;gap=7&amp;radius=8&amp;label=${label}&amp;logo=${logo}&amp;split=true&amp;variant=secondary&amp;color=${color}&amp;labelColor=${t === 'light' ? '30363d' : '262c33'}&amp;valueColor=ffffff&amp;labelTextColor=ffffff&amp;logoColor=ffffff`
    return link(href, `<picture><source ${DARK} srcset="${url('dark')}"><img src="${url('light')}" height="30" alt="${alt}"></picture>`)
  }
  return [
    one('github/release/madrays/trackferry', 'release', 'lu%3ATag', '2f9e8f', REPO + '/releases', '最新版本，点开看发布页'),
    one('docker/pulls/madrays/trackferry', 'pulls', 'docker', '2496ed', 'https://hub.docker.com/r/madrays/trackferry', 'Docker 拉取次数，点开看 Docker Hub'),
    one('github/stars/madrays/trackferry', 'stars', 'lu%3AStar', 'e3a92b', REPO, 'GitHub 星标数，点开看仓库首页'),
    one('badge/license-MIT-7a6ff0', 'license', 'lu%3AScale', '7a6ff0', 'LICENSE', 'MIT 许可，点开看许可证'),
  ].join(' ')
}

const hero = () => [
  '<img src="docs/images/poster-hero.webp" alt="TrackFerry · 家里的喇叭，都听你的。手机翻曲库，电脑同步显示《Mojito》的歌词" width="816">',
  nav.map(([id, name, href, to]) => link(href, pic('nav-' + id, `${name}：${to}`))).join(''),
  badges(),
  stack.map(([id, , name, href, where]) => link(href, pic('stack-' + id, `${name}：${where}，点开看 ${href}`))).join(''),
  `<b>${TAGLINE}</b>`,
].map(center).join('\n\n')

const captions = {
  flow: ['<b>「播放陈奕迅的你的背包。」</b><br>打开流转，看它怎么分出歌手和歌名，<br>最后选了哪一版。', 'flow'],
  library: ['飞牛音乐、Navidrome、Jellyfin、Emby<br>和音乐文件夹可以一起开。<br>同一录音只列一行，你来定先放哪一份。', 'order'],
  lyrics: ['<b>想再听刚才那句？</b> 点那行歌词。<br>自带每个字的时间就逐字点亮，<br>只有行时间就逐句走。', 'lyrics'],
  speakers: ['厨房听歌，卧室讲故事，各放各的。<br>先选观察，看看它打算放哪首，<br>满意了再让它接管。', 'observe'],
  everywhere: ['从厨房走到沙发，点切换输出，<br>把这首歌和后面排的歌一起交给电视。<br>小爱能接到哪一秒，<br>要看音箱和音频是否支持定位。', 'output'],
  charts: ['把今天的热歌榜存成歌单，<br>明天换榜也能接着听。<br>想补齐收藏，就导出缺歌清单。', 'missing'],
  themes: ['白天用暖宣纸，熄灯后换玄墨纯黑。<br>给网页挑好日间和夜间主题，<br>它就能跟着系统换。', 'theme'],
  brand: ['进度条上的锦鲤可以换成听歌小猫。<br>也可以上传自家猫的照片，<br>让它陪全家听歌。', 'brand'],
  home: ['门铃响了，音箱插播一声提醒，再接着唱。<br>用 Home Assistant 编排自动化，<br>或直接推送一段音频。', 'ha', 'push'],
}

// 图集：每行 [宽度, [图名, 说明, 图里有什么], …]。张数由这里数出来，海报上的数字要跟着改。
const shots = {
  phone: [
    [32, ['m-now-dark', '此刻', '深色播放页《Mojito》'], ['m-library', '曲库', '曲库专辑封面墙'], ['m-now-light', '浅色的此刻', '浅色播放页《稻香》']],
    [32, ['m-flow', '流转', '试一句的流转路径'], ['m-queue', '播放列表', '《七里香》专辑的播放列表，正在播放《我的地盘》'], ['m-output', '切换输出', '切换输出的设备列表']],
    [32, ['m-lyrics', '歌词', '当前歌词与进度'], ['m-speakers', '音箱', '音箱列表与立体声组合'], ['m-search', '搜索', '按歌手、专辑、歌曲搜索']],
    [32, ['m-charts', '榜单', '手机热歌榜首是《葡萄成熟时》，歌曲旁标有来源'], ['m-settings', '设置', '按类别查看设置']],
  ],
  desktop: [
    [48.4, ['d-now-dark', '此刻', '深色播放页《Mojito》'], ['d-library', '曲库', '曲库专辑墙']],
    [48.4, ['d-flow', '流转', '试一句的流转与耗时'], ['d-album', '专辑', '《七里香》专辑曲目']],
    [48.4, ['d-now-light', '浅色的此刻', '浅色播放页《稻香》'], ['d-search', '搜索', '搜索周杰伦的结果']],
    [48.4, ['d-artist', '歌手', '陈奕迅的专辑'], ['d-charts', '榜单', '电脑热歌榜首是《两难》，曲库已有 31 首']],
    [48.4, ['d-say', '怎么说', '「怎么说」把「我想听原野是我家」分成口令和歌名'], ['d-speakers', '音箱', '音箱和立体声组合']],
    [48.4, ['d-speaker', '单台音箱', '单台音箱的接管和转码选项'], ['d-settings', '设置', '各类设置和曲库来源']],
  ],
  android: [[32, ['a-now', '此刻', '安卓手机播放《葡萄成熟时》'], ['a-library', '曲库', '安卓手机的曲库'], ['a-charts', '榜单', '安卓手机的榜单']]],
  windows: [[97.4, ['w-stage', '沉浸舞台', 'Windows 的沉浸舞台显示《葡萄成熟时》的封面和歌词']], [48.4, ['w-library', '曲库', 'Windows 的曲库窗口'], ['w-now', '此刻', 'Windows 的播放页']]],
  tv: [[97.4, ['t-play', '播放', '电视播放页显示当前歌词、进度条、频谱和歌词校准按钮']], [48.4, ['t-home', '首页', '电视首页的随便听听、随机专辑和随机歌手'], ['t-charts', '榜单', '电视热歌榜中选中了第一首《葡萄成熟时》']]],
}
const SHOTS = Object.values(shots).flat().reduce((sum, r) => sum + r.length - 1, 0)
const shotRow = ([w, ...list]) => center('\n  ' + list.map(([f, , alt]) => `<img src="images/frame-${f}.webp" alt="${alt}" width="${w}%">`).join('\n  ') + `\n  <br><sub>${list.map(l => l[1]).join('　·　')}</sub>\n`)

const TOPOLOGY = '歌从哪里来：飞牛音乐、Navidrome、Jellyfin、Emby 曲库服务器，可同时挂载的音乐文件夹，四家榜单和网易云歌单，四家在线平台与 Subsonic 服务器。谁来发号施令：对小爱说‘播放潮汐’，手机或电脑（第 2 端）的网页、安卓或 Windows 原生应用，点歌看歌词的电视应用（第 3 端），接入自动化的 Home Assistant 媒体播放器。中间是 NAS 上一个 Docker 容器里的 TrackFerry 服务端（第 1 端），负责听懂口令、层层找歌、压住小爱、断点续播、下一首排队、连播与随机、换版本、接力换设备、多曲库合一、收藏与歌单、缺歌清单、缓存与空间、事件推送、AI 问答和验签自更新。声音落在各放各的小爱音箱、装了 TrackFerry 的电视、DLNA 功放音响或电视盒子、用 Google 投放协议的 Chromecast，也能从手机或电脑本机直出，或经 AirPlay、Cast 播放。'

export function blocks() {
  const say = ([line, ...ids]) => center(line) + '\n\n' + btn(ids)
  return {
    'README.md': {
      hero: hero(),
      ...Object.fromEntries(Object.entries(captions).map(([k, v]) => ['cap-' + k, say(v)])),
      ...Object.fromEntries(features.map(g => [g.id, center(g.cards.map(card).join(''))])),
      phrases: btn(['phrases']),
      process: btn(['process']),
      topology: center(pic('topology', TOPOLOGY, { ext: 'webp', attr: ' width="824"' })),
      clients: btn(['android', 'windows', 'androidtv']),
      parts: btn(['server', 'core', 'tvdesign']),
      gallery: center(link('docs/gallery.md', `<picture><source ${PHONE} srcset="docs/images/gallery-phone.webp"><img src="docs/images/gallery-wide.webp" width="816" alt="看全部界面：手机网页、电脑网页、安卓、Windows 和电视，共 ${SHOTS} 张，点开进图集"></picture>`)),
      start: strips('start', start),
      fpk: btn(['fpk']),
      more: strips('more', more),
      docs: ['<b>使用</b>', '', '<b>了解与参与</b>', ''].map((t, i) => i % 2 ? list(i > 1 ? 'know' : 'use', i > 1 ? know : use) : center(t)).join('\n\n'),
    },
    'docs/gallery.md': {
      nav: btn(['index', 'manual', 'quick'], 'images/readme'),
      jump: btn(['gphone', 'gdesktop', ['android', '#安卓手机', '跳到安卓截图'], ['windows', '#windows', '跳到 Windows 截图'], ['androidtv', '#android-tv', '跳到电视截图']], 'images/readme'),
      ...Object.fromEntries(Object.entries(shots).map(([k, rows]) => ['shots-' + k, rows.map(shotRow).join('\n\n')])),
      android: btn([['android', '../android-native/README.md']], 'images/readme'),
      windows: btn([['windows', '../windows-native/README.md']], 'images/readme'),
      androidtv: btn([['androidtv', '../android-tv/README.md']], 'images/readme'),
    },
    'docs/README.md': { nav: btn(['index', 'quick', 'next'], 'images/readme') },
  }
}
