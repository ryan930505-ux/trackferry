// 在 web 目录运行 npm run build && node --test src/components/BatchTracks.browser.mjs
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from '../../tests/browser.mjs';

const assets = fileURLToPath(new URL('../../../internal/webui/dist', import.meta.url));
let browser;
before(async () => { browser = await launchBrowser(); });
after(() => browser?.close());

async function selectTrack(t) {
  const page = await browser.newPage({ serviceWorkers: 'block', reducedMotion: 'reduce' });
  t.after(() => page.close());
  page.setDefaultTimeout(5000);
  await page.route('**/*', (route) => {
    const { origin, pathname } = new URL(route.request().url());
    if (origin !== 'http://localhost') return route.abort();
    if (pathname === '/' || /^\/assets\/[\w.-]+$/.test(pathname)) {
      return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
    }
    if (pathname === '/api/session') return route.fulfill({ json: {
      authenticated: true, user: { id: 1, name: '示例', role: 'member' }, server_id: 'demo',
      experience: { mode: 'local_player', policy: 'local_only', can_change_mode: false },
      can: { settings: false }, build: { version: 'test', commit: 'test' },
    } });
    if (pathname === '/api/library/tracks') return route.fulfill({ json: {
      items: [{ id: 1, title: '示例曲目', artist: '示例', duration_ms: 60000, format: 'mp3' }], total: 1, page: 1, pages: 1,
    } });
    return route.fulfill({ json: {} });
  });
  await page.goto('http://localhost/#/library/tracks');
  await page.locator('.batch-toggle').click();
  await page.getByRole('checkbox').press('Space');
  return page;
}

test('Esc 关闭排序弹窗时保留已选歌曲', async (t) => {
  const page = await selectTrack(t);
  await page.locator('.catalog-sort[aria-haspopup]').click();
  await page.getByRole('dialog').waitFor();
  await page.keyboard.press('Escape');
  await page.getByRole('dialog').waitFor({ state: 'hidden' });
  assert.equal(await page.getByRole('checkbox', { checked: true }).count(), 1);
});

test('从歌曲按 Esc 或用键盘取消多选后，焦点回到多选按钮', async (t) => {
  const page = await selectTrack(t);
  await page.keyboard.press('Escape');
  await page.locator('.batch-toggle:focus[aria-pressed=false]').waitFor();
  await page.keyboard.press('Enter');
  await page.getByRole('button', { name: '取消', exact: true }).press('Enter');
  await page.locator('.batch-toggle:focus[aria-pressed=false]').waitFor();
});
