import type { WriteTarget } from './api';

export const MAX_BATCH_SONGS = 2000;

export function toggleSelection(selected: ReadonlySet<number>, id: number): Set<number> {
  const next = new Set(selected);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  return next;
}

/** Whether "select all" should now clear: everything is picked, or as much as the limit allows. */
export function selectionFilled(selected: ReadonlySet<number>, ids: readonly number[], limit = Infinity): boolean {
  if (ids.length === 0) return false;
  if (ids.every((id) => selected.has(id))) return true;
  return selected.size >= limit && ids.some((id) => selected.has(id));
}

/** Selects every id in order, up to limit; when already filled, clears them instead. */
export function toggleAllSelection(selected: ReadonlySet<number>, ids: readonly number[], limit = Infinity): Set<number> {
  if (ids.length === 0) return new Set(selected);
  const next = new Set(selected);
  if (selectionFilled(selected, ids, limit)) {
    for (const id of ids) next.delete(id);
  } else {
    for (const id of ids) {
      if (next.size >= limit) break;
      next.add(id);
    }
  }
  return next;
}

export function pruneSelection(selected: ReadonlySet<number>, validIds: readonly number[]): Set<number> {
  if (selected.size === 0) return new Set();
  const valid = new Set(validIds);
  const next = new Set<number>();
  for (const id of selected) {
    if (valid.has(id)) next.add(id);
  }
  return next;
}

export function orderedSelectedIds(tracks: readonly { id: number }[], selected: ReadonlySet<number>): number[] {
  const out: number[] = [];
  const seen = new Set<number>();
  for (const t of tracks) {
    if (selected.has(t.id) && !seen.has(t.id)) {
      seen.add(t.id);
      out.push(t.id);
    }
  }
  return out;
}

export function summarizeBatchTargets(name: string, targets: readonly WriteTarget[], total: number): string {
  const changedTargets = targets.filter((t) => t.status === 'changed');
  const queuedTargets = targets.filter((t) => t.status === 'queued');
  if (targets.length === 1) {
    const t = targets[0];
    const added = t.added ?? 0;
    const unchanged = t.unchanged ?? 0;
    const queued = t.queued ?? 0;
    if (queued > 0 && added > 0) {
      return `已加入「${name}」：新增 ${added} 首，${queued} 首正在转存`;
    }
    if (queued > 0) {
      return `正在转存 ${queued} 首歌曲，入库后自动加入「${name}」`;
    }
    if (added > 0 && unchanged > 0) {
      return `已加入「${name}」：新增 ${added} 首，${unchanged} 首已在歌单中`;
    }
    if (added > 0) {
      return `已将 ${added} 首歌加入「${name}」`;
    }
    return `「${name}」里已经包含所选的 ${unchanged || total} 首歌`;
  }
  if (queuedTargets.length > 0 && changedTargets.length > 0) {
    return `已加入本地歌单，部分曲目转存完成后将同步到「${name}」`;
  }
  if (queuedTargets.length > 0) {
    return `正在转存所选歌曲，入库后自动加入「${name}」`;
  }
  if (changedTargets.length > 0) {
    return `已加入 ${changedTargets.length} 张「${name}」歌单`;
  }
  return `所选歌曲均已在「${name}」歌单中`;
}
