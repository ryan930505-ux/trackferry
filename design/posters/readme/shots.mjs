// 功能图里的界面局部：只裁 docs/images 里现成的脱敏截图，不重拍。
// 在离线浏览器的画布里裁切、收色、加圆角，再用 cwebp 压缩。
import { spawn } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'

const ROOT = fileURLToPath(new URL('../../../', import.meta.url))
const uri = (type, buf) => `data:${type};base64,${Buffer.from(buf).toString('base64')}`

// 在页面里执行。parts：[{src, crop:[x,y,w,h], at:[x,y,w], r, keep}]，at 是显示坐标；keep 为 true 时不动颜色。
async function paint({ w, h, bg, parts, over, K }) {
  const load = async s => { const i = new Image(); i.src = s; await i.decode(); return i }
  const make = (a, b) => { const c = new OffscreenCanvas(Math.round(a), Math.round(b)); return [c, c.getContext('2d', { willReadFrequently: true })] }
  // 产品背景会跟着歌曲变色。暗部收掉大半饱和度，几张图才是同一种深灰；封面和金色标记不动
  // mute 用在底色偏亮偏红的几张，亮部也一起收
  const calm = (g, a, b, mute) => {
    const d = g.getImageData(0, 0, a, b), v = d.data
    for (let i = 0; i < v.length; i += 4) {
      const hi = Math.max(v[i], v[i + 1], v[i + 2]), lo = Math.min(v[i], v[i + 1], v[i + 2]), sat = hi ? (hi - lo) / hi * 255 : 0
      const lift = mute ? 0 : Math.min(1, Math.max(0, (hi - 95) / 60)), vivid = Math.min(1, Math.max(0, (sat - 105) * 9 / 255)) * Math.min(1, Math.max(0, (hi - 72) * 9 / 255))
      const green = mute && hi === v[i + 1] && sat > 40 ? 1 : 0 // 在线状态的绿点
      const f = .2 + .8 * Math.max(lift, vivid, green)
      for (let k = 0; k < 3; k++) v[i + k] = hi - (hi - v[i + k]) * f
    }
    g.putImageData(d, 0, 0)
  }
  const [out, g] = make(w * K, h * K)
  g.imageSmoothingQuality = 'high'
  const [panel, q] = make(w * K, h * K)
  q.imageSmoothingQuality = 'high'
  if (bg) { q.beginPath(); q.roundRect(bg.x * K, 0, bg.w * K, bg.h * K, 6 * K); q.clip(); q.fillStyle = bg.fill; q.fillRect(0, 0, w * K, bg.h * K) }
  for (const s of parts) {
    const [cx, cy, cw, ch] = s.crop, [x, y, dw] = s.at, dh = dw * ch / cw
    const [c, t] = make(dw * K, dh * K)
    t.imageSmoothingQuality = 'high'
    t.drawImage(await load(s.src), cx, cy, cw, ch, 0, 0, c.width, c.height)
    if (s.keep !== true) calm(t, c.width, c.height, s.keep === 'mute')
    q.save(); q.beginPath(); q.roundRect((bg.x + x) * K, y * K, dw * K, dh * K, (s.r || 0) * K); q.clip()
    q.drawImage(c, Math.round((bg.x + x) * K), Math.round(y * K)); q.restore()
  }
  g.drawImage(panel, 0, 0)
  if (over) g.drawImage(await load(over), 0, 0, w * K, h * K)
  const buf = new Uint8Array(await (await out.convertToBlob({ type: 'image/png' })).arrayBuffer())
  let s = ''; for (let i = 0; i < buf.length; i += 32768) s += String.fromCharCode(...buf.subarray(i, i + 32768))
  return btoa(s)
}

const webp = png => new Promise((ok, fail) => {
  const c = spawn('/opt/homebrew/bin/cwebp', ['-quiet', '-q', '84', '-m', '6', '-sharp_yuv', '-o', '-', '--', '-']), buf = []
  c.stdout.on('data', d => buf.push(d)); c.on('error', fail)
  c.on('close', code => code ? fail(new Error('cwebp 失败')) : ok(Buffer.concat(buf)))
  c.stdin.end(png)
})

// jobs：{ 文件名: {w, h, bg, parts, over} }，返回 { 文件名: webp }
export async function render(jobs, K = 2) {
  const { chromium } = createRequire(ROOT + 'web/package.json')('playwright')
  const b = await chromium.launch(), out = {}
  try {
    const page = await b.newPage({ offline: true })
    for (const [name, job] of Object.entries(jobs)) {
      const parts = job.parts.map(s => {
        const need = s.crop[2] / s.at[2] / (job.shown || 1) // 手机图按 358 显示
        if (need < 1.5) throw new Error(`${name} 只有 ${need.toFixed(2)} 倍像素，要缩小显示或换图`)
        return { ...s, src: uri('image/webp', readFileSync(`${ROOT}docs/images/${s.from}.webp`)) }
      })
      const png = Buffer.from(await page.evaluate(paint, { ...job, parts, over: job.over && uri('image/svg+xml', job.over), K }), 'base64')
      out[name] = webp(png)
    }
  } finally { await b.close() }
  for (const k in out) out[k] = await out[k]
  return out
}
