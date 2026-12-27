// 登录页无需曲库或设备。所有请求都在本地拦截，用四种纯色辨认实际画到屏幕上的格子。
import assert from 'node:assert/strict';
import { readdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { launchBrowser } from './browser.mjs';

const dist = fileURLToPath(new URL('../../internal/webui/dist', import.meta.url));
const sheet = '<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256"><path fill="red" d="M0 0h128v128H0z"/><path fill="lime" d="M128 0h128v128H128z"/><path fill="blue" d="M0 128h128v128H0z"/><path fill="yellow" d="M128 128h128v128H128z"/></svg>';
const browser = await launchBrowser();
try {
  const page = await browser.newPage({ serviceWorkers: 'block' });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  let config = { preset: 'soundwave' }, session = { authenticated: false };
  const serve = route => {
    const { origin, pathname } = new URL(route.request().url());
    if (origin !== 'http://localhost') return route.abort();
    if (pathname === '/api/brand') return route.fulfill({ json: config });
    if ((config.preset === 'soundwave' && pathname.includes('soundwave-atlas-')) || pathname === '/api/brand/image') {
      return route.fulfill({ contentType: 'image/svg+xml', body: sheet });
    }
    if (config.preset === 'ferry' && pathname.includes('ferry-atlas-')) return route.abort();
    if (pathname.startsWith('/api/')) return route.fulfill({ json: session });
    return route.fulfill({ path: dist + (pathname === '/' ? '/index.html' : pathname) });
  };
  await page.route('**/*', serve);
  await page.goto('http://localhost/');
  const emblem = page.locator('.auth-raft canvas');
  const sample = (cv, points) => {
    const ctx = cv.getContext('2d');
    return points.map(([x, y]) => [...ctx.getImageData(x * cv.width, y * cv.width, 1, 1).data]);
  };
  const center = [[.5, .63]];
  const seen = new Set();
  const limit = Date.now() + 8000;
  while (seen.size < 4 && Date.now() < limit) {
    const [[r, g, b, a]] = await emblem.evaluate(sample, center);
    if (a > 220 && [r, g, b].every(v => v === 0 || v === 255)) seen.add([r, g, b].join(','));
    await page.waitForTimeout(32);
  }
  assert.deepEqual(seen, new Set(['255,0,0', '0,255,0', '0,0,255', '255,255,0']));
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.waitForTimeout(120);
  const still = await emblem.evaluate(cv => cv.toDataURL());
  await page.waitForTimeout(450);
  assert.equal(await emblem.evaluate(cv => cv.toDataURL()), still);

  config = { preset: 'custom', custom: true, image_url: '/api/brand/image' };
  await page.reload();
  await page.waitForFunction(() => {
    const cv = document.querySelector('.auth-raft canvas');
    return cv?.width && cv.getContext('2d').getImageData(cv.width * .7, cv.width * .8, 1, 1).data[0] === 255;
  });
  assert.deepEqual(await emblem.evaluate(sample, [[.3, .4], [.7, .4], [.3, .8], [.7, .8]]),
    [[255, 0, 0, 255], [0, 255, 0, 255], [0, 0, 255, 255], [255, 255, 0, 255]]);
  config = { preset: 'ferry' };
  await page.reload();
  await page.waitForFunction(() => {
    const cv = document.querySelector('.auth-raft canvas');
    if (!cv?.width) return false;
    const [r, g, b, a] = cv.getContext('2d').getImageData(cv.width * .5, cv.width * .63, 1, 1).data;
    return a > 180 && Math.min(r, g, b) > 60;
  });
  // 用实际打包的透明素材检查每格有内容、边缘未裁断、没有复制同一帧。
  config = { preset: 'koi' };
  const files = await readdir(dist + '/assets');
  for (const name of ['fish', 'ferry', 'vinyl', 'glass_note', 'cassette', 'headphones', 'soundwave', 'kitten']) {
    const file = files.find(f => f.startsWith(name + '-atlas-') && f.endsWith('.webp'));
    assert.ok(file, name);
    const result = await page.evaluate(async url => {
      const image = new Image();
      image.src = url;
      await image.decode();
      const cv = document.createElement('canvas');
      cv.width = cv.height = image.width / 2;
      const g = cv.getContext('2d');
      const frames = new Set();
      for (let i = 0; i < 4; i++) {
        const n = cv.width;
        g.clearRect(0, 0, n, n);
        g.drawImage(image, i % 2 * n, Math.floor(i / 2) * n, n, n, 0, 0, n, n);
        const data = g.getImageData(0, 0, n, n).data;
        let visible = 0;
        for (let j = 0; j < n * n; j++) {
          if (data[j * 4 + 3] < 128) continue;
          if (j < n || j >= n * (n - 1) || j % n === 0 || j % n === n - 1) return 'clipped';
          visible++;
        }
        if (visible < n * n * .05) return 'empty';
        frames.add(cv.toDataURL());
      }
      return [image.width, image.height, frames.size];
    }, '/assets/' + file);
    assert.deepEqual(result, [1024, 1024, 4], name);
  }
  assert.deepEqual(errors, []);

  // 形象不能挡住表单：每个输入框和按钮的左中右都点得到，用户名真的能点进去输入，图也不叠在字上。
  const forms = { 多用户登录: { multi_user: true }, 单密码登录: {}, 首次设置: { setup_required: true, setup_code: 'DEMO2345' } };
  for (const [width, height] of [[390, 844], [768, 1024]]) for (const [form, more] of Object.entries(forms)) for (const preset of width === 390 ? ['koi', 'custom'] : ['koi']) {
    const what = `${width}×${height} ${form} ${preset}`;
    session = { authenticated: false, ...more };
    config = preset === 'custom' ? { preset, custom: true, image_url: '/api/brand/image' } : { preset };
    const phone = await browser.newContext({ viewport: { width, height }, isMobile: true, hasTouch: true, reducedMotion: 'reduce', serviceWorkers: 'block' });
    const p = await phone.newPage();
    p.on('pageerror', e => errors.push(e.message));
    await p.route('**/*', serve);
    await p.goto('http://localhost/');
    const first = p.locator('.auth-card input:not(.login-who)').first();
    await first.waitFor();
    const check = async (when) => {
      const bad = await p.evaluate(() => {
        const bad = [], r = e => e.getBoundingClientRect(), fish = document.querySelector('.auth-raft canvas'), at = r(fish);
        // 画布上面三分之二是图，连同上下浮动画到 1.15 个身子为止
        const over = q => at.left < q.right && at.right > q.left && at.top < q.bottom && at.top + at.width * 1.15 > q.top;
        if (over(r(document.querySelector('.auth h1')))) bad.push('图叠着标题');
        for (const e of document.querySelectorAll('.auth-card input:not(.login-who), .auth-card button')) {
          if (over(r(e))) bad.push(`图叠着 ${e.name || e.type}`);
          e.scrollIntoView({ block: 'center' });
          for (const k of [.1, .5, .9]) {
            const q = r(e), top = document.elementFromPoint(q.left + q.width * k, q.top + q.height / 2);
            if (top !== e && !e.contains(top)) bad.push(`${e.name || e.type} 的 ${k} 处点到 ${top?.className || top?.tagName}`);
          }
        }
        scrollTo(0, 0);
        const q = r(fish);
        if (document.elementFromPoint(q.left + q.width / 2, q.top + q.width * .5) !== fish) bad.push('点不到形象');
        return bad;
      });
      assert.deepEqual(bad, [], `${what} ${when}`);
    };
    await check('打开时');
    await p.evaluate(() => document.activeElement.blur());
    const box = await first.boundingBox();
    await p.touchscreen.tap(box.x + box.width / 2, box.y + box.height / 2);
    await p.keyboard.type('demo');
    assert.equal(await first.inputValue(), 'demo', `${what} 点中间能输入`);
    await p.setViewportSize({ width, height: Math.round(height * .55) }); // 键盘弹出来，网页变矮
    await check('键盘弹出时');
    assert.equal(await first.inputValue(), 'demo', what);
    await phone.close();
  }
  // 飞牛 App 里弹出键盘：形象不高过它那一格；页面能滚以后，水线跟着形象走；没有形象的出错页，卡片在中间。
  {
    config = { preset: 'koi' };
    session = { authenticated: false, multi_user: true };
    const ua = 'Mozilla/5.0 (Linux; Android 14; Demo; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/130.0.0.0 Mobile Safari/537.36 FNAppVer/1.36.0';
    const phone = await browser.newContext({ viewport: { width: 360, height: 780 }, userAgent: ua, isMobile: true, hasTouch: true, reducedMotion: 'reduce', serviceWorkers: 'block' });
    const p = await phone.newPage();
    p.on('pageerror', e => errors.push(e.message));
    await p.addInitScript(() => { // 记下画水面时用的水线
      const names = new Map(), gl = WebGL2RenderingContext.prototype, find = gl.getUniformLocation, set = gl.uniform1f;
      gl.getUniformLocation = function (program, name) { const at = find.call(this, program, name); if (at) names.set(at, name); return at; };
      gl.uniform1f = function (at, v) { if (names.get(at) === 'uH') window.waterline = v; return set.call(this, at, v); };
    });
    await p.route('**/*', serve);
    await p.goto('http://localhost/?fnos=1');
    await p.locator('.auth-raft canvas').waitFor();
    await p.setViewportSize({ width: 360, height: 400 });
    await p.waitForTimeout(300);
    const at = () => p.evaluate(() => { const fish = document.querySelector('.auth-raft canvas'), q = fish.getBoundingClientRect(); return { top: q.top, cell: document.querySelector('.auth-raft').getBoundingClientRect().top, line: q.top + fish.offsetWidth - 2, water: window.waterline }; });
    let q = await at();
    assert.ok(q.top >= q.cell - .5, `键盘弹出时形象没有高过它那一格：${JSON.stringify(q)}`);
    for (const y of [0, 60, 120]) {
      await p.evaluate(y => scrollTo(0, y), y);
      await p.waitForTimeout(300);
      q = await at();
      assert.ok(Math.abs(q.water - q.line) < 1.5, `滚动 ${y} 后水线跟着形象：${JSON.stringify(q)}`);
    }
    await p.setViewportSize({ width: 390, height: 844 });
    await p.unroute('**/*');
    await p.route('**/*', route => route.request().url().endsWith('/api/session') ? route.fulfill({ status: 500, json: { error: 'internal', message: '服务端正忙' } }) : serve(route));
    await p.goto('http://localhost/');
    await p.getByText('打不开管理页').waitFor();
    const card = await p.locator('.auth-card').boundingBox();
    assert.ok(Math.abs(card.y + card.height / 2 - 422) < 40, `出错页的卡片在中间：${JSON.stringify(card)}`);
    await phone.close();
  }
  assert.deepEqual(errors, []);
  console.log('登录和首次设置：手机、平板和键盘弹出时，形象都不挡表单');
  console.log('四帧动画、减少动态效果、自定义整图和图集缺失时的静态回退均正常');
} finally { await browser.close(); }
