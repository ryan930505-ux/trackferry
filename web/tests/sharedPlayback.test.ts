import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { parseLRC, plainLyrics, progressOf, spanOf } from '../src/lyrics.ts';
import { next } from '../src/playlist.ts';
import type { PlayMode } from '../src/api.ts';

const rows = (name: string) => readFileSync(new URL(`../../native-core/testdata/${name}.tsv`, import.meta.url), 'utf8')
  .trim().split(/\r?\n/).map(row => row.split('\t'));

test('歌曲切换遵循各端共享行为', () => {
  for (const [mode, count, index, event, want] of rows('playback')) {
    const songs = Array.from({ length: Number(count) }, (_, n) => ({ key: String(n), online: String(n), index: n }));
    const to = next({ songs, i: Number(index), count: songs.length, mode: mode as PlayMode }, event === 'manual');
    assert.equal(typeof to === 'object' ? to.to : to === 'again' ? Number(index) : -1, Number(want), `${mode} ${event}`);
  }
});

test('歌词时间与文本遵循各端共享行为', () => {
  for (const [source, at, text] of rows('lyrics')) {
    const first = parseLRC(source.replaceAll('\\n', '\n'))[0];
    assert.equal(first.at, Number(at), source);
    assert.equal(first.text, text.replaceAll('\\n', '\n'), source);
  }
});

test('服务端整理后的歌词逐行匹配时间和主歌词', () => {
  for (const [raw, normalized, expected, expectedWords] of rows('lyrics_normalized')) {
    const source = normalized.replaceAll('\\n', '\n');
    const timed = parseLRC(source);
    const lines = timed.length ? timed : plainLyrics(source);
    const actual = lines.map(line => (timed.length ? line.at : -1) + ':' + line.text.split('\n')[0]).join('|');
    assert.equal(actual, expected, raw);
    if (expectedWords !== undefined) {
      const actualWords = timed.flatMap(line => line.words ?? []).map(w => `${w.at}:${w.text}`).join('|');
      assert.equal(actualWords, expectedWords, raw);
    }
  }
});

test('逐字与无字时间歌词的扫亮进度遵循共用用例', () => {
  for (const [name, raw, indexStr, probes] of rows('lyrics_progress')) {
    const lines = parseLRC(raw.replaceAll('\\n', '\n'));
    const idx = Number(indexStr);
    let prev = -1;
    for (const entry of probes.split('|')) {
      const [atStr, wantStr] = entry.split('=');
      const at = Number(atStr);
      const want = Number(wantStr);
      const got = progressOf(lines, idx, at);
      assert.ok(Number.isFinite(got) && got >= 0 && got <= 1, `${name}@${at}: invalid ${got}`);
      assert.ok(got + 1e-6 >= prev, `${name}@${at}: went backwards ${prev} -> ${got}`);
      prev = got;
      assert.ok(Math.abs(got - want) < 0.001, `${name}@${at}: got ${got}, want ${want}`);
      if (!lines[idx].words?.length) {
        const legacy = Math.min(1, Math.max(0, (at - lines[idx].at) / spanOf(lines, idx)));
        assert.equal(got, legacy, `${name}@${at}: plain line diverged from legacy formula`);
      }
    }
  }
  assert.equal(progressOf([], 0, 1000), 0);
  assert.equal(progressOf(parseLRC('[00:01.000]<00:01.000>字'), 0, Number.NaN), 0);
});
