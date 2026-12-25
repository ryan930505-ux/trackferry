import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { gather, OLDER, openedChain } from '../src/chain.ts';
import type { Story } from '../src/story.ts';

const story = (key: string, deviceId: string, auto = false, list = '', cut = false) => ({ key, deviceId, auto, cut, kind: auto ? 'push' : 'command', run: null, route: list ? { list } : null }) as unknown as Story;

test('三台音箱各连播一百首，口令仍在，连播各收成一条', () => {
  const songs = Array.from({ length: 300 }, (_, i) => story(`r${300 - i}`, `d${i % 3}`, true));
  const rows = gather([...songs, story('c1', 'd0')]);
  assert.deepEqual(rows.map((r) => [r.chain, r.songs.length]), [[true, 100], [true, 100], [true, 100], [false, 1]]);
});

test('点开的那段读满了还没到开头才提示', () => {
  const songs = (n: number, from = 600) => Array.from({ length: n }, (_, i) => ({ ...story(`r${from - i}`, 'd1', true), seen: from - i }));
  const open = (older: Story[]) => openedChain(songs(3), older, 'r600');
  assert.deepEqual([open(songs(OLDER))?.songs.length, open(songs(OLDER))?.more], [OLDER, true]);
  assert.equal(open(songs(OLDER - 1))?.more, false);
  const full = songs(OLDER);
  full[OLDER - 1] = { ...full[OLDER - 1], auto: false, cut: true };
  assert.deepEqual([open(full)?.songs.length, open(full)?.more], [OLDER - 1, false]);
});

type Flow = { id: string; device: string; auto?: boolean; list?: string; cut?: boolean };
type Case = { name: string; flows: Flow[]; rows: { key: string; chain: boolean; flows: string[] }[]; opened?: string; older?: Flow[]; whole?: string[] };
const { cases } = JSON.parse(readFileSync(new URL('../../native-core/testdata/flow_chains.json', import.meta.url), 'utf8')) as { cases: Case[] };
for (const c of cases) test(c.name, () => {
  const of = (f: Flow) => ({ ...story(f.id, f.device, f.auto, f.list, f.cut), seen: Number(f.id.slice(1)) });
  const rows = gather(c.flows.map(of));
  assert.deepEqual(rows.map((r) => ({ key: r.key, chain: r.chain, flows: r.songs.map((s) => s.key) })), c.rows);
  if (c.opened) assert.deepEqual(openedChain(c.flows.map(of), c.older!.map(of), c.opened)?.songs.map((s) => s.key), c.whole);
});
