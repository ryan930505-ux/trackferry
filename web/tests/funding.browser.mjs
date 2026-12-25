// 赞赏进度和同路人名单要去网上读，可能等好几秒：等的时候两处都要有加载动画，读到或读不到都要收起。
// Run with npm run build && node tests/funding.browser.mjs [截图目录] from web/. 全部请求都拦截，不连网。
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';

const assets = fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const shots = process.argv[2];
const partners = Array.from({ length: 6 }, (_, i) => ({ id: i + 1, name: `船客${i + 1}`, amount: 5000 - i * 500, count: 1, first_at: '2026-10-01', last_at: '2026-10-01' }));
const funding = { raised: 200, backers: 6, updated: '2026-10-01', from: 'self', goals: [{ at: 500, title: '下一站' }], partners };
// 两页都测宽窄布局下的成功内容。首读失败走同一请求逻辑，但各有自己的回退界面。
const partnersPage = ['partners', '.pt', '.pt-card', '.pt-empty'];
const aboutPage = ['account/about', '.fund', '.fund-door', '.fund[data-bare]'];
const desktop = { width: 1280, height: 900 }, phone = { width: 390, height: 844 };
const cases = [
  [partnersPage, desktop, 'dark', true],
  [partnersPage, phone, 'light', true],
  [partnersPage, phone, 'dark', false],
  [aboutPage, desktop, 'dark', true],
  [aboutPage, phone, 'light', true],
  [aboutPage, desktop, 'light', false],
];
const browser = await launchBrowser();
try {
  for (const [[hash, box, loaded, fallback], viewport, theme, ok] of cases) {
    const w = viewport.width;
    const context = await browser.newContext({ viewport, colorScheme: theme, serviceWorkers: 'block' });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.stack));
    let answer;
    const gate = new Promise((done) => { answer = done; });
    await page.addInitScript(() => { window.EventSource = class extends EventTarget { close() {} }; });
    await page.route('**/*', async (route) => {
      const { origin, pathname } = new URL(route.request().url());
      if (origin !== 'http://localhost') return route.abort();
      if (!pathname.startsWith('/api/')) return route.fulfill({ path: assets + (pathname === '/' ? '/index.html' : pathname) });
      if (pathname === '/api/about/funding') { await gate; return ok ? route.fulfill({ json: funding }) : route.fulfill({ status: 502, json: { message: '读不到' } }); }
      const json = {
        '/api/session': { authenticated: true, user: { id: 1, name: '测试', role: 'member' }, server_id: 'demo', experience: { mode: 'home_control', policy: 'switchable', can_change_mode: true }, can: { settings: false, alarm_devices: [], manage_lists: 'own' }, build: { version: 'test', commit: 'test' } },
        '/api/me': { id: 1, name: '测试电脑' }, '/api/me/devices': { devices: [] },
        '/api/xiaomi': { account: { linked: true, relink_required: false } }, '/api/devices': { devices: [], takeover_supported: true },
      }[pathname] ?? (/^\/api\/tv/.test(pathname) ? { devices: [] } : {});
      return route.fulfill({ json });
    });
    const at = `${hash} ${w} ${theme}`;
    await page.goto(`http://localhost/#/${hash}`);
    const busy = page.locator(`${box}[aria-busy=true]`);
    await busy.waitFor({ timeout: 8000 }).catch(async (e) => { console.error(at, errors, page.url(), await page.locator('body').innerText()); throw e; });
    assert.equal(await page.locator('html').getAttribute('data-theme'), theme, at);
    await busy.getByRole('status').waitFor();
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true, `${at} 加载时不能横向溢出`);
    if (shots && ok) { await busy.scrollIntoViewIfNeeded(); await page.waitForTimeout(1200); await page.screenshot({ path: `${shots}/${hash.replace('/', '-')}-${w}-${theme}.png`, fullPage: true }); }
    answer();
    await page.locator(ok ? loaded : fallback).first().waitFor({ timeout: 5000 });
    await busy.waitFor({ state: 'detached', timeout: 5000 });
    assert.deepEqual(errors, []);
    await context.close();
  }
  console.log('赞赏与同路人：等待时有动画，读到或读不到都收起');
} finally { await browser.close(); }
