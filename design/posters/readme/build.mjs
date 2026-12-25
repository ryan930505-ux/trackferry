// README 出图入口：node design/posters/readme/build.mjs
//   写出 docs/images/readme/ 下全部图：文字和控件是 SVG，界面局部裁成 WebP。
//   用 xmllint 检查、核对体积，再写回 README.md、docs/README.md、docs/gallery.md 里「readme:名字」标记之间的部分。
//   --svg          只重出 SVG 和文档，WebP 沿用已有的，改文字链接时快一些
//   --out <目录>   图写到别处，不动 README，比较方案时用
import { mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { join, resolve } from 'node:path'
import { images, photos, blocks } from './page.mjs'
import { render } from './shots.mjs'

const ROOT = fileURLToPath(new URL('../../../', import.meta.url))
const LIMIT = { svg: 80 * 1024, webp: 350 * 1024 }, TOTAL = 3 * 1024 * 1024
const has = k => process.argv.includes(k)

async function build(out) {
  mkdirSync(out, { recursive: true })
  const files = images(), jobs = photos()
  if (has('--svg')) for (const k of Object.keys(jobs)) files[k] = readFileSync(join(out, k))
  else Object.assign(files, await render(jobs))
  let total = 0
  for (const [name, data] of Object.entries(files)) {
    const size = Buffer.byteLength(data), max = LIMIT[name.split('.').pop()]
    if (size > max) throw new Error(`${name} 有 ${size} 字节，超过 ${max / 1024} KB`)
    total += size
  }
  if (total > TOTAL) throw new Error(`全部图片 ${total} 字节，超过 3 MB`)
  for (const f of readdirSync(out)) if (/\.(svg|webp)$/.test(f)) rmSync(join(out, f))
  for (const [name, data] of Object.entries(files)) writeFileSync(join(out, name), data)
  execFileSync('xmllint', ['--noout', ...Object.keys(files).filter(f => f.endsWith('.svg')).map(f => join(out, f))], { stdio: 'inherit' })
  console.log(`写出 ${Object.keys(files).length} 张，合计 ${(total / 1024).toFixed(0)} KB → ${out}`)
}

// 标记之间整段替换；标记缺了就报错，免得漏写。
function fill(file, parts) {
  let md = readFileSync(join(ROOT, file), 'utf8')
  for (const [name, body] of Object.entries(parts)) {
    const a = `<!-- readme:${name} -->`, b = `<!-- /readme:${name} -->`
    const i = md.indexOf(a), j = md.indexOf(b)
    if (i < 0 || j < i) throw new Error(`${file} 里没有标记 ${name}`)
    md = md.slice(0, i + a.length) + '\n' + body + '\n' + md.slice(j)
  }
  writeFileSync(join(ROOT, file), md)
}

const k = process.argv.indexOf('--out')
await build(k > 0 ? resolve(process.argv[k + 1]) : join(ROOT, 'docs/images/readme'))
if (k < 0) for (const [file, parts] of Object.entries(blocks())) fill(file, parts)
