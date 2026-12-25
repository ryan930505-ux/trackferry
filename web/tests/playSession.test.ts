import { test } from 'node:test';
import assert from 'node:assert/strict';
import { PlaySession, wire, type Host, type Make } from '../src/playSession.ts';
import { songID } from '../src/playlist.ts';
import type { HereSong, New } from '../src/here.ts';
import { NAS } from './nas.mjs';

const settle = async () => { for (let n = 0; n < 60; n++) await new Promise((r) => setImmediate(r)); };
const song = (id: number): New => ({ key: `t${id}`, track_id: id, title: `歌${id}`, artist: '虚拟歌手', duration_ms: 1000 });
const songs = (...ids: number[]): Make['source'] => ({ type: 'songs', songs: ids.map((id) => ({ id })) });

/** 一个页面：出声的部分只记下放过什么。 */
function page(nas: NAS, line?: PlaySession) {
  const p = { line: line!, played: [] as number[], stopped: 0, said: [] as string[], at: { ms: 0, paused: false } };
  const host: Host = {
    ask: nas.ask, position: () => p.at, changed: () => {}, said: (x) => p.said.push(x),
    play: () => { p.played.push(p.line.on!.track_id!); }, stop: () => { p.stopped++; },
  };
  p.line = new PlaySession(host);
  const more = {
    host,
    start(make: Partial<Make>, known?: number[], i = 0, part = false) {
      p.line.prepare({ source: { type: 'library' }, mode: 'loop', ...make }, known && { songs: known.map(song), i, part });
      return p.line.open();
    },
    /** 和 here.ts 一样：手里有就换过去，没有就去取 */
    async go(dir: 1 | -1 = 1, by = true) {
      let t = dir === 1 ? p.line.next(by) : p.line.previous();
      if (t === 'more' || t === 'last') t = await p.line.seek(dir, by);
      if (typeof t === 'object') p.line.to(t.to);
      return t;
    },
    get on() { return p.line.on?.track_id; },
    get next() { return p.line.coming.map((x) => x.track_id); },
  };
  // 取值的写法要原样搬过去，Object.assign 会当场算成固定值
  return Object.defineProperties(p, Object.getOwnPropertyDescriptors(more)) as typeof p & typeof more;
}

test('小歌单：点的那首当下就在手里，建好后顺序、当前这首都不变', async () => {
  const nas = new NAS(), p = page(nas);
  const made = p.start({ source: songs(1, 2, 3, 4, 5), start: 1 }, [1, 2, 3, 4, 5], 1);
  assert.deepEqual([p.on, p.next], [2, [3, 4, 5, 1]]);
  const key = p.line.on!.key;
  await made;
  await settle();
  assert.deepEqual([p.on, p.next, p.line.count, p.line.on!.key, nas.playing()], [2, [3, 4, 5, 1], 5, key, 2]);
  for (const want of [3, 4, 5, 1, 2, 3]) { await p.go(1, false); await settle(); assert.equal(p.on, want); }
  assert.equal(nas.now.round, 1);
  assert.equal(nas.playing(), 3);
  assert.equal(p.said.length + p.played.length + p.stopped, 0);
});

test('快速连按下一首：不等服务端，建好前按的也算，最后报的是最后那首', async () => {
  const nas = new NAS(), p = page(nas);
  let open!: () => void;
  nas.hold = new Promise((r) => { open = r; });
  void p.start({ track_id: 3 }, [1, 2, 3, 4, 5, 6], 2, true);
  await p.go(); await p.go();
  assert.equal(p.on, 5);
  nas.hold = undefined;
  open();
  await settle();
  assert.deepEqual([p.on, nas.playing(), p.line.count], [5, 5, 10]);
  for (let n = 0; n < 7; n++) await p.go();
  await settle();
  assert.deepEqual([p.on, nas.playing(), nas.now.round], [2, 2, 1]);
  assert.ok(nas.sent.filter((x) => x.path.endsWith('/ops')).length <= 5, '连按的位置合起来报');
});

test('单独点一首：后面的随机歌还没到时按下一首，等到了接着走', async () => {
  const nas = new NAS(), p = page(nas);
  void p.start({ source: songs(4), start: 0, follow: true }, [4]);
  assert.equal(p.line.alone, true);
  await p.go();
  await settle();
  assert.deepEqual([p.on, p.line.count, p.line.songs[1].automatic, nas.playing()], [1, 10, true, 1]);
});

test('大曲库：一段一段取，能一直放到底再转回来；第一首按上一首去最后一首', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 1000;
  await p.start({ track_id: 500 }, [500], 0, true);
  await settle();
  assert.equal(p.line.count, 1000);
  for (let n = 501; n <= 1003; n++) { await p.go(1, false); if (n % 5 === 0) await settle(); assert.equal(p.on, n > 1000 ? n - 1000 : n); }
  await settle();
  assert.ok(p.line.songs.length < 600, `手里只留一段：${p.line.songs.length}`);
  await p.go(-1); await p.go(-1);
  assert.equal(p.on, 1);
  await p.go(-1);
  await settle();
  assert.deepEqual([p.on, nas.playing(), nas.now.round], [1000, 1000, 1]);
  await p.go();
  assert.equal(p.on, 1);
});

test('面板翻到底接着取，列完整份就不再要', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 700;
  await p.start({ track_id: 1, mode: 'order' }, [1], 0, true);
  await settle();
  while (p.line.hasMore) await p.line.more();
  assert.equal(p.next.length, 699);
  p.line.remove(p.line.coming[600]);
  await settle();
  assert.equal(p.next.length, 698, '翻得很远时移出一首，列表不缩回去');
});

test('断网：手里的接着放、照样能改；恢复后补报，不回到旧位置，也不会做两遍', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3, 4), start: 0 }, [1, 2, 3, 4]);
  await settle();
  nas.offline = true;
  await p.go(); await p.go();
  p.line.insert(song(9), false);
  p.line.remove(p.line.songs.find((x) => x.track_id === 1)!);
  assert.deepEqual([p.on, p.next], [3, [9, 4, 2]]);
  await settle();
  await p.go();
  assert.equal(p.on, 9);
  nas.offline = false;
  nas.loseReply = true; // 第一次补发做成了，但答复丢了
  p.line.wake();
  await settle();
  p.line.wake();
  await settle();
  assert.deepEqual([p.on, p.next, nas.ids(), nas.playing()], [9, [4, 2, 3], [2, 3, 9, 4], 9]);
  assert.equal(p.played.length, 0);
});

test('一直没网：小列表自己一轮轮放，回来后接得上', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3), start: 0, mode: 'shuffle' }, [1, 2, 3]);
  await settle();
  nas.offline = true;
  for (let n = 0; n < 20; n++) assert.equal(typeof await p.go(1, false), 'object');
  const on = p.on;
  await settle();
  nas.offline = false;
  p.line.wake();
  await settle();
  assert.deepEqual([p.on, nas.playing()], [on, on]);
});

test('点播放时就没网：先放手里的，连上后再建', async () => {
  const nas = new NAS(), p = page(nas);
  nas.offline = true;
  await assert.rejects(p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]));
  await p.go();
  nas.offline = false;
  p.line.wake();
  await settle();
  assert.deepEqual([p.on, nas.playing(), nas.all.size], [2, 2, 1]);
});

test('刷新：先照存下的显示，再核对；没发完的操作接着发', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ track_id: 2 }, [2], 0, true);
  await settle();
  nas.offline = true;
  p.line.insert(song(8), false);
  await p.go();
  const saved = JSON.parse(JSON.stringify(p.line.save()));
  p.line.close();
  nas.offline = false;
  const q = page(nas);
  q.at.paused = true;
  q.line.load(saved);
  assert.deepEqual([q.on, q.line.count], [8, 10]);
  q.line.resume();
  await settle();
  assert.deepEqual([q.on, q.next.slice(0, 2), nas.playing(), q.played.length], [8, [3, 4], 8, 0]);
});

test('NAS 重启过：手里的换成新给的，放不了的跳过，正在放的不变', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ track_id: 2 }, [2], 0, true);
  await settle();
  nas.boot++;
  nas.dead = new Set([3, 4]);
  p.line.tell();
  await settle();
  assert.equal(p.line.songs.find((x) => x.track_id === 3)!.why, '没有了');
  await p.go();
  assert.equal(p.on, 5);
});

test('整份都放不了：找几段就停，不会一直找', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 5000;
  nas.dead = new Set(Array.from({ length: 4999 }, (_, i) => i + 2));
  await p.start({ track_id: 1 }, [1], 0, true);
  await settle();
  const before = nas.sent.length;
  assert.equal(await p.go(1, false), 'end');
  assert.ok(nas.sent.length - before <= 6, String(nas.sent.length - before));
});

test('另一个标签页同时动同一份：各放各的；正在放的被那边删了，放完再接着', async () => {
  const nas = new NAS(), a = page(nas);
  await a.start({ track_id: 1 }, [1], 0, true);
  await settle();
  const b = page(nas);
  b.line.load(JSON.parse(JSON.stringify(a.line.save())));
  b.line.resume();
  await settle();
  await b.go(); await b.go();
  await settle();
  assert.deepEqual([a.on, b.on], [1, 3]);
  b.line.remove(b.line.songs.find((x) => x.track_id === 1)!);
  b.line.insert(song(7), false);
  await settle();
  a.line.tell();
  await settle();
  assert.deepEqual([a.on, a.played.length, a.line.on!.stray], [1, 0, true], '放着的不断');
  await a.go(1, false);
  await settle();
  assert.equal(a.on, 3);
  assert.deepEqual(a.next.slice(0, 2), [7, 4]);
  assert.equal(b.on, 3);
});

test('列表被清理：正在放的按原来的来源重建；动过的用手里的；停着的等再用到', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ track_id: 4 }, [4], 0, true);
  await settle();
  nas.all.clear();
  p.at.ms = 7000;
  p.line.tell();
  await settle();
  assert.deepEqual([p.on, p.line.count, nas.playing(), nas.now.position], [4, 10, 4, 7000]);

  p.line.remove(p.line.songs.find((x) => x.track_id === 5)!);
  await settle();
  nas.all.clear();
  p.at.paused = true;
  p.line.tell();
  await settle();
  assert.equal(nas.all.size, 0, '停着的不急着建');
  p.at.paused = false;
  await p.go();
  await settle();
  assert.deepEqual([p.on, nas.playing(), nas.ids().includes(5), nas.ids().length], [6, 6, false, 9]);
});

test('晚到的创建被拒绝：丢掉，不重试，手里的照放', async () => {
  const nas = new NAS(), p = page(nas);
  nas.loseReply = true;
  await assert.rejects(p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]));
  nas.all.clear();
  p.line.wake();
  await settle();
  const sent = nas.sent.length;
  await new Promise((r) => setTimeout(r, 20));
  assert.deepEqual([p.on, p.said, nas.all.size, nas.sent.length], [1, [], 0, sent]);
});

test('只有一首、清空后再加、都移出去', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1), start: 0 }, [1]);
  await settle();
  assert.equal(p.line.next(false), 'end');
  assert.equal(p.line.next(true), 'again');
  assert.equal(p.line.insert(song(1), false), false, '正在放的不重复排');
  p.line.insert(song(2), true);
  p.line.insert(song(3), false);
  await settle();
  assert.deepEqual([p.next, nas.ids()], [[3, 2], [1, 3, 2]]);
  p.line.clear();
  assert.deepEqual([p.line.count, p.next], [1, []]);
  p.line.insert(song(4), true);
  await settle();
  assert.deepEqual([p.on, p.next, nas.ids()], [1, [4], [1, 4]]);
});

test('移出正在放的：手里有下一首就直接换；顺序放到最后一首就停', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3), start: 1, mode: 'order' }, [1, 2, 3], 1);
  await settle();
  assert.equal(p.line.removeOn(), 'play');
  p.line.to(p.line.i);
  await settle();
  assert.deepEqual([p.on, nas.playing(), nas.ids(), p.played.length], [3, 3, [1, 3], 0], '自己已经换了，不重来');
  assert.equal(p.line.removeOn(), 'stop');
  await settle();
  assert.deepEqual([p.on, nas.ids(), p.line.count], [1, [1], 1]);
});

test('移出正在放的，下一首不在手里：等服务端说换到哪', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]);
  await settle();
  p.line.songs = p.line.songs.slice(0, 1);
  assert.equal(p.line.removeOn(), 'wait');
  await settle();
  assert.deepEqual([p.played, p.on, nas.playing()], [[2], 2, 2]);
});

test('上移下移、换模式、换版本都发给服务端，正在放的不变', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3, 4), start: 0 }, [1, 2, 3, 4]);
  p.line.move(p.line.songs[3], -1); // 还没建好就动手
  p.line.setMode('one'); p.line.setMode('shuffle');
  await settle();
  assert.deepEqual([p.on, p.line.mode, nas.now.mode, [...nas.ids()].sort()], [1, 'shuffle', 'shuffle', [1, 2, 3, 4]]);
  p.line.setMode('order');
  await settle();
  const key = 't1@v5';
  p.line.swap({ ...song(77), key });
  await settle();
  assert.deepEqual([p.on, p.line.on!.key, nas.playing(), nas.ids().length], [77, key, 77, 4]);
});

test('有一个操作办不成：只丢那一个，说一声，别的照做', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2), start: 0 }, [1, 2]);
  await settle();
  nas.offline = true;
  p.line.insert(song(5), true);
  (p.line as any).push({ op: 'insert', where: 'end', source: { type: 'empty' } });
  p.line.insert(song(6), true);
  await settle();
  nas.offline = false;
  p.line.wake();
  await settle();
  assert.deepEqual([nas.ids(), p.said, p.next], [[1, 2, 5, 6], ['empty'], [2, 5, 6]]);
});

test('换了列表：原来的留着，能放回原来的歌和进度；没建好就换走的不留', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3), start: 1, list: '旧的' }, [1, 2, 3], 1);
  await settle();
  p.at = { ms: 42000, paused: false };
  const old = p.line;
  old.leave();
  p.at = { ms: 0, paused: false };
  const q = page(nas);
  void q.start({ source: songs(9), start: 0 }, [9]);
  q.line.leave();
  await settle();
  const r = page(nas);
  await r.start({ source: songs(8), start: 0 }, [8]);
  await settle();
  const kept = await PlaySession.kept(nas.ask, r.line.id);
  assert.deepEqual(kept.map((x) => [x.list, x.title, x.index, x.total]), [['旧的', '歌2', 1, 3]]);
  const back = page(nas);
  assert.equal(await back.line.restore(kept[0].id), 42000);
  assert.deepEqual([back.on, back.next, back.played.length], [2, [3, 1], 0]);
});

test('服务端太旧：说清楚，手里的照放', async () => {
  const nas = new NAS(), p = page(nas);
  p.host.ask = async () => { throw Object.assign(new Error('没有这个接口'), { status: 404, code: 'not_found' }); };
  await assert.rejects(p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]), /升级 TrackFerry/);
  assert.equal(p.said.length, 1);
  await p.go();
  assert.equal(p.on, 2);
  p.line.insert(song(5), false);
  assert.deepEqual(p.next, [5, 3, 1]);
});

test('在线歌带着自己的资料发出去，曲库的只发编号', () => {
  const online = { key: 'kuwo:1', online: 'kuwo:1', title: '示例', artist: '虚拟歌手', duration_ms: 1.6, source: 'kuwo' } as HereSong;
  assert.deepEqual(wire(song(3)), { id: 3 });
  assert.deepEqual([wire(online).online, wire(online).duration_ms, songID(online)], ['kuwo:1', 2, 'kuwo:1']);
});

test('断网建会话首次失败后后台重试建好：固定 key 不建两份，建好回调仍触发', async () => {
  const nas = new NAS(), made: string[] = [];
  const host: Host = {
    ask: nas.ask, position: () => ({ ms: 0, paused: true }), changed: () => {}, said: () => {}, play: () => {}, stop: () => {},
    made: (id: string) => { made.push(id); },
  };
  const line = new PlaySession(host);
  nas.offline = true;
  line.prepare({ source: songs(1, 2, 3), start: 0, mode: 'loop' }, { songs: [1, 2, 3].map(song), i: 0 }, false, 'migrate:fixed-key');
  await assert.rejects(line.open());
  assert.deepEqual([nas.all.size, made.length], [0, 0]);
  nas.offline = false;
  nas.loseReply = true; // 第一次重试在服务端建好但丢回包
  line.wake();
  await settle();
  assert.deepEqual([nas.all.size, made.length], [1, 0]);
  line.wake();
  await settle();
  assert.deepEqual([nas.all.size, made], [1, [line.id]]);
});

test('双标签页借用恢复：未操作不写不建，操作时按原页是否存活决定独立建会话或复用', async () => {
  const nas = new NAS(), a = page(nas);
  nas.library = 10;
  await a.start({ track_id: 1, mode: 'order' }, [1], 0, true);
  await settle();
  const aID = a.line.id;

  // Tab B 借用恢复，只看不操作：不建新会话，也不改服务端位置；leave(true) 不删 A 的会话
  const bIdle = page(nas);
  bIdle.line.load(JSON.parse(JSON.stringify(a.line.save())), true);
  bIdle.line.resume();
  await settle();
  bIdle.line.flush();
  await settle();
  assert.equal(nas.all.size, 1);
  bIdle.line.leave(true);
  await settle();
  assert.equal(nas.all.has(aID), true, '借用页离开或丢弃不能删掉原页会话');

  // Tab B 借用恢复且 A 仍活着：切到歌 6 并插播 99，应独立建新会话，互不干扰
  const b = page(nas);
  b.host.claimSession = async () => false;
  b.line.load(JSON.parse(JSON.stringify(a.line.save())), true);
  b.line.resume();
  await settle();
  b.line.to(5);
  await settle();
  assert.equal(b.on, 6);
  assert.notEqual(b.line.id, aID, '原页存活时首次操作应建独立会话');
  for (let k = 0; k < 4; k++) { a.at.ms = (k + 1) * 5000; a.line.tell(); await settle(); }
  b.line.insert(song(99), false);
  await settle();
  const bServer = nas.all.get(b.line.id);
  const bOrder = nas.ids(bServer);
  assert.equal(bOrder.indexOf(99), bOrder.indexOf(6) + 1, `99 应插在歌 6 后面，实际 ${bOrder}`);
  assert.equal(nas.ids(nas.all.get(aID)).includes(99), false, 'A 的列表不应被 B 写入');
  a.line.clear();
  await settle();
  b.line.tell();
  await settle();
  assert.equal(b.line.count, 11, 'A 清空不能盖掉 B 的列表');

  // 原页已关闭时（claimSession 返回 true）：直接复用原会话，不新建副本
  const c = page(nas);
  c.host.claimSession = async () => true;
  c.line.load(JSON.parse(JSON.stringify(b.line.save())), true);
  const beforeCount = nas.all.size;
  c.line.to(0);
  await settle();
  assert.equal(c.line.id, b.line.id, '原页已关应直接复用原会话');
  assert.equal(nas.all.size, beforeCount, '复用原会话不应多建副本');
});

test('借用翻页：窗口变过先对齐再接着取，持续变化也不会反复请求或接管', async () => {
  for (const change of ['rev', 'check', 'round', '已翻过的顺序', '不停变']) {
    const nas = new NAS(), a = page(nas), b = page(nas);
    nas.library = 700;
    await a.start({ track_id: 1 });
    if (change === '已翻过的顺序') {
      a.line.remove(a.line.songs[1]);
      await a.line.sent();
      await a.line.more();
    }
    b.line.load(structuredClone(a.line.save()), true);
    if (change === 'rev') { a.line.remove(a.line.songs[1]); await a.line.sent(); }
    if (change === '已翻过的顺序') { a.line.move(a.line.songs[300], 1); await a.line.sent(); }
    if (change === 'check') nas.dead.add(3);
    if (change === 'round') nas.now.round++;
    let requests = 0, claims = 0;
    b.host.claimSession = async () => { claims++; return false; };
    b.host.ask = async (method, path) => {
      // 旧代码会无限重取，截住它让测试能报错退出。
      if (++requests > 4) throw new DOMException('重复翻页', 'AbortError');
      if (change === '不停变') nas.boot++;
      return nas.ask(method, path);
    };
    await b.line.more();
    assert.ok(requests <= 4, change + ' 请求没有收敛');
    assert.deepEqual([claims, b.line.owns(a.line.id), nas.all.size], [0, false, 1]);
    if (change === '不停变') continue;
    assert.ok(b.next.includes(350), change + ' 没接上下一页');
    assert.deepEqual(b.next, nas.ids().slice(1, b.next.length + 1));
    assert.equal(b.line.on?.round, nas.now.round);
    assert.equal(!!b.line.songs.find((x) => x.track_id === 3)?.why, change === 'check');
  }
});

test('借用时从第一首找上一首，按变更后的总数取末页', async () => {
  const nas = new NAS(), a = page(nas), b = page(nas);
  nas.library = 600;
  await a.start({ track_id: 1 });
  b.line.load(structuredClone(a.line.save()), true);
  a.line.insert(song(701), true);
  await a.line.sent();
  const t = await b.line.seek(-1, true);
  assert.equal(typeof t === 'object' && b.line.songs[t.to].track_id, 701);
  assert.equal(b.line.owns(a.line.id), false);
});

test('放回原列表先借用，单页首次编辑才接管，保留歌和进度且不出声', async () => {
  const nas = new NAS(), a = page(nas), b = page(nas);
  await a.start({ source: songs(1, 2, 3), start: 1, position_ms: 700 });
  let claims = 0;
  b.host.claimSession = async () => { claims++; return true; };
  b.at = { ms: await b.line.restore(a.line.id), paused: true };
  assert.deepEqual([claims, b.line.owns(a.line.id), b.on, b.at.ms], [0, false, 2, 700]);
  b.line.remove(b.line.songs[2]);
  await b.line.sent();
  assert.deepEqual([claims, b.line.id, nas.ids(), nas.now.position, b.played], [1, a.line.id, [1, 2], 700, []]);
});

test('借用离线编辑：接管前保留显示且不补发，接管后用原键补发，丢过回包也只做一次', async () => {
  for (const lost of [false, true]) {
    const nas = new NAS(), a = page(nas), b = page(nas);
    await a.start({ source: songs(1, 2, 3), mode: 'order' });
    nas.offline = !lost;
    nas.loseReply = lost;
    a.line.insert(song(9), false);
    await settle();
    const key = nas.sent.at(-1).body.ops.find((x) => x.op === 'insert').key;
    const saved = JSON.parse(JSON.stringify(a.line.save()));
    a.line.close();
    nas.offline = false;
    const before = nas.sent.length;
    let claims = 0;
    b.host.claimSession = async () => { claims++; return true; };
    b.line.load(saved, true);
    b.line.resume(); b.line.wake(); b.line.flush();
    await settle();
    assert.deepEqual([claims, nas.sent.length, b.next], [0, before, [9, 2, 3]]);
    const shown: number[] = [];
    b.host.changed = () => shown.push(b.next[0]);
    b.line.tell();
    await b.line.sent();
    assert.deepEqual([claims, b.line.id, nas.ids(), nas.now.rev], [1, a.line.id, [1, 9, 2, 3], 2]);
    assert.ok(shown.length && shown.every((id) => id === 9), '不能先换回旧窗口');
    const sent = nas.sent.slice(before).flatMap((x) => x.body?.ops ?? []);
    assert.deepEqual(sent.filter((x) => x.op === 'insert').map((x) => x.key), [key]);
  }
});

test('借用离线编辑：原页仍在，另建长列表只发新页自己的操作', async () => {
  const nas = new NAS(), a = page(nas), b = page(nas);
  nas.library = 600;
  await a.start({ track_id: 1 });
  nas.offline = true;
  a.line.insert(song(710), false);
  await settle();
  b.line.load(JSON.parse(JSON.stringify(a.line.save())), true);
  b.host.claimSession = async () => false;
  nas.offline = false;
  const before = nas.sent.length;
  b.line.insert(song(711), false);
  await b.line.sent();
  a.line.close();
  assert.notEqual(b.line.id, a.line.id);
  assert.deepEqual(nas.ids(nas.all.get(a.line.id)).slice(0, 3), [1, 2, 3]);
  assert.deepEqual(nas.ids().slice(0, 3), [1, 711, 2]);
  assert.ok(!nas.sent.slice(before).some((x) => x.path.endsWith('/' + a.line.id + '/ops')));
});

test('整份交来的长列表：改过、滚出窗口、离线再改，重登按现有顺序整份重建', async () => {
  const nas = new NAS(), a = page(nas), b = page(nas);
  const ids = Array.from({ length: 1200 }, (_, i) => i + 1);
  await a.start({ source: songs(...ids), mode: 'order', start: 0 }, ids);
  a.line.remove(a.line.songs[1]);
  a.line.move(a.line.songs[2], -1);
  a.line.insert(song(1500), true);
  await a.line.sent();
  await a.line.more();
  a.line.to(350);
  await a.line.sent();
  await a.line.more();
  assert.ok(!a.line.songs.some((x) => x.track_id === 1));
  const expected = nas.ids(), on = a.on;
  nas.offline = true;
  a.line.insert(song(1600), false);
  expected.splice(expected.indexOf(on!) + 1, 0, 1600);
  await settle();
  const saved = JSON.parse(JSON.stringify(a.line.save()));
  a.line.close();
  nas.all.clear();
  nas.offline = false;
  b.host.claimSession = async () => true;
  b.line.load(saved, true);
  b.line.tell();
  await b.line.sent();
  assert.deepEqual([nas.playing(), nas.ids().length, nas.ids().includes(2)], [on, expected.length, false]);
  assert.deepEqual(nas.ids(), expected);
});

test('长列表会话被删后编辑触发 remake：保留待发插播与移出，不丢失编辑', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 500;
  await p.start({ track_id: 10, mode: 'order' }, [10], 0, true);
  await settle();
  nas.all.clear();
  p.line.insert(song(499), false);
  await settle();
  assert.equal(p.next[0], 499, '重建后本地插播 499 不应丢失');
  const order = nas.ids();
  assert.equal(order[order.indexOf(10) + 1], 499, '重建后服务端插播 499 不应丢失');

  // 同样验证会话被删后的移出操作不丢失
  nas.all.clear();
  const victim = p.line.coming[1]; // 歌 11
  p.line.remove(victim);
  await settle();
  assert.equal(nas.ids().includes(victim.track_id!), false, '重建后服务端移出操作不应丢失');
  assert.equal(p.next.includes(victim.track_id!), false, '重建后本地移出操作不应丢失');
});

test('会话没了再重建：滚出窗口的移出、移动照样生效，做过的改动也不丢', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 1000;
  await p.start({ track_id: 1, mode: 'order' }, [1], 0, true);
  await settle();
  const find = (id: number) => p.line.songs.find((x) => x.track_id === id)!;
  p.line.remove(find(150));
  await settle();
  await p.line.more();
  nas.all.clear();
  p.line.move(find(320), -1);
  p.line.remove(find(300));
  await settle();
  const order = nas.ids();
  assert.deepEqual([order.length, order.includes(150), order.includes(300), order.indexOf(320) < order.indexOf(319)], [998, false, false, true]);
  assert.deepEqual([p.on, nas.playing()], [1, 1]);
});

test('放回原来的列表：别的标签页在用或会话没了，都按整份另建，改过的也是', async () => {
  for (const edited of [false, true]) for (const gone of [false, true]) {
    const nas = new NAS(), a = page(nas), b = page(nas);
    nas.library = 1000;
    await a.start({ track_id: 3, mode: 'order' }, [3], 0, true);
    if (edited) { a.line.remove(a.line.songs.find((x) => x.track_id === 5)!); await a.line.sent(); }
    b.host.claimSession = async () => gone;
    await b.line.restore(a.line.id);
    if (gone) nas.all.clear();
    b.line.tell();
    await settle();
    assert.notEqual(b.line.id, a.line.id);
    assert.deepEqual([b.line.count, nas.ids().includes(5), nas.playing()], [edited ? 999 : 1000, !edited, 3]);
  }
});

test('断网插歌后马上移出或排序：联网分批补报不丢失后续操作', async () => {
  const nas = new NAS(), p = page(nas);
  await p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]);
  await settle();
  nas.offline = true;
  p.line.insert(song(9), false);
  p.line.remove(p.line.songs.find((x) => x.track_id === 9)!);
  await settle();
  nas.offline = false;
  p.line.wake();
  await settle();
  assert.deepEqual(nas.ids(), [1, 2, 3], '断网先插后删，联网补报后 9 不应复活');
  assert.deepEqual(p.line.songs.filter((x) => x.round === 0).map((x) => x.track_id), [1, 2, 3]);

  const nas2 = new NAS(), p2 = page(nas2);
  await p2.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]);
  await settle();
  nas2.offline = true;
  p2.line.insert(song(8), false);
  p2.line.move(p2.line.songs.find((x) => x.track_id === 8)!, 1);
  await settle();
  nas2.offline = false;
  p2.line.wake();
  await settle();
  assert.deepEqual(nas2.ids(), [1, 2, 8, 3], '断网先插后移，联网补报后顺序应保留');
  assert.deepEqual(p2.line.songs.filter((x) => x.round === 0).map((x) => x.track_id), [1, 2, 8, 3]);
});

test('建会话未返回前插播切歌或切模式：不被回包覆盖', async () => {
  const nas = new NAS(), p = page(nas);
  let release!: () => void;
  nas.hold = new Promise((r) => { release = r; });
  const opening = p.start({ source: songs(1, 2, 3), start: 0 }, [1, 2, 3]);
  p.line.insert(song(9), false);
  await p.go(1, true);
  assert.equal(p.on, 9);
  nas.hold = undefined;
  release();
  await opening;
  assert.notEqual(p.line.on?.stray, true, '建会话返回后 9 不应被标成 stray');
  await settle();
  assert.equal(p.on, 9);
  await p.go(1, false);
  assert.equal(p.on, 2, '放完 9 后下一首应是 2，不重放 1 或 9');
  assert.deepEqual(nas.ids(), [1, 9, 2, 3]);

  const nas2 = new NAS(), p2 = page(nas2);
  let release2!: () => void;
  nas2.hold = new Promise((r) => { release2 = r; });
  const opening2 = p2.start({ source: songs(1, 2, 3), start: 0, mode: 'loop' }, [1, 2, 3]);
  p2.line.setMode('order');
  nas2.hold = undefined;
  release2();
  await opening2;
  assert.equal(p2.line.mode, 'order', 'create 回包不应把模式覆回 loop');
  p2.line.setMode('loop');
  await settle();
  assert.deepEqual([p2.line.mode, nas2.now.mode], ['loop', 'loop']);
});

test('编辑过的长列表翻页后切随机再切回顺序：不拼接旧窗口导致重复', async () => {
  const nas = new NAS(), p = page(nas);
  nas.library = 500;
  await p.start({ track_id: 1, mode: 'order' }, [1], 0, true);
  await settle();
  p.line.remove(p.line.songs[1]);
  await settle();
  await p.line.more();
  await settle();
  p.line.setMode('shuffle');
  await settle();
  const ids = p.line.songs.map((x) => x.track_id);
  assert.equal(new Set(ids).size, ids.length, `切随机后不应出现重复歌：len=${ids.length} unique=${new Set(ids).size}`);
  await p.line.more();
  await settle();
  p.line.setMode('order');
  await settle();
  const ids2 = p.line.songs.map((x) => x.track_id);
  assert.equal(new Set(ids2).size, ids2.length, `再切回顺序后也不应出现重复歌：len=${ids2.length} unique=${new Set(ids2).size}`);
});
