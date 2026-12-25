import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readdirSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { motion } from './motion.mjs'

const root = fileURLToPath(new URL('.', import.meta.url))
const { chromium } = createRequire(resolve(root, '../../web/package.json'))('playwright')
const [input, output = resolve(root, '../../docs/images'), ...only] = process.argv.slice(2)
const files = input && existsSync(input) ? readdirSync(input) : []
const shots = Object.fromEntries(files.filter(n => /^(?:[mdatw]-[a-zA-Z0-9_-]+|themes-[1-4])\.png$/.test(n))
  .map(n => [n.slice(0,-4), pathToFileURL(resolve(input,n)).href]))
const jobs = readdirSync(root).filter(n => /^(poster-.+|social|gallery.*)\.html$/.test(n))
  .map(n => [n.slice(0,-5),n])
const omitFrames = new Set(['d-flow-online', 'm-tv', 'm-versions'])
const clientFrames = new Set([
  'a-now', 'a-library', 'a-charts',
  't-home', 't-play', 't-charts',
  'w-now', 'w-library', 'w-stage',
])
for (const key of Object.keys(shots)) {
  if (omitFrames.has(key)) continue
  if (/^[md]-/.test(key) || clientFrames.has(key)) jobs.push(['frame-'+key,'frame-'+key[0]+'.html',key])
}

for (const id of ['flow','lyrics','library']) {
  if (files.includes(id+'.webp')) jobs.push(['motion-'+id,'motion.html',undefined,id])
}

function encode(png,quality) {
  let buf
  for (const q of [quality, 76, 71, 66, 58]) {
    buf = execFileSync('/opt/homebrew/bin/cwebp', ['-quiet','-mt','-q',q,'-m','5','-o','-','--','-'],
      { input: png, maxBuffer: 8_000_000 })
    if (buf.length <= 350000) break
  }
  if (buf.length > 600000) throw Error('单张超过 600 KB')
  return buf
}

mkdirSync(output, { recursive: true })
const browser = await chromium.launch()
const results = new Map()
try {
  const page = await browser.newPage({offline:true})
  for (const [name, template, key, id] of jobs) {
    if (only.length && !only.includes(name)) continue
    await page.goto(pathToFileURL(resolve(root,template)).href)
    const [width,height] = (await page.locator('main').getAttribute('data-size')).split('x').map(Number)
    await page.setViewportSize({width,height})
    await page.addStyleTag({path:resolve(root,'style.css')})
    for (const file of ['sea.js','print.js','stage.js']) await page.addScriptTag({path:resolve(root,file)})
    const missing = await page.evaluate(args => stage(args), {shots,key})
    const quality = name === 'poster-hero' ? 90 : key ? 80 : 82
    const buf = id ? await motion(page, resolve(input,id+'.webp'), id)
                   : encode(await page.screenshot(),quality)
    console.log(name, Math.ceil(buf.length/1000)+' KB', missing.length ? '占位 '+missing.join(' ') : '')
    results.set(name,buf)
  }
} finally { await browser.close() }
const bytes = [...results.values()].reduce((sum,b) => sum+b.length,0)
console.log(results.size+' 张，共 '+bytes+' 字节')
if (!results.size) throw Error('没有匹配的模板或单图')
if (bytes > 8_000_000) throw Error('本次输出超过 8 MB')
for (const [name,buf] of results) writeFileSync(resolve(output,name+'.webp'),buf)
