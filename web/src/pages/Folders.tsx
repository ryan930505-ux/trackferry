import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties, type KeyboardEvent, type PointerEvent } from 'react';
import { api, ApiError, type Device, type FolderBreadcrumb, type FolderDetailResponse, type FolderNode, type FolderTreeResponse, type PlaylistListening } from '../api';
import { Cover } from '../components/Cover';
import { More, useGrow } from '../components/More';
import { Notice } from '../components/Notice';
import { ListAbout } from '../components/ListAbout';
import { Pick } from '../components/Pick';
import { Play, PlaybackTarget, playGlyph, usePlayOn } from '../components/Play';
import { Sheet } from '../components/Sheet';
import { SourceIcon } from '../components/SourceIcon';
import { length } from '../copy';
import { localPlayer } from '../experience';
import { listedHere, trackHere } from '../here';
import { QueueButton } from '../local-player/PlayerTools';
import { href, scrollBehavior, type Place } from '../nav';
import { coverURL } from '../stage/art';
import { songPicture, useBackdrop } from '../stage/Stage';
import { Filter, Tracks } from './Library';
import { BatchActionBar, BatchSelectButton, FolderAddAllButton, useTrackSelection } from '../components/BatchTracks';
import './folders.css';

type Nav = (p: Place, from?: Element | null) => void;
type ChildSort = 'name' | 'added' | 'tracks';
type TrackSort = 'source' | 'title' | 'added';
type ChildLayout = 'grid' | 'list';

const SIDEBAR_W_KEY = 'tf-folders-sidebar-w';
const SIDEBAR_OPEN_KEY = 'tf-folders-sidebar-open';
const CHILD_LAYOUT_KEY = 'tf-folders-child-layout';
const TREE_ROW_H = 36;
const TREE_OVERSCAN = 8;
const CHILD_PAGE_SIZE = 36;
const n = (v: number) => v.toLocaleString('zh-CN');

const readWidth = () => {
  try {
    const v = Number(localStorage.getItem(SIDEBAR_W_KEY));
    if (Number.isFinite(v) && v >= 230 && v <= 460) return v;
  } catch { /* ignore */ }
  return 304;
};

const readOpen = () => {
  try {
    return localStorage.getItem(SIDEBAR_OPEN_KEY) !== '0';
  } catch {
    return true;
  }
};

const readChildLayout = (): ChildLayout => {
  try {
    return localStorage.getItem(CHILD_LAYOUT_KEY) === 'list' ? 'list' : 'grid';
  } catch {
    return 'grid';
  }
};

const formatTotalDuration = (tracks: { duration_ms: number }[]) => {
  const totalMs = tracks.reduce((sum, t) => sum + (t.duration_ms > 0 ? t.duration_ms : 0), 0);
  if (totalMs <= 0) return '';
  const totalMin = Math.round(totalMs / 60000);
  if (totalMin < 60) return `${Math.max(1, totalMin)} 分钟`;
  const h = Math.floor(totalMin / 60);
  const m = totalMin % 60;
  return m > 0 ? `${h} 小时 ${m} 分钟` : `${h} 小时`;
};

function FolderGlyph({ open = false, size = 16 }: { open?: boolean; size?: number }) {
  return open ? (
    <svg viewBox="0 0 20 20" width={size} height={size} fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M2.5 6A1.5 1.5 0 0 1 4 4.5h3.8l1.7 1.8H16A1.5 1.5 0 0 1 17.5 7.8V9H4.8L2.8 15.5V6z" />
      <path d="M4.8 9h12.9l-1.8 6.5a1.2 1.2 0 0 1-1.2.9H3.4a1 1 0 0 1-.9-1.3L4.8 9z" />
    </svg>
  ) : (
    <svg viewBox="0 0 20 20" width={size} height={size} fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M2.5 5.8A1.8 1.8 0 0 1 4.3 4h3.6l1.8 2H15.7a1.8 1.8 0 0 1 1.8 1.8v6.9a1.8 1.8 0 0 1-1.8 1.8H4.3a1.8 1.8 0 0 1-1.8-1.8V5.8z" />
    </svg>
  );
}

function MutedRandomBadge({ title = '不参与音乐随机' }: { title?: string }) {
  return (
    <span className="folders-tree-muted" title={title} aria-label={title}>
      <svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M2 5h2.5l2 2.5M9.5 10.5l1 1H14M12 9.5l2 2-2 2M2 11h2.5l4-5H14M12 4l2 2-2 2" opacity=".45" />
        <path d="M2.5 2.5l11 11" />
      </svg>
    </span>
  );
}

function SourceNodeGlyph({ node, active, open }: { node: FolderNode; active: boolean; open: boolean }) {
  const isSourceRoot = node.id !== 'fld:all' && !node.rel_path && !!node.source;
  if (isSourceRoot) {
    const iconName = node.source === 'files' ? 'folder' : node.source!;
    return (
      <span className="folders-tree-source-icon" aria-hidden="true">
        <SourceIcon name={iconName} />
      </span>
    );
  }
  if (node.id === 'fld:all') {
    return (
      <span className="folders-tree-icon root-all" aria-hidden="true">
        <svg viewBox="0 0 20 20" width="15" height="15" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round">
          <rect x="2.8" y="3.2" width="6.2" height="6.2" rx="1.6" />
          <rect x="11" y="3.2" width="6.2" height="6.2" rx="1.6" />
          <rect x="2.8" y="11" width="6.2" height="6.2" rx="1.6" />
          <rect x="11" y="11" width="6.2" height="6.2" rx="1.6" />
        </svg>
      </span>
    );
  }
  return (
    <span className="folders-tree-icon">
      <FolderGlyph open={active || open} size={15} />
    </span>
  );
}

function HighlightMatch({ text, query }: { text: string; query: string }) {
  if (!query) return <>{text}</>;
  const lower = text.toLowerCase();
  const idx = lower.indexOf(query);
  if (idx < 0) return <>{text}</>;
  return (
    <>
      {text.slice(0, idx)}
      <mark className="folders-tree-hit">{text.slice(idx, idx + query.length)}</mark>
      {text.slice(idx + query.length)}
    </>
  );
}

/**
 * 黑胶叠层唱片夹（自然、立体、零双圆角错位）：
 * - 多图合集目录：真实立体叠层唱片集（顶部居中探出两张渐收真实副封面，悬浮轻扬微倾展开）；
 * - 单图目录：清晰主封面后方探出一截带丝绸光泽反光的黑胶唱片顶弧（悬浮缓缓旋出）；
 * - 无图目录：通透磨砂唱片封套 + 居中矢量文件夹。
 */
function FolderSleeve({ folder, size = 600, compact = false }: { folder: FolderNode; size?: 160 | 600; compact?: boolean }) {
  const previews = (folder.preview_covers ?? []).filter(Boolean);
  const isStack = previews.length >= 2;
  const isCollage = folder.direct_tracks === 0 && previews.length >= 2;
  const tiles = isCollage ? Array.from({ length: 4 }, (_, idx) => previews[idx % previews.length]) : [];
  const hasSingleVinyl = !isStack && !!folder.cover;
  const backCover1 = isStack ? previews[1] : undefined;
  const backCover2 = isStack ? previews[2 % previews.length] : undefined;

  return (
    <div className={`folder-sleeve ${compact ? 'is-compact' : 'is-hero'} ${isStack ? 'is-stack' : hasSingleVinyl ? 'is-vinyl' : 'is-empty'}`} aria-hidden="true">
      {isStack && (
        <>
          <div className="folder-stack-card layer-2">
            {backCover2 && <Cover cover={backCover2} title={folder.name} size={160} lookup={false} />}
          </div>
          <div className="folder-stack-card layer-1">
            {backCover1 && <Cover cover={backCover1} title={folder.name} size={160} lookup={false} />}
          </div>
        </>
      )}
      {hasSingleVinyl && (
        <div className="folder-vinyl-disc">
          <div className="folder-vinyl-grooves" />
          <div className="folder-vinyl-label" />
        </div>
      )}
      <div className="folder-sleeve-pocket">
        {isCollage ? (
          <div className="folder-collage">
            {tiles.map((c, idx) => <Cover key={`${c}-${idx}`} cover={c} title={folder.name} size={160} lookup={false} />)}
          </div>
        ) : folder.cover ? (
          <Cover cover={folder.cover} title={folder.name} size={size} lookup={false} />
        ) : (
          <div className="folder-art-empty">
            <FolderGlyph open size={compact ? 28 : 44} />
          </div>
        )}
        <div className="folder-sleeve-sheen" />
      </div>
    </div>
  );
}

function FolderRulePanel({
  listID,
  excluded,
  inheritedFrom,
  listening,
  onChanged,
  onListening,
  onNavigateFolder,
}: {
  listID: string;
  excluded: boolean;
  inheritedFrom?: FolderBreadcrumb | null;
  listening: PlaylistListening;
  onChanged: () => void;
  onListening: (rules: PlaylistListening) => void;
  onNavigateFolder: (id: string) => void;
}) {
  const [on, setOn] = useState(excluded);
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    setOn(excluded);
    setError('');
  }, [excluded, listID]);

  const changeListening = async (patch: Partial<PlaylistListening>) => {
    if (busy) return;
    setBusy(true);
    setError('');
    try {
      const saved = await api.setPlaylistListening(listID, { ...listening, ...patch });
      onListening(saved);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const toggleRandom = async (next: boolean) => {
    if (busy) return;
    setBusy(true);
    setError('');
    try {
      const res = await api.setRandomExcluded(listID, next);
      setOn(res.random_excluded);
      onChanged();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };

  const activeTags: { label: string; warn?: boolean }[] = [];
  if (on) activeTags.push({ label: '不参与随机', warn: true });
  else if (inheritedFrom) activeTags.push({ label: `继承排除：${inheritedFrom.name}`, warn: true });
  if (listening.ordered) activeTags.push({ label: '顺序播一次' });
  if (listening.remember) activeTags.push({ label: '跨设备记进度' });
  if (listening.by_title) activeTags.push({ label: '默认按歌名排序' });

  return (
    <section className={`folder-rules-card ${open ? 'is-open' : ''}`} aria-label="文件夹听歌规则">
      <button
        type="button"
        className="folder-rules-trigger"
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
      >
        <span className="folder-rules-trigger-left">
          <b>顺序与进度 · 排除随机</b>
          {activeTags.length > 0 && (
            <span className="folder-rules-badges">
              {activeTags.map((t) => (
                <span key={t.label} className={`folder-rule-pill ${t.warn ? 'warn' : ''}`}>{t.label}</span>
              ))}
            </span>
          )}
        </span>
        <span className="folder-rules-chevron" aria-hidden="true">
          <svg viewBox="0 0 14 14" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
            <path d="M3.2 5.2 7 9l3.8-3.8" />
          </svg>
        </span>
      </button>

      {open && (
        <div className="folder-rules-body">
          {inheritedFrom && (
            <div className="folder-inherit-note">
              <span>上级目录「<b>{inheritedFrom.name}</b>」已排除随机播放。关闭本层开关也不会恢复随机播放。</span>
              <button type="button" className="btn btn-small btn-quiet" onClick={() => onNavigateFolder(inheritedFrom.id)}>
                前往上级目录
              </button>
            </div>
          )}
          <label className="playlist-random-rule">
            <span>
              <b>此目录及子目录不参与音乐随机</b>
              <small>适合有声书、相声、故事等目录，开启后自动向下继承到所有子文件夹；主动播放照常。</small>
            </span>
            <span className="switch">
              <input type="checkbox" role="switch" checked={on} disabled={busy} onChange={(e) => void toggleRandom(e.target.checked)} aria-label="此目录及子目录不参与音乐随机" />
              <span />
            </span>
          </label>
          <label className="playlist-random-rule">
            <span>
              <b>按顺序播放一次</b>
              <small>仅作用于当前文件夹：播放到最后一首即停止。</small>
            </span>
            <span className="switch">
              <input type="checkbox" role="switch" checked={listening.ordered} disabled={busy} onChange={(e) => void changeListening({ ordered: e.target.checked })} />
              <span />
            </span>
          </label>
          <label className="playlist-random-rule">
            <span>
              <b>跨设备记住播放进度</b>
              <small>仅作用于当前文件夹：记住上次听到哪一首和位置，听完自动续下一首。</small>
            </span>
            <span className="switch">
              <input type="checkbox" role="switch" checked={listening.remember} disabled={busy} onChange={(e) => void changeListening({ remember: e.target.checked })} />
              <span />
            </span>
          </label>
          <div className="playlist-random-rule">
            <span>
              <b>默认曲目排序</b>
              <small>按歌名排序时，第 2 集排在第 10 集前。</small>
            </span>
            <Pick
              label="默认曲目排序"
              value={listening.by_title ? 'title' : 'source'}
              onPick={(value) => { if (!busy) void changeListening({ by_title: value === 'title' }); }}
              choices={[{ value: 'source' as const, label: '目录原序' }, { value: 'title' as const, label: '按歌名排序' }]}
            />
          </div>
          {error && <p className="field-error" role="alert">{error}</p>}
        </div>
      )}
    </section>
  );
}

interface TreeFlatRow {
  node: FolderNode;
  depth: number;
  hasChildren: boolean;
  expanded: boolean;
  onActivePath: boolean;
}

function FolderTreePanel({
  tree,
  activeID,
  devices,
  onSelect,
}: {
  tree: FolderTreeResponse;
  activeID: string;
  devices: Device[];
  onSelect: (id: string) => void;
}) {
  const [query, setQuery] = useState('');
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set(tree.root_id ? [tree.root_id] : []));
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportH, setViewportH] = useState(520);
  const listRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement>(null);
  // 整棵树只共享 1 个 usePlayOn 订阅，避免展开数千目录时创建数千个实时流订阅者
  const quickPlayer = usePlayOn(devices);

  useEffect(() => {
    const el = listRef.current;
    if (!el) return;
    const sync = () => setViewportH(el.clientHeight || 520);
    sync();
    if (typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(sync);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const { byID, childrenMap } = useMemo(() => {
    const map = new Map<string, FolderNode>();
    const children = new Map<string, FolderNode[]>();
    for (const node of tree.nodes) {
      map.set(node.id, node);
      if (node.parent_id) {
        const list = children.get(node.parent_id) ?? [];
        list.push(node);
        children.set(node.parent_id, list);
      }
    }
    return { byID: map, childrenMap: children };
  }, [tree.nodes]);

  const activeAncestors = useMemo(() => {
    const set = new Set<string>();
    let cur: string | undefined = activeID;
    while (cur) {
      set.add(cur);
      cur = byID.get(cur)?.parent_id;
    }
    return set;
  }, [activeID, byID]);

  const term = query.trim().toLowerCase();

  const { visibleRows, hitCount } = useMemo(() => {
    if (!tree.root_id || !byID.has(tree.root_id)) return { visibleRows: [] as TreeFlatRow[], hitCount: 0 };
    let allowSet: Set<string> | null = null;
    let hits = 0;
    if (term) {
      allowSet = new Set<string>();
      for (const node of tree.nodes) {
        if (node.name.toLowerCase().includes(term)) {
          hits++;
          let cur: string | undefined = node.id;
          while (cur) {
            allowSet.add(cur);
            cur = byID.get(cur)?.parent_id;
          }
        }
      }
    }
    const rows: TreeFlatRow[] = [];
    const walk = (id: string, depth: number) => {
      const node = byID.get(id);
      if (!node) return;
      if (allowSet && !allowSet.has(id)) return;
      const kids = (childrenMap.get(id) ?? []).filter((c) => !allowSet || allowSet.has(c.id));
      const isExpanded = !!term || expanded.has(id);
      rows.push({
        node,
        depth,
        hasChildren: kids.length > 0,
        expanded: isExpanded,
        onActivePath: activeAncestors.has(id),
      });
      if (isExpanded) {
        for (const kid of kids) walk(kid.id, depth + 1);
      }
    };
    walk(tree.root_id, 0);
    return { visibleRows: rows, hitCount: hits };
  }, [tree.root_id, tree.nodes, byID, childrenMap, expanded, term, activeAncestors]);

  const activeIdx = useMemo(() => visibleRows.findIndex((r) => r.node.id === activeID), [visibleRows, activeID]);

  const scrollToRow = useCallback((idx: number) => {
    const el = listRef.current;
    if (!el || idx < 0) return;
    const rowTop = idx * TREE_ROW_H;
    const rowBottom = rowTop + TREE_ROW_H;
    const viewTop = el.scrollTop;
    const viewBottom = viewTop + (el.clientHeight || viewportH);
    if (rowTop < viewTop || rowBottom > viewBottom) {
      el.scrollTo({ top: Math.max(0, rowTop - (el.clientHeight || viewportH) / 2 + TREE_ROW_H / 2), behavior: scrollBehavior() });
    }
  }, [viewportH]);

  const expandActive = useCallback(() => {
    if (!activeID) return;
    setExpanded((prev) => {
      const next = new Set(prev);
      for (const id of activeAncestors) if (id !== activeID) next.add(id);
      if (tree.root_id) next.add(tree.root_id);
      return next.size === prev.size ? prev : next;
    });
  }, [activeID, activeAncestors, tree.root_id]);

  const locateActive = () => {
    setQuery('');
    expandActive();
    scrollToRow(activeIdx);
  };

  useEffect(expandActive, [expandActive]);

  useEffect(() => {
    if (activeIdx >= 0) scrollToRow(activeIdx);
    else if (listRef.current) listRef.current.scrollTop = 0;
  }, [activeIdx, scrollToRow, term]);

  const toggleExpand = (id: string) => {
    setExpanded((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const expandAll = () => {
    const all = new Set<string>();
    for (const node of tree.nodes) {
      if ((childrenMap.get(node.id)?.length ?? 0) > 0) all.add(node.id);
    }
    setExpanded(all);
  };

  const collapseAll = () => {
    setExpanded(new Set(tree.root_id ? [tree.root_id] : []));
    listRef.current?.scrollTo({ top: 0 });
  };

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === '/') {
      e.preventDefault();
      searchRef.current?.focus();
      return;
    }
    if (!visibleRows.length) return;
    const curIdx = activeIdx >= 0 ? activeIdx : 0;
    const cur = visibleRows[curIdx];
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      const next = visibleRows[Math.min(visibleRows.length - 1, curIdx + 1)];
      if (next) onSelect(next.node.id);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      const prev = visibleRows[Math.max(0, curIdx - 1)];
      if (prev) onSelect(prev.node.id);
    } else if (e.key === 'Home') {
      e.preventDefault();
      onSelect(visibleRows[0].node.id);
    } else if (e.key === 'End') {
      e.preventDefault();
      onSelect(visibleRows[visibleRows.length - 1].node.id);
    } else if (e.key === 'ArrowRight') {
      e.preventDefault();
      if (cur.hasChildren && !cur.expanded) toggleExpand(cur.node.id);
      else if (cur.hasChildren && visibleRows[curIdx + 1]?.depth === cur.depth + 1) onSelect(visibleRows[curIdx + 1].node.id);
    } else if (e.key === 'ArrowLeft') {
      e.preventDefault();
      if (cur.hasChildren && cur.expanded) toggleExpand(cur.node.id);
      else if (cur.node.parent_id) onSelect(cur.node.parent_id);
    }
  };

  const dirTotal = Math.max(0, tree.nodes.length - (tree.multi_source ? 1 : 0));
  const totalHeight = visibleRows.length * TREE_ROW_H;
  const startIdx = Math.max(0, Math.floor(scrollTop / TREE_ROW_H) - TREE_OVERSCAN);
  const endIdx = Math.min(visibleRows.length, Math.ceil((scrollTop + viewportH) / TREE_ROW_H) + TREE_OVERSCAN);
  const sliceRows = visibleRows.slice(startIdx, endIdx);

  return (
    <>
      <div className="folders-tree-head">
        <div className="folders-tree-bar">
          <span className="folders-tree-summary num">
            {term ? `命中 ${n(hitCount)} 个目录` : `共 ${n(dirTotal)} 个目录`}
          </span>
          <div className="folders-tree-tools">
            <button type="button" className="folders-tree-tool" title="定位当前目录" aria-label="定位当前目录" onClick={locateActive}>
              <svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round">
                <circle cx="8" cy="8" r="4.5" />
                <circle cx="8" cy="8" r="1.2" fill="currentColor" stroke="none" />
                <path d="M8 1.5v2M8 12.5v2M1.5 8h2M12.5 8h2" />
              </svg>
            </button>
            <button type="button" className="folders-tree-tool" title="展开全部" aria-label="展开全部目录" onClick={expandAll}>
              <svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
                <path d="M4.5 6.2 8 3l3.5 3.2M4.5 9.8 8 13l3.5-3.2" />
              </svg>
            </button>
            <button type="button" className="folders-tree-tool" title="全部收起" aria-label="收起全部目录" onClick={collapseAll}>
              <svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
                <path d="M4.5 3.8 8 7l3.5-3.2M4.5 12.2 8 9l3.5 3.2" />
              </svg>
            </button>
          </div>
        </div>
        <label className="folders-tree-search">
          <svg viewBox="0 0 20 20" width="14" height="14" aria-hidden="true">
            <circle cx="8.5" cy="8.5" r="5.8" fill="none" stroke="currentColor" strokeWidth="1.7" />
            <path d="M13 13l4.5 4.5" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" />
          </svg>
          <input
            ref={searchRef}
            type="search"
            value={query}
            onChange={(e) => { setQuery(e.target.value); listRef.current?.scrollTo({ top: 0 }); }}
            placeholder="过滤目录"
            aria-label="过滤目录树"
            autoComplete="off"
          />
          {query && (
            <button type="button" className="folders-tree-clear" aria-label="清除搜索" onClick={() => setQuery('')}>×</button>
          )}
        </label>
      </div>
      <div
        ref={listRef}
        className="folders-tree-list"
        role="tree"
        aria-label="文件夹目录树"
        aria-activedescendant={activeIdx >= startIdx && activeIdx < endIdx ? `folders-tree-row-${activeIdx}` : undefined}
        tabIndex={0}
        onScroll={(e) => setScrollTop(e.currentTarget.scrollTop)}
        onKeyDown={onKeyDown}
      >
        {visibleRows.length === 0 ? (
          <div className="folders-tree-empty">
            <FolderGlyph size={24} />
            <p>没有匹配的目录</p>
          </div>
        ) : (
          <div className="folders-tree-viewport" style={{ height: `${totalHeight}px` }}>
            {activeIdx >= 0 && (
              <div
                className="folders-tree-slider"
                aria-hidden="true"
                style={{ transform: `translate3d(0, ${activeIdx * TREE_ROW_H}px, 0)`, height: `${TREE_ROW_H}px` }}
              />
            )}
            {sliceRows.map((row, offset) => {
              const rowIdx = startIdx + offset;
              const isActive = row.node.id === activeID;
              return (
                <div
                  key={row.node.id}
                  id={`folders-tree-row-${rowIdx}`}
                  role="treeitem"
                  aria-level={row.depth + 1}
                  aria-expanded={row.hasChildren ? row.expanded : undefined}
                  aria-selected={isActive}
                  data-active={isActive || undefined}
                  className={`folders-tree-item ${isActive ? 'active' : ''} ${row.onActivePath && !isActive ? 'in-path' : ''}`}
                  style={{ transform: `translate3d(0, ${rowIdx * TREE_ROW_H}px, 0)` }}
                  onClick={() => onSelect(row.node.id)}
                  onDoubleClick={() => { if (row.hasChildren) toggleExpand(row.node.id); }}
                >
                  {row.depth > 0 && (
                    <span className="folders-tree-guides" aria-hidden="true">
                      {Array.from({ length: row.depth - 1 }).map((_, lvl) => (
                        <i key={lvl} className="branch-trunk" style={{ left: `${17 + lvl * 16}px` }} />
                      ))}
                      <i className="branch-elbow" style={{ left: `${17 + (row.depth - 1) * 16}px` }} />
                    </span>
                  )}
                  <span className="folders-tree-pill" style={{ paddingLeft: `${8 + row.depth * 16}px` }}>
                    <button
                      type="button"
                      className={`folders-tree-arrow ${row.expanded ? 'open' : ''} ${!row.hasChildren ? 'leaf' : ''}`}
                      aria-label={row.expanded ? `收起 ${row.node.name}` : `展开 ${row.node.name}`}
                      tabIndex={-1}
                      onClick={(e) => {
                        e.stopPropagation();
                        toggleExpand(row.node.id);
                      }}
                    >
                      <svg viewBox="0 0 12 12" width="11" height="11" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                        <path d="M4.2 2.5 7.8 6 4.2 9.5" />
                      </svg>
                    </button>
                    <SourceNodeGlyph node={row.node} active={isActive} open={row.hasChildren && row.expanded} />
                    <span className="folders-tree-name" title={row.node.name}>
                      <HighlightMatch text={row.node.name} query={term} />
                    </span>
                    {(row.node.random_excluded || row.node.inherited_excluded) && <MutedRandomBadge />}
                    <span className="folders-tree-tail" onClick={(e) => e.stopPropagation()}>
                      <span className="folders-tree-count num">{n(row.node.total_tracks)}</span>
                      {row.node.total_tracks > 0 && (
                        <span className="folders-tree-quickplay">
                          <button
                            type="button"
                            className="play-btn"
                            disabled={quickPlayer.busy}
                            aria-label={`播放 ${row.node.name}，${quickPlayer.output}`}
                            title={`播放到${quickPlayer.output}`}
                            onClick={() => void quickPlayer.go({ collection: { source: 'folder', id: row.node.id, only: row.node.direct_tracks === 0 ? 'recursive' : 'direct' } })}
                          >
                            {playGlyph}
                          </button>
                        </span>
                      )}
                    </span>
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </div>
      {quickPlayer.toast}
    </>
  );
}

function FolderStageSkeleton() {
  return (
    <div className="folder-skeleton" aria-hidden="true">
      <div className="folder-skel-hero">
        <div className="folder-skel-box folder-skel-art" />
        <div className="folder-skel-lines">
          <div className="folder-skel-box" style={{ width: '48%', height: 28 }} />
          <div className="folder-skel-box" style={{ width: '32%', height: 15 }} />
          <div className="folder-skel-btns">
            <div className="folder-skel-box" style={{ width: 132, height: 38, borderRadius: 19 }} />
            <div className="folder-skel-box" style={{ width: 156, height: 38, borderRadius: 19 }} />
          </div>
        </div>
      </div>
      <div className="folder-skel-grid">
        {Array.from({ length: 6 }).map((_, i) => (
          <div key={i} className="folder-skel-card">
            <div className="folder-skel-box" style={{ width: 58, height: 58, borderRadius: 12 }} />
            <div style={{ flex: 1, display: 'grid', gap: 8 }}>
              <div className="folder-skel-box" style={{ width: '74%', height: 15 }} />
              <div className="folder-skel-box" style={{ width: '44%', height: 12 }} />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

export function FoldersPage({ folderId, devices, navigate, initialRows }: { folderId?: string; devices: Device[]; navigate: Nav; initialRows?: number }) {
  const [tree, setTree] = useState<FolderTreeResponse | null>(null);
  const [loadedDetail, setDetail] = useState<FolderDetailResponse | null>(null);
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [notFound, setNotFound] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [childSort, setChildSort] = useState<ChildSort>('name');
  const [childLayout, setChildLayout] = useState<ChildLayout>(readChildLayout);
  const [trackSort, setTrackSort] = useState<TrackSort | ''>('');
  const [trackQuery, setTrackQuery] = useState('');
  const [sidebarOpen, setSidebarOpen] = useState(readOpen);
  const [compact, setCompact] = useState(() => matchMedia('(max-width: 960px)').matches);
  const [sidebarW, setSidebarW] = useState(readWidth);
  const [dragging, setDragging] = useState(false);
  const [mobileTreeOpen, setMobileTreeOpen] = useState(false);
  const [revision, setRevision] = useState(0);
  const [detailRevision, setDetailRevision] = useState(0);
  const [childShown, setChildShown] = useState(CHILD_PAGE_SIZE);
  const crumbsRef = useRef<HTMLElement>(null);
  const { shown, grow, reset } = useGrow(undefined, initialRows);
  const cardPlayer = usePlayOn(devices);

  const activeID = folderId || tree?.root_id || '';
  // A navigation commits before its fetch effect runs. Never leave controls
  // bound to the last successful folder under a different URL.
  const detail = loadedDetail?.folder.id === activeID ? loadedDetail : null;
  const leadCover = detail?.folder.cover;
  useEffect(() => {
    const media = matchMedia('(max-width: 960px)');
    const sync = () => {
      setCompact(media.matches);
      if (!media.matches) setMobileTreeOpen(false);
    };
    media.addEventListener('change', sync);
    return () => media.removeEventListener('change', sync);
  }, []);
  useEffect(() => {
    setTrackQuery('');
    setTrackSort('');
    setChildShown(CHILD_PAGE_SIZE);
  }, [activeID]);
  useBackdrop(leadCover ? songPicture({ title: detail.folder.name, artist: detail.folder.source_name ?? '', cover: leadCover }) : undefined);

  const goFolder = useCallback((id: string) => {
    setMobileTreeOpen(false);
    setTrackQuery('');
    setTrackSort('');
    setNotFound(false);
    setChildShown(CHILD_PAGE_SIZE);
    reset();
    if (!id || id === tree?.root_id) {
      navigate({ page: 'library', kind: 'folders' });
    } else {
      navigate({ page: 'library', kind: 'folder', id });
    }
  }, [navigate, reset, tree?.root_id]);

  // Alt + Up 快速返回上一级目录
  useEffect(() => {
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.altKey && e.key === 'ArrowUp' && detail?.folder.parent_id) {
        e.preventDefault();
        goFolder(detail.folder.parent_id);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [detail?.folder.parent_id, goFolder]);

  useEffect(() => {
    const ac = new AbortController();
    api.foldersTree(ac.signal).then(
      (res) => { if (!ac.signal.aborted) { setTree(res); setError(null); } },
      (e: Error) => { if (!ac.signal.aborted) setError(e.message); },
    );
    return () => ac.abort();
  }, [revision]);

  useEffect(() => {
    if (!tree || !tree.enabled || !tree.available) return;
    const targetID = folderId || tree.root_id || 'root';
    const ac = new AbortController();
    setLoadingDetail(true);
    setError(null);
    setNotFound(false);
    api.folderDetail(targetID, { child_sort: childSort, sort: trackSort || undefined }, ac.signal).then(
      (res) => {
        if (ac.signal.aborted) return;
        setDetail(res);
        setError(null);
        setNotFound(false);
        setLoadingDetail(false);
      },
      (e: Error) => {
        if (ac.signal.aborted) return;
        setDetail(null);
        if (e instanceof ApiError && e.status === 404) {
          setNotFound(true);
          setError(null);
        } else {
          setError(e.message);
        }
        setLoadingDetail(false);
      },
    );
    return () => ac.abort();
  }, [tree, folderId, childSort, trackSort, detailRevision]);

  useEffect(() => {
    const el = crumbsRef.current;
    if (el) el.scrollTo({ left: el.scrollWidth, behavior: scrollBehavior() });
  }, [detail?.folder.id]);

  const toggleSidebar = () => {
    setSidebarOpen((prev) => {
      const next = !prev;
      try { localStorage.setItem(SIDEBAR_OPEN_KEY, next ? '1' : '0'); } catch { /* ignore */ }
      return next;
    });
  };

  const changeChildLayout = (next: ChildLayout) => {
    setChildLayout(next);
    try { localStorage.setItem(CHILD_LAYOUT_KEY, next); } catch { /* ignore */ }
  };

  const onResizeStart = (e: PointerEvent<HTMLDivElement>) => {
    e.preventDefault();
    const startX = e.clientX;
    const startW = sidebarW;
    setDragging(true);
    const onMove = (ev: globalThis.PointerEvent) => {
      const next = Math.max(230, Math.min(460, Math.round(startW + (ev.clientX - startX))));
      setSidebarW(next);
    };
    const onUp = () => {
      setDragging(false);
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      setSidebarW((w) => {
        try { localStorage.setItem(SIDEBAR_W_KEY, String(w)); } catch { /* ignore */ }
        return w;
      });
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };

  const effectiveTrackSort: TrackSort = trackSort || (detail?.listening?.by_title ? 'title' : 'source');
  const filteredTracks = useMemo(() => {
    const all = detail?.tracks ?? [];
    const k = trackQuery.trim().toLowerCase();
    if (!k) return all;
    return all.filter((t) => `${t.title} ${t.artist} ${t.album}`.toLowerCase().includes(k));
  }, [detail?.tracks, trackQuery]);

  const totalDurLabel = useMemo(() => formatTotalDuration(detail?.tracks ?? []), [detail?.tracks]);
  const batch = useTrackSelection(filteredTracks, `folder:${folderId ?? ''}`);

  if (!tree && !error) {
    return (
      <article className="folders-page">
        <div className="folders-topbar"><span className="row-title" aria-hidden="true">文件夹</span>
          <a className="folders-back" href={href({ page: 'library' })} onClick={(e) => { e.preventDefault(); navigate({ page: 'library' }); }}>← 曲库</a>
        </div>
        <FolderStageSkeleton />
      </article>
    );
  }

  if (tree && !tree.enabled) {
    return (
      <article className="folders-page">
        <div className="folders-topbar"><span className="row-title" aria-hidden="true">文件夹</span>
          <a className="folders-back" href={href({ page: 'library' })} onClick={(e) => { e.preventDefault(); navigate({ page: 'library' }); }}>← 曲库</a>
        </div>
        <Notice tone="warn" title="文件夹视图已在设置中关闭">
          <p>管理员可以在「设置 → 曲库 → 文件夹视图」重新开启。</p>
        </Notice>
      </article>
    );
  }

  if (tree && !tree.available) {
    return (
      <article className="folders-page">
        <div className="folders-topbar"><span className="row-title" aria-hidden="true">文件夹</span>
          <a className="folders-back" href={href({ page: 'library' })} onClick={(e) => { e.preventDefault(); navigate({ page: 'library' }); }}>← 曲库</a>
        </div>
        <Notice tone="warn" title="当前曲库还没有可用于构建目录树的路径信息">
          <p>
            {tree.missing_sources?.length
              ? `当前来源（${tree.missing_sources.join('、')}）尚未返回文件路径。如果刚升级服务端，请到设置里手动同步一次曲库；若使用 Jellyfin / Emby 普通账号，部分版本会隐藏文件路径，可改用管理员账号或 API Key 连接。`
              : '接入音乐文件夹或音乐服务器并完成同步后，即可按目录树浏览。'}
          </p>
          <div className="notice-actions">
            <button type="button" className="btn btn-small" onClick={() => setRevision((v) => v + 1)}>重新检查</button>
          </div>
        </Notice>
      </article>
    );
  }

  const folder = detail?.folder;
  const breadcrumbs = detail?.breadcrumbs ?? [];
  const isPureCategory = !!folder && folder.direct_tracks === 0 && folder.total_tracks > 0;
  const isMixed = !!folder && folder.direct_tracks > 0 && folder.child_count > 0;
  const playDirect = folder ? { collection: { source: 'folder' as const, id: folder.id, only: 'direct' as const, order: effectiveTrackSort } } : null;
  const playAll = folder ? { collection: { source: 'folder' as const, id: folder.id, only: 'recursive' as const, order: effectiveTrackSort } } : null;
  const resumePlay = isPureCategory || detail?.resume?.recursive ? playAll : playDirect;
  const orderedPrompt = detail?.listening?.ordered || detail?.resume ? '按顺序从头放' : undefined;
  const heroAuraUrl = folder?.cover ? (coverURL(folder.cover, 160) ?? '') : '';
  const resumeTrack = detail?.resume
    ? detail.tracks.find((t) => (detail.resume?.track_id && t.id === detail.resume.track_id)) ?? (!detail.resume.track_id && !detail.resume.recursive ? detail.tracks[detail.resume.index] : undefined)
    : undefined;
  const resumeDurationMs = resumeTrack?.duration_ms ?? 0;
  const resumeRatio = detail?.resume && resumeDurationMs > 0
    ? Math.max(2, Math.min(100, Math.round((detail.resume.position_ms / resumeDurationMs) * 100)))
    : 0;

  return (
    <article className="folders-page">
      <div className="folders-topbar"><span className="row-title" aria-hidden="true">文件夹</span>
        <div className="folders-topbar-left">
          <a
            className="folders-back"
            href={folder?.parent_id ? href({ page: 'library', kind: 'folder', id: folder.parent_id }) : href({ page: 'library' })}
            onClick={(e) => {
              e.preventDefault();
              if (folder?.parent_id) goFolder(folder.parent_id);
              else navigate({ page: 'library' });
            }}
          >
            <svg viewBox="0 0 18 14" width="15" height="12" aria-hidden="true"><path d="M17 7H2M8 1L2 7l6 6" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg>
            <span>{folder?.parent_id ? (breadcrumbs[breadcrumbs.length - 2]?.name || '上一级') : '曲库'}</span>
          </a>
          {breadcrumbs.length > 0 && (
            <nav ref={crumbsRef} className="folders-crumbs folders-crumbs-inline" aria-label="文件夹路径">
              {breadcrumbs.map((b, i) => {
                const last = i === breadcrumbs.length - 1;
                return (
                  <span key={b.id} className="folders-crumb-wrap">
                    {i > 0 && (
                      <svg className="folders-crumb-sep" viewBox="0 0 10 12" width="9" height="11" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                        <path d="M3 2.5 6.8 6 3 9.5" />
                      </svg>
                    )}
                    {last ? (
                      <span className="folders-crumb" aria-current="page">{b.name}</span>
                    ) : (
                      <button type="button" className="folders-crumb" onClick={() => goFolder(b.id)}>{b.name}</button>
                    )}
                  </span>
                );
              })}
            </nav>
          )}
        </div>
        <div className="folders-topbar-right">
          <button type="button" className="folders-toggle-btn folders-desktop-toggle" onClick={toggleSidebar}>
            <FolderGlyph open={sidebarOpen} size={14} />
            {sidebarOpen ? '收起目录树' : '目录树'}
          </button>
          <button type="button" className="folders-toggle-btn folders-mobile-tree-btn" aria-label="目录树" onClick={() => setMobileTreeOpen(true)}>
            <FolderGlyph open size={14} />
            <span>目录树</span>
          </button>
          {localPlayer() ? <QueueButton /> : <PlaybackTarget devices={devices} />}
        </div>
      </div>

      {breadcrumbs.length > 1 && (
        <nav className="folders-crumbs folders-crumbs-mobile" aria-label="文件夹路径">
          {breadcrumbs.map((b, i) => {
            const last = i === breadcrumbs.length - 1;
            return (
              <span key={b.id} className="folders-crumb-wrap">
                {i > 0 && (
                  <svg className="folders-crumb-sep" viewBox="0 0 10 12" width="9" height="11" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M3 2.5 6.8 6 3 9.5" />
                  </svg>
                )}
                {last ? (
                  <span className="folders-crumb" aria-current="page">{b.name}</span>
                ) : (
                  <button type="button" className="folders-crumb" onClick={() => goFolder(b.id)}>{b.name}</button>
                )}
              </span>
            );
          })}
        </nav>
      )}

      {error && <Notice tone="error" title={error}><button type="button" className="btn btn-small" onClick={() => setRevision((v) => v + 1)}>重试</button></Notice>}

      <div
        className={`folders-shell ${sidebarOpen ? '' : 'sidebar-collapsed'}`}
        style={{ '--folders-sidebar-w': `${sidebarW}px` } as CSSProperties}
      >
        {!compact && sidebarOpen && tree && (
          <>
            <aside className="folders-sidebar" aria-label="目录树导航">
              <FolderTreePanel tree={tree} activeID={activeID} devices={devices} onSelect={goFolder} />
            </aside>
            <div
              className={`folders-resizer ${dragging ? 'dragging' : ''}`}
              role="separator"
              aria-orientation="vertical"
              aria-label="调整目录树宽度"
              onPointerDown={onResizeStart}
            />
          </>
        )}

        <main aria-busy={loadingDetail} inert={loadingDetail} className={`folders-stage ${loadingDetail && detail ? 'loading' : ''}`}>
          {notFound ? (
            <div className="folder-notfound">
              <div className="folder-notfound-icon"><FolderGlyph open size={36} /></div>
              <h2>这个目录已移动或不存在</h2>
              <p className="muted">目录可能已在 NAS 上重命名、移动或清理，点击下方按钮回到根目录继续浏览。</p>
              <div className="folder-notfound-actions">
                <button type="button" className="btn btn-primary" onClick={() => goFolder(tree?.root_id ?? '')}>回到根目录</button>
                <button type="button" className="btn btn-quiet" onClick={() => navigate({ page: 'library' })}>返回曲库首页</button>
              </div>
            </div>
          ) : !detail && loadingDetail ? (
            <FolderStageSkeleton />
          ) : detail && folder ? (
            <>
              <section className="folder-hero">
                {heroAuraUrl && (
                  <div
                    className="folder-hero-aura"
                    style={{ backgroundImage: `url("${heroAuraUrl}")` }}
                    aria-hidden="true"
                  />
                )}
                <div className="folder-art">
                  <FolderSleeve folder={folder} size={600} />
                </div>
                <div className="folder-hero-body">
                  {folder.source && (folder.source_name || folder.source) !== folder.name && (
                    <div className="folder-hero-source">
                      <span className="folder-source-icon" aria-hidden="true">
                        <SourceIcon name={folder.source === 'files' ? 'folder' : folder.source} />
                      </span>
                      <span>{folder.source_name || folder.source}</span>
                    </div>
                  )}
                  <h1 className="folder-hero-title">{folder.name}</h1>
                  <div className="folder-hero-meta num">
                    {folder.child_count > 0 && <span><b>{n(folder.child_count)}</b> 个子目录</span>}
                    {folder.direct_tracks > 0 && <span><b>{n(folder.direct_tracks)}</b> 首本层歌曲</span>}
                    {folder.total_tracks > folder.direct_tracks && <span>共 <b>{n(folder.total_tracks)}</b> 首</span>}
                    {totalDurLabel && <span>{totalDurLabel}</span>}
                    {(detail.random_excluded || detail.inherited_random_excluded_from) && (
                      <span className="folder-meta-flag">
                        {detail.random_excluded ? '不参与随机' : `继承排除：${detail.inherited_random_excluded_from?.name}`}
                      </span>
                    )}
                  </div>
                  <ListAbout about={detail.about} />
                </div>
                <div className="folder-hero-actions">
                  {isPureCategory && playAll && (
                    <span className="folder-play-primary">
                      <Play what={playAll} title={`文件夹 ${folder.name}`} devices={devices} label={`播放全部（${n(folder.total_tracks)} 首）`} ordered={orderedPrompt} />
                    </span>
                  )}
                  {!isPureCategory && folder.direct_tracks > 0 && playDirect && (
                    <span className="folder-play-primary">
                      <Play what={playDirect} title={`文件夹 ${folder.name}`} devices={devices} label={isMixed ? `播放当前（${n(folder.direct_tracks)} 首）` : '播放文件夹'} ordered={orderedPrompt} />
                    </span>
                  )}
                  {isMixed && playAll && (
                    <span className="folder-play-secondary">
                      <Play what={playAll} title={`文件夹 ${folder.name}（含子目录）`} devices={devices} label={`含子目录（${n(folder.total_tracks)} 首）`} ordered={detail.resume?.recursive ? orderedPrompt : undefined} />
                    </span>
                  )}
                  <FolderAddAllButton
                    folderID={folder.id}
                    folderName={folder.name}
                    directTracks={folder.direct_tracks}
                    totalTracks={folder.total_tracks}
                    directList={detail.tracks}
                  />
                </div>
              </section>

              {detail.listening?.remember && detail.resume && resumePlay && (
                <div className="folder-resume">
                  <div className="folder-resume-info">
                    <div className="folder-resume-label">
                      <span className="folder-resume-dot" aria-hidden="true" />
                      <b>继续上次：第 {detail.resume.index + 1} 首 · {detail.resume.title}</b>
                    </div>
                    <small className="num">
                      进度 {length(detail.resume.position_ms)}
                      {resumeDurationMs > 0 ? ` / ${length(resumeDurationMs)}` : ''}
                      {detail.resume.recursive && isMixed ? ' · 含子目录' : ''}{' · 跨设备同步续播'}
                    </small>
                    {resumeRatio > 0 && (
                      <div className="folder-resume-bar" aria-hidden="true">
                        <i style={{ width: `${resumeRatio}%` }} />
                      </div>
                    )}
                  </div>
                  <span className="folder-play-primary">
                    <Play
                      what={{
                        ...resumePlay,
                        start: detail.resume.track_id,
                        ref: detail.resume.ref,
                        at: detail.resume.position_ms,
                        song: resumeTrack ? trackHere(resumeTrack) : detail.resume.track_id ? listedHere({ id: detail.resume.track_id, title: detail.resume.title, artist: '', duration_ms: 0 }) : undefined,
                      }}
                      title={`继续播放 ${detail.resume.title}`}
                      devices={devices}
                      label="继续播放"
                    />
                  </span>
                </div>
              )}

              <FolderRulePanel
                key={detail.list_id}
                listID={detail.list_id}
                excluded={detail.random_excluded}
                inheritedFrom={detail.inherited_random_excluded_from}
                listening={detail.listening}
                onChanged={() => setRevision((v) => v + 1)}
                onListening={(rules) => {
                  setDetail((current) => current?.list_id === detail.list_id
                    ? { ...current, listening: rules, resume: rules.remember ? current.resume : null }
                    : current);
                  if (rules.by_title !== detail.listening.by_title || (rules.remember && !detail.listening.remember)) {
                    setDetailRevision((v) => v + 1);
                  }
                }}
                onNavigateFolder={goFolder}
              />

              {detail.children.length > 0 && (
                <section className="folder-section">
                  <header className="folder-section-head">
                    <h2>子文件夹<small className="num">{n(detail.children.length)}</small></h2>
                    <div className="folder-section-tools">
                      {folder.id !== 'fld:all' && (
                        <Pick
                          label="子文件夹排序"
                          value={childSort}
                          onPick={(v) => setChildSort(v)}
                          choices={[
                            { value: 'name' as const, label: '名称顺序' },
                            { value: 'added' as const, label: '最近收录' },
                            { value: 'tracks' as const, label: '曲目数最多' },
                          ]}
                        />
                      )}
                      <div className="folder-layout-seg" role="group" aria-label="子文件夹视图模式">
                        <button
                          type="button"
                          className={childLayout === 'grid' ? 'on' : undefined}
                          title="画廊卡片视图"
                          aria-label="画廊卡片视图"
                          aria-pressed={childLayout === 'grid'}
                          onClick={() => changeChildLayout('grid')}
                        >
                          <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="1.5">
                            <rect x="2" y="2" width="5" height="5" rx="1.2" />
                            <rect x="9" y="2" width="5" height="5" rx="1.2" />
                            <rect x="2" y="9" width="5" height="5" rx="1.2" />
                            <rect x="9" y="9" width="5" height="5" rx="1.2" />
                          </svg>
                        </button>
                        <button
                          type="button"
                          className={childLayout === 'list' ? 'on' : undefined}
                          title="紧凑列表视图"
                          aria-label="紧凑列表视图"
                          aria-pressed={childLayout === 'list'}
                          onClick={() => changeChildLayout('list')}
                        >
                          <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round">
                            <path d="M2.5 4h11M2.5 8h11M2.5 12h11" />
                          </svg>
                        </button>
                      </div>
                    </div>
                  </header>
                  <ul className={`folder-grid ${childLayout === 'list' ? 'is-list' : 'is-gallery'}`}>
                    {detail.children.slice(0, childShown).map((child) => (
                      <li key={child.id} className="folder-card">
                        <a
                          className="folder-card-link"
                          href={href({ page: 'library', kind: 'folder', id: child.id })}
                          onClick={(e) => {
                            if (e.button === 0 && !e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey) {
                              e.preventDefault();
                              goFolder(child.id);
                            }
                          }}
                        >
                          <div className="folder-card-thumb">
                            <FolderSleeve folder={child} size={160} compact />
                          </div>
                          <div className="folder-card-meta">
                            <b title={child.name}>{child.name}</b>
                            <small className="num">
                              {child.child_count > 0 ? `${n(child.child_count)} 个目录 · ` : ''}
                              {n(child.total_tracks)} 首
                              {(child.random_excluded || child.inherited_excluded) && <MutedRandomBadge />}
                            </small>
                          </div>
                        </a>
                        {child.total_tracks > 0 && (
                          <div className="folder-card-play">
                            <button
                              type="button"
                              className="play-hit"
                              disabled={cardPlayer.busy}
                              aria-label={`播放 ${child.name}，${cardPlayer.output}`}
                              title={`播放到${cardPlayer.output}`}
                              onClick={() => void cardPlayer.go({ collection: { source: 'folder', id: child.id, only: child.direct_tracks === 0 ? 'recursive' : 'direct' } })}
                            >
                              <span className="play-btn">{playGlyph}</span>
                            </button>
                          </div>
                        )}
                      </li>
                    ))}
                  </ul>
                  {detail.children.length > childShown && (
                    <More onMore={() => setChildShown((v) => v + CHILD_PAGE_SIZE)} />
                  )}
                  {cardPlayer.toast}
                </section>
              )}

              {detail.tracks.length > 0 && playDirect && (
                <section className="folder-section">
                  <header className="folder-section-head">
                    <h2>本层歌曲<small className="num">{n(filteredTracks.length)}</small></h2>
                    <div className="folder-section-tools">
                      {detail.tracks.length > 8 && <Filter q={trackQuery} setQ={setTrackQuery} label="定位歌曲，按本层顺序连播" />}
                      <Pick
                        label="曲目排序"
                        value={effectiveTrackSort}
                        onPick={(v) => setTrackSort(v)}
                        choices={[
                          { value: 'source' as const, label: '目录原序' },
                          { value: 'title' as const, label: '按歌名排序' },
                          { value: 'added' as const, label: '最近收录' },
                        ]}
                      />
                      <BatchSelectButton batch={batch} />
                    </div>
                  </header>
                  {filteredTracks.length === 0 ? (
                    <p className="muted">当前目录下没有匹配的歌曲。</p>
                  ) : (
                    <>
                      <Tracks
                        tracks={filteredTracks.slice(0, shown)}
                        from={playDirect}
                        devices={devices}
                        numbered={effectiveTrackSort === 'source'}
                        showAlbum
                        navigate={navigate}
                        selection={batch.selection}
                      />
                      {filteredTracks.length > shown && <More onMore={grow} />}
                    </>
                  )}
                </section>
              )}

              {detail.children.length === 0 && detail.tracks.length === 0 && (
                <div className="folder-empty-state">
                  <FolderGlyph open size={34} />
                  <p>这个目录里暂时没有可播放的曲目。</p>
                </div>
              )}
            </>
          ) : null}
        </main>
      </div>

      {compact && mobileTreeOpen && tree && (
        <Sheet title="目录树" onClose={() => setMobileTreeOpen(false)}>
          <div className="folders-mobile-drawer">
            <FolderTreePanel tree={tree} activeID={activeID} devices={devices} onSelect={goFolder} />
          </div>
        </Sheet>
      )}
      <BatchActionBar batch={batch} />
    </article>
  );
}
