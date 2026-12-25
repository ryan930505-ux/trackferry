import test from 'node:test';
import assert from 'node:assert/strict';
import { lanQuickOptions, localURL, relayLabel, relayURL, resolveURLList, resolveURLParts, usableOriginURL } from '../src/publicurl-rules.ts';

test('识别飞牛等 NAS 中继域名并从当前访问地址中排除', () => {
  for (const u of [
    'https://office.app.5ddd.com:40117',
    'office.app.5ddd.com:40117',
    'https://demo.5ddd.com',
    'https://demo.fnos.net',
    'https://demo.fnnas.com',
  ]) {
    assert.equal(relayLabel(u), '飞牛中继', u);
    assert.equal(relayURL(u), true, u);
    assert.equal(usableOriginURL(u), false, u);
  }

  for (const u of ['https://demo.quickconnect.to', 'https://demo.quickconnect.cn', 'https://demo.ug.link']) {
    assert.equal(relayLabel(u), 'NAS 中继', u);
    assert.equal(relayURL(u), true, u);
    assert.equal(usableOriginURL(u), false, u);
  }

  for (const u of ['http://192.168.31.31:18561', 'https://music.example.com', 'https://not5ddd.com']) {
    assert.equal(relayLabel(u), null, u);
    assert.equal(relayURL(u), false, u);
    assert.equal(usableOriginURL(u), true, u);
  }

  assert.equal(localURL('http://127.0.0.1:18561'), true);
  assert.equal(usableOriginURL('http://localhost:18561'), false);
});

test('局域网快捷候选去重并过滤已填入、已保存和无效地址', () => {
  const got = lanQuickOptions({
    lanURLs: [
      'http://192.168.31.31:18561/',
      'http://192.168.31.31:18561',
      'http://192.168.31.32:18561',
      'http://127.0.0.1:18561',
      'https://office.app.5ddd.com:40117',
    ],
    saved: '',
    draft: '192.168.31.31:18561',
  });
  assert.deepEqual(got, ['http://192.168.31.32:18561']);

  const withExclude = lanQuickOptions({
    lanURLs: ['http://192.168.31.31:18561', 'http://192.168.31.32:18561'],
    saved: 'https://music.example.com',
    exclude: ['http://192.168.31.31:18561'],
  });
  assert.deepEqual(withExclude, ['http://192.168.31.32:18561']);
});

test('中继代理清空或改写字面地址时，按拆分字段完整还原', () => {
  const parts = { scheme: 'http', host: '192.168.31.31', port: '18561' };
  assert.equal(resolveURLParts('', { ...parts, path: '/a%23b/c%3Fd/e%2Ff' }), 'http://192.168.31.31:18561/a%23b/c%3Fd/e%2Ff');
  assert.equal(resolveURLParts('', parts), 'http://192.168.31.31:18561');
  assert.equal(resolveURLParts('https://office.app.5ddd.com:40117', parts), 'http://192.168.31.31:18561');
  assert.equal(resolveURLParts('http://192.168.31.31:18561/', undefined), 'http://192.168.31.31:18561');
  assert.equal(resolveURLParts('', { scheme: 'http', host: 'fe80::1', port: '18561', path: '/tf/' }), 'http://[fe80::1]:18561/tf');

  assert.deepEqual(
    resolveURLList([''], [parts, { scheme: 'http', host: '192.168.31.32', port: '18561' }]),
    ['http://192.168.31.31:18561', 'http://192.168.31.32:18561'],
  );
});
