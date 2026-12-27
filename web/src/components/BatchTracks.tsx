import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { api, ApiError, type SongRef } from '../api';
import { MAX_BATCH_SONGS, orderedSelectedIds, pruneSelection, selectionFilled, toggleAllSelection, toggleSelection } from '../batchSelection';
import { AddToSheet } from './AddTo';
import { useToast } from './Toast';
import './batch-tracks.css';

export interface TrackSelection {
  active: boolean;
  selected: ReadonlySet<number>;
  onToggle: (id: number) => void;
}

export interface BatchTrackController {
  buttonRef: React.RefObject<HTMLButtonElement | null>;
  active: boolean;
  selected: ReadonlySet<number>;
  selectedCount: number;
  totalCount: number;
  allSelected: boolean;
  /** Selected as many as one batch can take. */
  atLimit: boolean;
  /** Bumps each time a pick was refused for the limit. */
  refused: number;
  /** What "select all" covers, e.g. 本页 for a paged list. */
  scope: string;
  selectedSongs: SongRef[];
  enter: () => void;
  exit: () => void;
  toggle: (id: number) => void;
  toggleAll: () => void;
  selection: TrackSelection;
}

const selectGlyph = (
  <svg viewBox="0 0 20 20" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <rect x="3" y="3.5" width="14" height="13" rx="3" />
    <path d="m7 10 2.2 2.2L13.5 8" />
  </svg>
);

const listAddGlyph = (
  <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" aria-hidden="true">
    <path d="M2.5 5h10.5M2.5 10h10.5M2.5 15h6.5M15.5 11v7M12 14.5h7" />
  </svg>
);

export function useTrackSelection(tracks: readonly { id: number }[], resetKey = '', scope = ''): BatchTrackController {
  const buttonRef = useRef<HTMLButtonElement>(null);
  const [active, setActive] = useState(false);
  const [selected, setSelected] = useState<Set<number>>(() => new Set());
  const [refused, setRefused] = useState(0);
  const current = useRef(selected);
  current.current = selected;

  const trackIds = useMemo(() => tracks.map((t) => t.id), [tracks]);

  useEffect(() => {
    setActive(false);
    setSelected(new Set());
  }, [resetKey]);

  useEffect(() => {
    setSelected((cur) => {
      if (cur.size === 0) return cur;
      const next = pruneSelection(cur, trackIds);
      return next.size === cur.size ? cur : next;
    });
  }, [trackIds]);

  const enter = useCallback(() => {
    setActive(true);
  }, []);

  const exit = useCallback(() => {
    setActive(false);
    setSelected(new Set());
  }, []);

  const toggle = useCallback((id: number) => {
    const cur = current.current;
    if (!cur.has(id) && cur.size >= MAX_BATCH_SONGS) {
      setRefused((n) => n + 1);
      return;
    }
    setSelected((c) => !c.has(id) && c.size >= MAX_BATCH_SONGS ? c : toggleSelection(c, id));
  }, []);

  const toggleAll = useCallback(() => {
    const cur = current.current;
    if (!selectionFilled(cur, trackIds, MAX_BATCH_SONGS) && trackIds.length > MAX_BATCH_SONGS) setRefused((n) => n + 1);
    setSelected((c) => toggleAllSelection(c, trackIds, MAX_BATCH_SONGS));
  }, [trackIds]);

  const orderedIds = useMemo(() => orderedSelectedIds(tracks, selected), [tracks, selected]);
  const selectedSongs = useMemo<SongRef[]>(() => orderedIds.map((track_id) => ({ track_id })), [orderedIds]);
  const allSelected = useMemo(() => selectionFilled(selected, trackIds, MAX_BATCH_SONGS), [selected, trackIds]);
  const selection = useMemo<TrackSelection>(() => ({ active, selected, onToggle: toggle }), [active, selected, toggle]);

  return {
    buttonRef,
    active,
    selected,
    selectedCount: orderedIds.length,
    totalCount: trackIds.length,
    allSelected,
    atLimit: selected.size >= MAX_BATCH_SONGS,
    refused,
    scope,
    selectedSongs,
    enter,
    exit,
    toggle,
    toggleAll,
    selection,
  };
}

export function BatchSelectButton({ batch, className = '' }: { batch: BatchTrackController; className?: string }) {
  if (batch.totalCount === 0) return null;
  return (
    <button
      ref={batch.buttonRef}
      type="button"
      className={`catalog-sort batch-toggle ${className}`.trim()}
      aria-pressed={batch.active}
      onClick={batch.active ? batch.exit : batch.enter}
    >
      {selectGlyph}
      <span>{batch.active ? '完成' : '多选'}</span>
    </button>
  );
}

export function BatchActionBar({ batch }: { batch: BatchTrackController }) {
  const [pending, setPending] = useState<SongRef[] | null>(null);
  const adding = pending !== null;
  const [toast, say] = useToast();
  const { active, exit, refused, buttonRef } = batch;
  const cancel = useCallback(() => {
    exit();
    // 等操作条卸载、歌曲行移除 tabIndex 后，只接回丢失的焦点。
    requestAnimationFrame(() => {
      if (document.activeElement === document.body) buttonRef.current?.focus({ preventScroll: true });
    });
  }, [exit, buttonRef]);

  useEffect(() => {
    if (!active) {
      setPending(null);
      return;
    }
    if (adding) return; // 弹窗自己处理 Esc
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !e.defaultPrevented && !document.querySelector('dialog[open]')) cancel();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [active, cancel, adding]);

  useEffect(() => {
    if (refused > 0) say({ tone: 'bad', text: `一次最多选 ${MAX_BATCH_SONGS.toLocaleString('zh-CN')} 首，先加入这些，再选剩下的` });
  }, [refused, say]);

  const openAdd = () => {
    if (batch.selectedCount === 0) return;
    say(null);
    setPending(batch.selectedSongs);
  };
  const count = batch.selectedCount.toLocaleString('zh-CN');

  return (
    <>
      {batch.active && !adding && createPortal(
        <div className="batch-bar glass dock-glass" role="region" aria-label="批量操作">
          <strong className="num" aria-live="polite">
            已选 {count} 首{batch.atLimit && <small>已到上限</small>}
          </strong>
          <button type="button" className="btn btn-quiet batch-bar-all" onClick={batch.toggleAll}>
            {batch.allSelected ? '取消全选' : <>全选{batch.scope}<span className="num">{batch.totalCount.toLocaleString('zh-CN')} 首</span></>}
          </button>
          <button type="button" className="btn btn-quiet" onClick={cancel}>取消</button>
          <button type="button" className="btn btn-primary" disabled={batch.selectedCount === 0} onClick={openAdd}>
            {listAddGlyph}加入歌单
          </button>
        </div>,
        // 放进页面外壳，和底部播放条吃同一套玻璃、安全区规则。
        document.querySelector('.shell') ?? document.body,
      )}
      {pending && (
        <AddToSheet
          songs={pending}
          title={`已选的 ${pending.length} 首歌`}
          onClose={() => setPending(null)}
          onDone={batch.exit}
          say={say}
        />
      )}
      {toast}
    </>
  );
}

/** One-click button in folder hero to add all songs in the folder (including subfolders when needed) to a playlist. */
export function FolderAddAllButton({
  folderID,
  folderName,
  directTracks,
  totalTracks,
  directList,
}: {
  folderID: string;
  folderName: string;
  directTracks: number;
  totalTracks: number;
  directList: readonly { id: number }[];
}) {
  const [busy, setBusy] = useState(false);
  const [songs, setSongs] = useState<SongRef[] | null>(null);
  const [toast, say] = useToast();
  if (totalTracks <= 0) return null;

  const open = async () => {
    if (busy) return;
    if (totalTracks > MAX_BATCH_SONGS) {
      say({ tone: 'bad', text: `单次最多加入 ${MAX_BATCH_SONGS} 首，请进入子目录操作` });
      return;
    }
    if (totalTracks === directTracks && directList.length === directTracks) {
      setSongs(directList.map((t) => ({ track_id: t.id })));
      return;
    }
    setBusy(true);
    try {
      const detail = await api.folderDetail(folderID, { only: 'recursive' });
      const list = (detail.tracks ?? []).map((t) => ({ track_id: t.id }));
      if (list.length === 0) {
        say({ tone: 'bad', text: '当前目录下没有可加入的歌曲' });
      } else {
        setSongs(list);
      }
    } catch (e) {
      say({ tone: 'bad', text: (e as ApiError).message });
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <button
        type="button"
        className="btn btn-small"
        disabled={busy}
        onClick={() => void open()}
      >
        {busy ? <span className="spinner spinner-tiny" aria-hidden="true" /> : listAddGlyph}
        加入歌单
      </button>
      {songs && (
        <AddToSheet
          songs={songs}
          title={`「${folderName}」的 ${songs.length} 首歌`}
          onClose={() => setSongs(null)}
          say={say}
        />
      )}
      {toast}
    </>
  );
}
