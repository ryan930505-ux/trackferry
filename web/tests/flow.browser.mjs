// Run with npm run build && node tests/flow.browser.mjs [截图目录] from web/.
// Every request is intercepted, including assets. No live server is needed.
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';

const assets = process.env.FLOW_DIST ?? fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const shots = process.argv[2];
const cover = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#c46a52"/><circle cx="5" cy="5" r="3" fill="#f3d9a4"/></svg>';
const A = 'subsonic-demo1', B = 'subsonic-demo2';
const layer = (name, state, ms) => ({ name, state, ms, candidates: [] });
const steps = (...list) => list.map(([step, at_ms]) => ({ step, at_ms, ok: true }));
const played = steps(['stop1', 100], ['play', 300], ['fetched', 340], ['confirmed', 600]);
const song = { track_id: 0, title: '夜渡潮声', artist: '林渡舟', cover: 'x', duration_ms: 211000 };
const cases = {
  推送在线歌: { hit: '河口电台', run: { song: { ...song, online: `${A}:1`, source: A }, steps: played } },
  推送曲库歌: { hit: '曲库', run: { song: { ...song, track_id: 7 }, steps: played } },
  取流未确认: { hit: '曲库', status: '已取流，播放未确认', run: { outcome: 'fetched', song: { ...song, track_id: 7 }, steps: played.slice(0, -1) } },
  取流后失败: { hit: '曲库', status: '没有接管成功', run: { outcome: 'failed', song: { ...song, track_id: 7 }, steps: [...played.slice(0, -1), { ...played.at(-1), ok: false }] } },
  推送外部网址: { hit: '外部音频', run: { song: { title: '门铃提示音', artist: '', track_id: 0 }, steps: played } },
  语音点歌: { hit: '酷狗', said: '播放林渡舟的夜渡潮声', all: true,
    route: { preview: false, decision: 'online', source: 'kugou', online: 'kugou:1', ms: 900, ...song, layers: [layer('library', 'miss', 60), layer(A, 'miss', 420), layer(B, 'timeout', 800), layer('kuwo', 'restricted', 300), layer('kugou', 'hit', 640), layer('migu', 'miss', 510), layer('netease', 'miss', 380), layer('xiaomi', 'skipped', 0)] },
    run: { steps: steps(['mute', 80], ['stop1', 200], ['play', 420], ['fetched', 700], ['confirmed', 1300]) } },
  交给小爱: { hit: '小爱', said: '今天天气怎么样', route: { preview: false, decision: 'native', reason: '不是点歌', ms: 4, layers: [] } },
};
// 两种布局的连线路径不同。在线推送、多来源和交还音箱各测两种布局。
const matrix = [
  ['推送在线歌', 1280, 'dark'], ['推送在线歌', 390, 'light'],
  ['推送曲库歌', 1280, 'dark'], ['推送外部网址', 390, 'light'],
  ['取流未确认', 1280, 'light'], ['取流后失败', 390, 'dark'],
  ['语音点歌', 1280, 'light'], ['语音点歌', 390, 'dark'],
  ['交给小爱', 1280, 'dark'], ['交给小爱', 390, 'light'],
];
assert.deepEqual(new Set(matrix.map(([name]) => name)), new Set(Object.keys(cases)));
const browser = await launchBrowser();
try {
  for (const [name, w, theme] of matrix) {
    const c = cases[name], h = w === 390 ? 844 : 1000;
    const context = await browser.newContext({ viewport: { width: w, height: h }, colorScheme: theme, serviceWorkers: 'block', deviceScaleFactor: 2 });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.stack));
    const now = Date.now(), push = !c.said, seen = now - 60000;
    const run = c.run && { id: 9, device_id: 'd1', device_name: '客厅音箱', kind: push ? 'push' : 'command', source: 'x', started_ms: push ? seen : seen + 900, outcome: 'confirmed', ...c.run };
    const flow = { id: 1, kind: push ? 'push' : 'command', command_id: push ? undefined : 5, device_id: 'd1', device: '客厅音箱', said: c.said ?? `${c.run.song.artist} - ${c.run.song.title}`, by: push ? '书房电脑' : undefined,
      upstream_ms: push ? 0 : seen - 900, seen_ms: seen, layers: Object.fromEntries((c.route?.layers ?? []).map((l) => [l.name, l])), route: c.route, run, done: !run || !!c.status,
      player: run && !c.status && { status: 1, position: 0, duration: 0, volume: 30, ours: true, elapsed: 58000, phase: 'playing', at_ms: now }, updated_ms: now };
    await page.addInitScript((hello) => {
      window.EventSource = class extends EventTarget {
        readyState = 1;
        constructor() { super(); setTimeout(() => this.dispatchEvent(new MessageEvent('hello', { data: JSON.stringify(hello) })), 30); }
        close() {}
      };
    }, { now_ms: now, flows: [flow], pulses: {} });
    await page.route('**/*', (route) => {
      const { origin, pathname } = new URL(route.request().url());
      if (origin !== 'http://localhost') return route.abort();
      if (/^\/api\/.*(cover|art)/.test(pathname)) return route.fulfill({ contentType: 'image/svg+xml', body: cover });
      if (!pathname.startsWith('/api/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
      const json = {
        '/api/session': { authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'demo', experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: true, alarm_devices: '*', manage_lists: 'all' }, build: { version: 'test', commit: 'test' } },
        '/api/sources': { sources: [{ source: A, label: '河口电台', enabled: true }, { source: B, label: '山间唱片', enabled: true }, ...['kuwo', 'kugou', 'migu', 'netease'].map((source) => ({ source, enabled: !!c.all }))] },
        '/api/xiaomi': { account: { linked: true, relink_required: false } }, '/api/devices': { devices: [], takeover_supported: true }, '/api/commands': { commands: [] }, '/api/takeover/runs': { runs: [], stream_ready: true },
      }[pathname] ?? (/^\/api\/tv/.test(pathname) ? { devices: [] } : {});
      return route.fulfill({ json });
    });
    await page.goto('http://localhost/#/flow');
    await page.waitForSelector('.rn-src.hit', { state: 'attached', timeout: 8000 }).catch(async (e) => { console.error(name, w, theme, errors, await page.locator('body').innerText()); throw e; });
    // 历史记录会从头重放，命中来源时连线可能还没画完。
    await page.waitForFunction(() => {
      const bar = document.querySelector('.scrub-bar');
      return bar && Number(bar.ariaValueNow) >= Number(bar.ariaValueMax);
    }, null, { timeout: 5000 });
    const hit = await page.locator('.rn-src.hit b').first().innerText();
    assert.match(hit, new RegExp(c.hit), `${name} 应停在${c.hit}`);
    assert.equal(await page.locator('.rn-src.hit').count(), 1, `${name} 只该有一个来源亮着`);
    if (c.status) {
      await page.getByText(c.status, { exact: true }).first().waitFor({ timeout: 5000 });
      assert.equal(await page.locator('.rn-spk.on').count(), 0);
      assert.doesNotMatch(await page.locator('.rn-spk').innerText(), /秒出声/);
    }
    // 各段线的中点都要有亮色：整条路没有断口。
    const checkLine = (report) => {
      const river = document.querySelector('.river'), cv = river.querySelector('canvas'), g = cv.getContext('2d'), box = river.getBoundingClientRect(), k = cv.width / box.width;
      const at = (q) => { const e = river.querySelector(q); return [parseFloat(e.style.left) / 100 * box.width, parseFloat(e.style.top) / 100 * box.height]; };
      const tall = box.width < 720, src = at('.rn-src.hit'), missing = [];
      for (const d of [-40, 40, 52]) {
        const [x, y] = tall ? [src[0], src[1] + d] : [src[0] + d, src[1]];
        const p = g.getImageData(Math.round((x - 5) * k), Math.round((y - 5) * k), Math.round(10 * k), Math.round(10 * k)).data;
        let most = 0;
        for (let i = 3; i < p.length; i += 4) most = Math.max(most, p[i]);
        if (most < 150) missing.push([d, most]);
      }
      return report ? missing : missing.length === 0;
    };
    const line = `${name} ${w}×${h} ${theme} 的线断了，断口 [偏移像素, 最大透明度] `;
    await page.waitForFunction(checkLine, false, { timeout: 5000 }).catch(async (error) => {
      const gaps = await page.evaluate(checkLine, true);
      throw new Error(line + JSON.stringify(gaps), { cause: error });
    });
    // 首次连通后隔三帧只复查一次，避免短暂亮起就通过。
    await page.evaluate(async () => {
      for (let frame = 0; frame < 3; frame++) await new Promise(requestAnimationFrame);
    });
    const gaps = await page.evaluate(checkLine, true);
    assert.deepEqual(gaps, [], line + JSON.stringify(gaps));
    if (shots) await page.screenshot({ path: `${shots}/${name}-${w}-${theme}.png` });
    assert.deepEqual(errors, []);
    await context.close();
  }
  // 播放选到电视后，流转仍要列出音箱的记录；没有详情时“在听”靠左，不空出一栏。
  {
    const context = await browser.newContext({ viewport: { width: 2000, height: 1000 }, colorScheme: 'dark', serviceWorkers: 'block' });
    const page = await context.newPage();
    const now = Date.now(), names = ['客厅音箱', '卧室音箱'];
    const devices = names.map((name, i) => ({ device_id: `d${i}`, name, alias: '', in_account: true, mode: 'takeover' }));
    const pulses = Object.fromEntries(names.map((name, i) => [`d${i}`, { device_id: `d${i}`, name, state: 'listening', ok: true, ms: 28, ignored: 0, recorded: 0, every_ms: 1000, at_ms: now }]));
    let commands = [{ id: 5, device_id: 'd0', device_name: names[0], query: '播放夜渡潮声', answer: '', answer_types: [], upstream_ms: now - 61000, prev_poll_ms: now - 61000, seen_ms: now - 60000, stale: false, intent_kind: 'song', stage: '', native_note: '', route: null }];
    await page.addInitScript((hello) => {
      localStorage.setItem('trackferry.speaker', 'tv:1');
      localStorage.setItem('trackferry.play-output', 'tv:1');
      window.EventSource = class extends EventTarget {
        readyState = 1;
        constructor() { super(); setTimeout(() => this.dispatchEvent(new MessageEvent('hello', { data: JSON.stringify(hello) })), 30); }
        close() {}
      };
    }, { now_ms: now, flows: [], pulses });
    await page.route('**/*', (route) => {
      const { origin, pathname } = new URL(route.request().url());
      if (origin !== 'http://localhost') return route.abort();
      if (!pathname.startsWith('/api/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
      const json = {
        '/api/session': { authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'demo', experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: true, alarm_devices: '*', manage_lists: 'all' }, build: { version: 'test', commit: 'test' } },
        '/api/sources': { sources: [{ source: A, label: '河口电台', enabled: true }] },
        '/api/xiaomi': { account: { linked: true, relink_required: false } }, '/api/devices': { devices, takeover_supported: true }, '/api/commands': { commands }, '/api/takeover/runs': { runs: [], stream_ready: true },
      }[pathname] ?? (/^\/api\/tv/.test(pathname) ? { devices: [] } : {});
      return route.fulfill({ json });
    });
    await page.goto('http://localhost/#/flow');
    await page.locator('.pulses li').first().waitFor({ timeout: 8000 });
    await page.locator('.flow-list li').first().waitFor({ timeout: 8000 });
    if (shots) await page.screenshot({ path: `${shots}/选了电视-2000-dark.png`, fullPage: true });
    assert.equal(await page.locator('.flow-list li').count(), 1, '选了电视也要列出音箱的记录');
    assert.equal(await page.locator('.spks [aria-pressed=true]').innerText().then((s) => s.includes('全部')), true, '选了电视时看全部音箱');
    commands = [];
    const [empty] = await Promise.all([
      page.waitForResponse((response) => new URL(response.url()).pathname === '/api/commands', { timeout: 8000 }),
      page.reload(),
    ]);
    await empty.finished();
    await page.locator('.pulses li').first().waitFor({ timeout: 8000 });
    await page.locator('.flow-head p').filter({ hasText: names.join('、') }).waitFor({ timeout: 8000 });
    if (shots) await page.screenshot({ path: `${shots}/没有记录-2000-dark.png`, fullPage: true });
    assert.equal(await page.locator('.flow-cols > div').count(), 1, '没有详情时不留空栏');
    assert.equal(await page.locator('.flow-head p').innerText(), `${names.join('、')}在听`);
    await context.close();
  }
  // 三台音箱同时连播：每段收成一条，口令还在；点开看旧的不被切走，刷新后一样。
  for (const [w, theme] of [[1280, 'dark'], [1280, 'light'], [390, 'dark'], [390, 'light']]) {
    const context = await browser.newContext({ viewport: { width: w, height: w === 390 ? 844 : 1000 }, colorScheme: theme, serviceWorkers: 'block', deviceScaleFactor: 2 });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.stack));
    const now = Date.now(), start = now - 400 * 60000, names = ['客厅音箱', '卧室音箱', '书房音箱'];
    const devices = names.map((name, i) => ({ device_id: `d${i}`, name, alias: '', in_account: true, mode: 'takeover' }));
    const hit = { ...song, track_id: 7, preview: false, decision: 'local', source: 'library', ms: 60, layers: [layer('library', 'hit', 60)] };
    const say = (id, dev, query, at) => ({ id, device_id: `d${dev}`, device_name: names[dev], query, answer: '', answer_types: [], upstream_ms: at - 900, prev_poll_ms: at, seen_ms: at, stale: false, intent_kind: 'song', stage: 'taken_over', native_note: '', route: hit });
    const run = (id, at) => ({ id, device_id: `d${id % 3}`, device_name: names[id % 3], kind: 'push', source: 'x', started_ms: at, finished_ms: at + 9000, outcome: 'confirmed', steps: played, song: { ...song, title: `潮声第${id}首`, track_id: id, list: '歌单“夜航”', auto: true } });
    const commands = [say(2, 0, '播放中间插的歌', start + 150.5 * 60000), say(1, 0, '播放歌单夜航', start)];
    const runs = Array.from({ length: 300 }, (_, i) => run(300 - i, start + (300 - i) * 60000));
    // 只有按音箱取才读得到的更早记录：客厅是手动点的，卧室一直在连播。
    const older = [
      ...Array.from({ length: 30 }, (_, i) => { const r = run(-3 * i, start - (i + 1) * 60000); return { ...r, song: { ...r.song, title: '更早手动点的', auto: undefined } }; }),
      ...Array.from({ length: 600 }, (_, i) => ({ ...run(-3 * i - 1, start - (i + 1) * 60000), device_id: 'd1', device_name: names[1] })),
    ];
    const flowOf = (r) => ({ id: r.id, kind: 'push', auto: true, device_id: r.device_id, device: r.device_name, said: `林渡舟 - ${r.song.title}`, seen_ms: r.started_ms, layers: {}, run: r, done: true, updated_ms: now });
    await page.addInitScript((hello) => {
      window.EventSource = class extends EventTarget {
        readyState = 1;
        constructor() { super(); window.say = (type, data) => this.dispatchEvent(new MessageEvent(type, { data: JSON.stringify(data) })); setTimeout(() => window.say('hello', hello), 30); }
        close() {}
      };
    }, { now_ms: now, flows: runs.slice(0, 12).reverse().map(flowOf), pulses: {} });
    await page.route('**/*', (route) => {
      const { origin, pathname, searchParams } = new URL(route.request().url());
      if (origin !== 'http://localhost') return route.abort();
      if (/^\/api\/.*(cover|art)/.test(pathname)) return route.fulfill({ contentType: 'image/svg+xml', body: cover });
      if (!pathname.startsWith('/api/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
      const dev = searchParams.get('device_id');
      const json = {
        '/api/session': { authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'demo', experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: true, alarm_devices: '*', manage_lists: 'all' }, build: { version: 'test', commit: 'test' } },
        '/api/sources': { sources: [{ source: A, label: '河口电台', enabled: true }] },
        '/api/xiaomi': { account: { linked: true, relink_required: false } }, '/api/devices': { devices, takeover_supported: true }, '/api/commands': { commands },
        // 和服务端一样：流转页要求留住口令，按音箱取时最近 500 条都给。
        '/api/takeover/runs': { runs: dev ? [...runs, ...older].filter((r) => r.device_id === dev).slice(0, 500) : searchParams.get('keep_requests') === '1' ? runs.slice(0, 60) : [], stream_ready: true },
      }[pathname] ?? (/^\/api\/tv/.test(pathname) ? { devices: [] } : {});
      return route.fulfill({ json });
    });
    await page.goto('http://localhost/#/flow');
    const list = page.locator('.flow-list'), title = page.locator('.flow-head h1');
    const check = async () => {
      await list.getByText('播放歌单夜航').waitFor({ state: 'attached', timeout: 8000 });
      assert.equal(await list.getByText('播放中间插的歌').count(), 1);
      assert.equal(await list.locator('[aria-expanded]').count(), 3, '三台音箱各收成一条');
      assert.equal(await list.locator('li').count(), 5);
      assert.match(await title.innerText(), /潮声第300首/, '没点开时跟着最新的走');
    };
    await check();
    if (shots) await page.screenshot({ path: `${shots}/连播收起-${w}-${theme}.png` });
    // 客厅的连播展开后，到中间那句口令为止每首都能看到。
    await list.locator('[aria-expanded]').filter({ hasText: names[0] }).first().click();
    await list.getByText('潮声第153首').waitFor({ state: 'attached', timeout: 8000 });
    assert.equal(await list.locator('.in-chain').count(), 50);
    assert.equal(await list.locator('li:not(.in-chain)').count(), 5, '读到的更早记录只给展开的那段用');
    await list.getByText('潮声第297首').click();
    assert.match(await title.innerText(), /潮声第297首/);
    const next = run(301, now);
    runs.unshift(next);
    await page.evaluate((f) => window.say('flow', f), flowOf(next));
    const hint = page.getByRole('button', { name: '有新的，回到最新' });
    await hint.waitFor({ timeout: 5000 });
    assert.match(await title.innerText(), /潮声第297首/, '新歌不能切走正在看的');
    assert.equal(await list.locator('.in-chain').count(), 50, '展开的那段不收起');
    if (shots) await page.screenshot({ path: `${shots}/连播展开-${w}-${theme}.png` });
    await hint.click();
    assert.match(await title.innerText(), /潮声第301首/);
    assert.equal(await hint.count(), 0);
    // 点开最新的那段再收起，照旧跟着最新的走。
    const newest = list.locator('[aria-expanded]').first();
    if (await newest.getAttribute('aria-expanded') === 'true') await newest.click();
    await newest.click();
    await newest.click();
    const after = run(302, now + 1000);
    runs.unshift(after);
    await page.evaluate((f) => window.say('flow', f), flowOf(after));
    await list.getByText('播放歌单夜航').waitFor({ state: 'attached' });
    await title.filter({ hasText: '潮声第302首' }).waitFor({ timeout: 5000 });
    assert.equal(await hint.count(), 0, '收起后不再停在旧歌');
    // 一直连播下去的那段只读最近 500 条，末尾写明。
    await list.locator('[aria-expanded]').filter({ hasText: names[1] }).first().click();
    const end = list.getByText('只显示最近 500 条');
    await end.waitFor({ state: 'attached', timeout: 8000 });
    await end.scrollIntoViewIfNeeded();
    if (shots) await page.screenshot({ path: `${shots}/连播末尾-${w}-${theme}.png` });
    runs.splice(0, 2);
    await page.reload();
    await check();
    // 听到口令后第 297 首先开始，接管晚到，不能把同一来源的 300 和 297 再断开。
    const at = start + 297 * 60000;
    commands[0] = say(2, 0, '播放中间插的歌', at - 500);
    runs.splice(3, 0, { ...run(303, at + 500), kind: 'command', command_id: 2, song: undefined });
    await page.reload();
    await list.getByText('播放歌单夜航').waitFor({ state: 'attached', timeout: 8000 });
    assert.equal(await list.getByText('播放中间插的歌').count(), 1);
    const livingRoom = list.locator('[aria-expanded]').filter({ hasText: names[0] });
    assert.equal(await livingRoom.count(), 2, '只在听到口令时断开一次');
    await livingRoom.first().click();
    await list.getByText('潮声第297首').waitFor({ state: 'attached', timeout: 8000 });
    assert.equal(await list.locator('.in-chain').count(), 2);
    assert.deepEqual(errors, []);
    await context.close();
  }
  console.log('流转连线：各来源、宽窄屏、深浅色都连续');
} finally { await browser.close(); }
