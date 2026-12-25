import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import type { PlayMode } from '../src/api.ts';
import { next, previous, put, takeOff, type Entry, type Hand } from '../src/playlist.ts';

// 和 internal/playlist 共用的用例。规则归服务端，网页只是在答复前先把手里的改对，结果要和它一样。
// 换模式、清空、挪动由服务端重排，这里不跑；4 秒规则在 here.ts。
type Want = { do?: string; at?: string; first?: boolean; not_at?: string; order?: string; songs?: string; heard?: string };
type Step = { op: string; ended?: boolean; songs?: string; song?: string; mode?: PlayMode; count?: number; want: Want };
type Case = { name: string; core?: boolean; start: { songs: string; at?: string; mode: PlayMode }; want?: Want; steps: Step[] };
const { cases } = JSON.parse(readFileSync(new URL('../../native-core/testdata/sessions.json', import.meta.url), 'utf8')) as { cases: Case[] };

const sorted = (words: string[]) => [...words].sort().join(' ');

const mine = (c: Case) => new Set(c.start.songs.split(' ')).size === c.start.songs.split(' ').length
  && c.steps.every((x) => ['next', 'previous', 'remove', 'play_next', 'append', 'hear'].includes(x.op) && !((x as { position_ms?: number }).position_ms! > 4000));

function play(c: Case): string {
  const words = c.start.songs.split(' '), on = c.start.at ?? words[0];
  // 随机时服务端给的顺序里，点的那首排第一
  const dealt = c.start.mode === 'shuffle' ? [on, ...words.filter((x) => x !== on).reverse()] : words;
  const song = (key: string) => ({ key, online: key, round: 0 });
  let l: Hand<Entry> = { songs: dealt.map((key, index) => ({ ...song(key), index })), i: dealt.indexOf(on), count: dealt.length, mode: c.start.mode };
  const at = () => l.songs[l.i].key, order = () => l.songs.map((x) => x.key);

  const act = (s: Step): string => {
    const was = l.songs[l.i];
    switch (s.op) {
      case 'next': case 'previous': {
        const t = s.op === 'next' ? next(l, !s.ended) : previous(l);
        if (typeof t !== 'object') return t === 'end' ? 'stop' : t === 'again' ? 'restart' : t;
        l = { ...l, i: t.to };
        return 'play';
      }
      case 'remove': { // 同 playSession.ts 的 removeOn()
        const x = l.songs.find((y) => y.key === s.song)!;
        if (x !== was) { l = takeOff(l, x); return 'keep'; }
        const t = next(l, true);
        l = takeOff({ ...l, i: typeof t === 'object' ? t.to : l.i - 1 }, x);
        return typeof t === 'object' ? 'play' : 'stop';
      }
      case 'play_next': case 'append': {
        const then = put(l, song(s.songs!), s.op === 'append');
        if (then === l) return 'refused';
        l = then;
        return 'keep';
      }
      default: return 'unsupported';
    }
  };
  const diff = (w: Want, did: string, heard: string[]) => {
    if (did === 'unsupported') return '没有这个操作';
    if (w.do && w.do !== did) return `要 ${w.do}，得到 ${did}，当前 ${at()}`;
    if (w.at !== undefined && w.at !== at()) return `当前要 ${w.at}，得到 ${at()}`;
    if (w.first && l.i !== 0) return `当前 ${at()} 该排第一，顺序是 ${order().join(' ')}`;
    if (w.not_at === at()) return `当前不该是 ${at()}`;
    if (w.order !== undefined && w.order !== order().join(' ')) return `顺序要 ${w.order}，得到 ${order().join(' ')}`;
    if (w.songs && sorted(w.songs.split(' ')) !== sorted(order())) return `歌要 ${w.songs}，得到 ${order().join(' ')}`;
    if (w.heard && sorted(w.heard.split(' ')) !== sorted(heard)) return `要听到 ${w.heard}，得到 ${heard.join(' ')}`;
    return '';
  };

  let found = diff(c.want ?? {}, 'keep', []);
  for (const [i, s] of c.steps.entries()) {
    if (found) break;
    const heard = [at()];
    let did = 'keep';
    if (s.op === 'hear') for (let k = 0; k < s.count!; k++) { act({ op: 'next', ended: true, want: {} }); heard.push(at()); }
    else did = act(s);
    const d = diff(s.want, did, heard);
    if (d) found = `第 ${i + 1} 步 ${s.op}：${d}`;
  }
  return found;
}

for (const c of cases.filter((x) => !x.core && mine(x))) test(`播放列表用例：${c.name}`, () => assert.equal(play(c), ''));
