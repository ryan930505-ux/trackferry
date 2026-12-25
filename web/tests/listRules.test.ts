import { test } from 'node:test';
import assert from 'node:assert/strict';
import { QUEUE_CASES, upcoming } from '../src/listRules.ts';

test('「接下来」排法和各端共用用例一致', () => {
  for (const c of QUEUE_CASES) assert.deepEqual(upcoming(c.count, c.pos, c.mode), c.want, JSON.stringify(c));
});

test('只要前几个时，就是整份的开头', () => {
  for (const c of QUEUE_CASES) for (let n = 0; n < 6; n++) assert.deepEqual(upcoming(c.count, c.pos, c.mode, n), c.want.slice(0, n), JSON.stringify([c, n]));
  assert.deepEqual(upcoming(171188, 100000, 'loop', 2), [100001, 100002]);
});
