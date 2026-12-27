// Run with npm run build && node tests/longlist.browser.mjs from web/.
// 曲库比一台设备能装的还长时：各输出点「全部歌曲」发什么，投屏的长列表怎么一段段看。
// Every request is intercepted, including assets. No live server is needed.
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';
import { makeMp3, NAS } from './nas.mjs';

const assets = fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const TOTAL = 171188, AT = 100000, PAGE = 60;
const song = (id) => ({ id, title: `虚构歌曲${id}`, artist: '虚构歌手', album: '', format: 'flac', duration_ms: 200000 });
const speaker = { device_id: 'd1', name: '书房音箱', alias: '', in_account: true, mode: 'takeover', online: true };
const playback = { revision: 'r1', entry: 'e1', count: TOTAL, index: AT, current: song(AT + 1), phase: 'playing', mode: 'loop', position_ms: 1000, duration_ms: 200000, at_ms: Date.now(), list: '全部歌曲' };
const outputs = [
  { id: 'dlna-1', name: '客厅音响', kind: 'dlna', online: true, playback },
  { id: 'tv1', name: '卧室电视', online: true, playback: { ...playback, count: 0, index: 0, current: { title: '' }, phase: 'idle' } },
];
const sound = makeMp3(30);
const browser = await launchBrowser();

async function open(output, hash) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, serviceWorkers: 'block', reducedMotion: 'reduce' });
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  const sent = [], asked = [], errors = [], nas = new NAS();
  nas.library = TOTAL;
  page.on('pageerror', (e) => errors.push(e.stack));
  await page.addInitScript(({ output, now }) => {
    localStorage.setItem('trackferry.speaker', output);
    localStorage.setItem('trackferry.play-output', output);
    window.EventSource = class extends EventTarget {
      readyState = 1;
      constructor() { super(); setTimeout(() => this.dispatchEvent(new MessageEvent('hello', { data: JSON.stringify({ now_ms: now, flows: [], pulses: {} }) })), 30); }
      close() {}
    };
  }, { output, now: Date.now() });
  await page.route('**/*', (route) => {
    const request = route.request(), { origin, pathname, searchParams } = new URL(request.url());
    if (origin !== 'http://localhost') return route.abort();
    if (!pathname.startsWith('/api/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
    if (pathname.startsWith('/api/client/v1/play-sessions')) { const r = nas.http(request.method(), pathname + new URL(request.url()).search, request.postDataJSON()); return route.fulfill({ status: r.status, json: r.json }); }
    if (pathname === '/api/here/audio') {
      const from = Number(/bytes=(\d+)/.exec(request.headers().range ?? '')?.[1] ?? 0);
      return route.fulfill({ status: 206, contentType: 'audio/mpeg', body: sound.subarray(from), headers: { 'Accept-Ranges': 'bytes', 'Content-Range': `bytes ${from}-${sound.length - 1}/${sound.length}` } });
    }
    if (request.method() === 'POST' && /\/(play|commands|handoff)$/.test(pathname)) sent.push({ path: pathname, body: request.postDataJSON() });
    if (pathname.endsWith('/snapshot')) {
      asked.push(searchParams.toString());
      const from = Number(searchParams.get('from'));
      const items = searchParams.has('from') ? Array.from({ length: Math.min(PAGE, TOTAL - from) }, (_, i) => song(from + i + 1)) : [song(AT + 1)];
      return route.fulfill({ json: { playback, from, items, ...(searchParams.has('from') ? {} : { whole: false }) } });
    }
    const json = {
      '/api/session': { authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'demo', experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: true, alarm_devices: '*', manage_lists: 'all' }, build: { version: 'test', commit: 'test' } },
      '/api/xiaomi': { account: { linked: true, relink_required: false } }, '/api/devices': { devices: [speaker], takeover_supported: true },
      '/api/tv/outputs': { devices: (output === 'here' ? [] : outputs).map((d) => ({ ...d, playback: { ...d.playback, at_ms: Date.now() } })), now_ms: Date.now() },
      '/api/library/tracks': { items: Array.from({ length: 50 }, (_, i) => song(i + 1)), total: TOTAL, page: 1, pages: Math.ceil(TOTAL / 50) },
      '/api/devices/d1/play': { outcome: '' }, '/api/sources': { sources: [] }, '/api/observer': { devices: [] }, '/api/takeover/runs': { runs: [], stream_ready: true }, '/api/commands': { commands: [] },
    }[pathname] ?? (/\/commands(\/|$)/.test(pathname) ? { id: 'c1', state: 'done' } : {});
    return route.fulfill({ json });
  });
  await page.goto('http://localhost/' + hash);
  return { page, sent, asked, errors, nas, close: () => context.close() };
}

try {
  for (const [output, whole] of [['d1', true], ['tv:dlna-1', true], ['tv:tv1', false]]) {
    const t = await open(output, '#/library/tracks');
    await t.page.getByRole('button', { name: /^播放虚构歌曲7，/ }).click();
    for (const end = Date.now() + 8000; !t.sent.length && Date.now() < end;) await t.page.waitForTimeout(30);
    assert.equal(t.sent.length, 1, output);
    const { body } = t.sent[0];
    assert.equal(body.track_id, 7, output);
    if (whole) assert.deepEqual([body.source, body.order, body.track_ids], ['library', 'added', undefined], `${output} 应从点的那首放整个曲库`);
    else assert.deepEqual([body.source, body.track_ids?.length], ['picks', 50], '电视自己放，仍只带这一页');
    assert.deepEqual(t.errors, []);
    await t.close();
  }
  const t = await open('tv:dlna-1', '#/');
  await t.page.getByRole('button', { name: /播放列表/ }).first().click();
  await t.page.getByText(`虚构歌曲${AT + 2}`, { exact: true }).first().waitFor();
  if (process.argv[2]) await t.page.screenshot({ path: `${process.argv[2]}/投屏长列表.png` });
  assert.ok(t.asked.length && t.asked.every((q) => q.startsWith('from=')), '长列表只能一段段要：' + t.asked);
  assert.ok(t.asked.length <= 3, '打开列表只该要眼前这几段：' + t.asked);
  assert.deepEqual(t.errors, []);
  // 逐页往后，取数仍按原队列的下标。
  for (let page = 2; page <= 6; page++) {
    await t.page.locator('.q').evaluate(el => {
      const body = el.closest('.sheet-body');
      body.scrollTop = body.scrollHeight;
    });
    await t.page.getByText('虚构歌曲' + (AT + (page - 1) * PAGE + 2), { exact: true }).first().waitFor();
  }
  assert.deepEqual(t.errors, []);
  await t.close();
  // 本机：点哪首从哪首放起，整份在服务端；转到音箱时由服务端直接交过去，这里不经手。
  const h = await open('here', '#/library/tracks');
  await h.page.getByRole('button', { name: /^播放虚构歌曲7，/ }).click();
  await h.page.waitForFunction(() => document.querySelector('audio')?.currentTime > 0);
  await h.page.goto('http://localhost/#/home');
  await h.page.locator(`.ctl-list[title*="${TOTAL}"]`).waitFor();
  assert.equal(h.nas.playing(), 7);
  assert.deepEqual([h.nas.sent[0].body.source, h.nas.sent[0].body.track_id], [{ type: 'library', sort: 'added' }, 7]);
  await h.page.getByRole('button', { name: '切换输出' }).click();
  await h.page.getByRole('button', { name: /书房音箱/ }).last().click();
  for (const end = Date.now() + 8000; !h.sent.length && Date.now() < end;) await h.page.waitForTimeout(30);
  assert.deepEqual([h.sent[0]?.path, h.sent[0]?.body.from, h.sent[0]?.body.items], ['/api/devices/d1/handoff', { session: h.nas.now.id }, undefined]);
  assert.deepEqual(h.errors, []);
  await h.close();
  console.log('长列表：本机、音箱和投屏放整个曲库，电视只带一页，投屏列表分段取');
} finally { await browser.close(); }
