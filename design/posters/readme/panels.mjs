// 没有合适截图的功能用文字排版：同样的灰底面板，把真正有用的那几个词放大。
// 每个函数拿到面板的宽、高和配色，返回画在面板里的内容。不画假界面，文字都能在 docs/ 里查到。
import { T, M, mid, box, hair } from './kit.mjs'

const lines = (rows, x, y, lh, size, weight = 640) => rows.map(([s, c], i) => T(s, x, y + i * lh, size, weight, c)).join('')
// 名目在左、说明在右，行间一条细线
const table = (rows, x, y, w, rh, p, [a, b] = [15, 14]) => rows.map(([k, v], i) =>
  (i ? hair(x, y + i * rh, w, p) : '') + T(k, x, mid(y + (i + .5) * rh, a), a, 600, p.ink) + T(v, x + w, mid(y + (i + .5) * rh, b), b, 400, p.sub, 'end')).join('')
// 一串词按宽度排成几行，字距固定
const flow = (words, x, y, room, lh, size, gap, c) => {
  let cx = x, cy = y, out = ''
  for (const s of words) {
    const w = M(s, size, 640)
    if (cx > x && cx + w > x + room) { cx = x; cy += lh }
    out += T(s, cx, cy, size, 640, c); cx += w + gap
  }
  return out
}

export const panels = {
  move: (w, h, p) => lines([['M3U8　JSON', p.ink], ['CSV　TXT', p.sub]], 24, h / 2 - 8, 56, 42),
  cast: (w, h, p) => lines([['DLNA', p.ink], ['Chromecast', p.sub]], 24, h / 2 - 8, 56, 46),
  story: (w, h, p) => T('对小爱说', 24, h / 2 - 48, 14, 400, p.sub) + lines([['播放睡前', p.ink], ['故事歌单', p.ink]], 24, h / 2 + 4, 52, 42),
  family: (w, h, p) => table([['曲库、收藏、歌单', '全家共用'], ['系统设置', '只有管理员能改'], ['音乐闹钟', '按人和音箱授权']], 24, h / 2 - 78, w - 48, 52, p),
  alarm: (w, h, p) => lines([['法定工作日', p.ink], ['休息日', p.sub], ['每周的某几天', p.sub]], 24, h / 2 - 34, 48, 34),
  intercom: (w, h, p) => T('「吃饭了」', w / 2, mid(h / 2, 68), 68, 680, p.ink, 'middle'),
  home: (w, h, p, m) => m
    ? lines([['Home Assistant', p.ink], ['Music Assistant', p.sub]], 24, 56, 38, 28) + table([['媒体播放器', '点歌、进度、音量'], ['通知', '用音箱念一句话'], ['唤醒按钮', '叫醒小爱，等你说话']], 24, 118, w - 48, 44, p, [14, 13])
    : lines([['Home Assistant', p.ink], ['Music Assistant', p.sub]], 32, h / 2 - 8, 54, 40) + table([['媒体播放器', '点歌、进度、音量'], ['通知', '用音箱念一句话'], ['唤醒按钮', '叫醒小爱，等你说话']], w / 2 + 24, h / 2 - 81, w / 2 - 56, 54, p),
  push: (w, h, p, m) => flow(['钉钉', '飞书', '企业微信', 'Telegram', 'Slack', 'Discord', 'Webhook'], m ? 24 : 32, m ? 62 : h / 2 - 12, w - (m ? 40 : 64), m ? 48 : 60, m ? 30 : 42, m ? 22 : 36, p.ink),
  cache: (w, h, p) => T('4 GB', 24, mid(h / 2, 92), 92, 680, p.ink),
  update: (w, h, p) => table([['核对签名', '不对就不装'], ['备份数据库', '再重启'], ['连续三次起不来', '退回上一版']], 24, h / 2 - 78, w - 48, 52, p),
}
export const height = { home: [216, 266], push: [196, 224] }

// 结构图：谁来点歌 → 服务端 → 声音落在哪里，歌从左边进来。宽屏横排，手机竖排。
// 字太多，做成 SVG 会超过 80 KB，所以画好以后转成 WebP。返回 [宽, 高, 内容]。
const who = [['开口说', '「播放潮汐」，小爱在听'], ['手机、电脑（第 2 端）', '网页或安卓、Windows 原生端'], ['电视应用（第 3 端）', '大屏点歌、看歌词'], ['Home Assistant', '媒体播放器，接自动化']]
const from = [['曲库服务器', '飞牛 Navidrome Jellyfin Emby'], ['音乐文件夹', '挂上就是曲库，可以一起开'], ['榜单与歌单', '四家榜单，网易云歌单'], ['在线找歌', '四家平台，加 Subsonic 服务器']]
const to = [['小爱音箱', '多台各放各的，压住小爱'], ['电视', 'TrackFerry 电视应用'], ['DLNA 设备', '功放、音响、电视盒子'], ['Chromecast', 'Google 投放协议'], ['这台手机或电脑', '本机直出，或 AirPlay / Cast']]
const does = ['听懂一句话', '层层找歌', '压住小爱', '断点续播', '下一首排队', '连播与随机', '换个版本', '接力换设备', '多曲库合一', '收藏与歌单', '缺歌清单', '缓存与空间', '事件推送', 'AI 问答', '验签自更新']
const foot = '一句话进来，一首歌出去。中间那段路，归它管。'
const arrow = (x, y, dx, dy, p) => {
  const X = x + dx, Y = y + dy, [a, b] = dx ? [[-5, -5], [-5, 5]] : [[-5, -5], [5, -5]]
  return `<path d="M${x} ${y}L${X} ${Y}M${X + a[0]} ${Y + a[1]}L${X} ${Y}L${X + b[0]} ${Y + b[1]}" fill="none" stroke="${p.out || p.sub}" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>`
}
const pair = ([a, b], x, y, p, fs = 14) => T(a, x, y, fs, 600, p.ink) + T(b, x, y + 21, fs - 1, 400, p.sub)
const hub = (x, y, w, h, cols, p) => {
  const cw = (w - 24) / cols, rows = Math.ceil(does.length / cols), top = 88, rh = (h - top - 12) / rows
  return box(x, y, w, h, p.fill) + `<path d="M${x} ${y + 68}V${y + 6}a6 6 0 0 1 6-6h${w - 12}a6 6 0 0 1 6 6v62z" fill="${p.gold}"/>` +
    T('TrackFerry 服务端（第 1 端）', x + w / 2, y + 30, 16, 680, p.on, 'middle') + T('NAS 上的一个 Docker 容器', x + w / 2, y + 52, 13, 440, p.on, 'middle') +
    does.map((s, i) => T(s, x + 12 + cw * (i % cols + .5), mid(y + top + rh * (Math.floor(i / cols) + .5) - 5, 13.5), 13.5, 480, p.ink, 'middle')).join('')
}
export function topology(p, m) {
  if (m) {
    const block = (name, rows, y) => box(0, y, 358, 60 + rows.length * 54, p.fill) + T(name, 20, y + 34, 17, 640, p.ink) +
      rows.map((r, i) => hair(20, y + 52 + i * 54, 318, p) + pair(r, 20, y + 74 + i * 54, p, 14.5)).join('')
    const a = 60 + 4 * 54, H = 278, y1 = a + 44, y2 = y1 + a + 44, y3 = y2 + H + 44, b = 60 + 5 * 54
    return [358, y3 + b + 44, block('谁来发号施令', who, 0) + arrow(179, a + 10, 0, 24, p) + block('歌从哪里来', from, y1) + arrow(179, y1 + a + 10, 0, 24, p) +
      hub(0, y2, 358, H, 3, p) + arrow(179, y2 + H + 10, 0, 24, p) + block('声音落在哪里', to, y3) + T(foot, 179, y3 + b + 32, 14.5, 480, p.out, 'middle')]
  }
  const L = 4, top = 124, y = top + 40, h = 356
  const col = (name, rows, x, w) => box(x, y, w, h, p.fill) + T(name, x + 18, y + 34, 16, 640, p.ink) +
    rows.map((r, i) => { const rh = (h - 60) / rows.length, ry = y + 52 + i * rh; return hair(x + 18, ry, w - 36, p) + pair(r, x + 18, ry + rh / 2 - 5, p, 14) }).join('')
  return [824, y + h + 48, box(L, 0, 816, top, p.fill) + T('谁来发号施令', L + 18, 34, 16, 640, p.ink) + hair(L + 18, 52, 780, p) +
    who.map((r, i) => pair(r, L + 18 + i * 199, 82, p, 14)).join('') + arrow(412, top + 8, 0, 24, p) +
    col('歌从哪里来', from, L, 230) + arrow(242, y + h / 2, 24, 0, p) + hub(274, y, 276, h, 3, p) + arrow(558, y + h / 2, 24, 0, p) + col('声音落在哪里', to, 590, 230) +
    T(foot, 412, y + h + 36, 14.5, 480, p.sub, 'middle')]
}
