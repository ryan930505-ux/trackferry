import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';

const assets = fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const song = { id: 1, title: '清晨', artist: '林间', duration_ms: 60000, format: 'mp3' };
let browser;
before(async () => { browser = await launchBrowser(); });
after(() => browser?.close());

async function phone(t, path = 'library/tracks') {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
    serviceWorkers: 'block', reducedMotion: 'reduce' });
  t.after(() => page.close());
  page.setDefaultTimeout(4000);
  await page.route('**/*', (route) => {
    const { origin, pathname } = new URL(route.request().url());
    if (origin !== 'http://localhost') return route.abort();
    if (pathname === '/' || pathname.startsWith('/assets/')) {
      return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
    }
    if (pathname === '/api/session') return route.fulfill({ json: {
      authenticated: true, user: { id: 1, name: '示例', role: 'member' }, server_id: 'demo',
      experience: { mode: 'local_player', policy: 'local_only', can_change_mode: false },
      can: { settings: false }, build: { version: 'test', commit: 'test' },
    } });
    if (pathname === '/api/library/tracks') return route.fulfill({ json: { items: [song], total: 1, page: 1, pages: 1 } });
    return route.fulfill({ json: {} });
  });
  await page.goto('http://localhost/#/' + path);
  return page;
}

// 测命中对象，布局宽度算不到 transform 和扩展热区的伪元素。
async function assertTarget(button) {
  assert.ok(await button.evaluate((el) => {
    const r = el.getBoundingClientRect();
    const x = r.left + r.width / 2, y = r.top + r.height / 2;
    return [[-21, 0], [21, 0], [0, -21], [0, 21]].every(([dx, dy]) => el.contains(document.elementFromPoint(x + dx, y + dy)));
  }), await button.getAttribute('aria-label'));
}

test('触屏上点封面、收藏和更多的边缘不会落空或误触邻键', async (t) => {
  const page = await phone(t);
  const row = page.locator('.tracks li').first();
  for (const button of [row.locator('.track-lead button'), row.locator('button[aria-pressed]'), row.locator('button[aria-haspopup]')]) {
    await assertTarget(button);
  }
  await page.locator('.batch-toggle').tap();
  await row.locator('.track-lead').tap();
  assert.equal(await row.getAttribute('aria-checked'), 'true');
});

test('收藏失败有可见的提示，重试成功清掉提示', async (t) => {
  const page = await phone(t);
  let failed = true;
  await page.route('**/tracks/1/favorite', (route) => failed ? route.abort() : route.fulfill({ json: { favorite: true } }));
  const heart = page.locator('.tracks button[aria-pressed]');
  await heart.tap();
  await page.getByRole('alert').waitFor();
  assert.equal(await heart.getAttribute('aria-pressed'), 'false');
  failed = false;
  await heart.tap();
  await page.locator('.tracks button[aria-pressed=true]').waitFor();
  await page.getByRole('alert').waitFor({ state: 'hidden' });
});

test('不同歌曲的收藏失败只提示一次，换一首收藏成功也清掉旧提示', async (t) => {
  const page = await phone(t, 'search');
  const items = [song, { ...song, id: 2, title: '午后' }];
  await page.route('**/api/library/tracks*', (route) => route.fulfill({ json: { items, total: items.length, page: 1, pages: 1 } }));
  let succeed = false;
  await page.route('**/tracks/*/favorite', (route) => succeed ? route.fulfill({ json: { favorite: true } })
    : route.fulfill({ status: 503, json: { message: route.request().url().endsWith('/1/favorite') ? '甲不可用' : '乙不可用' } }));
  await page.goto('http://localhost/#/library/tracks');
  const hearts = page.locator('.tracks button[aria-pressed]');
  const alert = page.getByRole('alert');
  await hearts.first().tap();
  await alert.filter({ hasText: '甲不可用' }).waitFor();
  await hearts.last().tap();
  await alert.filter({ hasText: '乙不可用' }).waitFor();
  assert.equal(await alert.count(), 1);
  await alert.tap();
  await alert.waitFor({ state: 'hidden' });
  await hearts.first().tap();
  await alert.waitFor();
  succeed = true;
  await hearts.last().tap();
  await page.locator('.tracks button[aria-pressed=true]').waitFor();
  assert.equal(await alert.count(), 0);
});

test('换词后曲库断线，旧结果不再留在新词下，切到在线页不显示曲库错误', async (t) => {
  const page = await phone(t, 'search');
  await page.route('**/library/search?*', (route) => new URL(route.request().url()).searchParams.get('q') === song.title
    ? route.fulfill({ json: { tracks: [song] } }) : route.abort());
  const input = page.locator('.search-box input');
  await input.fill(song.title);
  const hit = page.locator('.hits button.hit');
  await hit.waitFor();
  await assertTarget(page.getByRole('tab').last());
  await assertTarget(page.locator('.kind-chips button').first());
  await input.fill('午后');
  await page.getByRole('alert').waitFor();
  assert.equal(await hit.count(), 0);
  await page.getByRole('tab').last().tap();
  await page.getByRole('alert').waitFor({ state: 'hidden' });
});

test('搜不到长词时仍能在屏内点到在线查找', async (t) => {
  const page = await phone(t, 'search');
  await page.route('**/library/search?*', (route) => route.fulfill({ json: { tracks: [] } }));
  await page.locator('.search-box input').fill('MorningWind'.repeat(8));
  const next = page.locator('.search-none button');
  await next.waitFor();
  assert.ok(await next.evaluate((el) => el.getBoundingClientRect().right <= innerWidth));
  await next.tap();
  assert.equal(await page.getByRole('tab').last().getAttribute('aria-selected'), 'true');
});

test('歌曲菜单关闭后焦点回到原来的更多按钮', async (t) => {
  const page = await phone(t);
  const more = page.locator('.tracks button[aria-haspopup]').first();
  await more.press('Enter');
  await page.getByRole('dialog').waitFor();
  await page.keyboard.press('Escape');
  await page.getByRole('dialog').waitFor({ state: 'hidden' });
  assert.ok(await more.evaluate((el) => el === document.activeElement));
});

test('长歌手名不撑开歌曲菜单，收藏错误留在可操作的弹窗内', async (t) => {
  const page = await phone(t, 'search');
  const track = { ...song, artist: 'LakeSide'.repeat(12) };
  await page.route('**/library/search?*', (route) => route.fulfill({ json: { tracks: [track] } }));
  await page.route('**/favorite', (route) => route.abort());
  await page.locator('.search-box input').fill(song.title);
  await page.locator('.hit-more').tap();
  const dialog = page.getByRole('dialog');
  const heart = dialog.locator('button[aria-pressed]').first();
  await heart.waitFor();
  assert.ok(await dialog.locator('.sheet-body').evaluate((el) => el.scrollWidth <= el.clientWidth));
  await heart.tap();
  await dialog.getByRole('alert').waitFor();
  assert.equal(await page.getByRole('alert').count(), 1);
});

test('歌曲菜单里关闭移除或重试弹窗就清掉错误，晚到的失败只提示一次', async (t) => {
  const page = await phone(t, 'search');
  const locations = [{ id: 'a', name: '甲' }, { id: 'b', name: '乙' }];
  await page.route('**/library/search?*', (route) => route.fulfill({ json: { tracks: [song] } }));
  let delay = false, release;
  const pending = new Promise((resolve) => { release = resolve; });
  await page.route('**/favorite', async (route) => {
    if (route.request().method() === 'GET') return route.fulfill({ json: { favorite: true, locations } });
    if (!route.request().postDataJSON().targets) return route.fulfill({ json: { favorite: true, targets: [
      { ...locations[0], status: 'changed' }, { ...locations[1], status: 'failed' },
    ] } });
    if (delay) await pending;
    await route.abort();
  });
  await page.locator('.search-box input').fill(song.title);
  await page.locator('.hit-more').tap();
  const menu = page.getByRole('dialog', { name: song.title });
  const heart = menu.locator('button[aria-pressed=true]');
  const inner = page.locator('dialog').nth(1);
  for (const retry of [false, true]) {
    await heart.tap();
    if (retry) {
      await inner.locator('.picks button').first().tap();
      await inner.locator('.card-actions button').tap();
    } else await inner.getByRole('button', { name: locations[0].name }).tap();
    await inner.getByRole('alert').waitFor();
    await inner.locator('.sheet-x').tap();
    await heart.waitFor();
    assert.equal(await page.getByRole('alert').count(), 0);
  }
  delay = true;
  await heart.tap();
  await inner.getByRole('button', { name: locations[1].name }).tap();
  await inner.locator('.sheet-x').tap();
  await menu.waitFor();
  release();
  const alert = page.getByRole('alert');
  await alert.waitFor();
  assert.equal(await menu.locator('.sheet-by [role=alert]').count(), 0);
  await alert.tap();
  await alert.waitFor({ state: 'hidden' });
});

test('窄屏切换文件夹视图时排序仍在同一行，播放键边缘不打开文件夹', async (t) => {
  const page = await phone(t);
  await page.setViewportSize({ width: 360, height: 844 });
  const root = { id: 'r', name: '音乐', direct_tracks: 0, total_tracks: 1, child_count: 1 };
  const child = { ...root, id: 'c', parent_id: root.id, name: '清晨', child_count: 0, direct_tracks: 1 };
  await page.route('**/api/library/folders/*', (route) => route.fulfill({ json:
    route.request().url().endsWith('/tree') ? { enabled: true, available: true, root_id: root.id, nodes: [root, child] }
      : { folder: root, breadcrumbs: [root], children: [child], tracks: [], listening: { ordered: false, remember: false, by_title: false } },
  }));
  await page.goto('http://localhost/#/library/folders');
  const views = page.locator('.folder-layout-seg button');
  await views.first().waitFor();
  await assertTarget(page.locator('.folders-mobile-tree-btn'));
  await assertTarget(views.first());
  await assertTarget(views.last());
  const header = page.locator('.folder-section-head').first();
  await header.getByRole('combobox').tap();
  await header.getByRole('option').last().tap();
  const title = await header.locator('h2').boundingBox();
  const layout = await views.first().boundingBox();
  assert.ok(title.y < layout.y + layout.height && layout.y < title.y + title.height);
  const play = page.locator('.folder-card-play button');
  await assertTarget(play);
  await views.last().tap();
  await assertTarget(play);
});

test('榜单切换和筛选的上下边缘可点，更多不会点到整行', async (t) => {
  const page = await phone(t);
  const charts = [{ key: 'first', title: '新歌', platform: 'demo' }];
  await page.route('**/api/charts', (route) => route.fulfill({ json: { platforms: [{ key: 'demo', name: '示例', charts }] } }));
  await page.route('**/api/charts/*', (route) => route.fulfill({ json: { charts: [] } }));
  await page.route('**/api/lists/chart*', (route) => route.fulfill({ json: {
    list: { name: '新歌', guid: 'chart:demo:first' }, summary: { library: 1, total: 1, online: 0, missing: 0 },
    entries: [{ ref: 'lib:1', state: 'library', track: song, ...song }], tracks: [song],
  } }));
  await page.goto('http://localhost/#/charts');
  await page.locator('.bd-row').waitFor();
  for (const selector of ['.bd-plats button', '.bd-charts button', '.bd-filter button', '.bd-row .track-more']) {
    await assertTarget(page.locator(selector).first());
  }
});

test('减少动态效果时，重按底栏当前页直接回到顶部', async (t) => {
  const page = await phone(t, 'search');
  const items = Array.from({ length: 20 }, (_, i) => ({ ...song, id: i + 1 }));
  await page.route('**/api/library/tracks*', (route) => route.fulfill({ json: { items, total: items.length, page: 1, pages: 1 } }));
  await page.goto('http://localhost/#/library/tracks');
  await page.locator('.tracks li').last().waitFor();
  // 只滚一小段，让当前页按钮可直接点按。
  const tab = page.locator('.capsule a[aria-current=page]');
  await page.evaluate(() => scrollTo(0, 32));
  await page.waitForFunction(() => scrollY === 32);
  await tab.tap();
  assert.equal(await page.evaluate(() => scrollY), 0);
});

test('读不到曲库时只提示来源不可用，不把收藏和歌单说成空的', async (t) => {
  const page = await phone(t);
  const unavailable = [{ id: 'offline', name: '示例曲库' }];
  for (const path of ['favorites', 'playlists']) {
    await page.route('**/api/library/' + path + '*', (route) => route.fulfill({ json: { total: 0, tracks: [], playlists: [], unavailable } }));
    await page.goto('http://localhost/#/library/' + path);
    await page.locator('.artist .notice[role=status]').waitFor();
    assert.equal(await page.locator('.artist').getByRole('status').count(), 1);
  }
});

test('歌曲总数返回时，随机播放按钮留在原处', async (t) => {
  const page = await phone(t, 'search');
  let reply;
  const pending = new Promise((resolve) => { reply = resolve; });
  await page.route('**/api/library/tracks*', async (route) => {
    await pending;
    await route.fulfill({ json: { items: [song], total: 170000, page: 1, pages: 1700 } });
  });
  await page.goto('http://localhost/#/library/tracks');
  const button = page.locator('.catalog-head button');
  const before = await button.boundingBox();
  reply();
  await page.locator('.tracks li').first().waitFor();
  const after = await button.boundingBox();
  assert.ok(Math.abs(before.x - after.x) < 1 && Math.abs(before.y - after.y) < 1);
});
