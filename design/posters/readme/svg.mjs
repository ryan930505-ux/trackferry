// 文字转路径：排一行、量宽度、按宽度断行。
import { textPath, layout } from './glyphs.mjs'

// 一行文字合成一条路径。anchor 为 start / middle / end，y 为基线。
export function text(str, { x = 0, y = 0, size = 32, weight = 400, spacing = 0, anchor = 'start', fill = '#000' } = {}) {
  const { width } = layout(str, { size, weight, spacing })
  const x0 = anchor === 'middle' ? x - width / 2 : anchor === 'end' ? x - width : x
  const d = pack(textPath(str, { size, weight, spacing, x: x0, y }).d)
  return { svg: `<path transform="scale(.25)" fill="${fill}" d="${d}"/>`, width, x: x0 }
}

export function measure(str, opt) { return layout(str, opt).width }

// 把绝对坐标压成四分之一单位的相对整数，配合 scale(.25) 画出，体积不到原来一半。
// 按取整后的位置累加，误差不会积累；曲线的中点是推算出来的，能接上时省掉控制点。
export function pack(d) {
  let cx = 0, cy = 0, sx = 0, sy = 0, px = 0, py = 0, out = '', last = ''
  for (const [, c, args] of d.matchAll(/([MLQZ])([^MLQZ]*)/g)) {
    if (c === 'Z') { out += 'z'; cx = sx; cy = sy; last = 'z'; continue }
    const v = args.trim().split(/\s+/).map(s => Math.round(Number(s) * 4))
    let k = c.toLowerCase(), nums = v
    if (k === 'l' && v[0] === cx && v[1] === cy) continue
    if (k === 'l' && v[1] === cy) { k = 'h'; nums = [v[0]] }
    else if (k === 'l' && v[0] === cx) { k = 'v'; nums = [v[1]] }
    else if (k === 'q') {
      const rx = 2 * cx - px, ry = 2 * cy - py
      px = v[0]; py = v[1]
      if ((last === 'q' || last === 't') && Math.abs(rx - v[0]) + Math.abs(ry - v[1]) <= 1) { k = 't'; nums = v.slice(2); px = rx; py = ry }
    }
    const rel = nums.map((a, i) => String(a - (k === 'v' ? cy : i % 2 ? cy : cx)))
    const body = rel.reduce((a, b) => a + (a && !b.startsWith('-') ? ' ' : '') + b, '')
    out += (k === last && k !== 'm' ? (body.startsWith('-') ? '' : ' ') : k) + body
    last = k
    cx = v[v.length - 2]; cy = v[v.length - 1]
    if (c === 'M') { sx = cx; sy = cy }
  }
  return out
}

// 按宽度断行：标点不放行首，英文、数字和常用词不拆开；行数定下后再试着收窄，优先断在标点后。
const GLUE = '在家|在外|分开选|音乐文件夹|端口|小爱|接管|没声音|其他程序|手机|电脑|电视|功放|投放|备份|命令|源码|镜像|点桌面图标|下一首|整单连播|随机接歌|可只听|让几台|认工作日|后台播放|自建歌单|初始化码|部署文件|启动服务|发到群里|服务器|工作日|网易云|播放器|播放方式|先看|匹配|结果|分别|开关|共用|上限|曲库|控制|榜单|自动|收藏|歌单|播放|叫醒你|音箱|可以|一起|打包|一遍|文件夹|版本|纠正|听错|来源|顺序|首选|同一|录音|登录|自己|会员|平台|每天|同步|写入|位置|批量|导入|掉线|重连|应用|进度|队列|设备|格式|码率|无损|整单|随机|故事|集数|记住|昨天|接着|发现|后台|锁屏|耳机|地址|音质|分配|管理者|权限|闹钟|调休|模型|聊天|歌词|猜歌|消息|群里|线上|转码|封面|默认|分类|清空|支持|页面|更新|验签|程序|退回|唱|回答'
export function wrap(str, { size, weight = 400, room }) {
  const units = str.match(new RegExp(`[A-Za-z0-9.\\-]+(?: (?=[A-Za-z0-9]))?|${GLUE}|.`, 'gu')).reduce((a, u) => {
    if (a.length && (/^[，。、；：！？」』）》]/u.test(u) || /[「『（《]$/u.test(a[a.length - 1]))) a[a.length - 1] += u
    else a.push(u)
    return a
  }, [])
  const flow = max => {
    const lines = ['']
    for (const u of units) {
      const next = lines[lines.length - 1] + u
      if (lines[lines.length - 1] && measure(next.trim(), { size, weight }) > max) lines.push(u.trimStart())
      else lines[lines.length - 1] = next
    }
    return lines.map(l => l.trim())
  }
  const best = flow(room)
  const cost = ls => {
    const ws = ls.map(l => measure(l, { size, weight })), top = Math.max(...ws)
    return ls.slice(0, -1).filter(l => !/[，。、；：]$/u.test(l)).length * .5 + ws.reduce((a, w) => a + (top - w) / top, 0)
  }
  let ok = best
  for (let w = room - size / 2; w > room * .5; w -= size / 2) {
    const t = flow(w)
    if (t.length > best.length) break
    if (cost(t) < cost(ok) - .01) ok = t
  }
  return ok
}
