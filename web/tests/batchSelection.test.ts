import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  orderedSelectedIds,
  pruneSelection,
  selectionFilled,
  summarizeBatchTargets,
  toggleAllSelection,
  toggleSelection,
} from '../src/batchSelection.ts';

test('单选、全选与反选保持稳定集合语义', () => {
  let sel = new Set<number>();
  sel = toggleSelection(sel, 10);
  sel = toggleSelection(sel, 20);
  assert.deepEqual([...sel], [10, 20]);
  sel = toggleSelection(sel, 10);
  assert.deepEqual([...sel], [20]);

  sel = toggleAllSelection(sel, [10, 20, 30]);
  assert.deepEqual([...sel].sort((a, b) => a - b), [10, 20, 30]);

  // 全部选中后再点全选会清空当前范围
  sel = toggleAllSelection(sel, [10, 20, 30]);
  assert.equal(sel.size, 0);
});

test('全选按上限截断，到上限后再点就清空', () => {
  const ids = [1, 2, 3, 4, 5];
  let sel = toggleAllSelection(new Set([4]), ids, 3);
  assert.deepEqual([...sel].sort((a, b) => a - b), [1, 2, 4]);
  assert.equal(selectionFilled(sel, ids, 3), true);
  sel = toggleAllSelection(sel, ids, 3);
  assert.equal(sel.size, 0);
  assert.equal(selectionFilled(sel, ids, 3), false);
  assert.equal(selectionFilled(new Set(), [], 3), false);
});

test('筛选后自动剔除不在列表中的曲目并按展示顺序导出', () => {
  const picked = new Set([3, 1, 99]);
  const pruned = pruneSelection(picked, [2, 3, 1]);
  assert.deepEqual([...pruned].sort((a, b) => a - b), [1, 3]);

  const ordered = orderedSelectedIds([{ id: 2 }, { id: 3 }, { id: 1 }, { id: 3 }], pruned);
  assert.deepEqual(ordered, [3, 1]);
});

test('批量写入结果文案区分新增、已存在、转存与多目标', () => {
  assert.equal(
    summarizeBatchTargets('通勤列表', [{ id: 'local:1', name: 'TrackFerry 本地', status: 'changed', added: 5, unchanged: 0 }], 5),
    '已将 5 首歌加入「通勤列表」',
  );
  assert.equal(
    summarizeBatchTargets('通勤列表', [{ id: 'local:1', name: 'TrackFerry 本地', status: 'changed', added: 3, unchanged: 2 }], 5),
    '已加入「通勤列表」：新增 3 首，2 首已在歌单中',
  );
  assert.equal(
    summarizeBatchTargets('通勤列表', [{ id: 'local:1', name: 'TrackFerry 本地', status: 'unchanged', added: 0, unchanged: 4 }], 4),
    '「通勤列表」里已经包含所选的 4 首歌',
  );
  assert.equal(
    summarizeBatchTargets('通勤列表', [
      { id: 'local:1', name: 'TrackFerry 本地', status: 'changed', added: 2 },
      { id: 'feiniu~1', name: '飞牛音乐', status: 'changed', added: 2 },
    ], 2),
    '已加入 2 张「通勤列表」歌单',
  );
});
