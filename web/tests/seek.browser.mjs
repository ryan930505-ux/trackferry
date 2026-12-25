// 本机进度条和断点：真的 here.ts、React 和浏览器存储，音频换成假的，好让定位区间、开播、出错按给定的先后来。
// 真音频和界面样子在 progress.browser.mjs。Run with node tests/seek.browser.mjs from web/.
import assert from 'node:assert/strict';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'vite';
import { launchBrowser } from './browser.mjs';
import { NAS } from './nas.mjs';

const root = fileURLToPath(new URL('..', import.meta.url)), ENTRY = path.join(root, 'src/seek-test.tsx');
const bundled = await build({
  root, configFile: false, publicDir: false, logLevel: 'error', define: { 'process.env.NODE_ENV': '"production"' },
  build: { write: false, minify: false, lib: { entry: ENTRY, formats: ['iife'], name: 'seekTest' } },
  plugins: [{
    name: 'seek-test', enforce: 'pre', resolveId: (id) => (id === ENTRY ? id : null),
    load: (id) => (id !== ENTRY ? null : `
      import * as h from './here';
      import { readPlayer } from './local-player/storage';
      import { Progress } from './components/Lyrics';
      import { createRoot } from 'react-dom/client';
      function Bar() {
        const s = h.useHere(), now = h.hereSounding(s);
        return now && <Progress key={s.songs[s.i].key} now={now} total={s.total} seek={now.seek ? h.here.seek : undefined} aim={s.seeking} waiting={s.waiting} />;
      }
      let far;
      Object.assign(window, h, { readPlayer, ui: () => createRoot(document.querySelector('main')).render(<Bar />),
        remote: (waiting, can) => { far ??= createRoot(document.querySelector('aside')); far.render(<Progress now={{ phase: waiting ? 'resuming' : 'paused', at: 8000, since: 0 }} waiting={waiting} total={90000} seek={can ? (v) => { window.hit = v; } : undefined} unseekableReason="现在不能拖" />); } });
    `),
  }],
});
const code = [bundled].flat()[0].output.find((x) => x.type === 'chunk').code;

const browser = await launchBrowser();
async function world() {
  const nas = new NAS(), puts = [], asked = [], errors = [];
  nas.library = 3;
  nas.names = Object.fromEntries([1, 2, 3].map((id) => [id, { title: `测试${id}`, artist: '甲', duration_ms: 90000 }]));
  const context = await browser.newContext({ serviceWorkers: 'block', viewport: { width: 390, height: 720 } });
  await context.route('**/*', (route) => {
    const q = route.request(), { pathname, search } = new URL(q.url());
    if (q.isNavigationRequest()) return route.fulfill({ contentType: 'text/html', body: '<!doctype html><body style="padding-top:120px"><main></main><aside></aside></body>' });
    if (pathname.startsWith('/api/client/v1/play-sessions')) { const r = nas.http(q.method(), pathname + search, q.postDataJSON()); return route.fulfill({ status: r.status, json: r.json }); }
    if (pathname.endsWith('/progress')) puts.push(q.postDataJSON());
    else asked.push(pathname + search);
    return route.fulfill({ json: {} });
  });
  const tab = async (listen = false) => {
    const p = await context.newPage();
    p.setDefaultTimeout(5000);
    p.on('pageerror', (e) => errors.push(e.message));
    await p.goto('http://localhost/');
    await p.evaluate(() => {
      const ranges = (xs) => ({ length: xs.length, start: (i) => xs[i][0], end: (i) => xs[i][1] });
      window.Audio = function () {
        const el = document.createElement('audio');
        let t = 0;
        const reset = () => Object.assign(el, { paused: true, seeking: false, readyState: 0, seekable: ranges([]), buffered: ranges([]), duration: NaN, ended: false });
        for (const k of ['paused', 'seeking', 'readyState', 'seekable', 'buffered', 'duration', 'ended']) Object.defineProperty(el, k, { writable: true });
        Object.defineProperties(el, { src: { set() { reset(); t = 0; } }, currentTime: { get: () => t, set(v) { el.seeking = true; t = v; writes.push(v); } } });
        reset();
        el.play = async () => { el.paused = false; emit('play'); };
        el.pause = () => { el.paused = true; queueMicrotask(() => el.dispatchEvent(new Event('pause'))); };
        el.load = () => { reset(); t = 0; };
        window.a = el;
        window.tick = (v) => { t = v; emit('timeupdate'); };
        return el;
      };
      const until = async (f) => { for (let n = 0; !f(); n++) { if (n > 200) throw new Error('没等到 ' + f); await new Promise((r) => setTimeout(r, 10)); } };
      const songs = [1, 2, 3].map((id) => ({ id, title: `测试${id}`, artist: '甲', duration_ms: 90000 }));
      Object.assign(window, {
        songs, until, writes: [], emit: (n) => a.dispatchEvent(new Event(n)),
        range: (xs) => { a.seekable = ranges(xs); emit('progress'); },
        /** 从歌单 p 的第一首放起，at 是断点 */
        begin: (at = 0) => { void listHere({ source: 'playlist', id: 'p' }, { start: 1, at, songs }); writes.length = 0; },
        built: () => until(() => hereNow().playlist_id === 'p'),
        /** 能放了；在放着的就出声 */
        ready: (xs = [[0, 90]], seconds = 90) => { a.duration = seconds; a.readyState = 4; a.seekable = ranges(xs); emit('loadedmetadata'); emit('canplay'); if (!a.paused) emit('playing'); },
        done: () => { a.seeking = false; emit('seeked'); },
        flush: () => dispatchEvent(new Event('pagehide')),
        /** 新开的页面会从哪接着放 */
        disk: () => { const k = JSON.parse(localStorage.getItem('trackferry.play') ?? 'null'), l = JSON.parse(localStorage.getItem('trackferry.play.list') ?? 'null'); return k && { at: k.at, same: k.revision === l?.revision, on: l?.songs[k.line.i]?.track_id }; },
        view: () => ({ on: hereNow().songs[hereNow().i]?.track_id, at: Math.round(hereNow().at), seeking: hereNow().seeking, can: hereSounding(hereNow())?.seek }),
        pause: async () => { here.toggle(); await Promise.resolve(); },
      });
    });
    await p.addScriptTag({ content: code });
    await p.evaluate((mode) => bindPlayer({ authenticated: true, server_id: 's', user: { id: 1 }, experience: { mode } }), listen ? 'local_player' : 'home_control');
    return p;
  };
  return { nas, puts, asked, errors, tab, close: () => context.close() };
}

const only = process.argv[2], failed = [];
async function check(name, f) {
  if (only && !name.includes(only)) return;
  const w = await world();
  try { await f(w); assert.deepEqual(w.errors, []); } catch (e) { failed.push(name); console.error(`✖ ${name}\n  ${e.message.replaceAll('\n', '\n  ')}`); } finally { await w.close(); }
}
const beat = () => new Promise((r) => setTimeout(r, 120));

await check('断点续播，加载中拖动后暂停：停在拖到的地方，不写 0', async ({ tab, puts, nas }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => { begin(24000); await built(); here.seek(58000); await pause(); flush(); return [view(), disk().at]; }), [{ on: 1, at: 58000, seeking: null, can: true }, 58000]);
  await beat();
  assert.deepEqual(puts, [], '还没确认，不上报歌单进度');
  // 再播，还没跳到就离开
  assert.deepEqual(await p.evaluate(() => { ready(); here.toggle(); emit('playing'); flush(); return [disk().at, writes]; }), [58000, [58]]);
  await beat();
  assert.deepEqual(puts, []);
  assert.deepEqual(await p.evaluate(() => { done(); tick(58.2); flush(); return [view().at, disk().at]; }), [58000, 58200]);
  await beat();
  assert.ok(puts.length && puts.every((x) => x.position_ms >= 58000), JSON.stringify(puts));
  assert.ok(nas.sent.every((x) => (x.body?.ops ?? []).every((o) => o.op !== 'at' || o.position_ms >= 24000)), '会话里也没写过 0');
});

await check('断点续播，不拖：加载中和定位中离开都还是原来的断点', async ({ tab, puts }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => { begin(24000); await built(); await pause(); flush(); const x = disk().at; ready(); flush(); const y = disk().at; done(); here.toggle(); emit('playing'); return [x, y, view().at, writes]; }), [24000, 24000, 24000, [24]]);
  await beat();
  assert.ok(puts.every((x) => x.position_ms === 24000), JSON.stringify(puts));
});

await check('正在跳时按暂停：停在要去的地方，跳到了才上报', async ({ tab, puts }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => { begin(); await built(); ready(); tick(5); here.seek(40000); await pause(); flush(); return [view().at, disk().at]; }), [40000, 40000]);
  await beat();
  assert.ok(!puts.some((x) => x.position_ms === 40000), JSON.stringify(puts));
  await p.evaluate(() => { done(); flush(); });
  await beat();
  assert.equal(puts.at(-1).position_ms, 40000);
});

await check('两个网页：另一页换了列表，这页拖动后新开的页面仍有完整的列表', async ({ tab }) => {
  const a = await tab();
  await a.evaluate(async () => { begin(24000); await built(); await pause(); });
  const idle = await tab(), other = await tab();
  // 一直没播的那页：拖过一次，另一页换了列表，再拖
  await idle.evaluate(() => here.seek(33000));
  await other.evaluate(() => { playSongsHere('另一份', songs.slice(1).map(listedHere)); });
  assert.deepEqual(await idle.evaluate(() => { here.seek(44000); return [disk(), document.querySelector('audio')]; }), [{ at: 44000, same: true, on: 1 }, null]);
  assert.deepEqual(await (await tab()).evaluate(() => [hereNow().count, view().at]), [3, 44000]);
  // 放过又暂停的那页：另一页换了列表，回来接着放
  await a.evaluate(() => { here.toggle(); ready(); done(); });
  await other.evaluate(() => { playSongsHere('又一份', songs.slice(2).map(listedHere)); });
  assert.deepEqual(await a.evaluate(async () => { await pause(); here.toggle(); return disk(); }), { at: 24000, same: true, on: 1 });
});

await check('单放一首，加载中连拖：后面随机的歌照样接上', async ({ tab }) => {
  for (const known of [false, true]) {
    const p = await tab();
    assert.deepEqual(await p.evaluate(async (known) => {
      playHere(trackHere(songs[0])); writes.length = 0;
      here.seek(18000);
      if (known) range([[0, 90]]);
      here.seek(34000);
      await until(() => hereNow().count === 3);
      ready(); done();
      return [hereNow().count, a.currentTime];
    }, known), [3, 34]);
  }
});

await check('要去的地方还没到可定位的范围：开播前等着，范围够了再跳', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(() => { begin(); here.seek(60000); range([[0, 8]]); const early = [view().seeking, [...writes]]; here.seek(61000); range([[0, 90]]); ready(); done(); return [early, writes, view().at]; }), [[60000, []], [61], 61000]);
  assert.deepEqual(await p.evaluate(() => { begin(24000); range([[0, 8]]); range([[0, 90]]); return writes; }), [24], '断点也一样');
});

await check('开播了仍到不了：说一声，从头放，不停在半路；之后还能拖', async ({ tab }) => {
  const p = await tab();
  for (const [xs, can] of [[[[0, 8]], true], [[[0, 0]], false]]) {
    assert.deepEqual(await p.evaluate((xs) => { begin(); here.seek(60000); ready(xs); return [writes, view(), hereNow().said.text]; }, xs), [[], { on: 1, at: 0, seeking: null, can }, '这首歌暂时不能定位']);
    assert.deepEqual(await p.evaluate(() => { range([[0, 90]]); const { can } = view(); here.seek(60000); done(); return [can, writes, view().at]; }), [true, [60], 60000]);
  }
  assert.deepEqual(await p.evaluate(() => { begin(24000); ready([[0, 8]]); return [writes, view().at, hereNow().said.text]; }), [[], 0, '这首歌不能从上次的位置接着放，已从头播放']);
});

await check('标的比实际长：拖到底停在实际的结尾且预按与就绪后上限一致', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(() => {
    begin(); here.seek(90000); ready([[0, 84]], 84); done();
    const early = writes[0];
    here.seek(10000); done();
    writes.length = 0;
    here.seek(90000); done();
    return [early, writes[0], hereNow().said];
  }), [83.95, 83.95, null]);
});

await check('已就绪但可定位区间局部：拖到区间外不静默跳回，范围够了再跳', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(() => {
    begin(); ready([[0, 8]], 90); writes.length = 0;
    here.seek(60000);
    const during = { writes: [...writes], seeking: view().seeking };
    range([[0, 90]]); done();
    return [during, writes, view().at];
  }), [{ writes: [], seeking: 60000 }, [60], 60000]);
});

await check('加载中拖动后暂停，再在无区间暂停态拖动离页：存新位置不存旧位置', async ({ tab, puts }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => {
    begin(24000); await built();
    here.seek(58000);
    await pause();
    here.seek(20000);
    flush();
    return [view(), disk().at];
  }), [{ on: 1, at: 20000, seeking: null, can: true }, 20000]);
  await beat();
  assert.deepEqual(puts, [], '未真正定位前不上报歌单进度');
  assert.deepEqual(await p.evaluate(() => { ready(); done(); return [writes, view().at]; }), [[20], 20000]);
});

await check('连拖只跳最后一次；切歌从头；停止清空', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(() => { begin(); [30000, 50000, 27000].forEach(here.seek); const moving = hereTransfer(); ready(); done(); return [moving, writes, view().at]; }), [null, [27], 27000]);
  assert.deepEqual(await p.evaluate(() => { begin(); here.seek(33000); here.next(); ready(); return [view(), writes]; }), [{ on: 2, at: 0, seeking: null, can: true }, []]);
  assert.deepEqual(await p.evaluate(async () => { begin(); here.seek(33000); await pause(); here.next(); ready(); return [view(), writes]; }), [{ on: 2, at: 0, seeking: null, can: true }, []], '暂停时留下的位置不带到下一首');
  assert.deepEqual(await p.evaluate(() => { begin(); here.seek(55000); here.stop(); range([[0, 90]]); done(); emit('playing'); return [hereNow().songs.length, writes, disk()]; }), [0, [], null]);
});

await check('放不了时诊断：不接受拖动，重试回到原位置', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => {
    const real = fetch;
    let answer;
    playSongsHere('一首', [listedHere(songs[0])]); ready(); writes.length = 0; here.seek(12000); done(); writes.length = 0;
    window.fetch = (u, o) => (String(u).includes('/here/audio') ? new Promise((r) => { answer = r; }) : real(u, o));
    emit('error'); here.seek(61000);
    const during = view().seeking;
    answer({ ok: false, json: async () => ({ message: '诊断失败' }) });
    await until(() => hereNow().said);
    window.fetch = real;
    const said = hereNow().said.text;
    here.toggle(); ready(); done();
    return [during, said, writes, view().at];
  }), [null, '《测试1》诊断失败', [12], 12000]);
  // 诊断还没回来就换了歌：旧的回来不影响新的
  assert.deepEqual(await p.evaluate(async () => {
    const real = fetch;
    let answer;
    begin(12000); const was = hereNow().said.n;
    window.fetch = (u, o) => (String(u).includes('/here/audio') ? new Promise((r) => { answer = r; }) : real(u, o));
    emit('error'); window.fetch = real; here.next(); ready();
    answer({ ok: false, json: async () => ({ message: '晚到' }) });
    await new Promise((r) => setTimeout(r, 30));
    return [view(), hereNow().on, hereNow().said.n - was];
  }), [{ on: 2, at: 0, seeking: null, can: true }, true, 0]);
});

await check('纯听：旧页离开不盖掉新页的位置；没确认的不报歌单进度', async ({ tab, puts }) => {
  const old = await tab(true);
  await old.evaluate(async () => { begin(12000); await built(); });
  const now = await tab(true);
  await now.evaluate(() => { here.seek(15000); here.seek(61000); });
  await old.evaluate(() => flush());
  assert.deepEqual(await (await tab(true)).evaluate(() => [view().at, hereNow().on]), [61000, false]);
  await beat();
  assert.deepEqual(puts, []);
});

await check('接力到本机时拖动：不算接上，来源不停且本机不双播；没拖的确认出声后才停', async ({ tab }) => {
  const p = await tab();
  assert.deepEqual(await p.evaluate(async () => {
    let released = false;
    const get = () => receiveHere(songs, 0, 7000, { mode: 'loop' }, new AbortController().signal, async () => { released = true; }).then(() => '接上了', (e) => e.message);
    const first = get();
    here.seek(36000); ready(); done(); tick(36); tick(36.2);
    const one = [await first, released, hereNow().on];
    const second = get();
    ready(); done(); tick(7); const before = released; tick(7.2);
    return [...one, before, await second, released];
  }), ['本机播放已变化，电视继续播放', false, false, false, '接上了', true]);
});

await check('零宽只读，范围恢复后能拖；远端照给的条件', async ({ tab }) => {
  const p = await tab();
  await p.evaluate(() => { begin(); ui(); ready([[0, 0]]); });
  const bar = p.locator('main .swim > div');
  await p.locator('main .swim:not(.can)').waitFor();
  await p.evaluate(() => range([[0, 90]]));
  await p.locator('main .swim.can').waitFor();
  await bar.press('PageUp');
  assert.deepEqual(await p.evaluate(() => { done(); return view().at; }), 30000);
  for (const [waiting, can] of [[false, false], [true, false], [true, true], [false, true]]) {
    await p.evaluate(([w, c]) => { window.hit = null; remote(w, c); }, [waiting, can]);
    await beat();
    await p.locator('aside .swim > div').click();
    assert.equal(await p.evaluate(() => hit !== null), can, `${waiting} ${can}`);
  }
});

await check('90 秒的歌拖到 88.5 秒只预取下一首；按到底停在 89.95，放完才切一次', async ({ tab, asked, puts }) => {
  const p = await tab();
  await p.evaluate(async () => { here.setRouteContext('away', true); begin(); await built(); });
  asked.length = 0;
  assert.deepEqual(await p.evaluate(() => { here.seek(88500); ready(); done(); tick(89); tick(89.2); return view().on; }), 1);
  await beat();
  assert.equal(asked.length, 1);
  assert.match(asked[0], /track=2/);
  assert.deepEqual(await p.evaluate(() => { here.seek(90000); done(); return [writes, view().on]; }), [[88.5, 89.95], 1]);
  assert.deepEqual(await p.evaluate(() => { tick(90); a.ended = true; a.paused = true; emit('ended'); ready(); return view(); }), { on: 2, at: 0, seeking: null, can: true });
  await beat();
  assert.equal(puts.filter((x) => x.finished).length, 1);
});

await check('键盘和拖动：各键的步子不变，拖动时只预览，松手才跳', async ({ tab }) => {
  const p = await tab();
  await p.evaluate(async () => { begin(4000); await built(); await pause(); });
  const u = await tab();
  await u.evaluate(() => ui());
  const bar = u.locator('main .swim > div'), at = () => u.evaluate(() => view().at);
  const got = [];
  for (const key of ['Home', 'ArrowRight', 'ArrowUp', 'PageUp', 'ArrowLeft', 'ArrowDown', 'PageDown', 'End']) { await bar.press(key); got.push(await at()); }
  assert.deepEqual(got, [0, 5000, 10000, 40000, 35000, 30000, 0, 89950]);
  const box = await bar.boundingBox(), y = box.y + box.height / 2;
  await u.mouse.move(box.x + box.width * .2, y);
  await u.mouse.down();
  await u.mouse.move(box.x + box.width * .5, y, { steps: 4 });
  assert.equal(await at(), 89950);
  assert.equal(await u.locator('main .swim-preview').count(), 1);
  await u.mouse.up();
  assert.ok(Math.abs(await at() - 45000) < 1500, String(await at()));
});

await browser.close();
if (failed.length) { console.error(`${failed.length} 项没过`); process.exit(1); }
console.log('进度条和断点：加载中拖动、暂停、离开、多页、接力、出错重试都对');
