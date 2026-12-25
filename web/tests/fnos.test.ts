import assert from 'node:assert/strict';
import test from 'node:test';
import { fillsFnosApp, fnosAppVersion, isWebView } from '../src/fnos-rules.ts';

const android = 'Mozilla/5.0 (Linux; Android 15; Pixel 9; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Mobile Safari/537.36';
const iphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148';

test('只认 App 里的网页视图，不认浏览器', () => {
  assert.ok(isWebView(android));
  assert.ok(isWebView(iphone));
  assert.ok(!isWebView(`${iphone} Version/19.0 Safari/604.1`));
  assert.ok(!isWebView('Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36'));
  assert.ok(!isWebView('Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36'));
});

test('铺满屏幕才让位', () => {
  const o = { entry: true, ua: iphone, screenHeight: 852, height: 852 };
  assert.ok(fillsFnosApp(o));
  assert.ok(fillsFnosApp({ ...o, height: 818 }));
  assert.ok(!fillsFnosApp({ ...o, height: 749 })); // 旧版 App 自带导航栏
  assert.ok(!fillsFnosApp({ ...o, entry: false }));
});

test('标识里写了飞牛 App 的版本，就只看版本', () => {
  const at = (v: string, ua = iphone) => ({ entry: true, ua: `${ua} FNAppVer/${v}`, screenHeight: 852, height: 852 });
  assert.deepEqual(fnosAppVersion(at('1.36.0').ua), [1, 36]);
  assert.equal(fnosAppVersion(iphone), null);
  for (const ua of [iphone, android]) {
    for (const v of ['1.36.0', '1.40.2', '2.0.0']) assert.ok(fillsFnosApp(at(v, ua)), v);
    for (const v of ['1.35.9', '1.9.0', '0.99.0']) assert.ok(!fillsFnosApp(at(v, ua)), v); // 屏幕一样高也不算
  }
  assert.ok(fillsFnosApp({ ...at('1.36.0'), height: 700 })); // 不再按高度猜
  assert.ok(!fillsFnosApp({ ...at('1.36.0'), entry: false })); // 不是从应用入口进来的
});
