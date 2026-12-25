// 把 Noto Sans SC 的字形转成 SVG 路径。GitHub 以 <img> 加载 SVG 时不能用外部字体，
// 所以 README 里的中文一律在出图时转成路径。支持可变字重（gvar），不依赖第三方库。
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

const FONT = fileURLToPath(new URL('../../../windows-native/src/TrackFerry.Desktop/Assets/fonts/NotoSansSC.ttf', import.meta.url))
const buf = readFileSync(FONT)
const dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength)
const u8 = o => dv.getUint8(o), u16 = o => dv.getUint16(o), i16 = o => dv.getInt16(o)
const u32 = o => dv.getUint32(o), f2 = o => dv.getInt16(o) / 16384

const tables = {}
for (let i = 0, n = u16(4); i < n; i++) {
  const p = 12 + 16 * i
  tables[String.fromCharCode(u8(p), u8(p + 1), u8(p + 2), u8(p + 3))] = u32(p + 8)
}
const unitsPerEm = u16(tables.head + 18)
const longLoca = i16(tables.head + 50) === 1
const numGlyphs = u16(tables.maxp + 4)
const numHMetrics = u16(tables.hhea + 34)
export const ascender = i16(tables.hhea + 4) / unitsPerEm
export const descender = i16(tables.hhea + 6) / unitsPerEm

// 字重轴：fvar 读范围，avar 做分段映射。
const fv = tables.fvar
const axisCount = u16(fv + 8)
const axes = []
for (let a = 0; a < axisCount; a++) {
  const p = fv + u16(fv + 4) + a * u16(fv + 10)
  axes.push({ min: dv.getInt32(p + 4) / 65536, def: dv.getInt32(p + 8) / 65536, max: dv.getInt32(p + 12) / 65536 })
}
const avar = []
if (tables.avar) {
  let p = tables.avar + 8
  for (let a = 0; a < axisCount; a++) {
    const n = u16(p); p += 2
    const map = []
    for (let k = 0; k < n; k++, p += 4) map.push([f2(p), f2(p + 2)])
    avar.push(map)
  }
}
function normalize(value, a) {
  const { min, def, max } = axes[a]
  let v = Math.max(min, Math.min(max, value))
  v = v < def ? (v - def) / (def - min) : v > def ? (v - def) / (max - def) : 0
  const map = avar[a]
  if (map && map.length) {
    for (let k = 1; k < map.length; k++) {
      const [x0, y0] = map[k - 1], [x1, y1] = map[k]
      if (v <= x1) return x1 === x0 ? y0 : y0 + (v - x0) * (y1 - y0) / (x1 - x0)
    }
  }
  return v
}

// cmap：优先格式 12，再退回格式 4。
const cmap = new Map()
{
  const base = tables.cmap, n = u16(base + 2)
  let best = null
  for (let i = 0; i < n; i++) {
    const p = base + 4 + 8 * i, off = base + u32(p + 4), fmt = u16(off)
    if (fmt === 12 && (!best || best.fmt !== 12)) best = { off, fmt }
    else if (fmt === 4 && !best) best = { off, fmt }
  }
  if (best.fmt === 12) {
    const groups = u32(best.off + 12)
    for (let g = 0; g < groups; g++) {
      const p = best.off + 16 + 12 * g, start = u32(p), end = u32(p + 4), gid = u32(p + 8)
      for (let c = start; c <= end; c++) cmap.set(c, gid + c - start)
    }
  } else {
    const off = best.off, segX2 = u16(off + 6)
    const ends = off + 14, starts = ends + segX2 + 2, deltas = starts + segX2, ranges = deltas + segX2
    for (let s = 0; s < segX2; s += 2) {
      const end = u16(ends + s), start = u16(starts + s), delta = i16(deltas + s), ro = u16(ranges + s)
      for (let c = start; c <= end && c !== 0xffff; c++) {
        let g
        if (!ro) g = (c + delta) & 0xffff
        else { g = u16(ranges + s + ro + 2 * (c - start)); if (g) g = (g + delta) & 0xffff }
        cmap.set(c, g)
      }
    }
  }
}

const loca = g => longLoca ? u32(tables.loca + 4 * g) : u16(tables.loca + 2 * g) * 2
const advance0 = g => u16(tables.hmtx + 4 * Math.min(g, numHMetrics - 1))
const lsb0 = g => g < numHMetrics ? i16(tables.hmtx + 4 * g + 2) : i16(tables.hmtx + 4 * numHMetrics + 2 * (g - numHMetrics))

// 读出字形的原始点（含 4 个幻影点）或组件列表。
function readGlyph(g) {
  const start = tables.glyf + loca(g), end = tables.glyf + loca(g + 1)
  const adv = advance0(g)
  if (start === end) return { simple: true, pts: [], ends: [], phantom: [[0, 0], [adv, 0], [0, 0], [0, 0]] }
  const nc = i16(start), xMin = i16(start + 2)
  const phantomFor = () => [[xMin - lsb0(g), 0], [xMin - lsb0(g) + adv, 0], [0, 0], [0, 0]]
  if (nc >= 0) {
    const ends = []
    for (let i = 0; i < nc; i++) ends.push(u16(start + 10 + 2 * i))
    const n = nc ? ends[nc - 1] + 1 : 0
    let p = start + 10 + 2 * nc
    p += 2 + u16(p)
    const flags = []
    while (flags.length < n) {
      const f = u8(p++); flags.push(f)
      if (f & 8) { let r = u8(p++); while (r--) flags.push(f) }
    }
    const pts = flags.map(f => [0, 0, !!(f & 1)])
    let v = 0
    for (let i = 0; i < n; i++) {
      const f = flags[i]
      if (f & 2) { const d = u8(p++); v += f & 16 ? d : -d } else if (!(f & 16)) { v += i16(p); p += 2 }
      pts[i][0] = v
    }
    v = 0
    for (let i = 0; i < n; i++) {
      const f = flags[i]
      if (f & 4) { const d = u8(p++); v += f & 32 ? d : -d } else if (!(f & 32)) { v += i16(p); p += 2 }
      pts[i][1] = v
    }
    return { simple: true, pts, ends, phantom: phantomFor() }
  }
  const comps = []
  let p = start + 10, more = true
  while (more) {
    const flags = u16(p), glyph = u16(p + 2); p += 4
    let dx, dy
    if (flags & 1) { dx = i16(p); dy = i16(p + 2); p += 4 } else { dx = dv.getInt8(p); dy = dv.getInt8(p + 1); p += 2 }
    let m = [1, 0, 0, 1]
    if (flags & 8) { const s = f2(p); m = [s, 0, 0, s]; p += 2 }
    else if (flags & 0x40) { m = [f2(p), 0, 0, f2(p + 2)]; p += 4 }
    else if (flags & 0x80) { m = [f2(p), f2(p + 2), f2(p + 4), f2(p + 6)]; p += 8 }
    if (!(flags & 2)) throw Error('不支持按点号对齐的组件')
    comps.push({ glyph, dx, dy, m })
    more = !!(flags & 0x20)
  }
  return { simple: false, comps, phantom: phantomFor() }
}

// gvar 的打包点号与打包增量。
function points(p) {
  let n = u8(p++)
  if (n & 0x80) n = ((n & 0x7f) << 8) | u8(p++)
  if (!n) return [null, p]
  const out = []
  let last = 0
  while (out.length < n) {
    const c = u8(p++), words = c & 0x80, run = (c & 0x7f) + 1
    for (let k = 0; k < run && out.length < n; k++) {
      last += words ? u16(p) : u8(p); p += words ? 2 : 1; out.push(last)
    }
  }
  return [out, p]
}
function deltas(p, n) {
  const out = []
  while (out.length < n) {
    const c = u8(p++), run = (c & 0x3f) + 1
    for (let k = 0; k < run; k++) {
      if (c & 0x80) out.push(0)
      else if (c & 0x40) { out.push(i16(p)); p += 2 } else { out.push(dv.getInt8(p)); p += 1 }
    }
  }
  return [out, p]
}

// 未标出的点按同一轮廓里前后两个标出点插值（IUP）。
function iup(orig, dx, dy, touched, ends) {
  let s = 0
  for (const e of ends) {
    const idx = []
    for (let i = s; i <= e; i++) if (touched[i]) idx.push(i)
    if (idx.length && idx.length < e - s + 1) {
      for (const [d, c] of [[dx, 0], [dy, 1]]) {
        for (let k = 0; k < idx.length; k++) {
          const a = idx[k], b = idx[(k + 1) % idx.length]
          for (let i = a + 1; ; i++) {
            if (i > e) i = s
            if (i === b) break
            const ca = orig[a][c], cb = orig[b][c], ci = orig[i][c]
            const lo = ca <= cb ? a : b, hi = ca <= cb ? b : a
            const cl = orig[lo][c], ch = orig[hi][c]
            if (ci <= cl) d[i] = d[lo]
            else if (ci >= ch) d[i] = d[hi]
            else d[i] = d[lo] + (ci - cl) * (d[hi] - d[lo]) / (ch - cl)
          }
          if (idx.length === 1) break
        }
      }
    }
    s = e + 1
  }
}

function variations(g, coords, orig, ends) {
  const n = orig.length
  const dx = new Float64Array(n), dy = new Float64Array(n)
  const gv = tables.gvar
  if (!gv || coords.every(c => !c)) return [dx, dy]
  const flags = u16(gv + 14)
  const long = flags & 1
  const offs = gv + 20
  const at = k => long ? u32(offs + 4 * k) : u16(offs + 2 * k) * 2
  const o0 = at(g), o1 = at(g + 1)
  if (o0 === o1) return [dx, dy]
  const shared = gv + u32(gv + 8)
  const base = gv + u32(gv + 16) + o0
  const head = u16(base), count = head & 0x0fff
  let data = base + u16(base + 2), h = base + 4
  let sharedPts = null
  if (head & 0x8000) [sharedPts, data] = points(data)
  for (let t = 0; t < count; t++) {
    const size = u16(h), idx = u16(h + 2); h += 4
    let peak = []
    if (idx & 0x8000) { for (let a = 0; a < axisCount; a++) peak.push(f2(h + 2 * a)); h += 2 * axisCount }
    else for (let a = 0; a < axisCount; a++) peak.push(f2(shared + 2 * ((idx & 0x0fff) * axisCount + a)))
    let lo = null, hi = null
    if (idx & 0x4000) {
      lo = []; hi = []
      for (let a = 0; a < axisCount; a++) lo.push(f2(h + 2 * a))
      h += 2 * axisCount
      for (let a = 0; a < axisCount; a++) hi.push(f2(h + 2 * a))
      h += 2 * axisCount
    }
    let scalar = 1
    for (let a = 0; a < axisCount; a++) {
      const pk = peak[a], c = coords[a]
      if (!pk || c === pk) continue
      const s = lo ? lo[a] : Math.min(0, pk), e = hi ? hi[a] : Math.max(0, pk)
      if (c <= s || c >= e) { scalar = 0; break }
      scalar *= c < pk ? (c - s) / (pk - s) : (e - c) / (e - pk)
    }
    const next = data + size
    if (scalar) {
      let p = data, pts = sharedPts
      if (idx & 0x2000) [pts, p] = points(p)
      const m = pts ? pts.length : n
      let xs, ys
      ;[xs, p] = deltas(p, m)
      ;[ys, p] = deltas(p, m)
      if (!pts) for (let i = 0; i < n; i++) { dx[i] += xs[i] * scalar; dy[i] += ys[i] * scalar }
      else {
        const tx = new Float64Array(n), ty = new Float64Array(n), touched = new Uint8Array(n)
        pts.forEach((pt, k) => { if (pt < n) { tx[pt] = xs[k]; ty[pt] = ys[k]; touched[pt] = 1 } })
        iup(orig, tx, ty, touched, ends)
        for (let i = 0; i < n; i++) { dx[i] += tx[i] * scalar; dy[i] += ty[i] * scalar }
      }
    }
    data = next
  }
  return [dx, dy]
}

// 返回某字重下的轮廓（字体单位，y 向上）和字宽。
const cache = new Map()
function outline(g, coords) {
  const key = g + '@' + coords.join(',')
  if (cache.has(key)) return cache.get(key)
  const gl = readGlyph(g)
  let contours = [], adv
  if (gl.simple) {
    const all = [...gl.pts.map(p => [p[0], p[1]]), ...gl.phantom]
    const ends = [...gl.ends]
    const [dx, dy] = variations(g, coords, all, ends)
    const pts = gl.pts.map((p, i) => [p[0] + dx[i], p[1] + dy[i], p[2]])
    const n = gl.pts.length
    adv = (gl.phantom[1][0] + dx[n + 1]) - (gl.phantom[0][0] + dx[n])
    let s = 0
    for (const e of gl.ends) { contours.push(pts.slice(s, e + 1)); s = e + 1 }
  } else {
    const all = [...gl.comps.map(c => [c.dx, c.dy]), ...gl.phantom]
    const [dx, dy] = variations(g, coords, all, [])
    const n = gl.comps.length
    adv = (gl.phantom[1][0] + dx[n + 1]) - (gl.phantom[0][0] + dx[n])
    gl.comps.forEach((c, i) => {
      const sub = outline(c.glyph, coords)
      const ox = c.dx + dx[i], oy = c.dy + dy[i], [a, b, cc, d] = c.m
      for (const ct of sub.contours) contours.push(ct.map(([x, y, on]) => [a * x + cc * y + ox, b * x + d * y + oy, on]))
    })
  }
  const r = { contours, adv }
  cache.set(key, r)
  return r
}

// TrueType 二次曲线轮廓转成 SVG 路径（字号 size，基线在 y=0，y 向下）。
function contourPath(ct, s, ox, oy, f) {
  if (!ct.length) return ''
  const P = ([x, y]) => [ox + x * s, oy - y * s]
  const pts = ct.map(p => [...P(p), p[2]])
  let startIdx = pts.findIndex(p => p[2])
  let start
  if (startIdx < 0) { start = [(pts[0][0] + pts[1][0]) / 2, (pts[0][1] + pts[1][1]) / 2]; startIdx = 0 }
  else start = pts[startIdx]
  let d = 'M' + f(start[0]) + ' ' + f(start[1])
  const n = pts.length
  let ctrl = null
  for (let k = 1; k <= n; k++) {
    const p = pts[(startIdx + k) % n]
    if (p[2]) {
      d += ctrl ? 'Q' + f(ctrl[0]) + ' ' + f(ctrl[1]) + ' ' + f(p[0]) + ' ' + f(p[1]) : 'L' + f(p[0]) + ' ' + f(p[1])
      ctrl = null
    } else {
      if (ctrl) {
        const mx = (ctrl[0] + p[0]) / 2, my = (ctrl[1] + p[1]) / 2
        d += 'Q' + f(ctrl[0]) + ' ' + f(ctrl[1]) + ' ' + f(mx) + ' ' + f(my)
      }
      ctrl = p
    }
  }
  if (ctrl) d += 'Q' + f(ctrl[0]) + ' ' + f(ctrl[1]) + ' ' + f(start[0]) + ' ' + f(start[1])
  return d + 'Z'
}

const fmt = v => { const r = Math.round(v * 10) / 10; return (Object.is(r, -0) ? 0 : r).toString() }

// 排一行字：返回每个字的路径、位置和总宽。spacing 为字距（em 的倍数）。
export function layout(text, { size = 32, weight = 400, spacing = 0 } = {}) {
  const coords = axes.map((_, a) => a === 0 ? normalize(weight, 0) : 0)
  const s = size / unitsPerEm
  let x = 0
  const glyphs = []
  for (const ch of text) {
    const g = cmap.get(ch.codePointAt(0))
    if (g === undefined || g >= numGlyphs) throw Error('字体里没有「' + ch + '」')
    const o = outline(g, coords)
    const d = o.contours.map(ct => contourPath(ct, s, 0, 0, fmt)).join('')
    glyphs.push({ ch, x, d, w: o.adv * s })
    x += o.adv * s + spacing * size
  }
  const width = glyphs.length ? x - spacing * size : 0
  return { glyphs, width, size }
}

// 单个路径：整行文字合成一条 d，起点 (x, y) 为左端基线。
export function textPath(text, opt = {}) {
  const { glyphs, width } = layout(text, opt)
  const x0 = opt.x || 0, y0 = opt.y || 0
  const d = glyphs.map(g => shift(g.d, x0 + g.x, y0)).join('')
  return { d, width }
}

// 平移路径（路径里只有 M/L/Q/Z 的绝对坐标）。
export function shift(d, dx, dy) {
  return d.replace(/([MLQ])([^MLQZ]+)/g, (_, c, nums) => {
    const v = nums.trim().split(/\s+/).map(Number)
    return c + v.map((n, i) => fmt(n + (i % 2 ? dy : dx))).join(' ')
  })
}
