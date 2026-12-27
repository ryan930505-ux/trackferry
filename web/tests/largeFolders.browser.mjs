// 在 web 下构建后运行 node --test tests/largeFolders.browser.mjs。只使用虚构数据。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';

const assets = fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
let browser;
before(async () => { browser = await launchBrowser(); });
after(() => browser.close());

async function open(t, path, count, folders = 0, dist = assets) {
  const page = await browser.newPage({ serviceWorkers: 'block', reducedMotion: 'reduce' });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  t.after(async () => { await page.close(); assert.deepEqual(errors, []); });
  page.setDefaultTimeout(6000);
  const tracks = Array.from({ length: count }, (_, i) => ({
    id: i + 1, title: '虚构歌曲' + (i + 1), artist: '虚构歌手', album: '虚构专辑', format: 'flac', duration_ms: 180000,
  }));
  const root = { id: 'r', name: '虚构目录', direct_tracks: folders ? 0 : count, total_tracks: count || folders, child_count: folders };
  const children = Array.from({ length: folders }, (_, i) => ({
    id: 'c' + i, parent_id: 'r', name: '示例' + i, direct_tracks: count || 1, total_tracks: count || 1, child_count: 0,
  }));
  await page.route('**/*', route => {
    const { origin, pathname, searchParams } = new URL(route.request().url());
    if (origin !== 'http://localhost') return route.abort();
    if (pathname === '/' || pathname.startsWith('/assets/')) return route.fulfill({ path: dist + (pathname === '/' ? '/index.html' : pathname) });
    const send = json => route.fulfill({ json });
    switch (decodeURIComponent(pathname)) {
      case '/api/session': return send({ authenticated: true, user: { id: 1, name: '测试', role: 'member' }, server_id: 'demo',
        experience: { mode: 'local_player', policy: 'local_only', can_change_mode: false }, can: { settings: false }, build: { version: 'test', commit: 'test' } });
      case '/api/library/folders/tree': return send({ enabled: true, available: true, root_id: 'r', nodes: [root, ...children] });
      case '/api/library/folders/c0': return send({ folder: children[0], breadcrumbs: [root, children[0]], children: [], tracks, list_id: 'libfolder:c0', listening: {} });
      case '/api/library/folders/r':
        if (folders) return send({ folder: root, breadcrumbs: [root], children, tracks: [], list_id: 'libfolder:r', listening: {} });
        return send({ folder: root, breadcrumbs: [root], children, tracks: searchParams.get('sort') === 'added' ? tracks.slice().reverse() : tracks, list_id: 'libfolder:r', listening: {} });
      case '/api/lists/chart:netease:hot': return send({
        list: { guid: 'chart:netease:hot', name: '虚构热歌榜', trackCount: count, local: false },
        entries: tracks.map(track => ({ ...track, ref: 'c:' + track.id, title: '榜单歌' + track.id, state: 'online' })), tracks: [],
        summary: { total: count, library: 0, online: count, by_name: 0, missing: 0 }, random_excluded: false,
      });
      case '/api/library/artist': return send({ tracks });
      case '/api/library/albums/p': return send({ album: { id: 'p', name: '虚构专辑', artist: '虚构歌手', tracks: count }, tracks });
      case '/api/library/favorites': return send({ tracks, total: count });
      case '/api/library/playlists': return send({ playlists: tracks.map(s => ({ name: '歌单' + Math.max(2, s.id), guid: 'local:' + s.id, trackCount: 1, local: true })) });
      case '/api/library/playlists/local:p': return send({ guid: 'local:p', name: '虚构歌单', local: true, total: count, tracks: [],
        entries: tracks.map(track => ({ ...track, ref: 'lib:' + track.id, state: 'library', track })) });
      default: return route.abort();
    }
  });
  await page.goto('http://localhost/#/library/' + path);
  return page;
}

// 每次滚到已追加部分的末尾，直到目标行真的进入视口。
async function bottom(page, selector, title) {
  await page.locator(selector).first().waitFor();
  await page.waitForFunction(([selector, title]) => {
    const last = document.querySelector(selector + ':last-child');
    scrollTo(0, document.scrollingElement.scrollHeight);
    if (last?.querySelector('b')?.textContent !== title) return false;
    const rect = last.getBoundingClientRect();
    return rect.top >= 0 && rect.bottom <= innerHeight;
  }, [selector, title], { timeout: 120000 });
}

async function firstScreen(t, dist) {
  const page = await open(t, 'folders', 5000, 1, dist);
  const link = page.locator('.folder-card-link');
  await link.evaluate(el => el.addEventListener('click', () => performance.mark('open-folder'), { once: true }));
  await link.click();
  await page.waitForFunction(() => document.querySelector('.tracks li'));
  const sample = await page.evaluate(async () => {
    await new Promise(requestAnimationFrame);
    return { ms: performance.measure('first-screen', 'open-folder').duration,
      rows: document.querySelectorAll('.tracks li').length, nodes: document.querySelectorAll('*').length };
  });
  assert.equal(sample.rows, 60);
  return { page, ...sample };
}

test('五千首目录点开首屏，连续滚到最后一首', async t => {
  // 指定 2fe31ab64 的构建目录时同机交替测五轮，比较中位数，允许相差一帧。
  const baseline = process.env.TF_FOLDER_BASELINE;
  const old = [], current = [];
  const rounds = baseline ? 5 : 1;
  let page;
  for (let i = 0; i < rounds; i++) {
    const base = baseline && await firstScreen(t, baseline);
    if (base) { old.push(base.ms); await base.page.close(); }
    const sample = await firstScreen(t, assets);
    current.push(sample.ms);
    assert.ok(sample.nodes <= (base?.nodes ?? 1669), '首屏元素数增加到 ' + sample.nodes);
    page = sample.page;
    if (i + 1 < rounds) await page.close();
    t.diagnostic(JSON.stringify({ baseline: base?.ms, ms: sample.ms, nodes: sample.nodes }));
  }
  const median = times => times.sort((a, b) => a - b)[Math.floor(times.length / 2)];
  assert.ok(median(current) <= (baseline ? median(old) + 1000 / 60 : 250), '点开目录到首屏变慢');
  await bottom(page, '.tracks li', '虚构歌曲5000');
  assert.equal(await page.locator('.tracks li').last().locator('.track-no').innerText(), '5000');
  const middle = page.locator('.tracks li').nth(2499);
  await middle.evaluate(el => el.scrollIntoView({ block: 'center' }));
  const top = await page.evaluate(() => scrollY);
  await middle.locator('a').first().click();
  await page.locator('.artist-head').waitFor();
  await page.goBack();
  // 悬停会用播放键替代序号。移开鼠标，等浏览器绘制返回位置的实际内容。
  await page.mouse.move(0, 0);
  await page.waitForFunction(y => Math.abs(scrollY - y) < 2 &&
    document.querySelector('.tracks li:nth-child(2500) .track-no')?.innerText === '2500', top);
  assert.equal(await middle.locator('.track-name b').innerText(), '虚构歌曲2500');
});

test('跨批次的首尾能一起选，过滤后仍按原目录播放', async t => {
  const page = await open(t, 'folders', 240);
  await page.locator('.batch-toggle').click();
  await page.locator('.tracks li').first().click();
  await bottom(page, '.tracks li', '虚构歌曲240');
  const last = page.locator('.tracks li').last();
  assert.equal(await last.locator('.track-no').innerText(), '240');
  await last.click();
  assert.match(await page.locator('.batch-bar strong').innerText(), /2/);
  await page.keyboard.press('Escape');
  await page.locator('.filter input').fill('歌曲239');
  const sent = page.waitForRequest(r => r.url().endsWith('/play-sessions') && r.method() === 'POST');
  await page.getByRole('button', { name: /^播放虚构歌曲239，/ }).click();
  const body = (await sent).postDataJSON();
  assert.equal(body.track_id, 239);
  assert.deepEqual(body.source, { type: 'folder', id: 'r', sort: 'source', recursive: false });
});

test('子目录，换列数和列表模式后能到末尾', async t => {
  const page = await open(t, 'folders', 0, 180);
  await bottom(page, '.folder-card', '示例179');
  await page.setViewportSize({ width: 390, height: 720 });
  await page.getByRole('button', { name: '紧凑列表视图' }).click();
  await bottom(page, '.folder-card', '示例179');
});

for (const [path, selector] of [
  ['album/p', '.tracks li'], ['artist/p', '.tracks li'], ['favorites', '.tracks li'],
  ['playlist/local:p', '.entries li'],
]) test(path + ' 长列表可以连续滚到底', async t => {
  await bottom(await open(t, path, 180), selector, '虚构歌曲180');
});

test('按收录时间重排后末首可见', async t => {
  const page = await open(t, 'folders', 240);
  await page.getByRole('combobox', { name: '曲目排序' }).click();
  await page.getByRole('option', { name: '最近收录' }).click();
  await page.getByText('虚构歌曲240', { exact: true }).first().waitFor();
  await bottom(page, '.tracks li', '虚构歌曲1');
  assert.equal(await page.locator('.track-name b').last().innerText(), '虚构歌曲1');
});

test('点红心、放到队尾、移出歌单后滚出再滚回不丢状态与提示', async t => {
  const page = await open(t, 'folders', 200);
  const reply = Promise.withResolvers();
  await page.route('**/api/library/tracks/1/favorite', async route => {
    await reply.promise;
    await route.fulfill({ json: { favorite: true, targets: [
      { id: 'a', name: '甲', status: 'changed' }, { id: 'b', name: '乙', status: 'failed' },
    ] } });
  });
  const firstHeart = page.locator('.tracks li').first().locator('button.heart');
  await firstHeart.waitFor();
  assert.equal(await firstHeart.getAttribute('aria-pressed'), 'false');
  await firstHeart.click();
  await bottom(page, '.tracks li', '虚构歌曲200');
  reply.resolve();
  const dialog = page.getByRole('dialog', { name: '收藏结果' });
  await dialog.getByRole('button', { name: /重试/ }).waitFor();
  await dialog.getByRole('button', { name: '关闭' }).click();
  await firstHeart.scrollIntoViewIfNeeded();
  assert.equal(await firstHeart.getAttribute('aria-pressed'), 'true');

  // 文件夹内先起播一首，再点第 1 首「更多 → 放到队尾」并滚到底，提示不能丢失
  await page.locator('.tracks li').nth(1).locator('.track-more').click();
  await page.locator('dialog.sheet[open]').getByRole('button', { name: '放到队尾' }).click();
  await page.locator('.tracks li').first().locator('.track-more').click();
  await page.locator('dialog.sheet[open]').getByRole('button', { name: '放到队尾' }).click();
  await page.locator('.play-state.ok').waitFor();
  await bottom(page, '.tracks li', '虚构歌曲200');
  assert.match(await page.locator('.play-state.ok').innerText(), /已排到.*队尾/);

  // 歌单内点击「从这个歌单移除」后立刻滚到底，移除中与结果提示不能消失
  let finishRemove;
  const plPage = await open(t, 'playlist/local:p', 200);
  await plPage.route('**/api/lists/local%3Ap/items', route =>
    new Promise(resolve => { finishRemove = () => resolve(route.fulfill({ json: { changed: true } })); }),
  );
  await plPage.locator('.entries li').first().locator('.track-more').click();
  await plPage.locator('dialog.sheet[open]').getByRole('button', { name: /从这个歌单移除/ }).click();
  await plPage.locator('.play-state.busy').waitFor();
  await bottom(plPage, '.entries li', '虚构歌曲200');
  assert.equal(await plPage.locator('.play-state.busy').count(), 1);
  finishRemove();
  await plPage.locator('.play-state.ok').waitFor();
  assert.match(await plPage.locator('.play-state.ok').innerText(), /已从「虚构歌单」里移除《虚构歌曲1》/);
});

test('横屏旋转后播放队列能滚到末尾', async t => {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 }, serviceWorkers: 'block', reducedMotion: 'reduce' });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  t.after(async () => { await page.close(); assert.deepEqual(errors, []); });
  page.setDefaultTimeout(6000);
  const songs = Array.from({ length: 200 }, (_, i) => ({
    id: i + 1, at: i + 1, title: '队列歌曲' + (i + 1), artist: '虚构歌手', duration_ms: 180000,
  }));
  const speaker = { device_id: 'd1', name: '书房音箱', alias: '', in_account: true, mode: 'takeover', online: true };
  await page.addInitScript(({ now }) => {
    localStorage.setItem('trackferry.speaker', 'd1');
    localStorage.setItem('trackferry.play-output', 'd1');
    window.EventSource = class extends EventTarget {
      readyState = 1;
      constructor() {
        super();
        setTimeout(() => this.dispatchEvent(new MessageEvent('hello', {
          data: JSON.stringify({
            now_ms: now,
            flows: [{ id: 'f1', device_id: 'd1', song: { title: '正在播', artist: '虚构歌手' }, player: { phase: 'playing', position_ms: 5000, duration_ms: 180000 } }],
            pulses: {},
          }),
        })), 20);
      }
      close() {}
    };
  }, { now: Date.now() });
  await page.route('**/*', route => {
    const { origin, pathname } = new URL(route.request().url());
    if (origin !== 'http://localhost') return route.abort();
    if (pathname === '/' || pathname.startsWith('/assets/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
    const send = json => route.fulfill({ json });
    switch (decodeURIComponent(pathname)) {
      case '/api/session': return send({ authenticated: true, user: { id: 1, name: '测试', role: 'admin' }, server_id: 'demo',
        experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: true }, build: { version: 'test', commit: 'test' } });
      case '/api/xiaomi': return send({ account: { linked: true, relink_required: false } });
      case '/api/devices': return send({ devices: [speaker], takeover_supported: true });
      case '/api/tv/outputs': return send({ devices: [], now_ms: Date.now() });
      case '/api/devices/d1/queue': return send({ total: 201, mode: 'loop', list: '长队列', wishes: [], songs, left: false });
      case '/api/sources': return send({ sources: [] });
      case '/api/observer': return send({ devices: [] });
      case '/api/takeover/runs': return send({ runs: [], stream_ready: true });
      case '/api/commands': return send({ commands: [] });
      default: return send({});
    }
  });
  await page.goto('http://localhost/#/');
  await page.getByRole('button', { name: /播放列表/ }).first().click();
  await page.locator('.q-songs li').first().waitFor();
  await page.evaluate(() => { document.documentElement.dataset.turned = ''; });
  // 确认 mv.css 的旋转样式已真正生效（rotate(90deg) 的矩阵首列为 0, 1）
  const transform = await page.locator('dialog.sheet[open]').evaluate(el => getComputedStyle(el).transform);
  assert.match(transform, /^matrix\(0,\s*1,\s*-1,\s*0,/, `mv.css 旋转样式未生效: ${transform}`);
  const last = page.locator('.q-songs li').last();
  await page.locator('.sheet-body').evaluate(el => { el.scrollTop = el.scrollHeight; });
  await page.waitForFunction(() => document.querySelector('.q-songs li:last-child')?.innerText.includes('队列歌曲200'));
  assert.ok(await last.evaluate(el => {
    const r = el.getBoundingClientRect();
    return el.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2));
  }));
});

test('榜单滚到底部仍只有前三名高亮', async t => {
  const page = await open(t, 'playlist/chart%3Anetease%3Ahot', 200);
  await page.locator('.entries li').first().waitFor();
  await bottom(page, '.entries li', '榜单歌200');
  const colors = await page.locator('.entry-rank').evaluateAll(rows => rows.map(el => getComputedStyle(el).color));
  assert.notEqual(colors[0], colors[3]);
  assert.ok(colors.every((color, i) => color === colors[i < 3 ? 0 : 3]));
});

test('新建歌单时缩窄窗口仍保留输入', async t => {
  const page = await open(t, 'artist/p', 500);
  await page.setViewportSize({ width: 1400, height: 800 });
  await page.locator('.tracks li').first().waitFor();
  // 确认双列并滚到中段，打开该屏某行的「更多 → 加入歌单 → 新建本地歌单」
  const cols = await page.locator('.tracks').evaluate(el => getComputedStyle(el).gridTemplateColumns.split(' ').length);
  assert.ok(cols >= 2, `需要双列才能测缩窄变单列，实际列数=${cols}`);
  await bottom(page, '.tracks li', '虚构歌曲500');
  await page.locator('.tracks li').filter({ hasText: '虚构歌曲220' }).first().locator('.track-more').click();
  await page.locator('dialog.sheet[open]').getByRole('button', { name: '加入歌单' }).click();
  await page.locator('dialog.sheet[open]').getByRole('button', { name: /新建本地歌单/ }).click();
  const input = page.getByLabel('新歌单的名字');
  await input.fill('还没存的歌单');
  // 拉窄窗口（双列变单列）并模拟转屏尺寸变化
  await page.setViewportSize({ width: 420, height: 760 });
  await page.waitForTimeout(250);
  assert.equal(await input.isVisible(), true);
  assert.equal(await input.inputValue(), '还没存的歌单');
  // 关闭弹窗后列表仍可按新宽度正常滚到底部
  await page.locator('dialog.sheet[open]').getByRole('button', { name: '关闭' }).click();
  await bottom(page, '.tracks li', '虚构歌曲500');
});
