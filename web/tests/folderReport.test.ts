import assert from 'node:assert/strict';
import test from 'node:test';
import { reportOf, type ScanReport } from '../src/api.ts';

test('多来源的文件夹卡片保留本地跳过原因和例子', () => {
  const base = { started_ms: 1, added: 0, removed: 0, roots: [] };
  const scan: ScanReport = { ...base, source: 'many', skipped: 4, skipped_by: { server: 1, local: 1, format: 2 },
    skipped_some: { server: ['a'], local: ['b'], format: ['c', 'd'] },
    parts: [{ ...base, source: 'feiniu', skipped: 2, skipped_by: { server: 1, format: 1 }, skipped_some: { server: ['a'], format: ['c'] } }] };
  const folder = reportOf(scan, 'files');
  assert.equal(folder?.skipped, 2);
  assert.deepEqual(folder?.skipped_by, { local: 1, format: 1 });
  assert.deepEqual(folder?.skipped_some?.format, ['d']);
  assert.equal(reportOf(scan, 'feiniu')?.skipped, 2);
});
