// 飞牛 App 里手机竖着：顶栏和它右上角的按钮组排在同一行，别的都不碰那块地方；弹出的内容也一样。
// 普通手机浏览器里，各页顶部和以前一样。连虚构数据的演示服，榜单和电视用本地假数据，不联网。
// 先 npm run build，再 node tests/fnos.browser.mjs [名字]。
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { inPairs, launchBrowser } from './browser.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'trackferry-fnos-'));
const port = await new Promise((r) => { const s = net.createServer().listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => r(port)); }); });
const base = `http://127.0.0.1:${port}`;
execFileSync('go', ['build', '-o', path.join(tmp, 'demo'), './cmd/demo'], { cwd: root, stdio: 'inherit' });
const demo = spawn(path.join(tmp, 'demo'), ['preview'], { env: { ...process.env, TRACKFERRY_PREVIEW_PORT: String(port), TRACKFERRY_PREVIEW_OFFLINE: '1' }, stdio: 'ignore' });
const browser = await launchBrowser();

const iphone = { width: 402, height: 874, bar: 62, inset: 62, ua: 'Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 FNAppVer/1.36.0' };
const android = { width: 360, height: 780, bar: 28, inset: 0, ua: 'Mozilla/5.0 (Linux; Android 15; Demo; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Mobile Safari/537.36 FNAppVer/1.36.0' };
const plain = { width: 390, height: 844, bar: 0, inset: 0 };
const tv = { id: 'tv1', name: '虚构客厅里名字特别特别长的大电视', paired_at: '2026-01-01T00:00:00Z', online: true, playback: { revision: 'r1', entry: '', current: { id: 0, title: '', artist: '' }, index: 0, count: 0, position_ms: 0, duration_ms: 0, phase: 'idle', seekable: false, mode: 'loop', at_ms: Date.now() } };
const chart = { list: { guid: 'chart:netease:hot', name: '热歌榜', synced_ms: Date.now(), total: 20 }, summary: { total: 20, library: 6, online: 14, by_name: 0 }, entries: Array.from({ length: 20 }, (_, i) => ({ ref: `r${i}`, title: `虚构歌曲${i}`, artist: '虚构歌手', state: 'online', source: 'netease', key: `k${i}`, duration_ms: 200000 })) };
const funding = { raised: 1680, backers: 18, updated: '2026-12-20', partners: Array.from({ length: 18 }, (_, i) => ({ id: i + 1, name: `虚构同路人${i + 1}`, amount: (18 - i) * 1500, first_at: `2026-0${(i % 9) + 1}-12`, last_at: `2026-12-${String((i % 20) + 1).padStart(2, '0')}`, count: 1, message: '虚构留言' })) };
const platforms = [['netease', '网易云音乐'], ['kuwo', '酷我'], ['kugou', '酷狗'], ['qq', 'QQ 音乐']].map(([key, name]) => ({ key, name, plays: true, charts: [{ key: 'hot', title: '热歌榜' }, { key: 'new', title: '新歌榜' }] }));

let cookies = [];
for (let i = 0; ; i++) {
  if (await fetch(base).then(() => true, () => false)) break;
  assert.ok(i < 100, '演示服没有起来');
  await new Promise((r) => setTimeout(r, 200));
}
{
  const c = await browser.newContext(), p = await c.newPage();
  await p.goto(base);
  assert.equal(await p.evaluate(async () => (await fetch('/api/login', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'trackferry' }, body: '{"password":"123456","remember":true}' })).ok), true);
  cookies = await c.cookies();
  await c.close();
}

async function open(phone, hash, { session, theme = 'dark', routes } = {}) {
  const { width, height } = phone, errors = [];
  const context = await browser.newContext({ viewport: { width, height }, screen: { width, height }, isMobile: true, hasTouch: true, reducedMotion: 'reduce', colorScheme: theme, serviceWorkers: 'block', ...(phone.ua && { userAgent: phone.ua }) });
  await context.addCookies(cookies);
  const page = await context.newPage();
  page.setDefaultTimeout(8000);
  page.on('pageerror', (e) => errors.push(e.stack));
  await (await context.newCDPSession(page)).send('Emulation.setSafeAreaInsetsOverride', { insets: { top: phone.inset } });
  page.tv = null;
  await page.route('**/api/tv/outputs', (r) => page.tv ? r.fulfill({ json: { devices: [page.tv], now_ms: Date.now() } }) : r.fulfill({ json: { devices: [], now_ms: Date.now() } }));
  await page.route('**/api/tv/devices', (r) => r.fulfill({ json: { devices: [] } }));
  await page.route('**/api/charts', (r) => r.fulfill({ json: { platforms } }));
  await page.route('**/api/charts/*', (r) => r.fulfill({ json: { charts: [] } }));
  await page.route(/\/api\/lists\/chart/, (r) => r.fulfill({ json: chart }));
  if (session) await page.route('**/api/session', async (r) => { const was = await (await r.fetch()).json(); await r.fulfill({ json: { ...was, ...session } }); });
  if (routes) await routes(page);
  await page.goto(`${base}/${phone.ua ? '?fnos=1' : ''}${hash}`);
  return { page, async close() { assert.deepEqual(errors, [], hash); await context.close(); } };
}

/** 压在按钮组那块地方的文字和能点的东西。翻下去以后内容会从那一行后面过去，只看钉住的。 */
const inMenu = (page, bar, pinned = false) => page.evaluate(({ bar, pinned }) => {
  const menu = { left: innerWidth - 112, right: innerWidth, top: bar, bottom: bar + 44 }, bad = [];
  const cross = (q) => q.width > 1 && q.height > 1 && q.left < menu.right - .5 && q.right > menu.left + .5 && q.top < menu.bottom - .5 && q.bottom > menu.top + .5;
  const stuck = (e) => { for (; e; e = e.parentElement) if (['fixed', 'sticky'].includes(getComputedStyle(e).position)) return true; return false; };
  const top = [...document.querySelectorAll('dialog[open]')].at(-1) ?? document.body;
  const shown = (e) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && getComputedStyle(e).clipPath === 'none' && (!pinned || stuck(e));
  // 横着能划的一排，露在外面的部分才算
  const clipped = (from, q) => { let { left, right, top, bottom } = q; for (let p = from; p; p = p.parentElement) { if (getComputedStyle(p).overflowX === 'visible') continue; const b = p.getBoundingClientRect(); left = Math.max(left, b.left); right = Math.min(right, b.right); top = Math.max(top, b.top); bottom = Math.min(bottom, b.bottom); } return { left, right, top, bottom, width: right - left, height: bottom - top }; };
  const text = document.createTreeWalker(top, NodeFilter.SHOW_TEXT);
  while (text.nextNode()) {
    const t = text.currentNode, e = t.parentElement;
    if (!t.data.trim() || ['STYLE', 'SCRIPT'].includes(e.tagName) || !shown(e) || parseFloat(getComputedStyle(e).fontSize) < 1) continue;
    const range = document.createRange();
    range.selectNodeContents(t);
    if ([...range.getClientRects()].some((q) => cross(clipped(e, q)))) bad.push(`字“${t.data.trim().slice(0, 20)}”`);
  }
  for (const e of top.querySelectorAll('button, a, input, select, summary, [role=button], .tv-arrival, .scene-alert, .menu')) if (shown(e) && cross(clipped(e.parentElement, e.getBoundingClientRect()))) bad.push(`${e.tagName}.${e.className} ${e.getAttribute('aria-label') ?? ''}`);
  return bad;
}, { bar, pinned });
/** 顶上那一行里能点的和标题：一样高、互不相压。 */
const row = (page, bar) => page.evaluate((bar) => {
  const all = [...document.querySelectorAll('.shell :is(button, a, input, .row-title, h1)')].filter((e) => e.checkVisibility({ opacityProperty: true }) && getComputedStyle(e).clipPath === 'none').map((e) => ({ e, q: e.getBoundingClientRect() })).filter(({ q }) => q.top < bar + 44 && q.bottom > bar + 2 && q.width > 1);
  const bad = [];
  for (const { e, q } of all) if (e.matches('button, a') && !e.closest('.search-box') && q.height < 43.5) bad.push(`${e.className} 只有 ${q.height} 高`);
  for (const [i, a] of all.entries()) for (const b of all.slice(i + 1)) if (!a.e.contains(b.e) && !b.e.contains(a.e) && !a.e.closest('.search-box') && a.q.left < b.q.right - .5 && a.q.right > b.q.left + .5) bad.push(`${a.e.className || a.e.tagName} 压着 ${b.e.className || b.e.tagName}`);
  const title = [...document.querySelectorAll('.topbar-sub-title, .row-title')].filter((e) => e.checkVisibility()).map((e) => { const q = e.getBoundingClientRect(), s = getComputedStyle(e); return [Math.round(q.left), Math.round(q.top), s.fontSize, s.lineHeight, e.scrollWidth > e.clientWidth].join(); });
  return { bad, title };
}, bar);

const artist = `#/library/artist/${encodeURIComponent('雾港乐队')}`, inner = '#/library/folder/fld%3Afiles%3A1860ace9b90d';
// 每页等哪个元素出来；second 是返回加标题的页
const main = { '#/home': '.scene .words', '#/search': '.singers', '#/library': '.library .lib-head', '#/charts': '.bd-list li', '#/more': '.more-page ul' };
const second = { '#/account': '.st-group-bar-wrap', '#/speakers': '.spk-tabs', '#/flow': '.flow-scene', '#/say': '.say-words', '#/tv': '.tv-settings', '#/partners': '.pt-hero', '#/library/tracks': '.tracks li', '#/library/artists': '.catalog-grid li', [artist]: '.artist-head', '#/library/playlists': '.list-head', '#/library/playlist/local%3A2': '.fixed-head', '#/library/favorites': '.fixed-head', '#/library/missing': '.lack-head', '#/library/folders': '.folders-shell', [inner]: '.folders-crumbs-mobile' };
const lone = { '#/welcome': '.onboarding' };
const listen = { server_id: 'demo', experience: { mode: 'local_player', policy: 'switchable', can_change_mode: true } };

const checks = {
  async 各页都不碰按钮组() {
    const secondPicked = Object.fromEntries(Object.entries(second).filter(([hash]) =>
      ['#/account', '#/speakers', '#/flow', '#/tv', '#/partners', '#/library/tracks', '#/library/artists', '#/library/folders', inner, artist].includes(hash)));
    const jobs = [
      ...Object.entries({ ...main, ...secondPicked, ...lone }).map(([hash, mark]) => ({ phone: iphone, hash, mark })),
      ...['#/home', '#/search', '#/library/tracks', '#/partners'].map((hash) => ({ phone: iphone, hash, mark: '.content > *', session: listen, what: '纯听 ' })),
      { phone: iphone, hash: '#/home', mark: '.auth-card', session: { authenticated: false, multi_user: true }, what: '登录 ' },
      { phone: iphone, hash: '#/home', mark: '.auth-card', session: { authenticated: false, setup_required: true, setup_code: 'DEMO2345' }, what: '首次设置 ' },
      ...[...Object.entries(main).filter(([hash]) => hash !== '#/charts'), ['#/account', second['#/account']], ['#/library/tracks', second['#/library/tracks']], [artist, second[artist]], [inner, second[inner]]]
        .map(([hash, mark]) => ({ phone: android, hash, mark })),
      { phone: android, hash: '#/home', mark: '.content > *', session: listen, what: '纯听 ' },
      { phone: android, hash: '#/home', mark: '.auth-card', session: { authenticated: false, multi_user: true }, what: '登录 ' },
    ];
    const titles = new Map();
    await inPairs(jobs, async ({ phone, hash, mark, session, what = '' }) => {
      const name = `${phone.width} ${what}${hash}`, { page, close } = await open(phone, hash, { session });
      await page.locator(mark).first().waitFor();
      await page.waitForTimeout(500);
      assert.equal(await page.evaluate(() => document.documentElement.classList.contains('fnos-row')), true, name);
      assert.deepEqual(await inMenu(page, phone.bar), [], `${name}：压在按钮组上`);
      const r = await row(page, phone.bar);
      assert.deepEqual(r.bad, [], `${name}：顶上那一行`);
      if (hash in second) { assert.equal(r.title.length, 1, `${name}：有标题`); titles.set(name, r.title[0]); }
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true, `${name}：没有横向滚动`);
      // 正文紧跟在这一行下面，没有只挪标题留一块空
      if (!what && !['#/home', '#/partners', '#/say'].includes(hash)) {
        const y = await page.evaluate((from) => Math.min(...[...document.querySelectorAll('.content :is(button, a, p, h1, h2, img, li, small)')].filter((e) => e.checkVisibility({ opacityProperty: true }) && getComputedStyle(e).clipPath === 'none').map((e) => e.getBoundingClientRect()).filter((q) => q.width > 1 && q.top >= from).map((q) => q.top)), phone.bar + 44);
        assert.ok(y - phone.bar - 46 < 34, `${name}：正文从 ${y} 开始，太空`);
      }
      await page.evaluate(() => scrollTo(0, 300));
      await page.waitForTimeout(400);
      assert.deepEqual(await inMenu(page, phone.bar, true), [], `${name}：翻下去以后压在按钮组上`);
      assert.deepEqual((await row(page, phone.bar)).title, r.title, `${name}：翻下去标题不动`);
      await close();
    });
    for (const w of [402, 360]) assert.equal(new Set([...titles].filter(([k]) => k.startsWith(w)).map(([, v]) => v)).size, 1, `二级页标题同一处、同一大小：${JSON.stringify([...titles])}`);
  },
  async 电视上线的提示() {
    const pages = { ...main, ...second };
    const picked = [
      ...['#/home', '#/search', '#/library', '#/charts', '#/more'].map((hash) => ({ phone: iphone, hash })),
      ...['#/home', '#/charts'].map((hash) => ({ phone: android, hash })),
    ];
    await inPairs(picked, async ({ phone, hash }) => {
      const { page, close } = await open(phone, hash);
      await page.locator(pages[hash]).first().waitFor();
      page.tv = tv;
      await page.locator('.tv-arrival').waitFor();
      await page.waitForTimeout(500);
      const what = `${phone.width} ${hash}`;
      assert.deepEqual(await inMenu(page, phone.bar), [], `${what}：压在按钮组上`);
      const hit = await page.evaluate(() => {
        const n = document.querySelector('.tv-arrival').getBoundingClientRect(), shown = (e) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && getComputedStyle(e).clipPath === 'none' && !e.closest('.tv-arrival');
        return [...document.querySelectorAll('.shell :is(button, a, input, h1, h2, p, .row-title)')].filter((e) => { const q = e.getBoundingClientRect(); return shown(e) && q.width > 1 && q.left < n.right - .5 && q.right > n.left + .5 && q.top < n.bottom - .5 && q.bottom > n.top + .5; }).map((e) => e.className || e.textContent);
      });
      assert.deepEqual(hit, [], `${what}：提示压住这些`);
      await close();
    });
  },
  async 菜单抽屉和弹层() {
    const tap = (s) => async (page) => { await page.locator(s).first().click(); };
    const pops = {
      首页提醒条: ['#/home', async () => {}, '.scene-alert'],
      主题: ['#/more', tap('.theme-pill')], 传声: ['#/more', tap('.announce-ball:visible')],
      播放到: ['#/library', tap('.library-output .chip')], 歌曲菜单: ['#/library/tracks', tap('.track-more')], 排序: ['#/library/tracks', tap('.catalog-sort:not(.batch-toggle)')],
      搜索结果菜单: ['#/search', async (page) => { await page.locator('.search-box input').fill('Nova'); await page.locator('.hit-more').first().click(); }],
      歌单工具: ['#/library/playlists', tap('.head-icon-btn[aria-label="更多歌单操作"]')], 目录树: ['#/library/folders', tap('.folders-mobile-tree-btn')],
      文件夹排序: ['#/library/folders', async (page) => { await page.locator('.pick-btn').first().evaluate((e) => scrollBy(0, e.getBoundingClientRect().top - innerHeight / 2 - 10)); await page.locator('.pick-btn').first().click(); }, '.menu'],
      问答设置: ['#/speakers', async (page) => { await page.getByRole('button', { name: '配置 AI 问答' }).click(); }],
      配对电视: ['#/tv', async (page) => { await page.getByRole('button', { name: '配对电视' }).click(); }],
      登船证: ['#/partners', async (page) => { await page.locator('.pt-podium button, .pt-orbit button').first().evaluate((e) => e.click()); }, '.pt-pass-dlg'],
    };
    const picked = [
      ...Object.entries(pops).map(([name, v]) => ({ phone: iphone, name, v })),
      ...Object.entries(pops).filter(([name]) => name === '主题').map(([name, v]) => ({ phone: android, name, v })),
    ];
    await inPairs(picked, async ({ phone, name, v: [hash, act, mark = 'dialog.sheet[open]'] }) => {
      const what = `${phone.width}×${phone.height} ${name}`, { page, close } = await open(phone, hash);
      await page.locator({ ...main, ...second }[hash]).first().waitFor();
      await act(page);
      await page.locator(mark).first().waitFor();
      await page.waitForTimeout(500);
      const top = await page.locator(mark).first().evaluate((e) => e.getBoundingClientRect().top);
      assert.ok(top >= phone.bar + 44, `${what}：从 ${top} 开始，要在按钮组下面`);
      if (mark !== '.menu') assert.deepEqual(await inMenu(page, phone.bar), [], what);
      await close();
    });
  },
  async 抽屉再长也不高过按钮组() {
    // 源码里用到的每一种抽屉都撑到最长量一遍，以后新加的也会量到
    const src = path.join(root, 'web/src'), kinds = new Set(['']);
    for (const f of fs.readdirSync(src, { recursive: true }).filter((f) => f.endsWith('.tsx'))) for (const [, name] of fs.readFileSync(path.join(src, f), 'utf8').matchAll(/<Sheet\b[^\n]*?className="([^"]+)"/g)) kinds.add(name);
    assert.ok(kinds.size > 5, [...kinds].join());
    for (const phone of [iphone, android]) {
      const { page, close } = await open(phone, '#/more');
      await page.locator('.more-page ul').waitFor();
      await page.locator('.theme-pill').click();
      await page.locator('dialog.sheet[open]').waitFor();
      const high = await page.evaluate((kinds) => {
        document.querySelector('dialog.sheet[open]').close();
        return kinds.map((name) => {
          const d = document.createElement('dialog'), long = document.createElement('div');
          d.className = `sheet glass ${name}`; d.style.transition = d.style.animation = 'none'; long.style.height = '3000px';
          d.append(long); document.body.append(d); d.showModal();
          const { top } = d.getBoundingClientRect();
          d.remove();
          return [name, top];
        });
      }, [...kinds]);
      assert.deepEqual(high.filter(([, top]) => top < phone.bar + 44), [], `${phone.width}×${phone.height}`);
      await close();
    }
  },
  async MV竖屏的关闭键() {
    for (const [phone, theme] of [[iphone, 'dark'], [android, 'light']]) {
      const { page, close } = await open(phone, '#/library/tracks', { theme });
      await page.locator('.mv-tag').first().click();
      await page.locator('.mv-tall .mv-x').waitFor();
      await page.waitForTimeout(600);
      assert.deepEqual(await inMenu(page, phone.bar), []);
      const at = await page.evaluate(() => { const q = (s) => document.querySelector(s).getBoundingClientRect(), x = q('.mv-tall .mv-x'); return { left: x.left, right: x.right, top: x.top, h: x.height, brand: q('.mv-tall .brand').left, frame: q('.mv-frame').top, cross: document.querySelector('.mv-x > svg').checkVisibility(), down: document.querySelector('.mv-x-down').checkVisibility() }; });
      assert.ok(at.left < 20 && at.right <= at.brand && at.top >= phone.bar && at.h >= 44 && at.frame >= at.top + at.h, JSON.stringify(at));
      assert.deepEqual([at.cross, at.down], [false, true], '往下收的箭头');
      await page.getByRole('button', { name: '更换 MV' }).click();
      const sheet = page.locator('.mv-box dialog.sheet[open], dialog.sheet[open]').first();
      await sheet.waitFor();
      await page.waitForTimeout(400);
      assert.deepEqual(await inMenu(page, phone.bar), [], 'MV 里的抽屉');
      await page.keyboard.press('Escape');
      await sheet.waitFor({ state: 'detached' });
      await page.getByRole('button', { name: '关闭 MV' }).click();
      await page.locator('.mv-box').waitFor({ state: 'detached' });
      await close();
    }
  },
  async 横着和平板不变() {
    for (const [width, height] of [[874, 402], [820, 1180]]) {
      const { page, close } = await open({ ...iphone, width, height, inset: 0 }, '#/library/tracks');
      await page.locator('.tracks li').first().waitFor();
      assert.equal(await page.evaluate(() => document.documentElement.className.split(' ').filter((x) => x.includes('fnos')).join()), 'in-fnos', `${width}×${height}`);
      assert.equal(await page.evaluate(() => getComputedStyle(document.querySelector('.row-title')).display), 'none');
      await close();
    }
  },
  async 普通手机浏览器和以前一样() {
    // 改版前量的：元素离屏幕顶上多远、多高
    const got = {};
    const picked = ['#/home', '#/library/tracks'];
    for (const hash of picked) {
      const s = MARKS[hash];
      const { page, close } = await open(plain, hash);
      await page.locator({ ...main, ...second }[hash]).first().waitFor();
      await page.waitForTimeout(500);
      got[hash] = await page.evaluate((s) => s.map((x) => { const q = document.querySelector(x).getBoundingClientRect(); return [q.left, q.top, q.height].map(Math.round).join(); }), s);
      assert.equal(await page.evaluate(() => /fnos/.test(document.documentElement.className)), false);
      await close();
    }
    assert.deepEqual(got, Object.fromEntries(picked.map((hash) => [hash, PLAIN[hash]])));
  },
  async 窄屏文件夹页返回不被压住() {
    for (const width of [360, 390]) {
      const { page, close } = await open({ ...plain, width }, inner);
      await page.locator('.folders-shell').waitFor();
      for (const name of ['本机', '名字特别特别长的虚构客厅音箱']) {
        const q = await page.evaluate((name) => {
          document.querySelector('.folders-topbar .chip b').textContent = name;
          const r = (s) => document.querySelector(s).getBoundingClientRect(), back = r('.folders-back'), tree = r('.folders-mobile-tree-btn'), chip = r('.folders-topbar .chip');
          return { arrow: r('.folders-back svg').width, back: back.right, wide: back.width, tree: tree.left, treeEnd: tree.right, chip: chip.left, end: chip.right, w: innerWidth };
        }, name);
        assert.ok(q.back <= q.tree && q.treeEnd <= q.chip && q.end <= q.w && q.wide >= 60 && q.arrow >= 12, `${width} ${name} ${JSON.stringify(q)}`);
      }
      assert.equal(await page.getByRole('button', { name: '目录树', exact: true }).count(), 1);
      await close();
    }
  },
  async 文件夹返回链接保留读屏名() {
    for (const [hash, expected] of [['#/library/folders', '曲库'], [inner, /.+/]]) {
      const { page, close } = await open(iphone, hash);
      await page.locator('.folders-shell').waitFor();
      await page.waitForTimeout(300);
      const back = page.locator('.folders-back');
      assert.equal(await page.locator('.folders-topbar').getByRole('link', { name: expected }).count(), 1, `${hash}：读屏名应存在`);
      const info = await back.evaluate((el) => {
        const svg = el.querySelector('svg'), span = el.querySelector('span');
        return { svg: svg && getComputedStyle(svg).display, span: span && getComputedStyle(span).display, text: span?.textContent?.trim() };
      });
      assert.equal(info.svg, 'none', `${hash}：原箭头图标隐藏`);
      assert.notEqual(info.span, 'none', `${hash}：文字 span 不被 display:none 移除`);
      assert.ok(info.text, `${hash}：有文字`);
      await close();
    }
  },
  async 纯听同路人滚动后返回和标题不被模糊层盖住() {
    const { page, close } = await open(iphone, '#/partners', { session: listen, routes: async (p) => { await p.route('**/api/about/funding*', (r) => r.fulfill({ json: funding })); } });
    await page.locator('.pt-podium').waitFor();
    await page.waitForTimeout(300);
    // 未滚动时不挂模糊层
    const before = await page.evaluate(() => {
      const s = getComputedStyle(document.querySelector('.shell'), '::after');
      return { content: s.content, blur: s.backdropFilter, scrolled: document.documentElement.classList.contains('fnos-scrolled') };
    });
    assert.deepEqual(before, { content: 'none', blur: 'none', scrolled: false }, '未滚动不应有模糊层');
    await page.evaluate(() => scrollTo(0, 420));
    await page.waitForTimeout(300);
    const after = await page.evaluate(() => {
      const shell = document.querySelector('.shell');
      const s = getComputedStyle(shell, '::after');
      const back = document.querySelector('.pt-back'), title = document.querySelector('.pt .row-title'), sky = document.querySelector('.pt-sky');
      const traps = (el) => {
        const list = [];
        for (let p = el.parentElement; p && p !== shell; p = p.parentElement) {
          const st = getComputedStyle(p);
          if (st.isolation === 'isolate' || (st.zIndex !== 'auto' && st.position !== 'static') || st.opacity !== '1' || st.transform !== 'none' || st.filter !== 'none') list.push(p.className || p.tagName);
        }
        return list;
      };
      return {
        scrolled: document.documentElement.classList.contains('fnos-scrolled'),
        blur: s.backdropFilter,
        afterZ: Number(s.zIndex),
        backZ: Number(getComputedStyle(back).zIndex),
        titleZ: Number(getComputedStyle(title).zIndex),
        backTraps: traps(back),
        titleTraps: traps(title),
        skyZ: getComputedStyle(sky).zIndex,
      };
    });
    assert.equal(after.scrolled, true);
    assert.match(after.blur, /blur\(/);
    assert.ok(after.backZ > after.afterZ && after.titleZ > after.afterZ, JSON.stringify(after));
    assert.deepEqual(after.backTraps, [], `返回按钮被层叠上下文困住：${after.backTraps}`);
    assert.deepEqual(after.titleTraps, [], `标题被层叠上下文困住：${after.titleTraps}`);
    assert.equal(after.skyZ, '-1', '星空背景仍在内容后面');
    await close();
    // 首页不需要模糊层
    const home = await open(iphone, '#/home');
    await home.page.locator('.scene .words').waitFor();
    const homeAfter = await home.page.evaluate(() => {
      document.documentElement.classList.add('fnos-scrolled');
      const s = getComputedStyle(document.querySelector('.shell'), '::after');
      return { content: s.content, blur: s.backdropFilter };
    });
    assert.deepEqual(homeAfter, { content: 'none', blur: 'none' }, '首页不需要模糊层');
    await home.close();
  },
  async 运行中改宽度和只改高度() {
    const { page, close } = await open(iphone, '#/library/tracks');
    await page.locator('.tracks li').first().waitFor();
    const topBefore = await page.locator('.back').evaluate((e) => Math.round(e.getBoundingClientRect().top));
    // 只改高度（模拟弹出键盘，甚至矮于宽度）：不重判，顶栏不跳
    for (const height of [460, 350]) {
      await page.setViewportSize({ width: 402, height });
      const state = await page.evaluate(() => ({ row: document.documentElement.classList.contains('fnos-row'), top: Math.round(document.querySelector('.back').getBoundingClientRect().top) }));
      assert.deepEqual(state, { row: true, top: topBefore }, `只改高度到 ${height} 不应触发`);
    }
    // 宽度变宽（横屏/展开）：立刻去掉 fnos-row，无需等待
    await page.setViewportSize({ width: 874, height: 402 });
    assert.equal(await page.evaluate(() => document.documentElement.classList.contains('fnos-row')), false, '转横屏应立刻去掉 fnos-row');
    assert.equal(await page.evaluate(() => document.documentElement.classList.contains('in-fnos')), true);
    // 横屏时先滚到中间，再转回竖屏：马上就有模糊层（fnos-scrolled）
    await page.evaluate(() => scrollTo(0, 300));
    await page.setViewportSize({ width: 402, height: 874 });
    const restored = await page.evaluate(() => ({ row: document.documentElement.classList.contains('fnos-row'), scrolled: document.documentElement.classList.contains('fnos-scrolled'), blur: getComputedStyle(document.querySelector('.shell'), '::after').backdropFilter }));
    assert.equal(restored.row, true, '转回竖屏应立刻加上 fnos-row');
    assert.equal(restored.scrolled, true, '已在中间时应马上有 fnos-scrolled');
    assert.match(restored.blur, /blur\(/);
    // 分屏变宽（平板宽度）与变窄
    await page.setViewportSize({ width: 820, height: 1180 });
    assert.equal(await page.evaluate(() => document.documentElement.classList.contains('fnos-row')), false, '平板宽度应去掉 fnos-row');
    await page.setViewportSize({ width: 400, height: 1180 });
    assert.equal(await page.evaluate(() => document.documentElement.classList.contains('fnos-row')), true, '分屏变窄应立刻加上 fnos-row');
    await close();
    // 普通浏览器不装滚动监听，滚动后不加 fnos-scrolled
    const p = await open(plain, '#/library/tracks');
    await p.page.locator('.tracks li').first().waitFor();
    await p.page.evaluate(() => scrollTo(0, 300));
    await p.page.waitForTimeout(100);
    assert.equal(await p.page.evaluate(() => document.documentElement.classList.contains('fnos-scrolled')), false, '普通浏览器不应挂 fnos-scrolled');
    await p.close();
  },
  async 漏掉的三种状态() {
    // 4a. 非管理员直接打开流转页
    {
      const { page, close } = await open(iphone, '#/flow', { session: { can: { settings: false, alarm_devices: [] } } });
      await page.locator('.empty').waitFor();
      await page.waitForTimeout(300);
      assert.deepEqual(await inMenu(page, iphone.bar), [], '非管理员流转页不碰按钮组');
      const q = await page.locator('.empty p').evaluate((e) => { const r = e.getBoundingClientRect(); return { top: r.top, left: r.left }; });
      assert.ok(q.top >= iphone.bar + 44 + 8 && q.left >= 16, `非管理员流转页被顶栏盖住：${JSON.stringify(q)}`);
      await close();
    }
    // 4b. 首页冷启动读不出数据时的错误提示
    {
      const { page, close } = await open(iphone, '#/home', {
        routes: async (p) => {
          await p.route('**/api/observer', (r) => r.fulfill({ status: 500, json: { error: '读取状态失败' } }));
          await p.route('**/api/commands*', (r) => r.fulfill({ status: 500, json: { error: '读取状态失败' } }));
        },
      });
      await page.locator('.content > .notice').waitFor();
      await page.waitForTimeout(300);
      assert.deepEqual(await inMenu(page, iphone.bar), [], '首页冷启动错误提示不碰按钮组');
      const q = await page.evaluate(() => ({ notice: document.querySelector('.content > .notice').getBoundingClientRect().top, brand: document.querySelector('.topbar .brand').getBoundingClientRect().bottom }));
      assert.ok(q.notice >= iphone.bar + 44 + 8 && q.notice > q.brand, `首页冷启动错误压在状态栏/顶栏下面：${JSON.stringify(q)}`);
      await close();
    }
    // 4c. 专辑页加载中（飞牛 App 与普通浏览器都要有返回和标题）
    for (const phone of [iphone, plain]) {
      let release;
      const hold = new Promise((r) => { release = r; });
      const { page, close } = await open(phone, '#/library/album/demo-loading-album', {
        routes: async (p) => { await p.route('**/api/library/albums/*', async (r) => { await hold; await r.abort(); }); },
      });
      await page.locator('.boot .spinner').waitFor();
      await page.waitForTimeout(300);
      const back = page.locator('.back');
      assert.equal(await back.isVisible(), true, `${phone.ua ? '飞牛' : '普通'}专辑加载页应有返回`);
      if (phone.ua) {
        const title = page.locator('.row-title');
        assert.equal(await title.isVisible(), true, '飞牛专辑加载页应有标题');
        assert.equal((await title.textContent()).trim(), '专辑');
        assert.deepEqual(await inMenu(page, phone.bar), []);
        assert.deepEqual((await row(page, phone.bar)).bad, []);
      } else {
        const left = await back.evaluate((e) => e.getBoundingClientRect().left);
        assert.ok(left >= 16, `普通浏览器返回按钮应有左边距：${left}`);
      }
      release();
      await close();
    }
  },
  async 矮屏下拉菜单向上和向下高度() {
    const { page, close } = await open(iphone, '#/account');
    await page.locator('.st-group-bar-wrap').waitFor();
    await page.getByRole('tab', { name: '小爱音箱' }).click();
    await page.locator('#set-speaker-voice button').first().click();
    await page.getByRole('tab', { name: '连续播放' }).click();
    const btn = page.getByRole('combobox', { name: '最长放多久' });
    await btn.waitFor();
    await page.setViewportSize({ width: 402, height: 440 });
    await page.waitForTimeout(150);
    // 向下展开恢复原来限高（min(320px, 50svh) = 220px）
    await btn.evaluate((e) => scrollBy(0, e.getBoundingClientRect().top - 175));
    await page.waitForTimeout(100);
    await btn.evaluate((e) => e.click());
    await page.locator('.pick-menu.menu-down').waitFor();
    const downH = await page.locator('.pick-menu.menu-down').evaluate((e) => e.getBoundingClientRect().height);
    assert.ok(downH >= 200, `向下展开高度被误压：${downH}`);
    await btn.evaluate((e) => e.click());
    await page.locator('.pick-menu').waitFor({ state: 'detached' });
    // 向上展开至少能看到三项（>= 142px）
    await btn.evaluate((e) => scrollBy(0, e.getBoundingClientRect().top - 310));
    await page.waitForTimeout(100);
    await btn.evaluate((e) => e.click());
    await page.locator('.pick-menu:not(.menu-down)').waitFor();
    const upH = await page.locator('.pick-menu:not(.menu-down)').evaluate((e) => e.getBoundingClientRect().height);
    assert.ok(upH >= 142, `向上展开看不到三项：${upH}`);
    await close();
  },
  async 音箱页和电视页有提示时标题还在() {
    for (const [hash, mark] of [['#/speakers', '.spk-tabs']]) {
      const { page, close } = await open(iphone, hash);
      await page.locator(mark).first().waitFor();
      page.tv = tv;
      await page.locator('.tv-arrival').waitFor();
      await page.waitForTimeout(400);
      const checkTitle = async (when) => {
        const s = await page.evaluate(() => {
          const t = document.querySelector('.topbar-sub-title'), n = document.querySelector('.tv-arrival');
          const tr = t.getBoundingClientRect(), nr = n.getBoundingClientRect();
          const st = getComputedStyle(t);
          return { opacity: st.opacity, pe: st.pointerEvents, titleBottom: tr.bottom, noticeTop: nr.top };
        });
        assert.equal(s.opacity, '1', `${hash} ${when}：标题应保留`);
        assert.notEqual(s.pe, 'none', `${hash} ${when}：标题仍可点`);
        assert.ok(s.noticeTop >= s.titleBottom, `${hash} ${when}：提示在标题下一行 ${JSON.stringify(s)}`);
      };
      await checkTitle('顶部');
      await page.evaluate(() => scrollTo(0, 200));
      await page.waitForTimeout(300);
      await checkTitle('滚动后');
      await close();
    }
  },
  async 同路人星座头像不盖住顶栏() {
    const desk = { width: 1280, height: 900, bar: 0, inset: 0 };
    const withFunding = async (p) => { await p.route('**/api/about/funding*', (r) => r.fulfill({ json: funding })); };
    const checkOverlap = async (page, topSelector, label) => {
      await page.locator('.pt-star').first().waitFor();
      await page.waitForTimeout(300);
      const picked = await page.evaluate((topSelector) => {
        const tops = [...document.querySelectorAll(topSelector)].filter((e) => e.checkVisibility());
        const stars = [...document.querySelectorAll('.pt-star')].filter((e) => {
          const sat = e.closest('.pt-sat');
          return sat && Number(getComputedStyle(sat).zIndex) > 30;
        });
        for (const [si, s] of stars.entries()) {
          const sr = s.getBoundingClientRect();
          for (const [ti, t] of tops.entries()) {
            const tr = t.getBoundingClientRect();
            const lx = Math.max(sr.left + 2, tr.left + 2), rx = Math.min(sr.right - 2, tr.right - 2);
            const dy = (sr.top + sr.height / 2) - (tr.top + tr.height / 2);
            if (rx - lx >= 4 && dy > 30) {
              s.dataset.tfTestStar = String(si);
              t.dataset.tfTestTop = String(ti);
              scrollBy(0, dy);
              return { found: true, cx: (lx + rx) / 2, si: String(si), ti: String(ti) };
            }
          }
        }
        return { found: false };
      }, topSelector);
      assert.equal(picked.found, true, `${label}：应找到高 z-index 头像可滚到顶栏下`);
      await page.waitForTimeout(200);
      const hit = await page.evaluate(({ cx, si, ti }) => {
        const s = document.querySelector(`[data-tf-test-star="${si}"]`);
        const t = document.querySelector(`[data-tf-test-top="${ti}"]`);
        const sr = s.getBoundingClientRect(), tr = t.getBoundingClientRect();
        const cy = (Math.max(sr.top, tr.top) + Math.min(sr.bottom, tr.bottom)) / 2;
        const el = document.elementFromPoint(cx, cy);
        const ptIso = getComputedStyle(document.querySelector('.pt')).isolation;
        const orbitIso = getComputedStyle(document.querySelector('.pt-orbit')).isolation;
        return {
          scrollY,
          onTop: !!(el && t.contains(el)),
          hitClass: el ? `${el.tagName}.${el.getAttribute('class') ?? ''}` : 'null',
          topClass: `${t.tagName}.${t.getAttribute('class') ?? ''}`,
          ptIso,
          orbitIso,
        };
      }, picked);
      assert.equal(hit.onTop, true, `${label}：顶栏应盖住头像，实际命中 ${hit.hitClass} 而非 ${hit.topClass}`);
      return hit;
    };

    // 1. 普通电脑（1280×900）：头像不能盖住顶部导航，.pt 保持 isolation: isolate
    for (const theme of ['dark']) {
      const { page, close } = await open(desk, '#/partners', { theme, routes: withFunding });
      const res = await checkOverlap(page, '.topbar .tabs a', `普通电脑 ${theme}`);
      assert.equal(res.ptIso, 'isolate', `普通电脑 ${theme}：.pt 应恢复 isolation: isolate`);
      await close();
    }
    // 2. 普通手机（390×844）：头像不能盖住返回/标题，.pt 保持 isolation: isolate
    {
      const { page, close } = await open(plain, '#/partners', { routes: withFunding });
      const res = await checkOverlap(page, '.topbar .crumb, .topbar .topbar-sub-title', '普通手机');
      assert.equal(res.ptIso, 'isolate', '普通手机：.pt 应恢复 isolation: isolate');
      await close();
    }
    // 3. 飞牛竖屏纯听（402×874）：头像不能盖住返回和标题，.pt-orbit 单独隔离以防压住模糊层/返回/标题
    {
      const { page, close } = await open(iphone, '#/partners', { session: listen, routes: withFunding });
      const res = await checkOverlap(page, '.pt-back, .pt .row-title', '飞牛竖屏纯听');
      assert.equal(res.ptIso, 'auto', '飞牛竖屏纯听：.pt 不隔离以便返回和标题浮在模糊层上');
      assert.equal(res.orbitIso, 'isolate', '飞牛竖屏纯听：.pt-orbit 应单独隔离');
      await close();
    }
  },
};
const MARKS = { '#/home': ['.topbar .brand-fish', '.scene-alert', '.raft'], '#/search': ['.search-top h1', '.search-top .chip', '.search-box'], '#/library': ['.library-output .chip', '.lib-head h1', '.lib-search'], '#/charts': ['.bd-plats', '.bd-plats button:nth-child(2)', '.bd-charts'], '#/more': ['.more-head h1', '.theme-pill', '.more-page ul'], '#/account': ['.crumb', '.content h1', '.st-group-bar-wrap'], '#/speakers': ['.crumb', '.content h1', '.spk-tabs'], '#/flow': ['.crumb', '.content h1'], '#/say': ['.crumb', '.raft'], '#/tv': ['.crumb', '.content h1'], '#/partners': ['.crumb', '.pt-hero'], '#/library/tracks': ['.back', '.catalog-top .chip', '.catalog-head h1', '.catalog-switch'], '#/library/playlists': ['.library-output .chip', '.back', '.content h1'], '#/library/favorites': ['.library-output .chip', '.back', '.fixed-head'], '#/library/missing': ['.back', '.content h1'] };
const PLAIN = {
  '#/home': ['16,8,40', '18,58,44', '81,112,228'],
  '#/search': ['18,24,41', '213,22,44', '18,82,52'],
  '#/library': ['18,24,44', '18,82,36', '18,176,52'],
  '#/charts': ['18,18,45', '132,22,37', '10,75,39'],
  '#/more': ['18,42,41', '272,44,36', '18,101,360'],
  '#/account': ['16,8,38', '18,64,38', '18,112,52'],
  '#/speakers': ['16,8,38', '18,64,41', '18,123,44'],
  '#/flow': ['16,8,38', '18,150,30'],
  '#/say': ['16,8,38', '78,68,234'],
  '#/tv': ['16,8,38', '18,76,37'],
  '#/partners': ['16,8,38', '18,64,564'],
  '#/library/tracks': ['18,12,44', '213,12,44', '18,62,30', '18,109,48'],
  '#/library/playlists': ['18,24,44', '18,82,44', '18,145,36'],
  '#/library/favorites': ['18,24,44', '18,82,44', '18,144,332'],
  '#/library/missing': ['18,24,44', '18,86,41'],
};

let failed = 0;
try {
  for (const [name, check] of Object.entries(checks)) {
    if (process.argv[2] && !name.includes(process.argv[2])) continue;
    try { await check(); console.log(`✓ ${name}`); } catch (e) { failed++; console.error(`✗ ${name}\n${e.message}`); }
  }
} finally {
  await browser.close();
  demo.kill();
  await new Promise((r) => demo.exitCode === null && demo.signalCode === null ? demo.once('exit', r) : r());
  fs.rmSync(tmp, { recursive: true, force: true });
}
process.exitCode = failed ? 1 : 0;
