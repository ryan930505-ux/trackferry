import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type CSSProperties, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { api, ApiError, type Device, type MVFolders, type MVItem } from '../api';
import { deviceTitle, length, singer } from '../copy';
import { connected, HERE } from '../ear';
import { here, hereNow, hereSong, setMVMediaKeys, useHere, useSleepUntil } from '../here';
import { onDeck, songOf, useLive, type Flow, type Sounding } from '../live';
import { mediaRanges, type MediaRange } from '../media-clock';
import { autoCropMV, choose, leave, sharpness, verdict, watchMVScan, whyNot, type Can, type Far, type Leave } from '../mv';
import { useTarget } from '../outputs';
import { useSession } from '../session';
import { coverURL } from '../stage/art';
import { activeTV, commandTV, tvID } from '../tv';
import { Bubbles, Drift, TalkButton, TalkSheet, useBubbles, useTalkState } from './Comments';
import { Cover } from './Cover';
import { icons } from './Deck';
import { Progress } from './Lyrics';
import { Brand } from './Mark';
import { lockScroll, Sheet } from './Sheet';
import { useToast } from './Toast';
import './mv.css';

export interface MVSong { id: number; title: string; artist: string; album?: string; cover?: string }

const draw = (d: string, size = 22) => <svg viewBox="0 0 24 24" width={size} height={size} fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={d} /></svg>;
const film = 'M4 6.5h16v11H4zM10.4 9.6v4.8l4-2.4z';
const swapSign = 'M4 8h13M14 5l3 3-3 3M20 16H7M10 13l-3 3 3 3';
const fillSign = 'M4 9V4h5M20 15v5h-5M15 4h5v5M9 20H4v-5', shrinkSign = 'M9 4v5H4M15 20v-5h5M20 9h-5V4M4 15h5v5';
const cropSign = 'M4 6.5v11M20 6.5v11M7.5 12h9M10 9.5L7.5 12l2.5 2.5M14 9.5l2.5 2.5-2.5 2.5';
const fitSign = 'M3.5 6.5h17v11h-17zM7.5 6.5v11M16.5 6.5v11';
// 横着和竖着的手机，各带一个转过去的箭头
const turnSign = 'M3.5 11.5h17v8.5h-17zM6.5 8A7 7 0 0 1 17 5.2M17.6 2.4v3h-3', standSign = 'M4.5 3.5H13v17H4.5zM16.5 6.5A7 7 0 0 1 18.8 17M21.4 17.3h-3v-3';

// ---- 哪些歌有 MV

const subs = new Set<() => void>();
const changed = () => subs.forEach((f) => f());
const watch = (f: () => void) => { subs.add(f); return () => { subs.delete(f); }; };
let owned: ReadonlySet<number> = new Set();
let rev = '';
let anyVideo = false; // 扫到过视频，管理员才看得到「指定 MV」
let isAdmin = false;
let listAsk = 0;
const infos = new Map<number, MVItem[]>();

type FolderListener = (res: MVFolders | null, error?: string) => void;
const folderSubs = new Set<FolderListener>();
const folderWatch = watchMVScan({
  fetch: () => api.mvFolders(),
  onData: (res) => folderSubs.forEach((f) => f(res)),
  onRefresh: () => { void refreshMVs(isAdmin); },
  onError: (e) => folderSubs.forEach((f) => f(null, e.message)),
});

/** 设置页打开或保存 MV 文件夹后交给这里跟踪扫描，扫完或移除后及时刷新全页 MV 清单。 */
export function trackMVFolders(res: MVFolders, opts?: { saved?: boolean }) {
  folderWatch.feed(res, opts);
}
export function onMVFolders(f: FolderListener) {
  folderSubs.add(f);
  return () => { folderSubs.delete(f); };
}

async function refreshMVs(admin: boolean) {
  isAdmin = admin;
  const ask = ++listAsk;
  try {
    const r = await api.mvList();
    const any = r.tracks.length > 0 || admin && r.rev !== '0' && (await api.mvPool('')).total > 0; // "0" 是一个视频都没有
    if (ask !== listAsk || r.rev === rev && any === anyVideo) return;
    if (r.rev !== rev) { owned = new Set(r.tracks); infos.clear(); }
    rev = r.rev;
    anyVideo = any;
    changed();
  } catch { /* 旧服务端没有这个接口，或暂时连不上：保持原样 */ }
}
function forgetMVs() {
  folderWatch.stop();
  listAsk++;
  owned = new Set();
  rev = '';
  anyVideo = false;
  infos.clear();
  changed();
}
const useHasMV = (track?: number) => useSyncExternalStore(watch, () => !!track && owned.has(track));
const useAnyVideo = () => useSyncExternalStore(watch, () => anyVideo);

/** 手指或鼠标刚碰到就先问一声，点下去时多半已经知道放不放得了。 */
function peek(track: number) {
  if (!infos.has(track)) void api.mvOf(track).then((r) => { infos.set(track, r.items); }, () => {});
}

// ---- 正在看的和正在改配的

interface Showing {
  song: MVSong;
  video: HTMLVideoElement;
  /** 点的那个按钮，关掉后焦点回到它 */
  opener: HTMLElement | null;
  /** opening：等画面；hushing：等音箱停；held：音箱没停下来；blocked：放不了；failed：中途断了 */
  phase: 'opening' | 'hushing' | 'held' | 'on' | 'blocked' | 'failed';
  why: string;
  items: MVItem[];
  item: MVItem | null;
  leave: Leave | null;
  closing: boolean;
}
let show: Showing | null = null;
let leaving: Leave | null = null; // 上一次关掉的，那边可能还没接着放
let picking: MVSong | null = null;
let farOf: (track: number) => Far | null = () => null;
let tell: (text: string) => void = () => {};
const patch = (of: Showing, x: Partial<Showing>) => { if (show?.video !== of.video) return false; show = { ...show, ...x }; changed(); return true; };
const now = (of: Showing) => show?.video === of.video && !show.closing ? show : null;

const canOf = (v: HTMLVideoElement): Can => (type) => v.canPlayType(type);
const streamOf = (track: number, id?: number) => `/api/mv/${track}/stream${id ? `?v=${id}` : ''}`;
const player = {
  song: () => { const h = hereNow(), s = hereSong(h); return s && { key: s.key, track: s.track_id, on: h.on, count: h.count }; },
  toggle: () => here.toggle(),
  next: () => here.next(),
};

function openPicker(song: MVSong | null) { picking = song; changed(); }

/** 在点击当中直接给地址并开始放，不等接口：iPhone 只认这一下，晚了就不许出声。 */
function openMV(song: MVSong) {
  if (show) return;
  const video = document.createElement('video');
  video.setAttribute('playsinline', '');
  video.preload = 'auto';
  const items = infos.get(song.id) ?? [], item = choose(items, canOf(video));
  const base: Showing = { song, video, items, item, opener: document.activeElement as HTMLElement | null, phase: 'opening', why: '', leave: null, closing: false };
  if (items.length && !item) {
    show = { ...base, phase: 'blocked', why: whyNot(items[0], canOf(video)) };
    changed();
    return;
  }
  show = base;
  run(show, item);
}

let turn = 0; // 第几次开始放；换了一个或重试以后，前一次迟到的回复不算
/** 放起来，再核对是不是该放这一个。已经知道是哪个时直接放它。 */
function run(of: Showing, item: MVItem | null, at = 0) {
  const nth = ++turn, current = () => nth === turn ? now(of) : null;
  const { video, song } = of;
  if (!show!.leave || show!.leave.over) {
    const look = () => farOf(song.id), carry = leaving?.recall() ?? null;
    leaving = null;
    show = { ...show!, leave: leave(song.id, player, look(), (text) => tell(text), look, carry) };
  }
  const lv = show!.leave!, may = () => lv.wants && !lv.over; // 睡眠定时到了，或又按了暂停，就不再响
  lv.want(true);
  const load = (id?: number) => {
    video.src = streamOf(song.id, id);
    if (at) video.addEventListener('loadedmetadata', () => { if (nth === turn) video.currentTime = at; }, { once: true });
    if (may()) video.play().catch(() => {}); // 被拦下时画面停着，按钮就是「播放」
    if (lv.far) video.pause();
  };
  load(item?.id);
  patch(of, { phase: 'opening', why: '', item });
  void (async () => {
    let items = current()?.items ?? [];
    if (!item) {
      const missed = (why: string) => { fail(of, why); lv.back(); leaving = lv; }; // 还没放出来，歌接着放
      try { items = (await api.mvOf(song.id)).items; } catch (e) { if (current()) missed((e as ApiError).message); return; }
      if (!current()) return;
      infos.set(song.id, items);
      if (!items.length) { missed('这首歌的 MV 已经不在了。'); return; }
      item = choose(items, canOf(video));
      if (!item) { patch(of, { items }); block(of, whyNot(items[0], canOf(video))); return; }
      if (item.id !== items[0].id) load(item.id);
      patch(of, { items, item });
    }
    if (lv.far) {
      patch(of, { phase: 'hushing' });
      try { await lv.hush(); } catch (e) {
        if (current()) patch(of, { phase: 'held', why: `${lv.far.name}没有停下来：${(e as Error).message.replace(/。$/, '')}。两边一起响会很乱，所以 MV 先不放。` });
        return;
      }
      if (!current()) return;
      if (!document.hidden && may()) video.play().catch(() => {});
    }
    patch(of, { phase: 'on' });
    if (video.error) void broken(of);
  })();
}

/** 放开这个视频，不再下载。 */
function unload(video: HTMLVideoElement) {
  video.pause();
  video.removeAttribute('src');
  video.load();
}
/** 放不了：说清原因，歌接着放。 */
function block(of: Showing, why: string) {
  turn++;
  unload(of.video);
  const s = now(of);
  s?.leave?.back();
  leaving = s?.leave ?? leaving;
  patch(of, { phase: 'blocked', why });
}
function fail(of: Showing, why: string) {
  if (!now(of)) return;
  of.video.pause();
  patch(of, { phase: 'failed', why });
}
async function broken(of: Showing) {
  const s = now(of), code = of.video.error?.code, nth = turn;
  if (!s || !code || s.phase !== 'on') return;
  let status = 0;
  try { status = (await fetch(streamOf(s.song.id, s.item?.id), { method: 'HEAD', credentials: 'same-origin' })).status; } catch { /* 连不上 */ }
  if (!now(of) || nth !== turn || of.video.error?.code !== code) return;
  if (status === 401) { void api.mvOf(s.song.id).catch(() => {}); return; } // 登录没了，走统一的登录页
  if (status === 404) { infos.delete(s.song.id); fail(of, '这个 MV 的文件不在了，可能被移走或删除。'); return; }
  if (!status || status >= 500) { fail(of, '连不上 TrackFerry，MV 停在这里了。'); return; }
  if (code === MediaError.MEDIA_ERR_NETWORK) { fail(of, 'MV 放到一半断开了。'); return; }
  block(of, s.item ? whyNot(s.item, canOf(of.video)) : '这个浏览器放不了这个 MV。');
}
function retry() {
  if (!show) return;
  const s = show, at = s.video.currentTime || 0;
  infos.delete(s.song.id);
  run(s, s.phase === 'held' ? s.item : null, at);
}
/** 换成另一个视频，从头放。 */
function play(item: MVItem, items = show?.items) {
  if (!show) return;
  show = { ...show, items: items ?? [] };
  run(show, item);
}

/** end：看完了；away：声音让给了别处；其余是中途关掉。 */
function close(how: 'back' | 'end' | 'away' = 'back') {
  if (!show || show.closing) return;
  const { video, leave: lv } = show;
  video.pause();
  if (how === 'end') lv?.done(); else if (how === 'away') lv?.drop(); else lv?.back();
  leaving = lv ?? leaving;
  show = { ...show, closing: true };
  changed();
}
function gone() {
  if (!show) return;
  const { video } = show;
  show = null;
  unload(video);
  changed();
}

// ---- 入口

/** 有 MV 的歌才有的小标；没有就什么都不画。 */
export function MVTag({ song, className = '' }: { song: MVSong; className?: string }) {
  if (!useHasMV(song.id)) return null;
  const ask = () => peek(song.id);
  return <button type="button" className={`mv-tag ${className}`.trim()} data-mv={song.id} aria-label={`看《${song.title}》的 MV`} title="看 MV"
    onPointerEnter={ask} onPointerDown={ask} onFocus={ask} onClick={(e) => { e.stopPropagation(); openMV(song); }}>
    <span>MV</span><svg viewBox="0 0 6 8" width="6" height="8" aria-hidden="true"><path d="M.5.6v6.8L5.6 4z" fill="currentColor" /></svg>
  </button>;
}

/** 歌曲菜单里的几行：看 MV；管理员还能改配。 */
export function MVMenu({ song, close: shut }: { song: MVSong; close: () => void }) {
  const has = useHasMV(song.id), any = useAnyVideo(), { canSettings } = useSession();
  useEffect(() => { if (has) peek(song.id); }, [has, song.id]);
  return <>
    {has && <button type="button" onClick={() => { shut(); openMV(song); }}><i>{draw(film)}</i><span><b>看 MV</b></span></button>}
    {canSettings && any && <button type="button" onClick={() => { shut(); openPicker(song); }}><i>{draw(swapSign)}</i><span><b>{has ? '更换 MV' : '指定 MV'}</b></span></button>}
  </>;
}

const facts = (v: MVItem) => [sharpness(v.width, v.height), v.container.toUpperCase(), length(v.duration_ms)].filter(Boolean).join(' · ');

/** 管理员给一首歌指定、取消或恢复自动配上的 MV。 */
function Picker({ song, onDone }: { song: MVSong; onDone: (items?: MVItem[], text?: string) => void }) {
  const [q, setQ] = useState(song.title);
  const [found, setFound] = useState<{ items: MVItem[]; total: number } | null>(null);
  const [mine, setMine] = useState<MVItem[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const probe = useRef<HTMLVideoElement>(undefined);
  const can = canOf(probe.current ??= document.createElement('video'));
  useEffect(() => { api.mvOf(song.id).then((r) => setMine(r.items), (e: Error) => setError(e.message)); }, [song.id]);
  useEffect(() => {
    const job = new AbortController();
    const t = setTimeout(() => api.mvPool(q.trim(), job.signal).then((r) => { setFound(r); setError(''); }, (e: Error) => { if (!job.signal.aborted) setError(e.message); }), found ? 220 : 0);
    return () => { clearTimeout(t); job.abort(); };
  }, [q]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = async (video: number | null, text: string) => {
    setBusy(true);
    setError('');
    try { onDone((await api.setMV(song.id, video)).items, text); } catch (e) { setError((e as Error).message); setBusy(false); }
  };
  const on = new Set(mine?.map((v) => v.id));
  const row = (v: MVItem) => {
    const bad = verdict(v, can).fit === 'no';
    return <button key={v.id} type="button" disabled={busy} aria-pressed={on.has(v.id)} onClick={() => void save(v.id, `《${song.title}》的 MV 换成了「${v.name}」`)}>
      <i>{draw(film)}</i><span><b title={v.name}>{v.name}</b><small>{[facts(v), bad && '这个浏览器放不了'].filter(Boolean).join(' · ')}</small></span>
    </button>;
  };
  const others = found?.items.filter((v) => !on.has(v.id)) ?? [];
  return <Sheet title={`《${song.title}》的 MV`} className="sheet-wide mv-pick" onClose={() => { if (!busy) onDone(); }}
    footer={mine && <footer className="mv-pick-foot">
      {mine.length > 0 && <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => void save(0, `《${song.title}》不再显示 MV`)}>不要 MV</button>}
      {!mine.some((v) => v.auto) && <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => void save(null, `《${song.title}》恢复自动配 MV`)}>恢复自动</button>}
    </footer>}>
    {mine && mine.length > 0 && <><h3>{mine[0].auto ? '现在用的，自动配上' : '现在用的，手动指定'}</h3><div className="picks">{mine.map(row)}</div></>}
    <h3>换成别的视频</h3>
    <input className="mv-find" type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="按文件名找" aria-label="按文件名找视频" maxLength={100} autoComplete="off" enterKeyHint="search" />
    {error && <p className="field-error" role="alert">{error}</p>}
    {!found && !error && <p className="center"><span className="spinner" /></p>}
    {others.length > 0 && <div className="picks">{others.map(row)}</div>}
    {found && !others.length && <p className="mv-pick-none">{found.total === 0 ? '还没有扫到视频。' : q.trim() ? `没有别的文件名带“${q.trim()}”的视频，换个词试试。` : '没有别的视频了。'}</p>}
    {found && others.length >= 50 && <p className="mv-pick-none">只列出前 50 个，多打几个字能更快找到。</p>}
  </Sheet>;
}

// ---- 播放页

const calm = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
/** 竖着拿的手机和平板：画面在品牌栏下面，信息和按钮再往下。其余都是画面铺满、按钮浮在上面。 */
const upright = matchMedia('(orientation: portrait) and (max-width: 1100px)');
const useUpright = () => useSyncExternalStore((f) => { upright.addEventListener('change', f); return () => upright.removeEventListener('change', f); }, () => upright.matches);
const finger = matchMedia('(pointer: coarse)');
/** 手机横屏看 MV 的画面偏好：铺满屏宽（默认）或完整画面，存本机。 */
const FIT = 'trackferry.mv.fit';
type FitPref = 'cover' | 'contain';
let savedFit: FitPref | undefined;
const fitPref = (): FitPref => {
  if (savedFit === undefined) {
    try { savedFit = localStorage.getItem(FIT) === 'contain' ? 'contain' : 'cover'; } catch { savedFit = 'cover'; }
  }
  return savedFit;
};
const fitSubs = new Set<() => void>();
const watchFit = (f: () => void) => { fitSubs.add(f); return () => { fitSubs.delete(f); }; };
function setFitPref(next: FitPref) {
  savedFit = next;
  try { localStorage.setItem(FIT, next); } catch { /* 仅本次有效 */ }
  fitSubs.forEach((f) => f());
}
const useFitPref = () => useSyncExternalStore(watchFit, fitPref);
/** 同步读取当前视口尺寸，确保第一帧就能确定横屏按钮与铺满状态。 */
let vp = { w: innerWidth, h: innerHeight };
const vpSubs = new Set<() => void>();
let vpStop: (() => void) | null = null;
const getVP = () => {
  if (vp.w !== innerWidth || vp.h !== innerHeight) vp = { w: innerWidth, h: innerHeight };
  return vp;
};
const watchVP = (f: () => void) => {
  if (!vpSubs.size) {
    const sync = () => {
      if (vp.w === innerWidth && vp.h === innerHeight) return;
      vp = { w: innerWidth, h: innerHeight };
      vpSubs.forEach((g) => g());
    };
    addEventListener('resize', sync);
    visualViewport?.addEventListener('resize', sync);
    vpStop = () => { removeEventListener('resize', sync); visualViewport?.removeEventListener('resize', sync); vpStop = null; };
  }
  vpSubs.add(f);
  return () => { vpSubs.delete(f); if (!vpSubs.size) vpStop?.(); };
};
const useViewport = () => useSyncExternalStore(watchVP, getVP);
/** 封面从哪里飞出来，也飞回哪里；看不见了就不飞。 */
function sourceOf(track: number): DOMRect | null {
  const tag = document.querySelector(`[data-mv="${track}"]`);
  const el = tag?.closest('.scene')?.querySelector('.raft') ?? tag?.closest('li')?.querySelector('.cover');
  const b = el?.getBoundingClientRect();
  return b && b.width > 0 && b.bottom > 0 && b.top < innerHeight ? b : null;
}
type OldVideo = HTMLVideoElement & { webkitSupportsPresentationMode?: (m: string) => boolean; webkitSetPresentationMode?: (m: string) => void; webkitPresentationMode?: string };
type OldBox = HTMLElement & { webkitRequestFullscreen?: () => void };
type OldDocument = Document & { webkitFullscreenElement?: Element; webkitFullscreenEnabled?: boolean; webkitExitFullscreen?: () => void };
const filling = () => !!(document.fullscreenElement ?? (document as OldDocument).webkitFullscreenElement);
const unfill = () => { if (document.exitFullscreen) void document.exitFullscreen().catch(() => {}); else (document as OldDocument).webkitExitFullscreen?.(); };
const floating = (v: OldVideo) => document.pictureInPictureElement === v || v.webkitPresentationMode === 'picture-in-picture';

// 页面内横过来时多压一条历史记录，按返回先竖回来，不离开页面。
let pushed = false, popping = false;
const pushTurn = () => { if (!pushed) { pushed = true; history.pushState(history.state, ''); } };
/** 不是按返回竖回来的：把那条记录退掉，不让别处当成换了页面。 */
function popTurn() {
  if (!pushed) return;
  pushed = false;
  popping = true;
  addEventListener('popstate', (e) => { popping = false; e.stopImmediatePropagation(); }, { capture: true, once: true });
  history.back();
}

/** 画面四周和下面的颜色，取自正在放的画面。back 是铺在底下的一片，水面是画面的倒影，和播放页封面的倒影一个意思；sky 是画面往上翻，铺在品牌栏后面。 */
function Glow({ video, water = false, sky = false }: { video: HTMLVideoElement; water?: boolean; sky?: boolean }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const c = canvas.current!, g = c.getContext('2d', { alpha: water }), small = document.createElement('canvas'), k = small.getContext('2d');
    if (!g || !k) return;
    const [w, h] = water ? [160, 90] : [32, 18];
    [c.width, c.height, small.width, small.height] = [w, h, w, h];
    let first = true;
    const draw = () => {
      if (video.readyState < 2 || document.hidden) return;
      try {
        if (!water) { // 慢慢跟上，镜头切换时不闪
          g.globalAlpha = first || sky ? 1 : .14;
          g.drawImage(video, 0, 0, w, h);
        } else {
          k.drawImage(video, 0, 0, w, h);
          const t = calm() ? 0 : performance.now() / 1000;
          g.clearRect(0, 0, w, h);
          for (let y = 0; y < h; y++) {
            const far = y / h, x = (Math.sin(t * 1.5 + y * .62) + Math.sin(t * .9 + y * .23)) * (.15 + far * 2);
            g.drawImage(small, 0, h - 1 - y, w, 1, x - 4, y, w + 8, 1);
          }
        }
        first = false;
      } catch { /* 刚换了一个，还没有画面 */ }
    };
    draw();
    const timer = setInterval(() => { if (!video.paused) draw(); }, calm() ? 500 : water ? 66 : 120);
    const jump = () => { first = true; draw(); };
    for (const e of ['loadeddata', 'seeked']) video.addEventListener(e, jump);
    return () => { clearInterval(timer); for (const e of ['loadeddata', 'seeked']) video.removeEventListener(e, jump); };
  }, [video, water, sky]);
  return <canvas ref={canvas} className={water ? 'mv-water' : sky ? 'mv-sky' : 'mv-glow'} aria-hidden="true" />;
}

const setKey = (a: MediaSessionAction, f: MediaSessionActionHandler | null) => { try { navigator.mediaSession?.setActionHandler(a, f); } catch { /* 这个浏览器没有 */ } };
/** 播放、暂停、停止键归歌。MV 还开着时也记下按的是哪个，关掉后照着办；还没开始放的 MV 跟着停。 */
function songKeys() {
  const hold = () => { show?.leave?.want(false); show?.video.pause(); if (hereNow().on) here.toggle(); };
  setKey('play', () => { show?.leave?.want(true); if (!hereNow().on) here.toggle(); });
  setKey('pause', hold);
  setKey('stop', hold);
}
/** 把媒体键还给歌，MV 关掉后照旧。 */
function hereKeys() {
  setKey('play', () => { if (!hereNow().on) here.toggle(); });
  setKey('pause', () => { if (hereNow().on) here.toggle(); });
  setKey('seekto', (d) => { if (d.seekTime !== undefined) here.seek(d.seekTime * 1000); });
  setKey('previoustrack', here.previous);
  setKey('nexttrack', here.next);
  setKey('stop', here.stop);
}
/** 耳机和键盘上的播放键、锁屏信息，MV 真能放的时候归 MV，其余都还给歌。 */
function useKeys(song: MVSong, video: HTMLVideoElement, playing: boolean, mine: boolean) {
  const alive = useRef(true);
  useEffect(() => {
    songKeys();
    alive.current = true;
    return () => { alive.current = false; hereKeys(); };
  }, []);
  useEffect(() => {
    const ms = navigator.mediaSession;
    if (!ms || !mine) return;
    const set = setKey;
    const art = coverURL(song.cover, 600);
    ms.metadata = new MediaMetadata({ title: song.title, artist: singer(song.artist), album: 'MV', artwork: art ? [{ src: new URL(art, location.href).href, sizes: '600x600' }] : [] });
    setMVMediaKeys(true);
    try { ms.setPositionState(); } catch { /* 旧浏览器不支持清除歌曲进度 */ }
    set('play', () => { show?.leave?.want(true); void video.play().catch(() => {}); });
    const pause = () => { show?.leave?.want(false); video.pause(); };
    set('pause', pause);
    set('stop', pause); // 不能关掉 MV：关掉后歌会接着响
    set('seekto', (d) => { if (d.seekTime !== undefined) video.currentTime = d.seekTime; });
    set('previoustrack', () => { video.currentTime = 0; });
    set('nexttrack', () => { // 关掉 MV，放下一首
      const p = player.song();
      if (show?.leave?.far) { show.leave.want(true); close('end'); return; }
      close('away');
      if (p && (p.track !== song.id || p.count > 1)) here.next();
    });
    return () => {
      setMVMediaKeys(false);
      if (alive.current) {
        songKeys();
        set('seekto', (d) => { if (d.seekTime !== undefined) here.seek(d.seekTime * 1000); });
        set('previoustrack', here.previous);
        set('nexttrack', here.next);
      } else hereKeys();
    };
  }, [song, video, mine]);
  useEffect(() => { if (mine && navigator.mediaSession) navigator.mediaSession.playbackState = playing ? 'playing' : 'paused'; }, [playing, mine, song, video]);
}

function Screen({ s }: { s: Showing }) {
  const { video, song, phase, item, closing } = s;
  const { canSettings } = useSession();
  const h = useHere();
  const box = useRef<HTMLDialogElement>(null), root = useRef<HTMLDivElement>(null), slot = useRef<HTMLDivElement>(null), cover = useRef<HTMLDivElement>(null), main = useRef<HTMLButtonElement>(null), first = useRef<HTMLButtonElement>(null);
  const [t, setT] = useState<{ at: number; total: number; loaded: MediaRange[] }>({ at: 0, total: 0, loaded: [] });
  const [playing, setPlaying] = useState(false);
  const [waiting, setWaiting] = useState(false);
  const [seen, setSeen] = useState(false); // 已经有画面了
  const [landed, setLanded] = useState(calm); // 封面飞到位了
  const [ratio, setRatio] = useState(0);
  const [aim, setAim] = useState<number | null>(null);
  const [idle, setIdle] = useState(false);
  const [full, setFull] = useState(false);
  const [more, setMore] = useState(false);
  // 页面自己铺满：turn 是转 90 度横过来，锁不了方向的手机用；spread 不转，竖拍的 MV 用。lain 是从「横屏」进来的。
  const [lay, setLay] = useState<'' | 'turn' | 'spread'>('');
  const [lain, setLain] = useState(false);
  const portrait = useUpright(), wide = !portrait || full || !!lay, turned = lay === 'turn' && portrait;
  const vp = useViewport(), viewW = turned ? vp.h : vp.w, viewH = turned ? vp.w : vp.h;
  const phoneWide = wide && viewW > viewH && viewH <= 520 && (turned || finger.matches);
  const fit = useFitPref();
  const [fitOver, setFitOver] = useState<FitPref | null>(null);
  const [tip, setTip] = useState('');
  const tipTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const hint = useCallback((text: string) => {
    setTip(text);
    clearTimeout(tipTimer.current);
    tipTimer.current = setTimeout(() => setTip(''), 2200);
  }, []);
  useEffect(() => () => clearTimeout(tipTimer.current), []);
  useEffect(() => { setFitOver(null); }, [item?.id]);
  const held = useRef(false), touch = useRef(finger.matches), out = useRef(0);
  const on = phase === 'on' || phase === 'opening' || phase === 'hushing';
  const total = t.total || (item?.duration_ms ?? 0) / 1000;

  useLayoutEffect(() => {
    const d = box.current!;
    slot.current!.append(video);
    d.showModal();
    const unlock = lockScroll();
    return () => {
      unlock();
      d.close(); // 先关掉，底下的页面才接得住焦点
      const { opener } = s;
      (opener && opener !== document.body && opener.isConnected ? opener : document.querySelector<HTMLElement>(`[data-mv="${song.id}"]`))?.focus({ preventScroll: true });
    };
  }, [video]); // eslint-disable-line react-hooks/exhaustive-deps
  // 焦点在主按钮上：能放时是播放键，放不了时是「重试」或「回到歌曲」。
  useLayoutEffect(() => { (on ? main : first).current?.focus({ preventScroll: true, ...(on && { focusVisible: false }) }); }, [on]);

  // 从封面的位置展开，关掉时收回去。
  useLayoutEffect(() => {
    if (calm()) return;
    const c = cover.current!, from = sourceOf(song.id), to = c.getBoundingClientRect();
    const fly = from
      ? c.animate([{ transform: `translate(${from.left + from.width / 2 - to.left - to.width / 2}px, ${from.top + from.height / 2 - to.top - to.height / 2}px) scale(${from.width / to.width})` }, { transform: 'none' }], { duration: 520, easing: 'cubic-bezier(.16, 1, .3, 1)' })
      : c.animate([{ transform: 'scale(.92)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: 360, easing: 'cubic-bezier(.16, 1, .3, 1)' });
    const done = () => setLanded(true);
    fly.finished.then(done, done);
    return () => fly.cancel();
  }, [song.id]);
  useLayoutEffect(() => {
    if (!closing) return;
    if (filling()) unfill();
    if (calm()) { gone(); return; }
    const c = cover.current!, to = full || lay ? null : sourceOf(song.id), from = c.getBoundingClientRect();
    if (to) c.animate([{ transform: 'none' }, { transform: `translate(${to.left + to.width / 2 - from.left - from.width / 2}px, ${to.top + to.height / 2 - from.top - from.height / 2}px) scale(${to.width / from.width})` }], { duration: 380, easing: 'cubic-bezier(.3, 0, .1, 1)', fill: 'forwards' });
    const timer = setTimeout(gone, to ? 380 : 240);
    return () => clearTimeout(timer);
  }, [closing]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    const tick = () => {
      setT({ at: video.currentTime, total: Number.isFinite(video.duration) ? video.duration : 0, loaded: mediaRanges(video.buffered) });
    };
    const size = () => { tick(); if (video.videoWidth) setRatio(video.videoWidth / video.videoHeight); };
    const state = () => setPlaying(!video.paused && !video.ended);
    const drawn = () => { setSeen(true); setWaiting(false); state(); };
    const events: [string, () => void][] = [
      ['timeupdate', tick], ['progress', tick], ['durationchange', size], ['loadedmetadata', size], ['seeked', () => { tick(); setWaiting(false); }], ['play', state], ['pause', state],
      ['playing', drawn], ['loadeddata', drawn], ['canplay', () => setWaiting(false)], ['waiting', () => setWaiting(true)], ['seeking', () => setWaiting(true)], ['emptied', () => { setSeen(false); setRatio(0); tick(); }],
      ['ended', () => close('end')], ['error', () => { const x = show; if (x?.video === video) void broken(x); }],
    ];
    events.forEach(([e, f]) => video.addEventListener(e, f));
    size();
    state();
    if (video.readyState >= 2) setSeen(true);
    return () => events.forEach(([e, f]) => video.removeEventListener(e, f));
  }, [video]);
  useEffect(() => { video.volume = h.canVolume ? h.volume / 100 : 1; }, [video, h.canVolume, h.volume]);
  // 退到后台、锁屏就停下，不转成只放声音，按键也还给歌；开着小窗的除外。
  const [away, setAway] = useState(false);
  useEffect(() => {
    const look = () => setAway(document.hidden && !floating(video));
    const f = () => { if (document.hidden && !floating(video)) video.pause(); look(); };
    const floats = ['enterpictureinpicture', 'leavepictureinpicture', 'webkitpresentationmodechanged'];
    document.addEventListener('visibilitychange', f);
    for (const e of floats) video.addEventListener(e, look);
    return () => { document.removeEventListener('visibilitychange', f); for (const e of floats) video.removeEventListener(e, look); };
  }, [video]);
  useKeys(song, video, playing, phase === 'on' && !closing && !away);
  // 睡眠定时到了：MV 一起停，关掉以后歌也不再响。
  const until = useSleepUntil(), wasUntil = useRef(until);
  useEffect(() => {
    if (wasUntil.current && !until && Date.now() >= wasUntil.current) { video.pause(); s.leave?.drop(); }
    wasUntil.current = until;
  }, [until]); // eslint-disable-line react-hooks/exhaustive-deps
  // 歌在本机响了，或那台设备又放起来了：声音只留一边。
  const back = phase === 'blocked' || phase === 'failed' && !!s.leave?.over; // 没放出来，歌已经接回去了
  useEffect(() => { if (h.on && !back) close('away'); }, [h.on, back]);
  const farNow = s.leave && !s.leave.over && s.leave.far ? s.leave.far.state() : null, farHeld = useRef(false);
  useEffect(() => {
    const settled = phase === 'on' || phase === 'failed'; // 断流以后那边也可能又放起来
    if (!settled) farHeld.current = false; // 停稳以前报来的不算
    else if (farNow === 'held') farHeld.current = true;
    if ((on || settled) && farNow === 'other' || settled && farHeld.current && farNow === 'playing') close('away'); // 还在等的时候换了歌也让开
  }, [farNow, phase]);
  useEffect(() => {
    const f = (e: PopStateEvent) => {
      if (popping) return;
      if (!pushed) { close(); return; }
      pushed = false; // 按了返回：先竖回来
      e.stopImmediatePropagation();
      setLay('');
      setLain(false);
    };
    addEventListener('popstate', f, true);
    return () => { removeEventListener('popstate', f, true); popTurn(); };
  }, []);
  useEffect(() => {
    const f = () => { const on = filling(); setFull(on); if (!on) { setLay(''); setLain(false); popTurn(); } out.current = performance.now(); };
    for (const e of ['fullscreenchange', 'webkitfullscreenchange']) document.addEventListener(e, f);
    return () => { for (const e of ['fullscreenchange', 'webkitfullscreenchange']) document.removeEventListener(e, f); };
  }, []);

  // 手机真的横过来了，就不用页面自己转了。
  useEffect(() => { if (!portrait && lay && !full) { setLay(''); setLain(false); popTurn(); } }, [portrait, lay, full]);
  useLayoutEffect(() => {
    if (!turned) return;
    document.documentElement.dataset.turned = '';
    return () => { delete document.documentElement.dataset.turned; };
  }, [turned]);

  // 三秒不动，按钮淡出；手指、鼠标或键盘一动就回来。开着抽屉时不计时，关上后再重新计。
  const [reading, setReading] = useState<{ at?: number } | null>(null);
  const covered = more || !!reading || !!picking;
  const coverNow = useRef(covered);
  coverNow.current = covered;
  const rest = useRef<ReturnType<typeof setTimeout>>(undefined);
  const wake = useCallback(() => {
    setIdle(false);
    clearTimeout(rest.current);
    if (!coverNow.current) rest.current = setTimeout(() => { if (!held.current && !coverNow.current) setIdle(true); }, 3000);
  }, []);
  useLayoutEffect(() => { wake(); return () => clearTimeout(rest.current); }, [wake, playing, covered, wide]);
  const hidden = idle && playing && seen && !covered && !closing;
  const talkSong = useMemo(() => ({ title: song.title, artist: singer(song.artist) ?? '' }), [song.title, song.artist]);
  const talkState = useTalkState(talkSong), talk = talkState.page, bubbles = useBubbles();

  const toggle = () => { if (phase !== 'on') return; s.leave?.want(video.paused); if (video.paused) void video.play().catch(() => {}); else video.pause(); };
  const jump = (by: number) => { if (on && total) { video.currentTime = Math.max(0, Math.min(total, video.currentTime + by)); setT((x) => ({ ...x, at: video.currentTime })); } };
  const seek = (to: number) => { video.currentTime = to; setT((x) => ({ ...x, at: to })); setAim(null); };
  const shown = ratio || (item?.width && item.height ? item.width / item.height : 16 / 9);
  const canAutoCrop = autoCropMV(shown, viewW / Math.max(1, viewH));
  const cropped = phoneWide && (fitOver !== null ? fitOver === 'cover' : canAutoCrop && fit === 'cover');
  const toggleFit = () => {
    const next: FitPref = cropped ? 'contain' : 'cover';
    if (canAutoCrop) { setFitPref(next); setFitOver(null); } else setFitOver(next);
  };
  const fillable = document.fullscreenEnabled || !!(document as OldDocument).webkitFullscreenEnabled;
  const landscape = async () => { try { await (screen.orientation as unknown as { lock: (o: string) => Promise<void> }).lock('landscape'); return true; } catch { return false; } };
  const enter = async () => { const el = root.current as OldBox; if (el.requestFullscreen) await el.requestFullscreen(); else el.webkitRequestFullscreen?.(); };
  const fill = () => {
    if (filling()) { unfill(); return; }
    enter().then(() => { if (touch.current && shown > 1) void landscape(); }, () => {});
  };
  /** 竖着拿手机时一点就横过来：能锁方向的锁方向，锁不了就把页面转 90 度；竖拍的 MV 不转，只铺满。 */
  const lie = async () => {
    const how = shown > 1 ? 'turn' : 'spread';
    setLain(shown > 1);
    if (fillable) {
      try {
        await enter();
        if (how === 'turn' && !await landscape() && filling()) setLay('turn');
        return;
      } catch { /* 不许全屏，就在页面里铺满 */ }
    }
    pushTurn();
    setLay(how);
  };
  const stand = () => { if (filling()) unfill(); else { setLay(''); setLain(false); popTurn(); } };
  const big = full || !!lay;
  // 浏览器会在视频上叠自己的小窗按钮；我们有自己的，就不让它再出来，真要进小窗时才放开。
  const canFloat = useRef(false);
  canFloat.current ||= document.pictureInPictureEnabled || !!(video as OldVideo).webkitSupportsPresentationMode?.('picture-in-picture');
  const floatCapable = canFloat.current;
  // iPhone、iPad 从主屏幕打开时标志说能小窗，真去请求却放不出来：不显示按钮，浏览器自带的小窗按钮照旧挡住。
  const [refused, setRefused] = useState(false);
  const ours = floatCapable && (navigator as Navigator & { standalone?: boolean }).standalone !== true && !refused;
  useEffect(() => {
    if (!floatCapable) return;
    const guard = () => { if (!floating(video)) video.disablePictureInPicture = true; };
    guard();
    for (const e of ['leavepictureinpicture', 'webkitpresentationmodechanged']) video.addEventListener(e, guard);
    return () => { for (const e of ['leavepictureinpicture', 'webkitpresentationmodechanged']) video.removeEventListener(e, guard); };
  }, [video, floatCapable]);
  const float = () => {
    const v = video as OldVideo, on = floating(v);
    if (!on) v.disablePictureInPicture = false;
    const failed = (e: unknown) => {
      if (!floating(v)) v.disablePictureInPicture = true;
      if (!on && (e as DOMException | undefined)?.name === 'NotSupportedError') setRefused(true);
    };
    if (document.pictureInPictureEnabled) void (on ? document.exitPictureInPicture() : v.requestPictureInPicture()).catch(failed);
    else try { v.webkitSetPresentationMode?.(on ? 'inline' : 'picture-in-picture'); } catch (e) { failed(e); }
  };
  const key = (e: React.KeyboardEvent | KeyboardEvent) => {
    wake();
    if (e.defaultPrevented || e.target instanceof Node && e.target !== document.body && !box.current!.contains(e.target) || e.ctrlKey || e.metaKey || e.altKey) return; // 进度条已经办了，或是上面盖着的对话框自己管
    const el = e.target as HTMLElement;
    if (e.key === ' ' && !(el instanceof HTMLButtonElement && el !== main.current)) { e.preventDefault(); if (!e.repeat) toggle(); }
    else if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && !el.closest('.mv-vol')) { e.preventDefault(); jump(e.key === 'ArrowLeft' ? -5 : 5); }
    else if (e.key.toLowerCase() === 'f' && fillable && on) { e.preventDefault(); fill(); }
  };
  // 点开的热评先收起来：点别处、按 Esc 都只管这一件事。飘走的那条带走了焦点时，按键还归播放键。
  const letGo = useRef(false), keyNow = useRef(key);
  keyNow.current = key;
  useEffect(() => {
    const lit = () => root.current?.querySelector('.bub.lit');
    const down = (e: PointerEvent) => { const b = lit(); letGo.current = !!b && !b.contains(e.target as Node); };
    const press = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && lit()) { e.preventDefault(); return; }
      if (e.target === document.body && !document.querySelector('dialog.sheet[open]')) { main.current?.focus({ preventScroll: true }); keyNow.current(e); }
    };
    addEventListener('pointerdown', down, true);
    addEventListener('keydown', press, true);
    return () => { removeEventListener('pointerdown', down, true); removeEventListener('keydown', press, true); };
  }, []);

  // 手指在画面上：单击显示或收起按钮，双击左右半边退进 10 秒，横划调进度。
  const inner = useRef<HTMLDivElement>(null);
  /** 手指在画面里的位置；页面转过来以后，屏幕的竖就是画面的横。 */
  const spot = (e: { clientX: number; clientY: number }) => {
    const b = inner.current!.getBoundingClientRect();
    return turned ? { x: e.clientY - b.top, y: b.right - e.clientX, w: b.height } : { x: e.clientX - b.left, y: e.clientY - b.top, w: b.width };
  };
  const swipe = useRef<{ id: number; x: number; y: number; from: number; on: boolean } | null>(null), swiped = useRef(false);
  const single = useRef<ReturnType<typeof setTimeout>>(undefined), lastTap = useRef({ at: 0, dir: 0 });
  const [hop, setHop] = useState<{ dir: number; n: number; key: number } | null>(null);
  useEffect(() => () => clearTimeout(single.current), []);
  useEffect(() => { if (!hop) return; const t = setTimeout(() => setHop(null), 750); return () => clearTimeout(t); }, [hop]);
  const down = (e: React.PointerEvent) => {
    swiped.current = false;
    if (e.pointerType === 'mouse' || !e.isPrimary || !on || !total || (e.target as Element).closest('button')) { swipe.current = null; return; }
    const p = spot(e);
    swipe.current = { id: e.pointerId, x: p.x, y: p.y, from: video.currentTime, on: false };
  };
  /** 从左划到右是两分钟，短的 MV 就是整首。 */
  const to = (e: React.PointerEvent, g: { x: number; from: number }) => { const p = spot(e); return Math.max(0, Math.min(total, g.from + (p.x - g.x) / p.w * Math.min(total, 120))); };
  const move = (e: React.PointerEvent) => {
    const g = swipe.current;
    if (g?.id !== e.pointerId) return;
    if (!g.on) {
      const p = spot(e), dx = Math.abs(p.x - g.x), dy = Math.abs(p.y - g.y);
      if (dy > 14 && dy > dx) { swipe.current = null; return; }
      if (dx < 14) return;
      g.on = swiped.current = held.current = true;
      e.currentTarget.setPointerCapture(e.pointerId);
      wake();
    }
    setAim(to(e, g));
  };
  const up = (e: React.PointerEvent) => {
    const g = swipe.current;
    if (g?.id !== e.pointerId) return;
    swipe.current = null;
    if (!g.on) return;
    held.current = false;
    if (e.type === 'pointerup') seek(to(e, g)); else setAim(null);
    wake();
  };
  const tap = (e: React.MouseEvent) => {
    if (letGo.current || swiped.current) return;
    if (!touch.current) { toggle(); return; }
    clearTimeout(single.current);
    const gap = 300, p = spot(e), dir = p.x < p.w / 2 ? -1 : 1, was = lastTap.current, at = performance.now();
    lastTap.current = { at, dir };
    if (on && total && at - was.at < gap && was.dir === dir) {
      jump(dir * 10);
      setHop((h) => ({ dir, n: h?.dir === dir ? h.n + 10 : 10, key: at }));
      return;
    }
    single.current = setTimeout(() => { if (idle) wake(); else { clearTimeout(rest.current); setIdle(true); } }, gap);
  };
  // Esc 先退全屏。有的浏览器退全屏的同时也会把这一下告诉页面，紧跟着的不算。
  const escape = () => { if (big) stand(); else if (performance.now() - out.current > 400) close(); };
  // 按住进度条或音量时不淡出。
  const hold = () => {
    held.current = true;
    wake();
    const free = () => { held.current = false; wake(); for (const e of ['pointerup', 'pointercancel']) removeEventListener(e, free); };
    for (const e of ['pointerup', 'pointercancel']) addEventListener(e, free);
  };
  const muted = useRef(60);
  const hush = () => { if (h.volume) { muted.current = h.volume; here.volume(0); } else here.volume(muted.current); };

  const read = useCallback(() => video.currentTime * 1000, [video]);
  const loading = on && (waiting && !video.paused || phase === 'hushing');
  const now: Sounding = { phase: playing ? 'playing' : 'paused', at: t.at * 1000, since: 0, read };
  const change = s.items.length > 1 ? () => setMore(true) : canSettings ? () => openPicker(song) : null;
  const swap = s.items.length > 1 ? '换一个' : '更换 MV';
  const act = (label: string, icon: ReactNode, f: () => void, cls = '', text = label) => <button type="button" className={`foot-btn ${cls}`.trim()} aria-label={label} title={label} onClick={f}>{icon}<span className="mv-lab" aria-hidden="true">{text}</span></button>;
  const ten = (label: string, d: string, by: number) => <button type="button" className="ctl mv-ten" aria-label={label} title={label} onClick={() => jump(by)}>{draw(d)}<small aria-hidden="true">10</small></button>;
  const grow = lain && big ? '退出横屏' : big ? '退出全屏' : portrait && finger.matches && shown > 1 ? '横屏' : '全屏';
  const canGrow = fillable || big || (portrait && finger.matches);
  const toggleGrow = () => { if (big) stand(); else if (!wide && finger.matches) void lie(); else fill(); };
  const note = { opening: '', on: '', hushing: `正在请${s.leave?.far?.name ?? '音箱'}停下…`, held: s.why, blocked: s.why, failed: s.why }[phase];
  const excuse = !on && <div className="mv-said" role="alert">
    <b>{phase === 'blocked' ? '这里放不了这个 MV' : phase === 'held' ? 'MV 还没开始放' : 'MV 停下了'}</b>
    <p>{note}{back && (h.on ? '歌接着放，不受影响。' : '')}</p>
    <div>{phase !== 'blocked' && <button ref={first} type="button" className="btn btn-primary" onClick={retry}>重试</button>}
      <button ref={phase === 'blocked' ? first : undefined} type="button" className={`btn${phase === 'blocked' ? ' btn-primary' : ''}`} onClick={() => close()}>回到歌曲</button></div>
  </div>;
  const floats = !!talk && bubbles && on && seen && !closing, stopped = !playing || covered;
  const hasActs = !!(on || change);
  const cls = ['mv', wide ? 'mv-wide' : 'mv-tall', cropped && 'mv-crop', full && 'mv-full', turned && 'mv-turned', hidden && 'mv-idle', closing && 'mv-closing', aim !== null && 'mv-aim', talk && bubbles && on && 'mv-talks'].filter(Boolean).join(' ');
  return createPortal(
    <dialog ref={box} className="mv-box" aria-label={`《${song.title}》的 MV`} onCancel={(e) => { if (e.target !== box.current) return; e.preventDefault(); escape(); }} onClose={(e) => { if (e.target === box.current) close(); }} onKeyDown={key}>
      <div ref={root} className={cls} style={{ '--ratio': shown } as CSSProperties} data-phase={phase} data-seen={seen && landed && on || undefined}
        onPointerMove={(e) => { if (e.pointerType === 'mouse') wake(); }} onPointerDownCapture={(e) => { touch.current = e.pointerType !== 'mouse'; if (!touch.current || (e.target as Element).closest('.mv-top, .mv-deck')) wake(); }}>
        <div ref={inner} className="mv-in">
          <div className="mv-back" aria-hidden="true"><Cover cover={song.cover} title={song.title} artist={song.artist} eager /><Glow video={video} /></div>
          <div className="mv-stage" onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up} onClick={(e) => { if (!(e.target as Element).closest('button, .mv-said')) tap(e); }}
            onDoubleClick={(e) => { if (!touch.current && !letGo.current && fillable && on && !(e.target as Element).closest('button')) fill(); }}>
            <div className="mv-frame">
              {!wide && <><Glow video={video} sky /><Glow video={video} water /></>}
              <div ref={cover} className="mv-cover"><Cover cover={song.cover} title={song.title} artist={song.artist} size={600} eager /></div>
              <div ref={slot} className="mv-video" />
            </div>
            {on && (loading || !seen && playing) && <span className="mv-wait" role="status" aria-label={note || '正在加载 MV'}><span className="spinner" />{note}</span>}
            {phase === 'on' && !playing && !waiting && !closing && aim === null && <button type="button" className="mv-play glass" tabIndex={-1} aria-hidden="true" onClick={toggle}>{icons.play}</button>}
            {hop && <span key={hop.key} className={`mv-hop ${hop.dir < 0 ? 'mv-hop-back' : ''}`} role="status"><i aria-hidden="true" /><b className="num">{hop.dir < 0 ? '后退' : '前进'} {hop.n} 秒</b></span>}
            {aim !== null && <span className="mv-to num" aria-hidden="true"><b>{length(aim * 1000) || '0:00'}</b> / {length(total * 1000)}</span>}
            {wide && excuse}
          </div>
          {wide && floats && <Drift page={talk} paused={stopped} onOpen={(id) => setReading({ at: id })} />}
          <header className={wide ? 'mv-top' : 'mv-top topbar'}>{!wide && <span className="brand" aria-hidden="true"><Brand /></span>}<button type="button" className="mv-x" aria-label="关闭 MV" title="关闭 MV" onClick={() => close()}>{draw('M6.5 6.5l11 11M17.5 6.5l-11 11', 20)}<svg className="mv-x-down" viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M5.5 9l6.5 6.5L18.5 9" /></svg></button></header>
          <footer className="mv-deck" onPointerDownCapture={hold}>
            <div className="mv-name"><Cover cover={song.cover} title={song.title} artist={song.artist} eager /><span><h2>{song.title}</h2><p>{[singer(song.artist), ['MV', item && sharpness(item.width, item.height)].filter(Boolean).join(' ')].filter(Boolean).join(' · ')}</p></span></div>
            <div className="mv-talk">{!wide && floats && <Bubbles page={talk} apart paused={stopped} onOpen={(id) => setReading({ at: id })} />}</div>
            {!wide && excuse}
            {on && <>
              <div className="mv-seek"><Progress label="MV 进度" now={now} total={total * 1000} seek={(ms) => seek(ms / 1000)} aim={aim === null ? null : aim * 1000} buffered={t.loaded} waiting={loading} turned={turned} /></div>
              <div className="ctl-play mv-main" role="group" aria-label="播放控制">
                {ten('后退 10 秒', 'M4.4 4.8v3.9h3.9M4.8 8.7A8.3 8.3 0 1 1 3.7 13', -10)}
                <button ref={main} type="button" className="ctl ctl-main" aria-label={playing ? '暂停' : '播放'} title={playing ? '暂停' : '播放'} onClick={toggle}>{playing ? icons.pause : icons.play}</button>
                {ten('前进 10 秒', 'M19.6 4.8v3.9h-3.9M19.2 8.7A8.3 8.3 0 1 0 20.3 13', 10)}
              </div>
            </>}
            {hasActs && <div className={`mv-acts${wide ? '' : ' glass'}`}>
              {on && wide && h.canVolume && <div className="ctl-vol mv-vol"><button type="button" className="foot-btn" aria-label={h.volume ? '静音' : '打开声音'} title={h.volume ? '静音' : '打开声音'} onClick={hush}>{h.volume ? icons.volume : icons.mute}</button><input type="range" min={0} max={100} value={h.volume} style={{ '--v': `${h.volume}%` } as CSSProperties} aria-label="音量" onChange={(e) => here.volume(Number(e.target.value))} /></div>}
              {on && <TalkButton what={wide ? '热评弹幕' : undefined} status={talkState.status} off={talkState.off} onEmpty={hint} onRetry={talkState.retry}><span className="mv-lab" aria-hidden="true">{talkState.status === 'empty' ? (talkState.off ? '已关闭' : '无热评') : '热评'}</span></TalkButton>}
              {change && act(swap, draw(swapSign), change)}
              {on && ours && act('小窗播放', draw('M4 5.5h16v13H4zM12 12h5.5v4H12z'), float, '', '小窗')}
              {on && phoneWide && <button type="button" className="foot-btn mv-fit" aria-label={cropped ? '完整画面' : '铺满画面'} title={cropped ? '完整画面' : '铺满画面'} onClick={toggleFit}>{draw(cropped ? fitSign : cropSign)}<span className="mv-lab" aria-hidden="true">{cropped ? '完整' : '铺满'}</span></button>}
              {on && canGrow && act(grow, draw(lain && big ? standSign : big ? shrinkSign : grow === '横屏' ? turnSign : fillSign), toggleGrow)}
            </div>}
          </footer>
          {tip && <span className="mv-tip" role="status">{tip}</span>}
        </div>
      </div>
      {reading && talk && <TalkSheet song={talkSong} page={talk} start={reading.at} onClose={() => setReading(null)} />}
      {more && <Sheet title="换一个 MV" className="mv-pick" onClose={() => setMore(false)}>
        <div className="picks">{s.items.map((v) => {
          const bad = verdict(v, canOf(video)).fit === 'no';
          return <button key={v.id} type="button" disabled={bad} aria-pressed={v.id === item?.id} onClick={() => { setMore(false); if (v.id !== item?.id) play(v); }}><i>{draw(film)}</i><span><b title={v.name}>{v.name}</b><small>{[facts(v), bad && '这个浏览器放不了'].filter(Boolean).join(' · ')}</small></span></button>;
        })}
          {canSettings && <button type="button" onClick={() => { setMore(false); openPicker(song); }}><i>{draw(swapSign)}</i><span><b>指定或取消</b><small>改过以后，大家看到的都是新的</small></span></button>}
        </div>
      </Sheet>}
    </dialog>, document.body);
}

/** 停一台设备上的歌、再接着放。只管选中的那台，而且它放的就是这首。 */
function farFrom(track: number, target: string, devices: Device[], flows: () => Flow[]): Far | null {
  const tv = activeTV(target);
  if (tv) {
    const p = tv.playback, busy = (x: string) => x === 'playing' || x === 'buffering';
    if (p.current.id !== track || !busy(p.phase)) return null;
    const send = (action: 'play' | 'pause' | 'next') => { const q = activeTV(target)?.playback ?? p; return commandTV(tv.id, { action, revision: q.revision, entry: q.entry }); };
    return { name: tv.name, stop: () => send('pause'), resume: () => send('play'), next: async () => { if ((activeTV(target)?.playback ?? p).count > 1) await send('next'); }, state: () => {
      const q = activeTV(target)?.playback;
      return !q || q.phase === 'idle' || q.phase === 'ended' || q.phase === 'error' ? 'gone' : q.entry !== p.entry ? 'other' : busy(q.phase) ? 'playing' : 'held';
    } };
  }
  const d = tvID(target) || target === HERE ? undefined : connected(devices).find((x) => x.device_id === target);
  const f = d && onDeck(flows(), target), run = f?.run?.id;
  if (!d || !f || !run || songOf(f)?.track_id !== track || f.player?.phase === 'paused') return null;
  return { name: deviceTitle(d), stop: () => api.speakerHandoffPause(target, run), resume: () => api.press(target, 'play'), next: () => api.press(target, 'next').catch((e) => { if ((e as ApiError).code !== 'no_song') throw e; }), state: () => {
    const x = onDeck(flows(), target);
    return !x ? 'gone' : x.run?.id !== run ? 'other' : x.player?.phase === 'playing' ? 'playing' : x.player?.phase === 'paused' ? 'held' : 'busy';
  } };
}

/** 整个页面只放一个：清单、播放页、改配对话框和它们要说的话都在这里。 */
export function MVHost({ devices }: { devices: Device[] }) {
  const s = useSyncExternalStore(watch, () => show), pick = useSyncExternalStore(watch, () => picking);
  const { canSettings } = useSession();
  const { flows } = useLive(), [target] = useTarget(devices);
  const latest = useRef({ flows, target, devices });
  latest.current = { flows, target, devices };
  const [toast, say] = useToast();
  useEffect(() => {
    farOf = (track) => farFrom(track, latest.current.target, latest.current.devices, () => latest.current.flows);
    tell = (text) => say({ tone: 'bad', text });
    return () => { show?.leave?.drop(); leaving?.recall(); leaving = null; gone(); picking = null; farOf = () => null; tell = () => {}; forgetMVs(); };
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => {
    isAdmin = canSettings;
    let last = 0;
    const ask = () => { if (document.hidden || Date.now() - last < 30_000) return; last = Date.now(); void refreshMVs(canSettings); };
    const onVis = () => { folderWatch.visible(!document.hidden); ask(); };
    ask();
    const timer = setInterval(ask, 5 * 60_000);
    document.addEventListener('visibilitychange', onVis);
    window.addEventListener('online', ask);
    return () => { clearInterval(timer); document.removeEventListener('visibilitychange', onVis); window.removeEventListener('online', ask); };
  }, [canSettings]);
  return <>
    {s && <Screen key={`screen-${s.song.id}`} s={s} />}
    {pick && <Picker key={`picker-${pick.id}`} song={pick} onDone={(items, text) => {
      openPicker(null);
      if (!items) return;
      infos.set(pick.id, items);
      void refreshMVs(canSettings);
      if (show?.song.id !== pick.id) { say({ tone: 'ok', text: text! }); return; }
      const next = choose(items, canOf(show.video));
      if (next) { if (next.id !== show.item?.id || show.phase !== 'on') play(next, items); else patch(show, { items }); }
      else if (items.length) { patch(show, { items, item: null }); block(show, whyNot(items[0], canOf(show.video))); }
      else { close(); say({ tone: 'ok', text: text! }); }
    }} />}
    {toast}
  </>;
}
