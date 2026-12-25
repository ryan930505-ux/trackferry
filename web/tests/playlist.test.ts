import { test } from 'node:test';
import assert from 'node:assert/strict';
import { coming, hasMore, next, previous, put, shift, takeOff, type Entry, type Hand } from '../src/playlist.ts';
import { QUEUE_CASES } from '../src/listRules.ts';
import type { PlayMode } from '../src/api.ts';

/** abc|ab：第 0 轮三首都在手里，下一轮取来两首。大写的放不了。 */
const hand = (text: string, i = 0, mode: PlayMode = 'loop', count = text.split('|')[0].length): Hand<Entry> => ({
  songs: text.split('|').flatMap((x, round) => [...x].map((c, index) => ({ key: c.toLowerCase() + round, online: c.toLowerCase(), index, round, why: c < 'a' ? '放不了' : undefined }))), i, count, mode,
});
const keys = (h: { songs: Entry[] }) => h.songs.map((x) => x.online).join('');

test('下一首：放不了的跳过，手里不够就去取，单曲循环只在放完时重复', () => {
  assert.deepEqual(next(hand('abc'), false), { to: 1 });
  assert.deepEqual(next(hand('aBc'), true), { to: 2 });
  assert.deepEqual(next(hand('abc', 1, 'one'), false), 'again');
  assert.deepEqual(next(hand('abc', 1, 'one'), true), { to: 2 });
  assert.deepEqual(next(hand('abc|abc', 2), false), { to: 3 });
  assert.equal(next(hand('abc', 2, 'loop', 900), false), 'more');
  assert.equal(next(hand('aBC', 0, 'order', 900), true), 'more');
  assert.equal(next(hand('abc', 2, 'order'), true), 'end');
});

test('整轮都在手里时，断了网也能自己循环；都放不了就停，不会一直找', () => {
  assert.deepEqual(next(hand('abc', 2), false), { to: 0 });
  assert.deepEqual(next(hand('Abc|Abc', 5), false), { to: 4 });
  assert.equal(next(hand('aBC', 0), false), 'end');
  assert.equal(next(hand('aBC', 0), true), 'again');
  assert.equal(next(hand('ABC', 0), false), 'end');
});

test('只有一首：放完就停，人按了回到开头', () => {
  assert.equal(next(hand('a'), false), 'end');
  assert.equal(next(hand('a'), true), 'again');
  assert.equal(next(hand('a', 0, 'order'), true), 'end');
  assert.equal(previous(hand('a')), 'again');
});

test('上一首：循环时在第一首去这一轮最后一首，它可能不在手里', () => {
  assert.deepEqual(previous(hand('abc', 1)), { to: 0 });
  assert.deepEqual(previous(hand('abc|abc', 0)), { to: 2 });
  assert.equal(previous(hand('abc', 0, 'loop', 900)), 'last');
  assert.equal(previous(hand('abc', 0, 'order')), 'again');
  assert.deepEqual(previous(hand('abc|abc', 3)), { to: 5 }, '进了下一轮，去这一轮的最后一首');
  const middle = hand('abc', 0, 'loop', 900);
  middle.songs = middle.songs.map((x) => ({ ...x, index: x.index + 100 }));
  assert.equal(previous(middle), 'more');
});

test('「接下来」按各端共用的规则列', () => {
  for (const { count, pos, mode, want } of QUEUE_CASES) {
    if (pos < 0 || pos >= count) continue;
    const text = 'abcdefgh'.slice(0, count);
    for (const h of [hand(text, pos, mode as PlayMode), hand(`${text}|${text}`, pos, mode as PlayMode)]) {
      assert.deepEqual(coming(h).map((x) => x.index), want, `${mode} ${count} ${pos}`);
      assert.equal(hasMore(h), false);
    }
  }
  assert.equal(hasMore(hand('abc', 0, 'order', 900)), true);
});

test('排到下一首、队尾：已在列表里的挪过来，正在放的不动，队尾在自动接的歌之前', () => {
  const x = { key: 'x', online: 'x' };
  assert.equal(keys(put(hand('abc|abc'), x)), 'axbc');
  const moved = put(hand('abc', 2), { key: 'a', online: 'a' });
  assert.deepEqual([keys(moved), moved.i, moved.count], ['bca', 1, 3]);
  const h = hand('abc');
  assert.equal(put(h, { key: 'a', online: 'a' }), h);
  h.songs[2].automatic = true;
  assert.equal(keys(put(h, x, true)), 'abxc');
  const long = put(hand('abc', 0, 'loop', 900), x, true);
  assert.deepEqual([keys(long), long.count], ['abc', 901], '队尾不在手里，只记数');
});

test('移出、上移下移：正在放的还是那首，序号连着', () => {
  const h = hand('abcd', 2), off = takeOff(h, h.songs[0]);
  assert.deepEqual([keys(off), off.i, off.count, off.songs.map((x) => x.index)], ['bcd', 1, 3, [0, 1, 2]]);
  const up = hand('abcd', 0);
  assert.equal(keys(shift(up, up.songs[3], -1)), 'abdc');
  assert.equal(keys(shift(up, up.songs[1], 1)), 'acbd');
});
