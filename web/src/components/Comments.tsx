import { scrollBehavior } from '../nav';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from 'react';
import { api, ApiError, type CommentsPage, type CommentsPrefs, type SongComment } from '../api';
import { Setting } from './Setting';
import { Segments } from './Segments';
import { Sheet } from './Sheet';
import './comments.css';

/** The song whose comments are wanted. */
export interface TalkSong { title: string; artist: string; online?: string }

/** Sent when the settings change: what was kept is read again. */
export const COMMENTS_CHANGED = 'trackferry:comments';

const kept = new Map<string, CommentsPage>();
const keyOf = (s: TalkSong) => s.online || `${s.title}\u0001${s.artist}`;
/** Fewer characters than this read in one glance and go first. */
const SHORT = 120;

export type TalkStatus = 'loading' | 'ready' | 'empty' | 'failed';
export interface TalkState {
  status: TalkStatus;
  page: CommentsPage | null;
  /** 服务端设置里关闭了热评 */
  off?: boolean;
  /** 没取到时再试一次 */
  retry?: () => void;
}

/** 歌曲热评的状态：loading 加载中；ready 有热评；empty 没有或已关闭；failed 没取到，可以再试。 */
export function useTalkState(song: TalkSong | null): TalkState {
  const key = song ? keyOf(song) : '';
  const [got, setGot] = useState<{ key: string; state: TalkState } | null>(() => (
    key && kept.has(key) ? { key, state: { status: 'ready', page: kept.get(key)! } } : null
  ));
  const [round, setRound] = useState(0);
  const retry = useCallback(() => { setGot(null); setRound((n) => n + 1); }, []);
  useEffect(() => {
    const again = () => { kept.clear(); setRound((n) => n + 1); };
    addEventListener(COMMENTS_CHANGED, again);
    return () => removeEventListener(COMMENTS_CHANGED, again);
  }, []);
  useEffect(() => {
    if (!song || !key) return;
    if (kept.has(key)) { setGot({ key, state: { status: 'ready', page: kept.get(key)! } }); return; }
    const stop = new AbortController();
    // A moment's wait: skipping through songs asks for none of them.
    const t = setTimeout(() => {
      api.comments({ title: song.title, artist: song.artist, online: song.online }, stop.signal).then((page) => {
        if (page.on && page.items.length) {
          kept.set(key, page);
          setGot({ key, state: { status: 'ready', page } });
        } else {
          setGot({ key, state: { status: 'empty', page: null, off: !page.on } });
        }
      }).catch((e: unknown) => {
        if (stop.signal.aborted) return;
        const status = e instanceof ApiError ? e.status : 0;
        setGot({ key, state: { status: status === 0 || status >= 500 ? 'failed' : 'empty', page: null } });
      });
    }, 600);
    return () => { clearTimeout(t); stop.abort(); };
  }, [key, round]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!song || !key) return { status: 'empty', page: null };
  if (got && got.key === key) return got.state.status === 'failed' ? { ...got.state, retry } : got.state;
  return { status: 'loading', page: null };
}

/** The first page of a song's hot comments; null while it comes, and when there are none. */
export function useTalk(song: TalkSong | null): CommentsPage | null {
  return useTalkState(song).page;
}

const glyphs = (s: string) => [...s.replace(/\s+/g, '')].length;

/** 3.2万, 12.4万, 1,234. */
export function likes(n: number) {
  if (n >= 100_000_000) return `${(n / 100_000_000).toFixed(1).replace(/\.0$/, '')}亿`;
  if (n >= 10_000) return `${(n / 10_000).toFixed(n >= 100_000 ? 0 : 1).replace(/\.0$/, '')}万`;
  return n.toLocaleString('zh-CN');
}
const year = (ms: number) => (ms ? String(new Date(ms).getFullYear()) : '');

/** Where the comments come from, in a few words. */
export function talkFrom(p: CommentsPage) {
  return p.matched === 'cover' && p.by ? `网易云 · 来自 ${p.by} 的版本` : p.matched === 'original' ? '网易云 · 按歌名找到' : '网易云';
}

function Heart() {
  return <svg viewBox="0 0 16 16" width="11" height="11" aria-hidden="true"><path d="M8 14s-5.6-3.4-5.6-7.6A3.1 3.1 0 0 1 8 4.5a3.1 3.1 0 0 1 5.6 1.9C13.6 10.6 8 14 8 14z" fill="currentColor" /></svg>;
}
/** Whether hot comments float up on the player and across an MV; on unless turned off here. One switch for both. */
const BUBBLES = 'trackferry.bubbles';
let showing: boolean | undefined;
const bubblesOn = () => { if (showing === undefined) { try { showing = localStorage.getItem(BUBBLES) !== '0'; } catch { showing = true; } } return showing; };
const watchers = new Set<() => void>();
const watchBubbles = (f: () => void) => { watchers.add(f); return () => { watchers.delete(f); }; };
function setBubbles(on: boolean) {
  showing = on;
  try { localStorage.setItem(BUBBLES, on ? '1' : '0'); } catch { /* for this visit only */ }
  watchers.forEach((f) => f());
}
export const useBubbles = () => useSyncExternalStore(watchBubbles, bubblesOn);

/** The switch itself, wherever comments can float. */
export function TalkButton({ className = '', what = '热评气泡', status = 'ready', off = false, onEmpty, onRetry, children }: { className?: string; what?: string; status?: TalkStatus; off?: boolean; onEmpty?: (msg: string) => void; onRetry?: () => void; children?: ReactNode }) {
  const on = useBubbles();
  const ready = status === 'ready', loading = status === 'loading', failed = status === 'failed';
  const emptyMsg = off ? '热评已在设置中关闭' : '这首歌暂无热评';
  const failedMsg = '热评没取到，点一下再试';
  const label = loading ? '热评加载中' : failed ? failedMsg : !ready ? (off ? '热评已关闭' : '暂无热评') : on ? `收起${what}` : `飘出${what}`;
  const title = loading ? '热评加载中' : failed ? failedMsg : !ready ? emptyMsg : on ? '收起热评' : '热评';
  return <button type="button" className={['foot-btn', 'foot-talk', ready && on && 'on', !ready && !failed && 'is-off', className].filter(Boolean).join(' ')}
    disabled={loading} aria-disabled={(!ready && !failed) || undefined} aria-busy={loading || undefined} aria-pressed={ready ? on : undefined} data-talk={status}
    onClick={() => { if (ready) setBubbles(!on); else if (failed) onRetry?.(); else if (!loading) onEmpty?.(emptyMsg); }} aria-label={label} title={title}>
    <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M5 5.5h14a1.5 1.5 0 0 1 1.5 1.5v8.5a1.5 1.5 0 0 1-1.5 1.5h-7.5L7 20.5V17H5a1.5 1.5 0 0 1-1.5-1.5V7A1.5 1.5 0 0 1 5 5.5ZM8 10h8M8 13h5" /></svg>{children}
  </button>;
}

/** How many float at once, how often one comes up, and how long one takes to rise. */
const AT_ONCE = 4;
const EVERY = 2600;
const rise = (c: SongComment) => Math.min(14, Math.max(9, 8 + glyphs(c.text) / 14));
/** Where along the water one comes up, as a share of the width: spread, never twice in a row at one place. */
const SPOTS = [0.04, 0.42, 0.18, 0.56, 0.08, 0.32, 0.5, 0.24];

/** The one opened out, by its key. A tap elsewhere, or Esc, lets it go on. */
function useLit(onClose?: (kb: boolean) => void) {
  const [lit, setLit] = useState<number | null>(null);
  const shut = useRef(onClose);
  shut.current = onClose;
  useEffect(() => {
    if (lit === null) return;
    const away = (e: PointerEvent) => { if (!(e.target as Element).closest?.('.bub.lit')) { shut.current?.(false); setLit(null); } };
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') { shut.current?.(true); setLit(null); } };
    document.addEventListener('pointerdown', away, true);
    document.addEventListener('keydown', esc);
    return () => { document.removeEventListener('pointerdown', away, true); document.removeEventListener('keydown', esc); };
  }, [lit]);
  return [lit, setLit] as const;
}
function useHidden() {
  const [hidden, setHidden] = useState(document.hidden);
  useEffect(() => {
    const f = () => setHidden(document.hidden);
    document.addEventListener('visibilitychange', f);
    return () => document.removeEventListener('visibilitychange', f);
  }, []);
  return hidden;
}
/** The short ones read in passing go first; the long ones come up later. */
const inOrder = (page: CommentsPage) => [...page.items.filter((c) => glyphs(c.text) <= SHORT), ...page.items.filter((c) => glyphs(c.text) > SHORT)];
const nameOf = (c: SongComment) => c.user || '网易云用户';
/** What a bubble says: the words, who and how liked; opened out, the year and the way to all of them. */
function BubbleIn({ c, on, total, onAll }: { c: SongComment; on: boolean; total: number; onAll: () => void }) {
  return <>
    <p>{c.text}</p>
    <span className="bub-by"><b>{nameOf(c)}</b>{c.likes > 0 && <span className="talk-likes num"><Heart />{likes(c.likes)}</span>}{on && c.at > 0 && <span className="num">{year(c.at)}</span>}</span>
    {on && <button type="button" className="bub-all" onClick={(e) => { e.stopPropagation(); onAll(); }}>全部热评 {total > 0 ? <span className="num">{total.toLocaleString('zh-CN')}</span> : null}</button>}
  </>;
}

interface Floating { key: number; c: SongComment; x: number; life: number }

/** Hot comments rising from the water like bubbles: a few at a time, fading as they go.
 *  A tap holds one where it is and opens it out in full; the sheet has all of them. */
export function Bubbles({ page, paused, apart, onOpen }: { page: CommentsPage; paused?: boolean; /** 地方矮的时候少升几条，不叠在一起 */ apart?: boolean; onOpen: (id: number) => void }) {
  const list = useMemo(() => inOrder(page), [page]);
  const [up, setUp] = useState<Floating[]>([]);
  const [lit, setLit] = useLit();
  const [held, setHeld] = useState(false);
  const hidden = useHidden();
  const next = useRef(0);
  const made = useRef(0);
  const root = useRef<HTMLDivElement>(null);
  const still = !!paused || held || hidden || lit !== null;
  useEffect(() => {
    if (still || !list.length) return;
    const add = () => setUp((u) => {
      if (u.length >= AT_ONCE) return u;
      const c = list[next.current % list.length];
      next.current++;
      const n = made.current++;
      return [...u, { key: n, c, x: SPOTS[n % SPOTS.length], life: rise(c) }];
    });
    if (made.current === 0) add(); // the first one at once, not after a wait
    const t = setInterval(add, apart ? Math.max(EVERY, 1_100_000 / Math.max(120, root.current!.clientHeight)) : EVERY);
    return () => clearInterval(t);
  }, [still, list, apart]);
  const gone = (key: number) => setUp((u) => u.filter((b) => b.key !== key));
  return (
    <div className={`bubbles ${still ? 'still' : ''} ${lit !== null ? 'has-lit' : ''}`} ref={root} aria-label="网易云热评" role="region"
      onMouseEnter={() => setHeld(true)} onMouseLeave={() => setHeld(false)}>
      {up.map((b) => {
        const on = lit === b.key;
        return (
          <div key={b.key} className="bub-track" style={{ '--x': `${b.x * 100}%`, '--life': `${b.life}s` } as React.CSSProperties} onAnimationEnd={(e) => { if (e.target === e.currentTarget) gone(b.key); }}>
            <div className={`bub ${on ? 'lit' : ''}`} role="button" tabIndex={0} aria-expanded={on} aria-label={on ? undefined : `${nameOf(b.c)}：${b.c.text}`}
              onClick={() => setLit(on ? null : b.key)} onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); setLit(on ? null : b.key); } }}>
              <BubbleIn c={b.c} on={on} total={page.total} onAll={() => { setLit(null); onOpen(b.c.id); }} />
            </div>
          </div>
        );
      })}
    </div>
  );
}

/** 横着看 MV 时的弹幕：几行、多久出一条、飘多快、前后隔多远。各端照这几个数做。 */
const DRIFT_EVERY = 3200;
const DRIFT_GAP = 72;
/** 每秒走多少像素：十五秒左右横穿一屏。一行里都一样快，后面的追不上前面的。 */
const driftSpeed = (width: number) => Math.min(128, Math.max(56, width / 15));
/** 减少动态效果时原地淡入淡出，一条留多久 */
const DRIFT_STAY = 7000;

interface Drifting { key: number; c: SongComment; lane: number }

/** Hot comments drifting right to left along the top of an MV, never one over another.
 *  A tap holds them all and opens that one out in full, as with the bubbles. */
export function Drift({ page, paused, onOpen }: { page: CommentsPage; paused?: boolean; onOpen: (id: number) => void }) {
  const list = useMemo(() => inOrder(page), [page]);
  const root = useRef<HTMLDivElement>(null);
  const card = useRef<HTMLDivElement>(null);
  const mode = useRef<'key' | 'pointer' | 'all'>('pointer');
  const was = useRef<number | null>(null);
  const [up, setUp] = useState<Drifting[]>([]);
  const [lit, setLit] = useLit((kb) => { mode.current = kb ? 'key' : 'pointer'; });
  const [held, setHeld] = useState(false);
  const [box, setBox] = useState({ w: 0, h: 0 });
  const hidden = useHidden();
  const still = !!paused || held || hidden || lit !== null;
  const moves = useRef(new Map<number, { anim: Animation; wide: number }>());
  const next = useRef(0), idle = useRef(DRIFT_EVERY);
  const calm = useMemo(() => matchMedia('(prefers-reduced-motion: reduce)').matches, []);
  const speed = driftSpeed(box.w), lanes = box.h >= 560 ? 3 : 2;
  const gone = useCallback((key: number) => { moves.current.delete(key); setUp((u) => u.filter((x) => x.key !== key)); }, []);
  // 转屏、进出全屏后宽度变了，算好的路程不能用了，从头再飘。
  useLayoutEffect(() => {
    const el = root.current!, fit = () => setBox((b) => (b.w === el.clientWidth && b.h === el.clientHeight ? b : { w: el.clientWidth, h: el.clientHeight }));
    fit();
    const see = new ResizeObserver(fit);
    see.observe(el);
    return () => see.disconnect();
  }, []);
  useEffect(() => { moves.current.clear(); setUp([]); setLit(null); idle.current = DRIFT_EVERY; }, [box, list, setLit]);
  const latest = useRef(up);
  latest.current = up;
  useEffect(() => {
    if (still || !box.w || !list.length) return;
    const add = () => {
      if ((idle.current += 200) < DRIFT_EVERY) return;
      const free = (lane: number) => {
        const last = latest.current.filter((x) => x.lane === lane).at(-1);
        if (!last) return true;
        const m = moves.current.get(last.key);
        return !calm && !!m && Number(m.anim.currentTime ?? 0) / 1000 * speed >= m.wide + DRIFT_GAP;
      };
      const key = next.current, lane = Array.from({ length: lanes }, (_, i) => (key + i) % lanes).find(free);
      if (lane === undefined) return;
      next.current++;
      idle.current = 0;
      setUp((u) => [...u, { key, c: list[key % list.length], lane }]);
    };
    add();
    const t = setInterval(add, 200);
    return () => clearInterval(t);
  }, [still, box, list, lanes, speed, calm]);
  // 量好每条有多宽，再让它从右边走到左边；停和走都是同一段动画。
  useLayoutEffect(() => {
    for (const x of up) {
      const had = moves.current.get(x.key);
      if (had) { if (still) had.anim.pause(); else had.anim.play(); continue; }
      const el = root.current!.querySelector<HTMLElement>(`[data-fly="${x.key}"]`);
      if (!el) continue;
      const wide = el.offsetWidth, far = box.w + wide;
      const anim = calm ? el.animate([{ opacity: 0 }, { opacity: 1, offset: .1 }, { opacity: 1, offset: .88 }, { opacity: 0 }], { duration: DRIFT_STAY, fill: 'both' })
        : el.animate([{ transform: 'translate3d(0, 0, 0)' }, { transform: `translate3d(${-far}px, 0, 0)` }], { duration: far / speed * 1000, fill: 'both' });
      if (still) anim.pause();
      anim.onfinish = () => gone(x.key);
      moves.current.set(x.key, { anim, wide });
    }
  }, [up, still, box, speed, calm, gone]);
  // 鼠标还在上面时那张卡片就没了，收不到「移开」，不能一直停着。
  useEffect(() => { if (lit === null) setHeld(false); }, [lit]);
  useLayoutEffect(() => {
    const prev = was.current;
    was.current = lit;
    if (lit !== null) {
      card.current?.focus({ preventScroll: true, ...(mode.current !== 'key' && { focusVisible: false }) });
      return;
    }
    if (prev === null || mode.current !== 'key') return;
    if (document.activeElement && document.activeElement !== document.body && document.activeElement !== root.current?.closest('dialog')) return;
    const el = root.current?.querySelector<HTMLElement>(`[data-fly="${prev}"] .fly-in`) ?? root.current?.closest('.mv')?.querySelector<HTMLElement>('.ctl-main');
    el?.focus({ preventScroll: true });
  }, [lit]);
  const open = up.find((x) => x.key === lit);
  const at = open && (calm ? box.w * (.08 + .3 * open.lane) : box.w - Number(moves.current.get(open.key)?.anim.currentTime ?? 0) / 1000 * speed);
  return (
    <div className={`drift ${still ? 'still' : ''} ${lit !== null ? 'has-lit' : ''}`} ref={root} aria-label="网易云热评" role="region" onMouseEnter={() => setHeld(true)} onMouseLeave={() => setHeld(false)}>
      {up.map((x) => <div key={x.key} data-fly={x.key} className="fly" style={{ '--lane': x.lane, left: calm ? `${8 + 30 * x.lane}%` : '100%' } as React.CSSProperties}>
        <div className="fly-in" role="button" tabIndex={0} aria-expanded={lit === x.key} aria-label={`${nameOf(x.c)}：${x.c.text}`} onClick={() => { mode.current = 'pointer'; setLit(x.key); }}
          onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); mode.current = 'key'; setLit(x.key); } }}>
          <span>{x.c.text.replace(/\s+/g, ' ')}</span>{x.c.likes > 0 && <span className="talk-likes num"><Heart />{likes(x.c.likes)}</span>}
        </div>
      </div>)}
      {open && <div ref={card} tabIndex={-1} className="bub lit fly-open" style={{ '--at': `${Math.round(at!)}px` } as React.CSSProperties}>
        <BubbleIn c={open.c} on total={page.total} onAll={() => { mode.current = 'all'; setLit(null); onOpen(open.c.id); }} />
      </div>}
    </div>
  );
}

type Tab = 'hot' | 'new';
interface List { items: SongComment[]; next: number; more: boolean; busy: boolean; failed: boolean; total: number }

/** All of a song's comments: the hot ones, and the newest. */
export function TalkSheet({ song, page, start, onClose }: { song: TalkSong; page: CommentsPage; start?: number; onClose: () => void }) {
  const [tab, setTab] = useState<Tab>('hot');
  const [lists, setLists] = useState<Record<Tab, List>>({
    hot: { items: page.items, next: page.next ?? 0, more: page.more, busy: false, failed: false, total: page.total },
    new: { items: [], next: 0, more: true, busy: false, failed: false, total: 0 },
  });
  const [open, setOpen] = useState<Set<number>>(() => new Set(start ? [start] : []));
  const end = useRef<HTMLDivElement>(null);
  const body = useRef<HTMLDivElement>(null);
  const scroller = useRef<HTMLDivElement>(null);
  useEffect(() => { if (scroller.current) scroller.current.scrollTop = 0; }, [tab]);
  const l = lists[tab];
  const now = useRef(lists);
  now.current = lists;
  const load = useCallback(async (t: Tab) => {
    const was = now.current[t];
    if (was.busy || !was.more) return;
    const from = was.next;
    setLists((ls) => ({ ...ls, [t]: { ...ls[t], busy: true, failed: false } }));
    try {
      const p = await api.comments({ title: song.title, artist: song.artist, online: song.online, tab: t, offset: from });
      setLists((ls) => {
        const seen = new Set(ls[t].items.map((c) => c.id));
        const items = [...ls[t].items, ...p.items.filter((c) => !seen.has(c.id))];
        // Only a page that moves on asks for another: never the same page forever.
        const more = p.more && (p.next ?? 0) > from;
        return { ...ls, [t]: { items, next: p.next ?? 0, more, busy: false, failed: false, total: p.total || ls[t].total } };
      });
    } catch {
      setLists((ls) => ({ ...ls, [t]: { ...ls[t], busy: false, failed: true } }));
    }
  }, [song.title, song.artist, song.online]);
  // The next page when the end comes into sight.
  useEffect(() => {
    const el = end.current;
    if (!el || !l.more || l.busy || l.failed) return;
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) load(tab); }, { root: scroller.current, rootMargin: '240px' });
    io.observe(el);
    return () => io.disconnect();
  }, [tab, l.more, l.busy, l.failed, l.items.length, load]);
  // Opened from the card: that one, in full, in sight.
  useEffect(() => {
    if (!start) return;
    const el = document.getElementById(`talk-${start}`);
    el?.scrollIntoView({ block: 'center' });
  }, [start]);
  const fold = (id: number) => {
    setOpen((s) => {
      const n = new Set(s);
      if (n.has(id)) {
        n.delete(id);
        // Folding a long one keeps its start in sight, where the reader was.
        requestAnimationFrame(() => document.getElementById(`talk-${id}`)?.scrollIntoView({ block: 'nearest', behavior: scrollBehavior() }));
      } else n.add(id);
      return n;
    });
  };
  return (
    <Sheet title="热评" className="talk-sheet" onClose={onClose}>
      <div ref={body} className="talk-sheet-in">
        <p className="talk-song"><b>{song.title}</b>{song.artist && <span>{song.artist}</span>}</p>
        <p className="talk-src">{talkFrom(page)}{l.total > 0 && <span className="num">　共 {l.total.toLocaleString('zh-CN')} 条</span>}</p>
        <div className="said-tabs"><Segments label="看哪些" value={tab} onChange={(t: Tab) => { setTab(t); if (t === 'new' && !lists.new.items.length && !lists.new.busy) load('new'); }} items={[{ value: 'hot', label: '热评' }, { value: 'new', label: '最新' }]} /></div>
        <div className="said-scroll" ref={scroller}>
        <ol className="said-list" key={tab}>
          {l.items.map((c) => <Said key={c.id} c={c} open={open.has(c.id)} onFold={() => fold(c.id)} />)}
        </ol>
        <div ref={end} className="talk-end">
          {l.busy ? <span className="spinner" />
            : l.failed ? <button type="button" className="btn btn-quiet btn-small" onClick={() => load(tab)}>没取到，再试一次</button>
            : !l.more && l.items.length > 0 ? <span>没有更多了</span>
            : !l.more && !l.items.length ? <span>还没有评论</span> : null}
        </div>
        </div>
      </div>
    </Sheet>
  );
}

/** One comment in the sheet; long ones fold. */
function Said({ c, open, onFold }: { c: SongComment; open: boolean; onFold: () => void }) {
  const p = useRef<HTMLParagraphElement>(null);
  const [long, setLong] = useState(false);
  useLayoutEffect(() => {
    const el = p.current;
    if (!el) return;
    const line = parseFloat(getComputedStyle(el).lineHeight) || 26;
    setLong(el.scrollHeight > line * 6 + 2); // more than the six lines a fold shows
  }, [c.text]);
  return (
    <li id={`talk-${c.id}`} className={`said ${open ? 'open' : ''}`}>
      <header><b>{c.user || '网易云用户'}</b>{c.at > 0 && <span className="num">{year(c.at)}</span>}{c.likes > 0 && <span className="talk-likes num"><Heart />{likes(c.likes)}</span>}</header>
      <p ref={p}>{c.text}</p>
      {long && <button type="button" className="said-fold" onClick={onFold} aria-expanded={open}>{open ? '收起' : '展开'}</button>}
    </li>
  );
}

const TalkIcon = () => (
  <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M5 5.5h14a1.5 1.5 0 0 1 1.5 1.5v8.5A1.5 1.5 0 0 1 19 17h-7.5L7 20.5V17H5a1.5 1.5 0 0 1-1.5-1.5V7A1.5 1.5 0 0 1 5 5.5Z" /><path d="M8 10h8M8 13h5" />
  </svg>
);

/** 设置里的「歌曲热评」：开关，和原版找不到时用不用翻唱版的。 */
export function CommentsCard() {
  const [p, setP] = useState<CommentsPrefs | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => { api.commentsSettings().then(setP).catch((e) => setError((e as Error).message)); }, []);
  const save = async (next: CommentsPrefs) => {
    setBusy(true);
    try {
      setP(await api.setCommentsSettings(next));
      setError(null);
      dispatchEvent(new Event(COMMENTS_CHANGED));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };
  return (
    <Setting id="comments" icon={<TalkIcon />} title="歌曲热评" says="播放页在歌词旁边轮播网易云的热评" light={p ? (p.on ? 'ok' : 'off') : undefined}
      state={p ? (p.on ? (p.covers ? '开 · 含翻唱' : '开 · 仅原版') : '关') : undefined}
      toggle={p ? { on: p.on, busy, onToggle: (on) => void save({ ...p, on }), label: p.on ? '关掉歌曲热评' : '显示歌曲热评' } : undefined}>
      {p?.on && <>
        <div className="kept"><div><b>原版找不到时，用翻唱版的热评</b><small>原版没版权时，找同名、评论最多的翻唱版，并注明是谁唱的</small></div>
          <label className="switch"><input type="checkbox" role="switch" checked={p.covers} disabled={busy} onChange={(e) => void save({ ...p, covers: e.target.checked })} aria-label="原版找不到时用翻唱版的热评" /><span /></label></div>
        <p className="hint">热评只读不写、不需要登录；按歌名和歌手匹配，结果在 NAS 上存 7 天。网易云限流时会自动停 5 分钟再试，不影响播放。</p>
      </>}
      {error && <p className="field-error" role="alert">{error}</p>}
    </Setting>
  );
}
