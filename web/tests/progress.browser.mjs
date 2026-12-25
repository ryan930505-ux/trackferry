// 此刻页进度条全场景回归测试：只用本机假服务造出原文件、转码慢首包、在线、Subsonic 分块/无 Range 流，
// 以及本机、音箱、电视三种输出在加载中、播放中、暂停、恢复队列未播、加载失败、纯听恢复、总时长未知等状态下的拖动与点击区。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';
import { makeMp3, NAS } from './nas.mjs';

const DIST = process.env.FLOW_DIST ?? fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const COVER = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#2c5662"/></svg>';

const MP3_30S = makeMp3(30);
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.jpg': 'image/jpeg',
  '.woff2': 'font/woff2',
  '.json': 'application/json',
};

const state = {
  experience: 'home_control', // home_control | local_player
  speaker: null, // { phase, seek, duration_ms }
  tv: null, // { phase, seekable, duration_ms }
  audioMode: 'range_ok', // range_ok | no_range_cl | chunked_no_range
  audioDelayMs: 0,
  failTrack: '', // 指定 track 参数返回 502，诊断请求（Range: bytes=0-1）走 failDiagDelayMs
  failDiagDelayMs: 350,
  failHits: 0,
  sessionDelayMs: 0,
  nas: new NAS(),
  lastSeek: null,
  lyrics: null,
};

function createFakeServer() {
  const sockets = new Set();
  const srv = http.createServer((req, res) => {
    const u = new URL(req.url, 'http://127.0.0.1');
    const p = u.pathname;
    if (p === '/api/live') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'close' });
      const now = Date.now();
      const flows = [];
      if (state.speaker) {
        const { phase, seek, duration_ms } = state.speaker;
        flows.push({
          id: 1, kind: 'push', device_id: 'spk1', device: '客厅小爱', said: '', seen_ms: now - 25000, updated_ms: now, done: false,
          route: { preview: false, decision: 'local', source: 'library', ms: 10, layers: [], track_id: 1, title: '夜渡潮声', artist: '林渡舟', duration_ms },
          run: { id: 10, device_id: 'spk1', device_name: '客厅小爱', kind: 'push', source: 'library', started_ms: now - 25000, outcome: 'confirmed', song: { track_id: 1, title: '夜渡潮声', artist: '林渡舟', duration_ms }, steps: [] },
          player: { status: phase === 'playing' ? 1 : 2, position: 15000, duration: duration_ms, volume: 40, ours: true, elapsed: 15000, phase, seek, at_ms: now },
        });
      }
      res.write(`event: hello\ndata: ${JSON.stringify({ now_ms: now, flows, pulses: {} })}\n\n`);
      return;
    }
    if (p === '/api/here/audio') {
      const track = u.searchParams.get('track') ?? '';
      if (state.failTrack && track === state.failTrack) {
        state.failHits++;
        const isDiag = req.headers.range === 'bytes=0-1';
        const replyFail = () => {
          if (res.destroyed) return;
          res.writeHead(502, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ message: '上游取址超时' }));
        };
        if (isDiag && state.failDiagDelayMs > 0) {
          const t = setTimeout(replyFail, state.failDiagDelayMs);
          res.on('close', () => clearTimeout(t));
        } else {
          replyFail();
        }
        return;
      }
      const send = () => {
        if (res.destroyed) return;
        res.setHeader('Content-Type', 'audio/mpeg');
        if (state.audioMode === 'range_ok') {
          res.setHeader('Accept-Ranges', 'bytes');
          const rng = req.headers.range;
          if (rng && rng.startsWith('bytes=')) {
            const [s, e] = rng.slice(6).split('-');
            const start = parseInt(s, 10) || 0;
            const end = e ? Math.min(MP3_30S.length - 1, parseInt(e, 10)) : MP3_30S.length - 1;
            res.setHeader('Content-Range', `bytes ${start}-${end}/${MP3_30S.length}`);
            res.setHeader('Content-Length', String(end - start + 1));
            res.writeHead(206);
            res.end(MP3_30S.subarray(start, end + 1));
            return;
          }
          res.setHeader('Content-Length', String(MP3_30S.length));
          res.writeHead(200);
          res.end(MP3_30S);
          return;
        }
        if (state.audioMode === 'no_range_cl') {
          res.setHeader('Content-Length', String(MP3_30S.length));
          res.writeHead(200);
          res.end(MP3_30S);
          return;
        }
        res.writeHead(200, { 'Transfer-Encoding': 'chunked' });
        const cut = Math.min(65536, MP3_30S.length);
        res.write(MP3_30S.subarray(0, cut));
        const chunkTimer = setTimeout(() => {
          if (!res.destroyed) res.end(MP3_30S.subarray(cut));
        }, 25);
        res.on('close', () => clearTimeout(chunkTimer));
      };
      if (state.audioDelayMs > 0) {
        const timer = setTimeout(send, state.audioDelayMs);
        res.on('close', () => clearTimeout(timer));
      } else {
        send();
      }
      return;
    }
    if (/^\/api\/.*(cover|art)/.test(p)) {
      res.writeHead(200, { 'Content-Type': 'image/svg+xml' });
      res.end(COVER);
      return;
    }
    if (p.startsWith('/api/')) {
      let body = '';
      req.on('data', (c) => (body += c));
      req.on('end', () => {
        const json = (obj, code = 200) => {
          if (res.destroyed) return;
          res.writeHead(code, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify(obj));
        };
        const now = Date.now();
        if (p === '/api/session') {
          return json({
            authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'fake',
            experience: { mode: state.experience, policy: 'switchable', can_change_mode: true },
            can: { settings: true, alarm_devices: '*', manage_lists: 'all' },
            build: { version: 'test', commit: 'test' },
          });
        }
        if (p.startsWith('/api/client/v1/play-sessions')) {
          const reply = () => { const r = state.nas.http(req.method, p + u.search, body ? JSON.parse(body) : undefined); json(r.json, r.status); };
          if (state.sessionDelayMs > 0) {
            const t = setTimeout(reply, state.sessionDelayMs);
            res.on('close', () => clearTimeout(t));
          } else {
            reply();
          }
          return;
        }
        if (p === '/api/brand') return json({ preset: 'koi' });
        if (p === '/api/xiaomi') return json({ account: { linked: true, relink_required: false } });
        if (p === '/api/devices') {
          return json({
            devices: [{ device_id: 'spk1', name: '客厅小爱', alias: '客厅小爱', model: 'lx06', hardware: 'LX06', presence: 'online', mode: 'takeover', in_account: true, takeover_allowed: true }],
            takeover_supported: true,
          });
        }
        if (p === '/api/observer') return json({ paused: '', devices: [] });
        if (p === '/api/commands') return json({ commands: [] });
        if (p === '/api/takeover/runs') {
          if (state.speaker) {
            return json({
              runs: [{
                id: 10, device_id: 'spk1', device_name: '客厅小爱', kind: 'push', source: 'library',
                started_ms: now - 25000, outcome: 'confirmed',
                song: { track_id: 1, title: '夜渡潮声', artist: '林渡舟', duration_ms: state.speaker.duration_ms }, steps: [],
              }],
            });
          }
          return json({ runs: [] });
        }
        if (p === '/api/sources') return json({ sources: [] });
        if (p === '/api/network') return json({ current_route: 'home', has_both: false });
        if (p === '/api/tv/outputs') {
          if (state.tv) {
            return json({
              now_ms: now,
              devices: [{
                id: 'tv1', name: '客厅电视', online: true,
                playback: {
                  revision: 'r1', entry: 'e1', count: 1, index: 0, mode: 'loop',
                  phase: state.tv.phase, position_ms: 15000, duration_ms: state.tv.duration_ms,
                  at_ms: now, seekable: state.tv.seekable, volume: 50,
                  current: { id: 1, title: '夜渡潮声', artist: '林渡舟' },
                },
              }],
            });
          }
          return json({ now_ms: now, devices: [] });
        }
        if (p === '/api/tv/outputs/tv1/snapshot') {
          const dur = state.tv?.duration_ms ?? 0;
          return json({ playback: { revision: 'r1', entry: 'e1', count: 1, index: 0 }, items: [{ id: 1, title: '夜渡潮声', artist: '林渡舟', duration_ms: dur }] });
        }
        if (p === '/api/tv/outputs/tv1/commands' && req.method === 'POST') {
          state.lastSeek = { target: 'tv', body: JSON.parse(body || '{}') };
          return json({ id: 'cmd1' });
        }
        if (p === '/api/tv/outputs/tv1/commands/cmd1') return json({ state: 'done' });
        if (p === '/api/devices/spk1/control' && req.method === 'POST') {
          state.lastSeek = { target: 'speaker', body: JSON.parse(body || '{}') };
          return json({ ok: true });
        }
        if (p === '/api/devices/spk1/controls') return json({ state: 'playing', volume: 40, mode: 'loop' });
        if (p.includes('/lyrics')) {
          return json({ lyrics: state.lyrics ?? '[00:02.00]第一句歌词\n[00:10.00]第二句歌词\n[00:20.00]第三句歌词', offset_ms: 0 });
        }
        if (p.includes('/comments')) return json({ on: false, items: [] });
        if (p === '/api/playlists') return json({ playlists: [] });
        if (p === '/api/favorites') return json({ items: [] });
        return json({});
      });
      return;
    }
    const file = path.join(DIST, p === '/' ? 'index.html' : p);
    if (fs.existsSync(file) && fs.statSync(file).isFile()) {
      res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] || 'application/octet-stream' });
      fs.createReadStream(file).pipe(res);
    } else {
      res.writeHead(404);
      res.end();
    }
  });
  srv.on('connection', (sock) => {
    sockets.add(sock);
    sock.on('close', () => sockets.delete(sock));
  });
  return {
    srv,
    close: () => {
      for (const s of sockets) s.destroy();
      srv.close();
    },
  };
}

// 等入场动画结束并把页面滚回顶部，避免高负载时 Playwright 点击触发滚动把进度条顶到顶栏下面。
async function waitStable(page) {
  await page.evaluate(async () => {
    const running = document.getAnimations().filter((a) => {
      if (a.playState !== 'running') return false;
      const timing = a.effect?.getComputedTiming?.();
      return timing && Number.isFinite(timing.iterations);
    });
    await Promise.allSettled(running.map((a) => a.finished));
    window.scrollTo(0, 0);
    await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)));
  });
}

// 用旧版存在浏览器里的列表开头，顺带走一遍搬到服务端。
async function seedHereQueue(page, { song, songs, i = 0, at = 0, drift = false, theme = 'dark' }) {
  const list = songs ?? [song];
  state.nas = new NAS();
  state.nas.names = Object.fromEntries(list.map((x) => [x.track_id ?? x.online, { title: x.title, artist: x.artist, duration_ms: x.duration_ms }]));
  await page.addInitScript(({ songs: items, i: idx, at: pos, drift: dr, theme: t }) => {
    localStorage.setItem('trackferry.play-output', 'here');
    localStorage.setItem('trackferry.speaker', 'here');
    localStorage.setItem('tf-theme-mode', t);
    localStorage.setItem('tf-theme-dark', 'night');
    localStorage.setItem('tf-theme-light', 'mist');
    localStorage.setItem('trackferry.here', JSON.stringify({
      owner: 'fake:1',
      songs: items,
      i: idx,
      list: '',
      drift: dr,
      mode: 'loop',
      volume: 100,
      at: pos,
    }));
  }, { songs: list, i, at, drift, theme });
}

async function dragBar(page, fromFrac, toFrac, dy = 0) {
  await page.evaluate(() => window.scrollTo(0, 0));
  const box = await page.locator('.swim > div').boundingBox();
  assert.ok(box && box.width > 20, '进度条应有有效宽度');
  const y = box.y + box.height / 2 + dy;
  await page.mouse.move(box.x + box.width * fromFrac, y);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * toFrac, y, { steps: 4 });
  await page.mouse.up();
}

const { srv, close: closeServer } = createFakeServer();
await new Promise((r) => srv.listen(0, '127.0.0.1', r));
const base = `http://127.0.0.1:${srv.address().port}`;
const browser = await launchBrowser();

try {
  // 1. 本机：恢复队列未播可拖且不自动开播、1564×846 ±12px 命中区、点击即获焦点且无焦点框并响应方向键 +5s、上一首 4 秒规则
  {
    state.experience = 'home_control';
    state.speaker = null;
    state.tv = null;
    state.audioMode = 'range_ok';
    state.audioDelayMs = 0;
    state.failTrack = '';
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await seedHereQueue(page, {
      songs: [
        { key: 't0', n: 0, track_id: 10, title: '前一首', artist: '林渡舟', duration_ms: 30000 },
        { key: 't1', n: 1, track_id: 1, title: '夜渡潮声', artist: '林渡舟', duration_ms: 30000 },
      ],
      i: 1,
      at: 4000,
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.sheet-words', { timeout: 6000 });
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(page);
    const hitOk = await page.evaluate(() => {
      const bar = document.querySelector('.swim > div');
      const r = bar.getBoundingClientRect();
      return [-12, -8, 0, 8, 12].every((dy) => {
        const el = document.elementFromPoint(r.left + r.width * 0.5, r.top + r.height / 2 + dy);
        return el === bar || bar.contains(el);
      });
    });
    assert.equal(hitOk, true, '1564×846 恢复队列未播放时中心 ±12px 应命中进度条');
    await dragBar(page, 0.2, 0.5, 8);
    await page.waitForTimeout(150);
    const leftText = await page.locator('.swim > span').first().innerText();
    assert.match(leftText, /^0:1[456]$/, `未点播放拖动后时间应更新到约 0:15，实得 ${leftText}`);
    assert.equal(await page.evaluate(() => document.querySelector('audio')?.paused ?? true), true, '未点播放拖动不应自动开播');
    // 点播放后应从 15s 起播
    await page.locator('.ctl-main').click();
    await page.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.paused && !a.seeking && a.currentTime >= 13 && a.currentTime <= 18;
    }, null, { timeout: 6000 });
    // 播放中再拖到约 0:22
    await dragBar(page, 0.5, 0.75, -8);
    await page.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.seeking && a.currentTime >= 20;
    }, null, { timeout: 5000 });
    // 上一首 4 秒规则：当前 >4s 点上一首回到开头不切歌；随后 <4s 再点上一首切回「前一首」
    await page.locator('button[title="上一首"]').click();
    await page.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && a.currentTime < 3 && document.querySelector('.words h1')?.textContent === '夜渡潮声';
    }, null, { timeout: 5000 });
    await page.locator('button[title="上一首"]').click();
    await page.waitForFunction(() => document.querySelector('.words h1')?.textContent === '前一首', null, { timeout: 5000 });
    await page.waitForFunction(() => (document.querySelector('audio')?.readyState ?? 0) >= 3, null, { timeout: 5000 });
    // 暂停后鼠标单击进度条（不手动 focus），验证获得焦点、无 :focus-visible 框、且按方向键前进 5 秒
    await page.locator('.ctl-main').click();
    await page.waitForFunction(() => document.querySelector('audio')?.paused === true, null, { timeout: 3000 });
    await waitStable(page);
    const barBox = await page.locator('.swim > div').boundingBox();
    await page.mouse.click(barBox.x + barBox.width * 0.27, barBox.y + barBox.height / 2);
    await page.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.seeking && a.currentTime >= 6 && a.currentTime <= 10;
    }, null, { timeout: 5000 });
    const focusInfo = await page.evaluate(() => {
      const bar = document.querySelector('.swim > div');
      return { focused: document.activeElement === bar, focusVisible: bar.matches(':focus-visible') };
    });
    assert.equal(focusInfo.focused, true, '鼠标点击进度条后应自动获得焦点');
    assert.equal(focusInfo.focusVisible, false, '鼠标点击进度条不应出现 :focus-visible 焦点框');
    await page.keyboard.press('ArrowRight');
    await page.waitForFunction(() => {
      const t = document.querySelector('audio')?.currentTime ?? 0;
      return t >= 11 && t <= 15;
    }, null, { timeout: 5000 });
    await ctx.close();
  }

  // 2. 本机：慢首包/转码加载中（resuming is-waiting）允许先拖，加载好后跳到该位置；不拖时仍保持恢复位置逻辑
  {
    state.audioMode = 'range_ok';
    state.audioDelayMs = 900;
    state.failTrack = '';
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await seedHereQueue(page, {
      song: { key: 't2', n: 0, track_id: 2, title: '转码曲目', artist: '林渡舟', duration_ms: 30000 },
      at: 6000,
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(page);
    await page.locator('.ctl-main').click();
    await page.waitForSelector('.swim.resuming.is-waiting.can', { timeout: 3000 });
    await dragBar(page, 0.2, 0.65, 0);
    await page.waitForSelector('.swim-preview em', { timeout: 2000 });
    const previewText = await page.locator('.swim-preview em').innerText();
    assert.match(previewText, /跳到 0:1[89]|跳到 0:20/, `加载中拖动应显示目标提示，实得 ${previewText}`);
    await page.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.paused && !a.seeking && a.currentTime >= 17 && a.currentTime <= 23;
    }, null, { timeout: 6000 });
    await ctx.close();

    // 不拖时仍恢复上次位置（at = 12000）
    const ctxResume = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pageResume = await ctxResume.newPage();
    await seedHereQueue(pageResume, {
      song: { key: 't2r', n: 0, track_id: 2, title: '恢复曲目', artist: '林渡舟', duration_ms: 30000 },
      at: 12000,
    });
    await pageResume.goto(`${base}/#/home`);
    await pageResume.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pageResume);
    await pageResume.locator('.ctl-main').click();
    await pageResume.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.paused && !a.seeking && a.currentTime >= 11 && a.currentTime <= 15;
    }, null, { timeout: 6000 });
    await ctxResume.close();
  }

  // 3. 本机：在线歌、Subsonic 分块流（无 CL 无 Range）、无 Range 有 CL（切入只读 .locked 不跳回 0）、总时长未知
  {
    state.audioDelayMs = 0;
    state.failTrack = '';
    // 3a. 在线歌 (206 Range)
    state.audioMode = 'range_ok';
    const ctxOnline = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pOnline = await ctxOnline.newPage();
    await seedHereQueue(pOnline, {
      song: { key: 'netease:1', n: 0, online: 'netease:1', source: 'netease', title: '在线曲', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
      theme: 'light',
    });
    await pOnline.goto(`${base}/#/home`);
    await pOnline.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pOnline);
    await pOnline.locator('.ctl-main').click();
    await pOnline.waitForFunction(() => (document.querySelector('audio')?.readyState ?? 0) >= 3, null, { timeout: 5000 });
    await dragBar(pOnline, 0.1, 0.5);
    await pOnline.waitForFunction(() => (document.querySelector('audio')?.currentTime ?? 0) >= 13, null, { timeout: 5000 });
    await ctxOnline.close();

    // 3b. Subsonic 分块流（200 无 Content-Length 无 Accept-Ranges，元数据已知总时长）
    state.audioMode = 'chunked_no_range';
    const ctxSub = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pSub = await ctxSub.newPage();
    await seedHereQueue(pSub, {
      song: { key: 't3', n: 0, track_id: 3, title: '分块曲', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
    });
    await pSub.goto(`${base}/#/home`);
    await pSub.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pSub);
    await pSub.locator('.ctl-main').click();
    await pSub.waitForFunction(() => (document.querySelector('audio')?.readyState ?? 0) >= 3, null, { timeout: 5000 });
    await pSub.waitForTimeout(150);
    await dragBar(pSub, 0.1, 0.5);
    await pSub.waitForFunction(() => (document.querySelector('audio')?.currentTime ?? 0) >= 13, null, { timeout: 5000 });
    await ctxSub.close();

    // 3c. 无 Range 有 Content-Length（Chromium 报 seekable=[[0,0]]）：进入 .locked 只读态，不跳回 0:00，点击弹出原因
    state.audioMode = 'no_range_cl';
    const ctxNoRange = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pNoRange = await ctxNoRange.newPage();
    await seedHereQueue(pNoRange, {
      song: { key: 't4', n: 0, track_id: 4, title: '只读流', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
    });
    await pNoRange.goto(`${base}/#/home`);
    await pNoRange.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pNoRange);
    await pNoRange.locator('.ctl-main').click();
    await pNoRange.waitForSelector('.swim.locked', { timeout: 6000 });
    assert.equal(await pNoRange.locator('.swim.can').count(), 0, '零宽 seekable 流不应标为 .can');
    await pNoRange.waitForTimeout(300);
    const beforeClick = await pNoRange.evaluate(() => document.querySelector('audio')?.currentTime ?? 0);
    await dragBar(pNoRange, 0.2, 0.6);
    await pNoRange.waitForSelector('.swim-hint em', { timeout: 2000 });
    const afterClick = await pNoRange.evaluate(() => document.querySelector('audio')?.currentTime ?? 0);
    assert.ok(afterClick >= beforeClick - 0.1, `不可定位流点击不应跳回 0:00（${beforeClick} -> ${afterClick}）`);
    await ctxNoRange.close();

    // 3d. 总时长未知（duration_ms=0 + 分块流 duration=Infinity）
    state.audioMode = 'chunked_no_range';
    const ctxNoDur = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pNoDur = await ctxNoDur.newPage();
    await seedHereQueue(pNoDur, {
      song: { key: 't5', n: 0, track_id: 5, title: '未知时长', artist: '林渡舟', duration_ms: 0 },
      at: 0,
    });
    await pNoDur.goto(`${base}/#/home`);
    await pNoDur.waitForSelector('.swim', { timeout: 6000 });
    await waitStable(pNoDur);
    assert.equal(await pNoDur.locator('.swim.can').count(), 0, '总时长未知时不能拖');
    assert.equal(await pNoDur.evaluate(() => getComputedStyle(document.querySelector('.swim > div')).visibility), 'hidden');
    await ctxNoDur.close();
  }

  // 4. 音箱输出：可定位（播放/暂停/resuming）、不可定位（.locked + 点击提示）、总时长未知
  for (const [label, cfg, expectCan, expectLocked] of [
    ['speaker-playing', { phase: 'playing', seek: true, duration_ms: 180000 }, true, false],
    ['speaker-paused', { phase: 'paused', seek: true, duration_ms: 180000 }, true, false],
    ['speaker-resuming', { phase: 'resuming', seek: true, duration_ms: 180000 }, true, false],
    ['speaker-unseekable', { phase: 'playing', seek: false, duration_ms: 180000 }, false, true],
    ['speaker-nodur', { phase: 'playing', seek: false, duration_ms: 0 }, false, false],
  ]) {
    state.speaker = cfg;
    state.tv = null;
    state.lastSeek = null;
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await page.addInitScript(() => {
      localStorage.setItem('trackferry.play-output', 'spk1');
      localStorage.setItem('trackferry.speaker', 'spk1');
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.swim', { state: 'attached', timeout: 6000 });
    await waitStable(page);
    await page.waitForTimeout(150);
    assert.equal(await page.locator('.swim.can').count() > 0, expectCan, `${label}: can`);
    assert.equal(await page.locator('.swim.locked').count() > 0, expectLocked, `${label}: locked`);
    if (expectCan) {
      await dragBar(page, 0.2, 0.65, 8);
      await page.waitForTimeout(150);
      assert.equal(state.lastSeek?.target, 'speaker', `${label}: 应发出音箱 seek`);
      assert.equal(state.lastSeek?.body?.action, 'seek');
    } else if (expectLocked) {
      await dragBar(page, 0.2, 0.65, 8);
      await page.waitForSelector('.swim-hint em', { timeout: 2000 });
      assert.equal(state.lastSeek, null, `${label}: 不可定位音箱不应发 seek`);
    }
    await ctx.close();
  }

  // 5. 电视输出：可定位（播放/暂停）、缓冲中（is-waiting 且不误发）、不可定位（.locked + 提示）、总时长未知
  for (const [label, cfg, expectCan, expectLocked] of [
    ['tv-playing', { phase: 'playing', seekable: true, duration_ms: 180000 }, true, false],
    ['tv-paused', { phase: 'paused', seekable: true, duration_ms: 180000 }, true, false],
    ['tv-buffering', { phase: 'buffering', seekable: false, duration_ms: 180000 }, false, false],
    ['tv-unseekable', { phase: 'playing', seekable: false, duration_ms: 180000 }, false, true],
    ['tv-nodur', { phase: 'playing', seekable: true, duration_ms: 0 }, false, false],
  ]) {
    state.speaker = null;
    state.tv = cfg;
    state.lastSeek = null;
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await page.addInitScript(() => {
      localStorage.setItem('trackferry.play-output', 'tv:tv1');
      localStorage.setItem('trackferry.speaker', 'tv:tv1');
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.swim', { state: 'attached', timeout: 6000 });
    await waitStable(page);
    await page.waitForTimeout(150);
    assert.equal(await page.locator('.swim.can').count() > 0, expectCan, `${label}: can`);
    assert.equal(await page.locator('.swim.locked').count() > 0, expectLocked, `${label}: locked`);
    if (expectCan) {
      await dragBar(page, 0.2, 0.7, -8);
      await page.waitForTimeout(150);
      assert.equal(state.lastSeek?.target, 'tv', `${label}: 应发出电视 seek`);
      assert.equal(state.lastSeek?.body?.action, 'seek');
    } else if (expectLocked) {
      await dragBar(page, 0.2, 0.7, 0);
      await page.waitForSelector('.swim-hint em', { timeout: 2000 });
      assert.equal(state.lastSeek, null, `${label}: 不可定位电视不应发 seek`);
    }
    await ctx.close();
  }

  // 6. 多视口（1564×846 普通与放大歌词、1920×1080 全屏宽度、390×844 手机触摸）+ 真实深浅主题切换断言 + 不挡歌词与按钮
  state.speaker = { phase: 'playing', seek: true, duration_ms: 180000 };
  state.tv = null;
  for (const vp of [
    { width: 1564, height: 846, theme: 'dark', wide: false, touch: false },
    { width: 1564, height: 846, theme: 'light', wide: true, touch: false },
    { width: 1920, height: 1080, theme: 'dark', wide: false, touch: false },
    { width: 390, height: 844, theme: 'light', wide: false, touch: true },
  ]) {
    state.lastSeek = null;
    // 故意把浏览器系统配色设为与目标主题相反，确认 tf-theme-mode 真正生效。
    const ctx = await browser.newContext({
      viewport: { width: vp.width, height: vp.height },
      colorScheme: vp.theme === 'dark' ? 'light' : 'dark',
      hasTouch: vp.touch,
      serviceWorkers: 'block',
    });
    const page = await ctx.newPage();
    await page.addInitScript((theme) => {
      localStorage.setItem('trackferry.play-output', 'spk1');
      localStorage.setItem('trackferry.speaker', 'spk1');
      localStorage.setItem('tf-theme-mode', theme);
      localStorage.setItem('tf-theme-dark', 'night');
      localStorage.setItem('tf-theme-light', 'mist');
    }, vp.theme);
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.sheet-words', { timeout: 6000 });
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(page);
    const appliedTheme = await page.evaluate(() => ({
      theme: document.documentElement.dataset.theme,
      preset: document.documentElement.dataset.preset,
    }));
    assert.deepEqual(
      appliedTheme,
      { theme: vp.theme, preset: vp.theme === 'light' ? 'mist' : 'night' },
      `${vp.width}×${vp.height} 主题应真正切到 ${vp.theme}，实得 ${JSON.stringify(appliedTheme)}`,
    );
    if (vp.wide) {
      await page.locator('.expand').click();
      await page.waitForSelector('.player-wide', { timeout: 3000 });
      await waitStable(page);
    }
    const geometry = await page.evaluate(() => {
      const bar = document.querySelector('.swim > div');
      const r = bar.getBoundingClientRect();
      const hitCenter = [-12, -8, 0, 8, 12].every((dy) => {
        const el = document.elementFromPoint(r.left + r.width * 0.5, r.top + r.height / 2 + dy);
        return el === bar || bar.contains(el);
      });
      const lyricButtonsClear = [...document.querySelectorAll('.lyric-open')].every((btn) => {
        const br = btn.getBoundingClientRect();
        const mid = document.elementFromPoint(br.left + br.width / 2, br.top + br.height / 2);
        const bot = document.elementFromPoint(br.left + br.width / 2, br.bottom - 2);
        return (mid === btn || btn.contains(mid)) && (bot === btn || btn.contains(bot));
      });
      const playBtn = document.querySelector('.ctl-main');
      const pr = playBtn.getBoundingClientRect();
      const playTop = document.elementFromPoint(pr.left + pr.width / 2, pr.top + 2);
      const playClear = playTop === playBtn || playBtn.contains(playTop);
      return { hitCenter, lyricButtonsClear, playClear };
    });
    assert.deepEqual(geometry, { hitCenter: true, lyricButtonsClear: true, playClear: true },
      `${vp.width}×${vp.height} wide=${vp.wide} theme=${vp.theme} 命中区与按钮隔离异常: ${JSON.stringify(geometry)}`);
    if (vp.touch) {
      const r = await page.locator('.swim > div').boundingBox();
      const cdp = await ctx.newCDPSession(page);
      const y = r.y + r.height / 2 + 8;
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: r.x + r.width * 0.2, y }] });
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: r.x + r.width * 0.65, y }] });
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
      await page.waitForTimeout(150);
      assert.equal(state.lastSeek?.body?.action, 'seek', '手机触摸偏 8px 拖动应成功定位');
    } else {
      await dragBar(page, 0.2, 0.65, 8);
      await page.waitForTimeout(150);
      assert.equal(state.lastSeek?.body?.action, 'seek', `${vp.width}×${vp.height} 鼠标偏 8px 拖动应成功定位`);
    }
    await ctx.close();
  }

  // 7. 加载失败诊断期间拖动不能卡死，也不能打断 broken()：必须正常报错并自动切下一首
  {
    state.experience = 'home_control';
    state.speaker = null;
    state.tv = null;
    state.audioMode = 'range_ok';
    state.audioDelayMs = 0;
    state.failTrack = '91';
    state.failDiagDelayMs = 400;
    state.failHits = 0;
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await seedHereQueue(page, {
      songs: [
        { key: 't91', n: 0, track_id: 91, title: '坏曲目', artist: '林渡舟', duration_ms: 30000 },
        { key: 't92', n: 1, track_id: 92, title: '备选曲', artist: '林渡舟', duration_ms: 30000 },
      ],
      i: 0,
      at: 0,
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(page);
    await page.locator('.ctl-main').click();
    await page.waitForFunction(() => document.querySelector('.swim.is-waiting') !== null, null, { timeout: 3000 });
    await page.waitForTimeout(180);
    assert.ok(state.failHits >= 2, `broken() 应正在向服务端诊断失败原因，hits=${state.failHits}`);
    await dragBar(page, 0.2, 0.6);
    await page.waitForFunction(() => {
      const h1 = document.querySelector('.words h1')?.textContent;
      const a = document.querySelector('audio');
      return h1 === '备选曲' && a && !a.paused && a.readyState >= 3;
    }, null, { timeout: 5000 });
    const toast = await page.locator('.here-said, [role="status"], [role="alert"]').allInnerTexts();
    assert.ok(toast.some((t) => t.includes('上游取址超时')), `加载失败诊断后应提示原因，实得 ${JSON.stringify(toast)}`);
    await ctx.close();
    state.failTrack = '';
  }

  // 8. 纯听模式恢复队列后拖动、不播放直接刷新，位置必须持久化
  {
    state.experience = 'local_player';
    state.speaker = null;
    state.tv = null;
    state.audioMode = 'range_ok';
    state.audioDelayMs = 0;
    state.nas = new NAS();
    state.nas.names = { 1: { title: '纯听恢复曲', artist: '林渡舟', duration_ms: 30000 } };
    const ctx = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await page.goto(`${base}/#/home`);
    await page.evaluate(async () => {
      const db = await new Promise((resolve, reject) => {
        const req = indexedDB.open('trackferry-listen', 1);
        req.onupgradeneeded = () => req.result.createObjectStore('player');
        req.onsuccess = () => resolve(req.result);
        req.onerror = () => reject(req.error);
      });
      const scope = 'fake:1';
      const songs = [{ key: 't1', n: 0, track_id: 1, title: '纯听恢复曲', artist: '林渡舟', duration_ms: 30000 }];
      const tx = db.transaction('player', 'readwrite');
      const st = tx.objectStore('player');
      st.put({ revision: 'rev1', songs }, `${scope}/queue`);
      st.put({ schema: 1, revision: 'rev1', owner: 'old-tab', i: 0, at: 4000, list: '', drift: false, mode: 'loop', volume: 100, current: 't1' }, scope);
      await new Promise((r, j) => { tx.oncomplete = r; tx.onerror = () => j(tx.error); });
      db.close();
    });
    await page.reload();
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(page);
    assert.equal(await page.locator('.swim > span').first().innerText(), '0:04');
    await dragBar(page, 0.2, 0.5);
    await page.waitForTimeout(300);
    assert.match(await page.locator('.swim > span').first().innerText(), /^0:1[456]$/);
    assert.ok(Math.abs(state.nas.now.position - 15000) < 1500, `旧列表应已搬到服务端，位置也报过：${state.nas.now.position}`);
    await page.reload();
    await page.waitForSelector('.swim.can', { timeout: 6000 });
    const afterReload = await page.locator('.swim > span').first().innerText();
    assert.match(afterReload, /^0:1[456]$/, `纯听模式未播拖动后刷新位置丢失，实得 ${afterReload}`);
    await ctx.close();
    state.experience = 'home_control';
  }

  // 9. 加载中拖动不打断单曲后面接随机歌；同时暂停、切歌、停止都能正确作废旧拖动目标
  {
    state.experience = 'home_control';
    state.speaker = null;
    state.tv = null;
    state.audioMode = 'range_ok';
    state.audioDelayMs = 900;
    state.sessionDelayMs = 450;

    // 9a. 单曲刚开播加载中拖动，随机补歌不被打断
    const ctxDrift = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pDrift = await ctxDrift.newPage();
    await seedHereQueue(pDrift, {
      song: { key: 't1', n: 0, track_id: 1, title: '单曲', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
      drift: true,
    });
    await pDrift.goto(`${base}/#/home`);
    await pDrift.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pDrift);
    await pDrift.locator('.ctl-main').click();
    await pDrift.waitForSelector('.swim.resuming.is-waiting.can', { timeout: 3000 });
    await pDrift.waitForTimeout(100);
    await dragBar(pDrift, 0.2, 0.6);
    await pDrift.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && !a.paused && !a.seeking && a.currentTime >= 16;
    }, null, { timeout: 6000 });
    await pDrift.waitForFunction(() => document.querySelector('.ctl-list small')?.textContent?.trim() === '10', null, { timeout: 4000 });
    const listBadge = await pDrift.evaluate(() => document.querySelector('.ctl-list small')?.textContent?.trim() ?? '');
    assert.equal(listBadge, '10', `加载中拖动不应打断接上随机歌，列表数实得 ${JSON.stringify(listBadge || '1')}`);
    await ctxDrift.close();

    // 9b. 加载中拖动后点暂停：不出声，停在拖到的地方，再播从那里起
    state.sessionDelayMs = 0;
    const ctxPause = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pPause = await ctxPause.newPage();
    await seedHereQueue(pPause, {
      song: { key: 't1', n: 0, track_id: 1, title: '暂停取消曲', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
    });
    await pPause.goto(`${base}/#/home`);
    await pPause.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pPause);
    await pPause.locator('.ctl-main').click();
    await pPause.waitForSelector('.swim.resuming.is-waiting.can', { timeout: 3000 });
    await dragBar(pPause, 0.2, 0.65);
    await pPause.waitForSelector('.swim-preview em', { timeout: 2000 });
    await pPause.locator('.ctl-main').click();
    await pPause.waitForFunction(() => {
      const a = document.querySelector('audio');
      return a && a.readyState >= 3 && !a.seeking && a.currentTime > 0;
    }, null, { timeout: 6000 });
    await pPause.waitForTimeout(200);
    const pauseSt = await pPause.evaluate(() => ({
      cls: document.querySelector('.swim')?.className ?? '',
      preview: !!document.querySelector('.swim-preview'),
      ct: document.querySelector('audio')?.currentTime ?? 0,
      paused: document.querySelector('audio')?.paused,
    }));
    assert.equal(pauseSt.preview, false, `暂停后应清掉旧拖动预览: ${JSON.stringify(pauseSt)}`);
    assert.match(pauseSt.cls, /\bpaused\b/, `暂停后应为 paused: ${JSON.stringify(pauseSt)}`);
    assert.equal(pauseSt.paused, true, `暂停后不应自己出声: ${JSON.stringify(pauseSt)}`);
    assert.ok(Math.abs(pauseSt.ct - 19.5) < 1, `暂停后应停在拖到的地方，ct=${pauseSt.ct}`);
    await pPause.locator('.ctl-main').click();
    await pPause.waitForFunction((from) => {
      const a = document.querySelector('audio');
      return a && !a.paused && a.currentTime > from + 0.2 && a.currentTime < from + 3;
    }, pauseSt.ct, { timeout: 5000 });
    await ctxPause.close();

    // 9c. 加载中拖动后切到下一首，新歌从头播放不沿用上一首拖动目标
    const ctxSwitch = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pSwitch = await ctxSwitch.newPage();
    await seedHereQueue(pSwitch, {
      songs: [
        { key: 't1', n: 0, track_id: 1, title: '第一首', artist: '林渡舟', duration_ms: 30000 },
        { key: 't2', n: 1, track_id: 2, title: '第二首', artist: '林渡舟', duration_ms: 30000 },
      ],
      i: 0,
      at: 0,
    });
    await pSwitch.goto(`${base}/#/home`);
    await pSwitch.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pSwitch);
    await pSwitch.locator('.ctl-main').click();
    await pSwitch.waitForSelector('.swim.resuming.is-waiting.can', { timeout: 3000 });
    await dragBar(pSwitch, 0.2, 0.7);
    await pSwitch.waitForSelector('.swim-preview em', { timeout: 2000 });
    state.audioDelayMs = 0;
    await pSwitch.locator('button[title="下一首"]').click();
    await pSwitch.waitForFunction(() => {
      const a = document.querySelector('audio');
      return document.querySelector('.words h1')?.textContent === '第二首' && a && !a.paused && a.readyState >= 3;
    }, null, { timeout: 5000 });
    await pSwitch.waitForTimeout(200);
    const switchCt = await pSwitch.evaluate(() => document.querySelector('audio')?.currentTime ?? 99);
    assert.ok(switchCt < 3, `切歌后新歌应从头起播，不应沿用上一首拖动目标，ct=${switchCt}`);
    await ctxSwitch.close();

    // 9d. 加载中拖动后点停止播放，队列清空且无旧目标残留
    state.audioDelayMs = 900;
    const ctxStop = await browser.newContext({ viewport: { width: 1564, height: 846 }, serviceWorkers: 'block' });
    const pStop = await ctxStop.newPage();
    await seedHereQueue(pStop, {
      song: { key: 't1', n: 0, track_id: 1, title: '停止取消曲', artist: '林渡舟', duration_ms: 30000 },
      at: 0,
    });
    await pStop.goto(`${base}/#/home`);
    await pStop.waitForSelector('.swim.can', { timeout: 6000 });
    await waitStable(pStop);
    await pStop.locator('.ctl-main').click();
    await pStop.waitForSelector('.swim.resuming.is-waiting.can', { timeout: 3000 });
    await dragBar(pStop, 0.2, 0.7);
    await pStop.waitForSelector('.swim-preview em', { timeout: 2000 });
    await pStop.locator('.ctl-list').click();
    await pStop.waitForSelector('.q-stop', { timeout: 3000 });
    await pStop.locator('.q-stop').click();
    await pStop.waitForTimeout(1100);
    const stopSt = await pStop.evaluate(() => ({
      preview: !!document.querySelector('.swim-preview'),
      swim: !!document.querySelector('.swim.can'),
      paused: document.querySelector('audio')?.paused ?? true,
      ct: document.querySelector('audio')?.currentTime ?? 0,
    }));
    assert.equal(stopSt.preview, false, `停止后不应残留拖动目标预览: ${JSON.stringify(stopSt)}`);
    assert.equal(stopSt.swim, false, `停止后不应保留可拖进度条: ${JSON.stringify(stopSt)}`);
    assert.equal(stopSt.paused, true, `停止后不应出声: ${JSON.stringify(stopSt)}`);
    await ctxStop.close();
  }

  // 10. 折行的当前句按行依次扫亮：两行等长时进度到一半，第一行已亮、第二行后半还没亮。
  {
    state.lyrics = '[00:00.00]晚风轻轻吹过安静的码头和远处亮着灯的灯塔潮水一遍遍拍着石阶有人在夜色里轻声说着再见和挥手告别慢慢走远\n[00:10.00]下一句歌词';
    const ctx = await browser.newContext({ viewport: { width: 1280, height: 900 }, colorScheme: 'dark', serviceWorkers: 'block' });
    const page = await ctx.newPage();
    await seedHereQueue(page, {
      song: { key: 't1', n: 0, track_id: 1, title: '歌词折行', artist: '林渡舟', duration_ms: 30000 },
      at: 5000,
    });
    await page.goto(`${base}/#/home`);
    await page.waitForSelector('.sheet-words li.now .w', { timeout: 6000 });
    await waitStable(page);
    await page.waitForFunction(() => document.querySelector('.sheet-words li.now')?.style.getPropertyValue('--p') === '0.50');
    const lines = await page.evaluate(() => {
      const line = document.querySelector('.sheet-words li.now');
      const spans = line ? [...line.querySelectorAll('.w')] : [];
      return spans.flatMap((s) => [...s.getClientRects()].map((r) => ({ x: r.x, y: r.y, w: r.width, h: r.height })));
    });
    assert.equal(lines.length, 2, `五十字的长句应折成两行，实得 ${lines.length} 行`);
    const [top, bottom] = lines;
    assert.ok(Math.abs(top.w - bottom.w) < top.w * 0.1, `两行应等长，实得 ${top.w} 与 ${bottom.w}`);
    const pad = 4;
    const clipX = Math.max(0, Math.floor(Math.min(top.x, bottom.x) - pad));
    const clipY = Math.max(0, Math.floor(Math.min(top.y, bottom.y) - pad));
    const clip = {
      x: clipX,
      y: clipY,
      width: Math.ceil(Math.max(top.x + top.w, bottom.x + bottom.w) + pad - clipX),
      height: Math.ceil(Math.max(top.y + top.h, bottom.y + bottom.h) + pad - clipY),
    };
    const png = await page.screenshot({ clip });
    const bright = await page.evaluate(async ({ src, lines, clip }) => {
      const img = new Image();
      img.src = src;
      await img.decode();
      const canvas = document.createElement('canvas');
      canvas.width = img.width;
      canvas.height = img.height;
      const g = canvas.getContext('2d');
      g.drawImage(img, 0, 0);
      const pixels = g.getImageData(0, 0, canvas.width, canvas.height).data;
      return lines.map((r) => {
        const x0 = Math.max(0, Math.floor(r.x - clip.x));
        const y0 = Math.max(0, Math.floor(r.y - clip.y));
        const x1 = Math.min(canvas.width, Math.ceil(r.x + r.w - clip.x));
        const y1 = Math.min(canvas.height, Math.ceil(r.y + r.h - clip.y));
        const middle = Math.floor((x0 + x1) / 2);
        const count = (left, right) => {
          let n = 0;
          for (let y = y0; y < y1; y++) for (let x = left; x < right; x++) {
            const i = (y * canvas.width + x) * 4;
            if (Math.max(pixels[i], pixels[i + 1], pixels[i + 2]) > 190) n++;
          }
          return n;
        };
        return { left: count(x0, middle), right: count(middle, x1) };
      });
    }, { src: `data:image/png;base64,${png.toString('base64')}`, lines, clip });
    assert.ok(bright[0].right > 200, `进度一半时第一行后半应已亮，实得 ${JSON.stringify(bright)}`);
    assert.ok(bright[1].right < 20, `进度一半时第二行后半不应亮，实得 ${JSON.stringify(bright)}`);
    await ctx.close();
    state.lyrics = null;
  }

  console.log('此刻页进度条全场景（本机/音箱/电视、各类音频流、加载/恢复/失败/纯听/只读态、多视口主题与触摸）均正常');
} finally {
  await browser.close();
  closeServer();
}
