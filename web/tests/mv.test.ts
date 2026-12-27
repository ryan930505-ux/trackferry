import test from 'node:test';
import assert from 'node:assert/strict';
import type { MVFolders, MVItem } from '../src/api.ts';
import { autoCropMV, choose, coveredWhy, leave, sharpness, verdict, watchMVScan, whyNot, type Far } from '../src/mv.ts';

// 一个认得 MP4、H.264、AAC 的普通浏览器；不认的一律空字符串。
const plain = (type: string) => (/^(video\/(mp4|webm)|audio\/mpeg)$|avc1|vp9|mp4a|opus/.test(type) ? 'probably' : '');
const apple = (type: string) => (/hvc1|ac-3|quicktime/.test(type) ? 'probably' : plain(type));
const item = (x: Partial<MVItem>): MVItem => ({ id: 1, name: 'x', container: 'mp4', video: 'h264', audio: 'aac', width: 1920, height: 1080, duration_ms: 1000, ...x } as MVItem);

test('画面和声音都认识才算能放', () => {
  assert.equal(verdict(item({}), plain).fit, 'yes');
  assert.equal(verdict(item({ video: 'hevc' }), plain).fit, 'no');
  assert.equal(verdict(item({ video: 'hevc' }), apple).fit, 'yes');
  assert.equal(verdict(item({ audio: '' }), plain).fit, 'yes', '没有声音的视频照样能放');
});

test('声音放不出来要提前说，浏览器自己不会报错', () => {
  assert.deepEqual(verdict(item({ audio: 'ac3' }), plain), { fit: 'no', part: 'sound', what: 'AC3' });
  assert.match(whyNot(item({ audio: 'ac3' }), plain), /声音.*AC3/);
  assert.match(whyNot(item({ video: 'hevc' }), plain), /画面.*HEVC/);
  assert.match(whyNot(item({ container: 'wmv', video: '', audio: '' }), plain), /WMV/);
});

test('没读出格式的先试着放', () => {
  assert.equal(verdict(item({ video: '', audio: '' }), plain).fit, 'try');
  assert.equal(verdict(item({ video: 'h264', audio: '没见过' }), plain).fit, 'try');
  assert.equal(verdict(item({ container: 'mov' }), plain).fit, 'try');
});

test('先选放得了的，再选清晰的，一样时听服务端的', () => {
  const uhd = item({ id: 1, video: 'hevc', width: 3840, height: 2160 }), low = item({ id: 2, width: 640, height: 360 }), hd = item({ id: 3 }), hd2 = item({ id: 4 });
  assert.equal(choose([uhd, low, hd, hd2], plain)?.id, 3);
  assert.equal(choose([uhd, low, hd], apple)?.id, 1);
  assert.equal(choose([uhd], plain), null);
  assert.equal(choose([], plain), null);
});

test('清晰度按常见叫法', () => {
  assert.deepEqual([[3840, 2160], [1920, 800], [1080, 1920], [1280, 720], [640, 360], [0, 0]].map(([w, h]) => sharpness(w, h)), ['4K', '1080p', '1080p', '720p', '360p', '']);
});

test('手机横屏铺满默认规则：16:9 铺满，竖版、4:3 和裁切超过四分之一默认完整', () => {
  assert.equal(autoCropMV(16 / 9, 844 / 390), true);
  assert.equal(autoCropMV(16 / 9, 932 / 430), true);
  assert.equal(autoCropMV(320 / 192, 844 / 390), true);
  assert.equal(autoCropMV(4 / 3, 844 / 390), false);
  assert.equal(autoCropMV(4 / 3, 667 / 375), false);
  assert.equal(autoCropMV(9 / 16, 844 / 390), false);
  assert.equal(autoCropMV(1, 844 / 390), false);
  assert.equal(autoCropMV(16 / 9, 1000 / 400), false, '裁掉约 29% 超过四分之一，默认完整');
  assert.equal(autoCropMV(16 / 9, 390 / 844), false, '竖屏视口不走横屏铺满');
});

function deck(track: number | null, on = true, count = 3) {
  const calls: string[] = [];
  const s = { key: 'a', track: track ?? undefined, on, count };
  return { calls, s, player: { song: () => (track === null ? null : { ...s }), toggle: () => { s.on = !s.on; calls.push(s.on ? '放' : '停'); }, next: () => { s.key = 'b'; s.on = true; calls.push('下一首'); } } };
}
const said: string[] = [];
const say = (t: string) => { said.push(t); };
const settle = () => new Promise((r) => setTimeout(r, 0));

test('中途关掉，歌接着放；看完放下一首', () => {
  const a = deck(1);
  leave(1, a.player, null, say).back();
  assert.deepEqual(a.calls, ['停', '放']);
  const b = deck(1);
  const lv = leave(1, b.player, null, say);
  lv.done();
  lv.back();
  assert.deepEqual(b.calls, ['停', '下一首'], '只接一次');
});

test('看的不是眼前这首：看完回到原来的歌', () => {
  const a = deck(2);
  leave(1, a.player, null, say).done();
  assert.deepEqual(a.calls, ['停', '放']);
});

test('原来停着的不去动它，只有一首时看完就停', () => {
  const a = deck(1, false);
  leave(1, a.player, null, say).back();
  assert.deepEqual(a.calls, []);
  const b = deck(1, true, 1);
  leave(1, b.player, null, say).done();
  assert.deepEqual(b.calls, ['停']);
});

test('原来就停着的歌，看完还停着；是不是只有一首，看完那一刻再算', () => {
  const a = deck(1, false);
  leave(1, a.player, null, say).done();
  assert.deepEqual(a.calls, []);
  const b = deck(1, true, 1), x = leave(1, b.player, null, say);
  b.s.count = 31;
  x.done();
  assert.deepEqual(b.calls, ['停', '下一首']);
  const c = deck(1, true, 3), y = leave(1, c.player, null, say);
  c.s.count = 1;
  y.done();
  assert.deepEqual(c.calls, ['停']);
});

test('看的时候换了歌或歌又响了，关掉时不碰', () => {
  const a = deck(1), x = leave(1, a.player, null, say);
  a.s.key = 'z';
  x.back();
  assert.deepEqual(a.calls, ['停']);
  const b = deck(1), y = leave(1, b.player, null, say);
  b.s.on = true;
  y.back();
  assert.deepEqual(b.calls, ['停']);
  const c = deck(1), z = leave(1, c.player, null, say);
  z.drop();
  z.back();
  assert.deepEqual(c.calls, ['停'], '睡眠定时到了以后不再响');
});

function speaker(over: Partial<Far> = {}) {
  const calls: string[] = [];
  const far: Far = { name: '客厅小爱', stop: async () => { calls.push('停'); }, state: () => 'held', resume: async () => { calls.push('接着放'); }, next: async () => { calls.push('下一首'); }, ...over };
  return { far, calls };
}

test('音箱：先停，关掉接着放，看完放下一首', async () => {
  const a = speaker(), x = leave(1, deck(null).player, a.far, say);
  await x.hush();
  x.back();
  await settle();
  assert.deepEqual(a.calls, ['停', '接着放']);
  const b = speaker(), y = leave(1, deck(null).player, b.far, say);
  await y.hush();
  y.done();
  await settle();
  assert.deepEqual(b.calls, ['停', '下一首']);
});

test('音箱停不下来：说出来，可以再试，关掉时不去动它', async () => {
  let bad = true;
  const calls: string[] = [];
  const { far } = speaker({ state: () => bad ? 'playing' : 'held', stop: async () => { calls.push('停'); if (bad) throw new Error('没有回应'); }, resume: async () => { calls.push('接着放'); } });
  const x = leave(1, deck(null).player, far, say);
  await assert.rejects(x.hush(), /没有回应/);
  x.back();
  await settle();
  assert.deepEqual(calls, ['停']);
  const y = leave(1, deck(null).player, far, say);
  await assert.rejects(y.hush());
  await assert.rejects(y.hush());
  bad = false; // 再试之前已经有人把它停了，不用再请一次
  await y.hush();
  y.back();
  await settle();
  assert.deepEqual(calls, ['停', '停', '停', '接着放']);
});

test('没停下来以后再试：那边已经没有歌了或换了别的，就不再管它', async () => {
  for (const now of ['gone', 'other'] as const) {
    said.length = 0;
    let state: ReturnType<Far['state']> = 'playing';
    const { far, calls } = speaker({ state: () => state, stop: async () => { calls.push('停'); throw new Error('没有回应'); } });
    const x = leave(1, deck(null).player, far, say);
    await assert.rejects(x.hush());
    state = now;
    await x.hush();
    assert.equal(x.far, null);
    x.done();
    await settle();
    assert.deepEqual([calls, said], [['停'], []]);
  }
});

test('还没停稳就关掉又重开：上一次的接着放作废，最后关掉时仍接得上', async () => {
  for (const [second, last] of [[1, '下一首'], [2, '接着放']] as const) { // 重开的是别的歌时，看完回到音箱原来那首
    for (const how of ['back', 'done'] as const) {
      let stopped = () => {};
      const { far, calls } = speaker({ stop: () => { calls.push('停'); return new Promise<void>((r) => { stopped = r; }); } });
      const x = leave(1, deck(null).player, far, say);
      void x.hush();
      x.back();
      const y = leave(second, deck(null).player, null, say, () => null, x.recall());
      const hushed = y.hush();
      stopped();
      await hushed;
      await settle();
      assert.deepEqual(calls, ['停'], '没有把音箱点响，也不用再请一次');
      y[how]();
      await settle();
      assert.deepEqual(calls, ['停', how === 'back' ? '接着放' : last]);
      assert.equal(y.recall(), null, '已经接上的没有可收回的');
    }
  }
});

test('接着放已经发出去才重开：等它办完再停一次', async () => {
  let resumed = () => {};
  const { far, calls } = speaker({ resume: () => { calls.push('接着放'); return new Promise<void>((r) => { resumed = r; }); } });
  const x = leave(1, deck(null).player, far, say);
  await x.hush();
  x.back();
  await settle();
  const y = leave(1, deck(null).player, null, say, () => null, x.recall()), hushed = y.hush();
  await settle();
  assert.deepEqual(calls, ['停', '接着放']);
  resumed();
  await hushed;
  assert.deepEqual(calls, ['停', '接着放', '停']);
});

test('重开后上一次没停成：照样说没停下来，可以再试', async () => {
  let refuse = (_: Error) => {};
  let bad = true;
  const { far, calls } = speaker({ state: () => 'playing', stop: () => { calls.push('停'); return bad ? new Promise<void>((_, no) => { refuse = no; }) : Promise.resolve(); } });
  const x = leave(1, deck(null).player, far, say);
  x.hush().catch(() => {});
  x.back();
  const y = leave(1, deck(null).player, null, say, () => null, x.recall()), hushed = y.hush();
  refuse(new Error('没有回应'));
  await assert.rejects(hushed, /没有回应/);
  bad = false;
  await y.hush();
  assert.deepEqual(calls, ['停', '停']);
});

test('看的时候自己按了暂停：关掉或看完都不再响，又按了播放就照常', async () => {
  for (const how of ['back', 'done'] as const) {
    const a = deck(1), b = speaker(), x = leave(1, a.player, null, say), y = leave(1, deck(null).player, b.far, say);
    await y.hush();
    for (const lv of [x, y]) { lv.want(true); lv.want(false); lv[how](); }
    await settle();
    assert.deepEqual([a.calls, b.calls], [['停'], ['停']]);
    const c = deck(1), z = leave(1, c.player, null, say);
    z.want(false);
    z.want(true);
    z[how]();
    assert.deepEqual(c.calls, ['停', how === 'back' ? '放' : '下一首']);
  }
});

test('还没停稳就关掉，等停稳了再接着放', async () => {
  let stopped = () => {};
  const { far, calls } = speaker({ stop: () => new Promise<void>((r) => { stopped = r; }) });
  const x = leave(1, deck(null).player, far, say);
  void x.hush();
  x.back();
  await settle();
  assert.deepEqual(calls, []);
  stopped();
  await settle();
  assert.deepEqual(calls, ['接着放']);
});

test('音箱上的歌已经没了就说一声，换了别的歌就不打扰', async () => {
  said.length = 0;
  const a = speaker({ state: () => 'gone' }), x = leave(1, deck(null).player, a.far, say);
  await x.hush();
  x.back();
  await settle();
  assert.deepEqual(a.calls, ['停']);
  assert.match(said[0], /客厅小爱.*重新点/);
  const b = speaker({ state: () => 'other' }), y = leave(1, deck(null).player, b.far, say);
  await y.hush();
  y.done();
  await settle();
  assert.deepEqual([b.calls, said.length], [['停'], 1]);
});

test('MV 文件夹没有单独保存时，按各自的原因说', () => {
  const why = (dir: string, before: string[], after: string[]) => coveredWhy(dir, ['/media/music'], before, after);
  assert.match(why('/media/music', [], []), /音乐文件夹里，已经会自动找/);
  assert.match(why('/media/music/华语/', [], []), /「华语」在音乐文件夹里/);
  assert.equal(why('/media', [], []), '「media」没有保存。', '上级里的 MV 并不会自动找');
  assert.equal(why('/media/music2', [], []), '「music2」没有保存。', '名字开头一样不算在里面');
  assert.match(why('/clips/live', ['/clips'], ['/clips']), /「live」已经包含在「clips」里，不用加/);
  assert.match(why('/clips/', ['/clips'], ['/clips']), /「clips」已经添加过了/);
  assert.match(why('/clips/live', ['/clips/live'], ['/clips']), /原来的「live」已包含在「clips」里/);
});

const delay = (ms: number) => new Promise((r) => setTimeout(r, ms));

test('MV 文件夹扫描等待：先 0 后 1、扫完即停、旧服务端不轮询', async () => {
  const seen: MVFolders[] = [];
  let refreshes = 0, asks = 0;
  const replies: MVFolders[] = [
    { folders: [{ dir: '/clips', videos: 0 }], scanning: true },
    { folders: [{ dir: '/clips', videos: 1 }] },
  ];
  const w = watchMVScan({
    waits: [15, 25],
    hidden: () => false,
    fetch: async () => { asks++; await delay(10); return replies.shift() ?? { folders: [{ dir: '/clips', videos: 1 }] }; },
    onData: (r) => seen.push(r),
    onRefresh: () => { refreshes++; },
    onError: (e) => { throw e; },
  });
  // 旧服务端没有 scanning 字段：打开时不额外请求，也不触发刷新。
  w.feed({ folders: [{ dir: '/clips', videos: 0 }] });
  await delay(50);
  assert.deepEqual([asks, refreshes, seen.length], [0, 0, 0]);

  // 新服务端保存后返回 scanning=true：短间隔再取直到扫完，扫完后刷新并停止。
  w.feed({ folders: [{ dir: '/clips', videos: 0 }], scanning: true }, { saved: true });
  assert.equal(refreshes, 1, '保存时先刷一次，移除能立刻生效');
  await delay(120);
  assert.equal(asks, 2);
  assert.deepEqual(seen.map((r) => [r.folders[0].videos, !!r.scanning]), [[0, true], [1, false]]);
  assert.equal(refreshes, 2, '扫完后再刷新一次');
  await delay(80);
  assert.equal(asks, 2, '扫完就停');
  w.stop();
});

test('MV 文件夹扫描等待：大文件夹持续等待不放弃、出错与关闭页面立刻停止', async () => {
  let asks = 0, errors = 0, refreshes = 0;
  const w = watchMVScan({
    waits: [10, 15],
    hidden: () => false,
    fetch: async () => {
      asks++;
      if (asks < 5) return { folders: [{ dir: '/big', videos: 0 }], scanning: true };
      return { folders: [{ dir: '/big', videos: 0 }] }; // 扫完确实为空
    },
    onData: () => {},
    onRefresh: () => { refreshes++; },
    onError: () => { errors++; },
  });
  w.feed({ folders: [{ dir: '/big', videos: 0 }], scanning: true });
  await delay(140);
  assert.deepEqual([asks, refreshes, errors], [5, 1, 0], '超过退避档位仍继续等直到扫完');

  // 扫描期间出错：停下来，不再继续取。
  let failAsks = 0;
  const errMsgs: string[] = [];
  const wErr = watchMVScan({
    waits: [10],
    hidden: () => false,
    fetch: async () => { failAsks++; throw new Error('服务端出错'); },
    onData: () => {},
    onRefresh: () => {},
    onError: (e) => errMsgs.push(e.message),
  });
  wErr.feed({ folders: [{ dir: '/big', videos: 0 }], scanning: true });
  await delay(60);
  assert.deepEqual([failAsks, errMsgs], [1, ['服务端出错']]);

  // 扫描中关闭页面（stop）：立刻停止，迟到的回复也丢弃。
  let finishInFlight = (_: MVFolders) => {};
  let stopAsks = 0, gotData = 0, stopRefreshes = 0;
  const wStop = watchMVScan({
    waits: [10],
    hidden: () => false,
    fetch: () => { stopAsks++; return new Promise<MVFolders>((r) => { finishInFlight = r; }); },
    onData: () => { gotData++; },
    onRefresh: () => { stopRefreshes++; },
    onError: () => {},
  });
  wStop.feed({ folders: [{ dir: '/big', videos: 0 }], scanning: true });
  await delay(30);
  assert.equal(stopAsks, 1);
  wStop.stop();
  finishInFlight({ folders: [{ dir: '/big', videos: 1 }] });
  await delay(50);
  assert.deepEqual([stopAsks, gotData, stopRefreshes], [1, 0, 0]);
});
