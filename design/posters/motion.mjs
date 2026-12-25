import { execFileSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

// WebCodecs 先合成原图的增量帧，再在同一设备中逐帧截图。时长随原帧走。
export async function motion(page, file, id) {
  const data = readFileSync(file,'base64')
  const count = await page.evaluate(data => start(data), data)
  const dir = mkdtempSync(join(tmpdir(),'trackferry-'))
  const key = { flow:'d-flow', lyrics:'d-now-dark', library:'d-library' }[id]
  const frames = []
  try {
    for (let i=0; i<count; i++) {
      const ms = await page.evaluate(([key,i]) => paint(key,i), [key,i])
      const path = join(dir,i+'.png')
      await page.screenshot({path})
      frames.push('-d',ms,path)
    }
    const result = join(dir,'output.webp')
    // 流转末尾整片背景会变色，逐帧编码避免沿用上一帧的色块。
    const options = id === 'flow' ? ['-kmax', 1] : []
    for (const q of [id === 'library' ? 54 : 66, 45, 36]) {
      execFileSync('/opt/homebrew/bin/img2webp',
        ['-loop',0,...options,'-lossy','-q',q,'-m',4,...frames,'-o',result], {stdio:'pipe'})
      const buf = readFileSync(result)
      if (buf.length <= 3_000_000) return buf
    }
    throw Error(id+' 动图超过 3 MB')
  } finally {
    rmSync(dir,{recursive:true})
  }
}
