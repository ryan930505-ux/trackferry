import { useSyncExternalStore } from 'react';
import { api, type Collection, type HereListed, type OnlineSong, type PlayMode, type PlaylistProgress, type QueueScope, type RelayFrom, type Track } from './api';
import { singer } from './copy';
import { lookAt } from './ear';
import { bindIdentityScope } from './experience';
import { addHistory, forgetOldList, readPlayer, saveHistory, type HistoryItem, type OldList, type Source } from './local-player/storage';
import type { Session } from './api';
import { art as drawnArt, coverURL, findCoverURL } from './stage/art';
import { serverNow, type Sounding } from './live';
import { songID, type Entry, type Turn } from './playlist';
import { PlaySession, wire, type Known, type Make, type Saved } from './playSession';
import { hasSeekableRange, mediaRanges, sameRanges, seekPoint, withinReach, type MediaRange } from './media-clock';
import { EQ_BANDS, eqPreamp, eqPreset, eqWidth, type EQName } from './eq';

// Songs played by the browser itself, on the phone or computer that shows this page.

export interface HereSong extends Entry { title: string; artist: string; album?: string; album_id?: string; cover?: string; duration_ms: number; track_id?: number; online?: string; source?: OnlineSong['source']; origin?: string }
export type New = Omit<HereSong, 'index'>;
/** songs 是手里的一段，i 是正在放的在这一段里第几个；整份共 count 首，在服务端的播放会话里。 */
export interface Here extends Omit<QueueScope, 'drift'> { songs: HereSong[]; i: number; count: number; /** 「接下来」还有没取来的 */ more: boolean; list: string; mode: PlayMode; on: boolean; waiting: boolean; at: number; since: number; total: number; seeking: number | null; seekable: MediaRange[]; unseekable: boolean; buffered: MediaRange[]; volume: number; canVolume: boolean; canEQ: boolean; eq: EQName; kbps: number; /** 按线路分别保存的网页播放码率 */ homeKbps: number; awayKbps: number; route: 'home' | 'away'; hasBothRoutes: boolean; /** what a smaller copy is made as (#55) */ codec: HereCodec; said: { text: string; n: number; /** 能放回的那张 */ back?: string } | null }

const coarse = matchMedia('(pointer: coarse)').matches;
export const hereName = '本机';
export const handheld = coarse;

const KEY = 'trackferry.play';
const LIST_KEY = `${KEY}.list`;
const TAB_KEY = `${KEY}.tab`;
const OLD_KEY = 'trackferry.here';
let owner = '';
/** 正在用的列表。整份在服务端，这里只有眼前一段。 */
let line: PlaySession | undefined;
let s: Here = { songs: [], i: 0, count: 0, more: false, list: '', mode: 'loop', on: false, waiting: false, at: 0, since: 0, total: 0, seeking: null, seekable: [], unseekable: false, buffered: [], volume: 100, canVolume: false, canEQ: false, eq: 'flat', kbps: 0, homeKbps: 0, awayKbps: 320, route: 'home', hasBothRoutes: false, codec: 'mp3', said: null };

/** 存下的样子：每个标签页各用各的，另留最近放过的那份给新开的页面。 */
interface Kept { owner: string; revision: string; at: number; volume: number; session_ms?: number; source?: Source; line: Omit<Saved, 'songs'> }
function readKeptFrom(box: Storage): (Omit<Kept, 'line'> & { line: Saved }) | null {
  try {
    const k = JSON.parse(box.getItem(KEY) ?? 'null') as Kept | null;
    const list = k?.owner === owner && JSON.parse(box.getItem(LIST_KEY) ?? 'null');
    if (k && list?.revision === k.revision && list.songs?.[k.line.i]) return { ...k, line: { ...k.line, make: list.make ?? k.line.make, songs: list.songs } };
  } catch { /* 读不了就当没有 */ }
  return null;
}
function readKept(): { kept: Omit<Kept, 'line'> & { line: Saved }; shared: boolean } | null {
  const own = readKeptFrom(sessionStorage);
  if (own) return { kept: own, shared: false };
  const other = readKeptFrom(localStorage);
  if (other) return { kept: other, shared: true };
  return null;
}
/** 同一份旧列表永远算出同一个创建键，避免断网或丢回包重复迁移时在服务端建两份。 */
function migrateKey(scope: 'h' | 'l', old: OldList): string {
  const text = `${scope}|${owner}|${old.revision ?? ''}|${old.mode}|${old.i}|${old.list}|${old.songs.map(songID).join(',')}`;
  let a = 0x811c9dc5, b = 0x9e3779b1;
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    a = Math.imul(a ^ c, 0x01000193);
    b = Math.imul(b ^ c, 0x85ebca6b);
  }
  return `migrate:${scope}:${(a >>> 0).toString(16).padStart(8, '0')}${(b >>> 0).toString(16).padStart(8, '0')}`;
}
/** 1.31 以前存在浏览器里的列表。 */
function readOldList(): (OldList & { session_ms?: number }) | null {
  try {
    const k = JSON.parse(localStorage.getItem(OLD_KEY) ?? 'null');
    if (!k || typeof k.owner !== 'string' || k.owner !== owner) return null;
    const queue = k.revision && JSON.parse(localStorage.getItem(`${OLD_KEY}.queue`) ?? 'null');
    const songs = queue && queue.revision === k.revision ? queue.songs : k.songs;
    if (!Array.isArray(songs) || !songs[k.i]) return null;
    return { ...k, songs, list: k.list ?? '', drift: k.drift ?? songs.length < 2, mode: k.mode ?? 'loop', at: Number(k.at) || 0, volume: k.volume ?? 100 };
  } catch {
    return null;
  }
}

// 音质: 0 plays the file as it is; 320/192/128 ask the server for an MP3 that size, for a slow
// or far connection. Each browser keeps its own choice. Online songs are already small.
export const hereRates = [0, 320, 192, 128] as const;
const KBPS_KEY = 'trackferry.kbps';
const KBPS_HOME_KEY = 'trackferry.kbps.home';
const KBPS_AWAY_KEY = 'trackferry.kbps.away';
function readSavedRate(key: string): number | null {
  try {
    const raw = localStorage.getItem(key);
    if (raw === null) return null;
    const k = Number(raw);
    return (hereRates as readonly number[]).includes(k) ? k : null;
  } catch {
    return null;
  }
}
const savedHomeKbps = readSavedRate(KBPS_HOME_KEY);
const savedAwayKbps = readSavedRate(KBPS_AWAY_KEY);
const legacyKbps = savedHomeKbps === null && savedAwayKbps === null ? readSavedRate(KBPS_KEY) : null;
const initHomeKbps = savedHomeKbps ?? legacyKbps ?? 0;
const initAwayKbps = savedAwayKbps ?? legacyKbps ?? 320;
// 一次性初始化双线路独立键，避免改了一条线路后刷新覆盖另一条的默认值
if (savedHomeKbps === null || savedAwayKbps === null) {
  try {
    if (savedHomeKbps === null) localStorage.setItem(KBPS_HOME_KEY, String(initHomeKbps));
    if (savedAwayKbps === null) localStorage.setItem(KBPS_AWAY_KEY, String(initAwayKbps));
  } catch { /* ignore */ }
}
s = { ...s, homeKbps: initHomeKbps, awayKbps: initAwayKbps, kbps: initHomeKbps };
export type HereCodec = 'mp3' | 'aac';
const CODEC_KEY = 'trackferry.codec';
try { if (localStorage.getItem(CODEC_KEY) === 'aac') s = { ...s, codec: 'aac' }; } catch { /* MP3 */ }

const subs = new Set<() => void>();
const set = (x: Partial<Here>) => { s = { ...s, ...x }; subs.forEach((f) => f()); };
const say = (text: string, back?: string) => set({ said: { text, n: (s.said?.n ?? 0) + 1, back } });
let listen = ''; // 纯听模式下是谁在听
let source: Source | undefined;
let sourceFallback = false; // 来源名暂为兜底文案，待会话返回真名后补齐
let recent: HistoryItem[] = [];
let sleepUntil = 0;
let sleepTimeout = 0;
let lastHistoryLoad = -1;
let autoAdvance = false;
let previousVersion: { song: HereSong; at: number; load: number } | undefined;
const playerUpdates = new Set<() => void>();
const changed = () => playerUpdates.forEach((notify) => notify());
const watchPlayer = (notify: () => void) => { playerUpdates.add(notify); return () => { playerUpdates.delete(notify); }; };
export const useRecent = () => useSyncExternalStore(watchPlayer, () => recent);
export const useSleepUntil = () => useSyncExternalStore(watchPlayer, () => sleepUntil);
export const useSource = () => useSyncExternalStore(watchPlayer, () => source);
export function playbackSource(next?: Source, fallback = false) {
  if (!listen) return;
  source = next;
  sourceFallback = !!next && fallback;
  changed();
  keep();
}
export function clearRecent() {
  recent = [];
  changed();
  if (listen) void saveHistory(listen, null).catch(() => {});
}
export function sleepAfter(minutes: number) {
  clearTimeout(sleepTimeout);
  sleepUntil = minutes ? Date.now() + minutes * 60_000 : 0;
  if (sleepUntil) sleepTimeout = window.setTimeout(checkSleep, minutes * 60_000);
  changed();
}
function checkSleep() {
  if (!sleepUntil || Date.now() < sleepUntil) return false;
  sleepAfter(0);
  stolen = null;
  if (s.on) here.toggle();
  return true;
}

let claiming = '';
const tab = `${Date.now()}-${Math.random()}`;
const bc = typeof BroadcastChannel === 'function' ? (() => { try { return new BroadcastChannel(KEY); } catch { return null; } })() : null;
bc?.addEventListener('message', (e) => {
  const m = e.data as { type?: string; id?: string; from?: string } | null;
  if (!m || m.from === tab || !m.id) return;
  if (m.type === 'who' && (line?.owns(m.id) || claiming === m.id && tab < (m.from ?? ''))) {
    bc.postMessage({ type: 'mine', id: m.id, from: tab });
  } else if (m.type === 'mine' && line?.id === m.id) {
    line.markShared();
  }
});
function claimSession(id: string): Promise<boolean> {
  if (!bc) return Promise.resolve(false);
  claiming = id;
  return new Promise((resolve) => {
    let done = false;
    const finish = (ok: boolean) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      bc.removeEventListener('message', onMsg);
      if (claiming === id) claiming = '';
      if (ok) bc.postMessage({ type: 'mine', id, from: tab });
      resolve(ok);
    };
    const onMsg = (e: MessageEvent) => {
      const m = e.data as { type?: string; id?: string; from?: string } | null;
      if (m && m.from !== tab && m.id === id && m.type === 'mine') finish(false);
    };
    bc.addEventListener('message', onMsg);
    bc.postMessage({ type: 'who', id, from: tab });
    const timer = setTimeout(() => finish(true), 40);
  });
}

const asked = <T,>(method: string, path: string, body?: unknown, last?: boolean) => api.playSession<T>(method, path, body, last);
function newLine(): PlaySession {
  const x: PlaySession = new PlaySession({
    ask: asked,
    position: () => ({ ms: where(), paused: !s.on }),
    changed: () => { if (x === line) show(); },
    play: () => { if (x === line) { newIntent(); start(x.i, 0, s.on); } },
    stop: () => { if (x === line) { newIntent(); if (x.songs.length) park(); else here.stop(); } },
    said: (text) => { if (x === line) say(text); },
    made: (id) => {
      if (x !== line || !x.migrating) return;
      // 旧列表只有在新会话确实建好、且新页能从 localStorage 读到它之后才删
      claim();
      keep();
      const stored = readKeptFrom(localStorage)?.line;
      if (stored?.id !== id || !stored.make) return;
      if (!listen) {
        try { localStorage.removeItem(OLD_KEY); localStorage.removeItem(`${OLD_KEY}.queue`); } catch { /* 下次再删 */ }
      } else {
        void forgetOldList(listen).catch(() => {});
      }
    },
    claimSession,
  });
  return x;
}
/** 页面照正在用的列表显示。 */
function show() {
  if (!line) return;
  if (listen && source && sourceFallback && line.list) {
    source = { ...source, name: line.list };
    sourceFallback = false;
    changed();
  }
  set({ songs: line.songs, i: line.i, count: line.count, more: line.hasMore, mode: line.mode, list: line.list, playlist_id: line.playlist_id });
  keep();
}
/** 换一张列表。原来那张留在服务端，能放回；同一个来源重新点的不留。 */
function use(x: PlaySession) {
  const old = line, same = old?.source;
  old?.leave();
  line = x;
  if (old && same && !/"type":"(random|songs)"/.test(same)) x.open().then(() => { if (x.source === same) old.leave(true); }, () => {});
  set({ session_ms: Date.now() });
}

export async function bindPlayer(session: Session | null) {
  const { previous, next, sameUser, reset } = bindIdentityScope(session);
  const currentOwner = session?.authenticated && session.user ? `${session.server_id ?? 'legacy'}:${session.user.id}` : '';
  const ownerChanged = owner !== currentOwner;
  if (sameUser && previous === next && !ownerChanged) return;
  const preserve = sameUser && !!hereSong(s) && !ownerChanged;
  if (hereSong(s)) keep();
  sleepAfter(0);
  recent = [];
  source = undefined;
  sourceFallback = false;
  previousVersion = undefined;
  if (reset || ownerChanged || (next && !preserve)) {
    newIntent();
    ++loadID;
    failingLoad = 0;
    clearTimeout(seekTimer);
    loaded = '';
    wanted = null;
    stolen = null;
    if (audio) { pause(audio); audio.removeAttribute('src'); audio.load(); }
    line?.close();
    line = undefined;
    set({ songs: [], i: 0, count: 0, at: 0, total: 0, on: false, waiting: false, seeking: null, buffered: [], seekable: [], unseekable: false,
      list: '', playlist_id: undefined, session_ms: undefined, said: null, mode: 'loop' });
    tell(null);
  }
  owner = currentOwner;
  listen = next;
  changed();
  if (!owner) return;
  if (preserve) keep();
  else {
    // 只恢复明确属于当前账号的，绝不自动恢复无归属或其他账号的旧数据
    const found = readKept();
    if (found) {
      const { kept, shared } = found;
      line = newLine().load(kept.line, shared);
      if (next) source = kept.source;
      rest(line, kept.at, { volume: kept.volume, session_ms: next ? Date.now() : kept.session_ms });
      if (!shared && line.id) bc?.postMessage({ type: 'who', id: line.id, from: tab });
      line.resume();
    }
  }
  const initial = intent;
  if (!next) {
    const old = !line && readOldList();
    if (old) bringOver(old, 'h');
    return;
  }
  try {
    const restored = await readPlayer(next);
    if (listen !== next) return;
    recent = restored.history;
    if (restored.old && !line && intent === initial) {
      source = restored.old.source;
      bringOver(restored.old, 'l');
    }
    changed();
  } catch { if (listen === next) say('本次听歌记录可能无法保存'); }
}
/** 旧版存在浏览器里的列表：照样停在原来的地方，用固定键在服务端建好并写入 localStorage 后才删旧的。 */
function bringOver(old: OldList & { session_ms?: number }, scope: 'h' | 'l') {
  const x = newLine().prepare(
    { source: { type: 'songs', songs: old.songs.map(wire), dealt: old.mode === 'shuffle' || undefined }, start: old.i, mode: old.mode, list: old.list, position_ms: Math.max(0, Math.round(old.at)), follow: old.drift || undefined },
    { songs: old.songs, i: old.i },
    false,
    migrateKey(scope, old),
  );
  x.playlist_id = old.playlist_id;
  line = x;
  rest(x, old.at, { volume: old.volume, session_ms: old.playlist_id ? old.session_ms ?? Date.now() : undefined });
  keep();
  void x.open();
}
/** 停在一张列表的某处，不出声。 */
function rest(x: PlaySession, at: number, more: Partial<Here> = {}) {
  set({ songs: x.songs, i: x.i, count: x.count, more: x.hasMore, list: x.list, mode: x.mode, playlist_id: x.playlist_id, at: Math.max(0, at), total: x.on?.duration_ms ?? 0,
    on: false, waiting: false, seeking: null, seekable: [], buffered: [], unseekable: false, ...more });
  tell(hereSong(s));
}
/** Only the play mode: a page that shows it need not redraw as the song goes on. */
export const useHereMode = () => useSyncExternalStore((f) => { subs.add(f); return () => { subs.delete(f); }; }, () => s.mode);
export const useHere = () => useSyncExternalStore((f) => { subs.add(f); return () => { subs.delete(f); }; }, () => s);
export const hereSong = (x: Here): HereSong | null => x.songs[x.i] ?? null;
/** The state as it is, outside React. */
export const hereNow = () => s;
export const hereSounding = (x: Here): Sounding | null => hereSong(x) && { phase: x.seeking !== null || x.waiting ? 'resuming' : !x.on ? 'paused' : 'playing', at: x.at, since: x.since, seek: !x.unseekable, read: where };

let lastServerSave = 0;
let lastReport = 0;
let finishedLoad = -1;
function savePlaylistPosition(finished = false, force = false) {
  const song = hereSong(s), now = Date.now();
  if (!s.playlist_id || !s.session_ms || !song || (!song.track_id && !song.online) || song.automatic || loaded !== song.key || s.seeking !== null || audio?.seeking || wanted !== null || s.waiting) return;
  if (!force && now - lastServerSave < 5000) return;
  if (!finished && finishedLoad === loadID) return;
  if (finished) finishedLoad = loadID;
  lastServerSave = now;
  const data: PlaylistProgress = { track_id:song.track_id, online:song.online, position_ms:Math.round(where()), finished, session_ms:s.session_ms, sampled_ms:now };
  void fetch(`/api/lists/${encodeURIComponent(s.playlist_id)}/progress`, {method:'PUT', headers:{'Content-Type':'application/json','X-Requested-With':'trackferry'}, keepalive:true, body:JSON.stringify(data)}).catch(() => {});
}

let mine = false; // 最近放歌的是不是这个标签页
let written: { songs: HereSong[]; make?: Make; from: number } | undefined;
const storedIn = new Set<Storage>(); // 只往成功存下这一段的地方更新进度
let revision = '';
/** 窗口和重建来源放在一起，进度变化只写小记录。 */
function keep() {
  if (!owner) return;
  try { if (localStorage.getItem(TAB_KEY) !== tab) mine = false; } catch { /* 只在这次有效 */ }
  const boxes = () => (mine ? [sessionStorage, localStorage] : [sessionStorage]);
  if (!line || !hereSong(s)) {
    written = undefined;
    try { for (const box of boxes()) { box.removeItem(KEY); box.removeItem(LIST_KEY); } } catch { /* 同上 */ }
    return;
  }
  const { songs, make, ...rest } = line.save();
  const from = line.i - rest.i; // 翻了很多页时 save 会切片，进度变化时仍是同一段
  const fresh = written?.songs !== line.songs || written.make !== make || written.from !== from;
  if (fresh) { revision = `${Date.now()}-${Math.random()}`; written = { songs: line.songs, make, from }; storedIn.clear(); }
  const state = JSON.stringify({ owner, revision, at: Math.round(where()), volume: s.volume, session_ms: s.session_ms, source, line: rest } satisfies Kept);
  let list: string | undefined;
  for (const box of boxes()) {
    try {
      if (fresh) {
        try { box.setItem(LIST_KEY, list ??= JSON.stringify({ revision, songs, make })); }
        catch (e) {
          if (!rest.id || make?.source.type !== 'songs') throw e;
          box.setItem(LIST_KEY, JSON.stringify({ revision, songs })); // 整份存不下，至少保住窗口和会话编号
        }
        storedIn.add(box);
      }
      if (storedIn.has(box)) box.setItem(KEY, state);
    } catch { /* 存不下：列表变化时再试 */ }
  }
}
/** 这个标签页在放歌了：新开的页面从它这里接着。 */
function claim() {
  // 别的页面放过歌，存着的就是它的列表：自己的要整份重写，不能只写位置
  try { if (localStorage.getItem(TAB_KEY) !== tab) { written = undefined; localStorage.setItem(TAB_KEY, tab); } } catch { /* 同上 */ }
  mine = true;
}

// iOS leaves the volume to the buttons of the phone. On any phone those buttons are the volume:
// a page cannot read them or follow them, and a second slider of its own would only fight them
// (the keys at full, the page at a third). The page's slider is for computers.
{ const a = new Audio(); a.volume = .5; const own = a.volume === .5; s = { ...s, canEQ: own, canVolume: own && !coarse }; }
/** The page's own level: on a phone always full, so the phone's buttons alone decide. */
const level = () => s.canVolume ? s.volume / 100 : 1;
/** Sets the level where it is heard: through the sound route once it exists (Chrome ignores the element's volume then). */
function applyLevel(a: HTMLAudioElement) {
  if (graph) { a.volume = 1; graph.level.gain.value = level(); } else a.volume = level();
}

// Sound presets (eq.ts). Only where the volume is the page's: iOS stops Web Audio in the pocket.
const EQ_KEY = 'trackferry.eq';
if (s.canEQ) { try { s = { ...s, eq: eqPreset(localStorage.getItem(EQ_KEY) ?? 'flat').name }; } catch { /* 原声 */ } }
let graph: { ctx: AudioContext; pre: GainNode; bands: BiquadFilterNode[]; a: GainNode[]; b: GainNode[]; level: GainNode } | null = null;

/** Routes the sound through the preset. The route stays once made; 原声 then sets it flat. */
function applyEQ(a: HTMLAudioElement) {
  const p = eqPreset(s.eq);
  if (!graph) {
    if (p.name === 'flat') return true;
    try {
      const ctx = new AudioContext();
      const src = ctx.createMediaElementSource(a);
      const pre = ctx.createGain();
      const bands = EQ_BANDS.map((f, i) => {
        const b = ctx.createBiquadFilter();
        b.type = i === 0 ? 'lowshelf' : i === EQ_BANDS.length - 1 ? 'highshelf' : 'peaking';
        b.frequency.value = f;
        b.Q.value = 1;
        return b;
      });
      const split = ctx.createChannelSplitter(2), merge = ctx.createChannelMerger(2);
      const ga = [ctx.createGain(), ctx.createGain()], gb = [ctx.createGain(), ctx.createGain()];
      src.connect(pre);
      bands.reduce<AudioNode>((from, b) => { from.connect(b); return b; }, pre).connect(split);
      // L' = a·L + b·R and R' = a·R + b·L
      split.connect(ga[0], 0); ga[0].connect(merge, 0, 0);
      split.connect(gb[0], 1); gb[0].connect(merge, 0, 0);
      split.connect(ga[1], 1); ga[1].connect(merge, 0, 1);
      split.connect(gb[1], 0); gb[1].connect(merge, 0, 1);
      const lvl = ctx.createGain();
      merge.connect(lvl).connect(ctx.destination);
      graph = { ctx, pre, bands, a: ga, b: gb, level: lvl };
      applyLevel(a);
      // Android suspends the route when the phone locks, iOS marks it interrupted: the element
      // would go on and nothing be heard. While the music should play, the route comes back.
      ctx.addEventListener('statechange', () => { if (s.on && ctx.state !== 'running' && ctx.state !== 'closed') void ctx.resume().catch(() => {}); });
    } catch {
      return false;
    }
  }
  const { a: wa, b: wb } = eqWidth(p.width);
  graph.pre.gain.value = 10 ** (eqPreamp(p) / 20);
  graph.bands.forEach((b, i) => { b.gain.value = p.gains[i] ?? 0; });
  graph.a.forEach((g) => { g.gain.value = wa; });
  graph.b.forEach((g) => { g.gain.value = wb; });
  if (graph.ctx.state !== 'running') void graph.ctx.resume().catch(() => {});
  return true;
}

let audio: HTMLAudioElement | null = null;
// A pause this page asked for. Any other pause came from the system or the browser.
let pausing = false;
// When the page last went out of sight: going home or locking the phone.
let hiddenAt = -Infinity;
let revived = 0; // times in a row music came back after the system stopped it
// The system stopped the music as the page left and it could not be started again there.
let stolen: { intent: number; load: number } | null = null;
const pause = (a: HTMLAudioElement) => { if (!a.paused) { pausing = true; a.pause(); } };
let loaded = ''; // the song the element has
let wanted: { ms: number; reason: 'resume' | 'seek' } | null = null;
let missed = 0; // songs in a row that could not be played
let intent = 0;
let pendingList = 0;
let loadID = 0;
let failingLoad = 0;
let seekTimer: ReturnType<typeof setTimeout> | undefined;
let lastSaved = 0;
let lastMediaTime = 0;
let cancelReceive: (() => void) | undefined;

// WebKit goes by bytes to a point of a FLAC and ends up half a minute off; it gets an index.
const webkit = 'GestureEvent' in window;
const url = (x: HereSong) => `/api/here/audio?${x.online ? new URLSearchParams({ online: x.online, title: x.title, artist: x.artist }).toString() : `track=${x.track_id}${s.kbps ? `&kbps=${s.kbps}${s.codec === 'aac' ? '&codec=aac' : ''}` : webkit ? '&index=1' : ''}`}`;
let warm = ''; // the next song, made ready on the server
/** Has the next song made ready while this one ends. */
function ahead() {
  // A smaller copy is made on the first ask: that is done for the next song while this one plays.
  if (!(webkit || s.kbps) || !s.total || s.total - where() > (s.kbps ? 90_000 : 40_000) || s.mode === 'one') return;
  const t = line?.next(false), x = typeof t === 'object' ? s.songs[t.to] : undefined;
  if (!x || x.online || warm === `${x.key}@${s.kbps}${s.codec}`) return;
  warm = `${x.key}@${s.kbps}${s.codec}`;
  fetch(url(x), { headers: { Range: 'bytes=0-1' }, credentials: 'same-origin' }).then((r) => r.body?.cancel()).catch(() => {});
}
const nativePosition = (a: HTMLAudioElement) => Number.isFinite(a.currentTime) ? a.currentTime * 1000 : s.at;
const where = () => audio && loaded && wanted === null && s.seeking === null && !audio.seeking ? nativePosition(audio) : s.at;
const mark = (x: Partial<Here> = {}) => { set({ at: where(), since: serverNow(), ...x }); position(); };

function syncRanges(a: HTMLAudioElement) {
  const seekable = mediaRanges(a.seekable), buffered = mediaRanges(a.buffered);
  const canSeek = hasSeekableRange(seekable);
  if (!sameRanges(s.seekable, seekable) || !sameRanges(s.buffered, buffered) || (canSeek && s.unseekable)) {
    set({ seekable, buffered, ...(canSeek ? { unseekable: false } : {}) });
  }
  if (wanted !== null && canSeek && reaches(a, wanted.ms, seekable)) beginSeek(a, wanted.ms, seekable);
}
/** 标的时长可能比实际长，超出的部分按实际的结尾算。 */
const reaches = (a: HTMLAudioElement, ms: number, ranges: MediaRange[]) => withinReach(ranges, Number.isFinite(a.duration) ? Math.min(ms, a.duration * 1000) : ms);

function beginSeek(a: HTMLAudioElement, ms: number, ranges = mediaRanges(a.seekable)) {
  const end = Number.isFinite(a.duration) && a.duration > 0 ? Math.max(0, a.duration * 1000 - 50) : ms;
  const point = seekPoint(ranges, Math.min(ms, end)), at = where(); // 等着跳的时候，where() 是原来的位置
  wanted = null;
  if (point === null) { set({ seeking: null }); say('这首歌暂时不能定位'); return; }
  clearTimeout(seekTimer);
  const nowAt = nativePosition(a);
  if (!a.seeking && Math.abs(point - nowAt) < 1) { lastMediaTime = nowAt; mark({ at: nowAt, seeking: null }); return; }
  set({ at, seeking: point });
  try {
    a.currentTime = point / 1000;
  } catch {
    mark({ at: nowAt, seeking: null });
    say('没能跳到那里，稍后再试');
    return;
  }
  const load = loadID;
  seekTimer = setTimeout(() => {
    if (load !== loadID || s.seeking === null) return;
    say('还没跳到那里，正在等音频');
  }, 5000);
}

function element() {
  if (audio) return audio;
  const a = audio = new Audio();
  a.preload = 'auto';
  a.setAttribute('playsinline', '');
  a.setAttribute('x-webkit-airplay', 'allow');
  // iOS lets music go on in the pocket for the playback kind of sound (Safari 17); with the
  // default it may stop it when the app leaves the screen. An element in the page is kept too.
  try { const session = (navigator as { audioSession?: { type: string } }).audioSession; if (session) session.type = 'playback'; } catch { /* older browsers */ }
  a.hidden = true;
  (document.body ?? document.documentElement).appendChild(a);
  applyLevel(a);
  a.addEventListener('play', () => {
    // A route that the browser stopped (another tab, a call) starts again with the music.
    if (graph && graph.ctx.state !== 'running') void graph.ctx.resume().catch(() => {});
    else if (!graph && s.eq !== 'flat' && !applyEQ(a)) set({ eq: 'flat' }); // a preset kept from before, made inside a tap
    if (loaded && !a.paused) mark({ on: true, waiting: true });
    stolen = null;
  });
  a.addEventListener('pause', () => {
    const asked = pausing;
    pausing = false;
    if (!loaded || !a.paused || a.ended || a.error) { keep(); return; }
    // Stopped by the system just as the page left the screen (home, lock): carry on. Later pauses
    // of its own, such as headphones taken out, are left alone.
    if (!asked && s.on && performance.now() - hiddenAt < 1500 && revived < 3) {
      revived++;
      const load = loadID, action = intent;
      if (graph && graph.ctx.state !== 'running') void graph.ctx.resume().catch(() => {});
      a.play().catch(() => {
        if (load !== loadID || action !== intent) return;
        stolen = { intent: action, load };
        mark({ on: false, waiting: false });
        report();
      });
      return;
    }
    mark({ on: false, waiting: false });
    report();
  });
  a.addEventListener('waiting', () => { if (loaded && !a.paused) mark({ waiting: true }); });
  a.addEventListener('playing', () => {
    if (!loaded || a.paused) return;
    if (checkSleep()) return;
    previousVersion = undefined;
    const current = hereSong(s);
    if (listen && current && current.key === loaded && lastHistoryLoad !== loadID) {
      lastHistoryLoad = loadID;
      recent = addHistory(recent, current, Date.now());
      void saveHistory(listen, current).catch(() => {});
      changed();
    }
    missed = 0;
    syncRanges(a);
    const canSeek = hasSeekableRange(mediaRanges(a.seekable));
    const missedSeek = wanted;
    if (missedSeek !== null) {
      wanted = null;
      clearTimeout(seekTimer);
      if (missedSeek.reason === 'resume') say('这首歌不能从上次的位置接着放，已从头播放');
      else if (missedSeek.ms > 0) say('这首歌暂时不能定位');
    }
    mark({ on: true, waiting: false, unseekable: !canSeek, ...(missedSeek ? { at: nativePosition(a) } : {}), ...(missedSeek || !canSeek ? { seeking: null } : {}) });
    if (!document.hidden) revived = 0;
  });
  a.addEventListener('seeking', () => { if (loaded && a.seeking && s.seeking === null) set({ at: lastMediaTime, seeking: nativePosition(a) }); });
  a.addEventListener('seeked', () => {
    if (!loaded || a.seeking || wanted !== null) return;
    clearTimeout(seekTimer);
    lastMediaTime = nativePosition(a);
    mark({ at: lastMediaTime, seeking: null, waiting: !a.paused && a.readyState < 3 });
    report();
    if (listen) savePlaylistPosition(false, true);
  });
  a.addEventListener('canplay', () => {
    if (!loaded) return;
    syncRanges(a);
    if (!a.paused || s.on || a.readyState < HTMLMediaElement.HAVE_FUTURE_DATA) return;
    previousVersion = undefined; // 暂停时不会收到 playing，能播就算换好了
    if (!hasSeekableRange(mediaRanges(a.seekable))) {
      // 原来的位置留到开播再说：现在丢掉就会存成 0
      if (wanted?.reason === 'seek') {
        if (wanted.ms > 0) say('这首歌暂时不能定位');
        wanted = s.at > 0 ? { ms: s.at, reason: 'resume' } : null;
      }
      set({ seeking: null, unseekable: true });
    }
  });
  a.addEventListener('progress', () => { if (loaded) syncRanges(a); });
  a.addEventListener('loadedmetadata', () => {
    if (!loaded) return;
    if (Number.isFinite(a.duration) && a.duration > 0) set({ total: a.duration * 1000 });
    syncRanges(a);
    mark();
  });
  a.addEventListener('durationchange', () => { if (loaded && Number.isFinite(a.duration) && a.duration > 0) { set({ total: a.duration * 1000 }); position(); } });
  let last = -1, lastLoad = -1;
  a.addEventListener('timeupdate', () => {
    if (!loaded) return;
    if (checkSleep()) return;
    const t = a.currentTime;
    // Self-healing: the element plays on from a jump whose end was never told (it happens on
    // iOS); the clock goes by the element again, so the words do not stay stuck or run off.
    if (s.seeking !== null && wanted === null && !a.seeking && !a.paused && a.readyState >= HTMLMediaElement.HAVE_FUTURE_DATA && lastLoad === loadID && t > last && t - last < 1) {
      clearTimeout(seekTimer);
      mark({ at: nativePosition(a), seeking: null, waiting: false });
    }
    if (!a.seeking && s.seeking === null && wanted === null) lastMediaTime = nativePosition(a);
    if (lastLoad === loadID && s.waiting && s.seeking === null && !a.paused && !a.seeking && wanted === null && t > last && t - last < 1) mark({ waiting: false });
    last = t;
    lastLoad = loadID;
    syncRanges(a);
    ahead();
    if (Date.now() - lastSaved > 5000 && s.seeking === null && wanted === null) {
      lastSaved = Date.now();
      if (lastSaved - lastReport >= 15_000) report(); else keep();
      savePlaylistPosition();
    }
  });
  a.addEventListener('ended', () => { if (checkSleep()) return; savePlaylistPosition(true,true); go(1,false); });
  a.addEventListener('error', broken);
  addEventListener('pagehide', () => { keep(); line?.flush(); savePlaylistPosition(false,true); });
  addEventListener('beforeunload', () => { keep(); savePlaylistPosition(false,true); });
  document.addEventListener('visibilitychange', () => {
    if (checkSleep()) return;
    if (document.hidden) { hiddenAt = performance.now(); if (hereSong(s)) keep(); return; }
    revived = 0;
    // Back on the screen after the system stopped it there: it starts where it was, once.
    const was = stolen;
    stolen = null;
    if (was && was.intent === intent && was.load === loadID && loaded && a.paused && hereSong(s)) {
      set({ on: true, waiting: true });
      a.play().catch(() => { if (was.load === loadID && was.intent === intent) { mark({ on: false, waiting: false }); say('系统停下了播放，点一下继续'); } });
    }
    if (s.on && graph && graph.ctx.state !== 'running') void graph.ctx.resume().catch(() => {});
  });
  return a;
}

async function broken() {
  const x = hereSong(s);
  if (!x || loaded !== x.key) return;
  if (previousVersion?.load === loadID) {
    // 换版失败直接回退。缓冲时可能已暂停、继续或拖动到新位置。
    const before = previousVersion;
    previousVersion = undefined;
    line?.swap(before.song);
    start(s.i, before.at, s.on);
    say('这个版本暂时放不了，已回到原来的版本');
    return;
  }
  const code = audio?.error?.code;
  const load = loadID;
  const action = intent;
  failingLoad = load;
  const at = s.seeking === null ? lastMediaTime : s.at;
  loaded = '';
  wanted = null;
  clearTimeout(seekTimer);
  set({ at, seeking: null, seekable: [], unseekable: false, buffered: [] });
  let why = '放不了';
  let stop = false;
  try {
    const r = await fetch(url(x), { headers: { Range: 'bytes=0-1' }, credentials: 'same-origin' });
    if (!r.ok) {
      let body: { error?: string; message?: string } | null = null;
      try { body = await r.json(); } catch { /* 非 JSON 多为反代或网关异常 */ }
      if (r.status === 401) { why = body?.message || '登录已过期，请重新登录'; stop = true; }
      else if (body?.error === 'source_unavailable') why = body.message ?? why; // 只是这一家音源不通，后面的歌多半能放：照常跳过，连着几首都这样才停
      else if (r.status === 429 || r.status === 503 || r.status === 504 || (r.status >= 500 && !body?.message)) {
        why = body?.message || '连不上 TrackFerry';
        stop = true;
      } else {
        why = body?.message ?? why;
      }
    } else {
      r.body?.cancel();
      // 诊断正常不代表文件没坏：解码错误或格式不支持仍跳过，网络中断或非解码错误停下说明
      if (code !== 3 && code !== 4) { // 3=MEDIA_ERR_DECODE, 4=MEDIA_ERR_SRC_NOT_SUPPORTED
        why = '网络中断，点一下继续';
        stop = true;
      }
    }
  } catch { why = '连不上 TrackFerry'; stop = true; } finally {
    if (failingLoad === load) failingLoad = 0;
  }
  if (load !== loadID || action !== intent || hereSong(s)?.key !== x.key) return;
  if (stop || s.mode === 'one') {
    missed = 0;
    say(`《${x.title}》${why}`);
    mark({ on: false, waiting: false });
    report();
    return;
  }
  missed++;
  say(`《${x.title}》${why}`);
  const last = missed >= Math.min(5, s.count);
  if (!last && s.on && (!listen || autoAdvance)) {
    const was = x.key;
    const t = await line?.seek(1, true).catch(() => 'end' as const);
    if (load !== loadID || action !== intent) return;
    if (typeof t === 'object' && line?.songs[t.to].key !== was) return start(t.to, 0, true, true);
  }
  missed = 0;
  mark({ on: false, waiting: false });
  report();
}

/** Puts a song on. Called in the tap itself: a browser lets nothing else make sound. */
function start(i: number, at = 0, sound = true, automatic = false) {
  const x = line?.songs[i];
  if (!line || !x) return;
  autoAdvance = automatic;
  claim();
  const a = element();
  loadID++;
  failingLoad = 0;
  clearTimeout(seekTimer);
  wanted = at > 0 ? { ms: at, reason: 'resume' } : null;
  lastMediaTime = at;
  lastSaved = Date.now();
  loaded = x.key;
  a.src = url(x);
  set({ songs: line.songs, i, count: line.count, mode: line.mode, list: line.list, playlist_id: line.playlist_id, at, since: serverNow(), total: x.duration_ms, on: sound, waiting: sound, seeking: null, seekable: [], unseekable: false, buffered: [] });
  tell(x);
  position();
  if (sound) sing(a);
  lastReport = Date.now();
  line.to(i);
}

function sing(a: HTMLAudioElement) {
  const load = loadID;
  const action = intent;
  a.play().catch((e: DOMException) => {
    if (load !== loadID || action !== intent || e.name === 'AbortError') return;
    if (e.name === 'NotAllowedError') { mark({ on: false, waiting: false }); say('浏览器拦下了声音，再点一次播放'); }
    else if (!a.error) { mark({ on: false, waiting: false }); say('没能开始播放，点一下重试'); }
  });
}

/** 位置存下来，也报给服务端。 */
function report() {
  lastReport = Date.now();
  line?.tell();
  keep();
}

function newIntent() { cancelReceive?.(); cancelPendingList(); return ++intent; }

/** 停在正在放的那首开头。 */
function park() {
  const x = line?.on;
  if (audio && loaded && loaded === x?.key) {
    pause(audio);
    mark({ on: false, waiting: false });
    if (hasSeekableRange(s.seekable)) { beginSeek(audio, 0); return; }
  } else if (line) {
    loadID++;
    loaded = '';
    wanted = null;
    if (audio) pause(audio);
    rest(line, 0);
  }
  report();
}

function go(dir: 1 | -1, by: boolean) {
  if (by) newIntent();
  if (!line) return;
  const t = dir === 1 ? line.next(by) : line.previous();
  if (t === 'more' || t === 'last') void further(dir, by); else turn(t, dir, by);
}
/** 要去的那首不在手里：取来再换。正在放的先不停。 */
async function further(dir: 1 | -1, by: boolean) {
  const x = line!, action = intent;
  if (!by) set({ waiting: true });
  try {
    const t = await x.seek(dir, by);
    if (action !== intent || x !== line) return;
    if (t === 'end' && x.next(by) === 'more') say('后面的歌都放不了，先停在这里');
    turn(t, dir, by);
  } catch (e) {
    if (action !== intent || x !== line) return;
    if (!by) mark({ on: false, waiting: false });
    say((e as Error).message);
  }
}
function turn(t: Turn, dir: 1 | -1, by: boolean) {
  if (typeof t === 'object') { start(t.to, 0, true, !by); return; }
  if (t !== 'again') { park(); return; }
  if (!by && audio) { finishedLoad = -1; audio.currentTime = 0; sing(audio); report(); }
  else if (dir === -1 && audio && loaded && hasSeekableRange(s.seekable)) beginSeek(audio, 0);
  else start(line!.i, 0, dir === 1 || s.on);
}

type Picker = HTMLAudioElement & { webkitShowPlaybackTargetPicker?: () => void; remote?: { prompt(): Promise<void> } };
/** Whether this browser can send this device's sound on (AirPlay in Safari, Cast in Chrome). */
export const canSendOn = () => typeof window !== 'undefined' && ('WebKitPlaybackTargetAvailabilityEvent' in window || ('remote' in HTMLMediaElement.prototype));
/** Opens the browser's own list of AirPlay or Cast devices. The equalizer sends sound through
 * the page itself, which those devices do not get, so it is said rather than left to puzzle. */
export async function sendOn(): Promise<string> {
  const a = element() as Picker;
  if (a.webkitShowPlaybackTargetPicker) { a.webkitShowPlaybackTargetPicker(); return graph ? '用过音效后投出去可能没声音，刷新页面再投即可' : ''; }
  if (a.remote) {
    try { await a.remote.prompt(); } catch (e) { const n = (e as DOMException).name; return n === 'NotFoundError' ? '附近没找到能投放的设备' : n === 'AbortError' ? '' : '这首还没开始放，先在本机放起来再投'; }
    return graph ? '用过音效后投出去可能没声音，刷新页面再投即可' : '';
  }
  return '这个浏览器不支持从本机投放';
}
export const here = {
  toggle() {
    const receiving = !!cancelReceive;
    newIntent();
    if (receiving) return;
    claim();
    failingLoad = 0;
    const a = element(), x = hereSong(s);
    if (!x) return;
    if (s.on) {
      savePlaylistPosition(false, true);
      clearTimeout(seekTimer);
      // 还没跳到就暂停：停在要去的地方，再播从那里起
      const to = s.seeking ?? wanted?.ms;
      if (wanted) wanted = { ms: wanted.ms, reason: 'resume' };
      if (to !== undefined) lastMediaTime = to;
      pause(a);
      mark({ on: false, waiting: false, seeking: null, ...(to !== undefined ? { at: to } : {}) });
    } else if (loaded !== x.key) start(s.i, s.at);
    else { finishedLoad = -1; set({ on: true, waiting: true }); sing(a); }
    report();
  },
  next: () => go(1, true),
  previous() { if (where() > 4000 && hasSeekableRange(s.seekable)) here.seek(0); else go(-1, true); },
  seek(ms: number) {
    const x = hereSong(s);
    if (!x || !Number.isFinite(ms)) return;
    if (failingLoad === loadID && loadID > 0) return;
    if (cancelReceive) { cancelReceive(); return; }
    const end = s.total > 0 ? Math.max(0, s.total - 50) : ms;
    const target = Math.max(0, Math.min(ms, end));
    if (!audio || loaded !== x.key) {
      // 只有真正没在播也没在加载（例如恢复队列未点播放）时才直接改停靠位置，出错处理期间不打断 broken()。
      if (s.on || s.waiting) return;
      claim();
      newIntent();
      lastMediaTime = target;
      set({ at: target, since: serverNow(), seeking: null });
      position();
      report();
      return;
    }
    // 回原版时用用户选的位置，不能被新版本较短的可播区间截掉。
    if (previousVersion?.load === loadID) previousVersion.at = target;
    const ranges = mediaRanges(audio.seekable);
    if (hasSeekableRange(ranges) && reaches(audio, target, ranges)) {
      newIntent();
      beginSeek(audio, target, ranges);
      return;
    }
    if (s.unseekable) {
      say('这首歌暂时不能定位');
      return;
    }
    // 暂停且暂时够不到区间：同步记下新停靠位置并落盘，等区间到了再跳过去
    if (!s.on) {
      claim();
      lastMediaTime = target;
      wanted = { ms: target, reason: 'seek' };
      mark({ at: target, seeking: null });
      report();
      return;
    }
    // 正在加载首包或转码：先记住目标位置，等可定位区间够得着了立刻跳过去；不发 newIntent，免得打断正在取的下一段。
    wanted = { ms: target, reason: 'seek' };
    set({ seeking: target });
  },
  mode(m: PlayMode) { if (line) { if (line.mode !== m) { claim(); line.setMode(m); } } else set({ mode: m }); },
  clearUpcoming() { newIntent(); claim(); line?.clear(); },
  moveUpcoming(key: string, by: -1 | 1) {
    const x = s.songs.find((item) => item.key === key);
    if (x) { claim(); line?.move(x, by); }
  },
  /** 面板翻到底了，多取一段。 */
  more: () => void line?.more(),
  volume(v: number) { if (!s.canVolume) return; set({ volume: v }); applyLevel(element()); keep(); },
  /** Picks a sound preset; false where it cannot be made, and then nothing changed. */
  eq(name: EQName) {
    if (!s.canEQ) return false;
    const was = s.eq;
    set({ eq: eqPreset(name).name });
    if (!applyEQ(element())) { set({ eq: was }); return false; }
    try { localStorage.setItem(EQ_KEY, s.eq); } catch { /* for this visit only */ }
    return true;
  },
  /** 按当前打开的地址更新线路：在家默认原文件，在外默认 320k，单地址也遵循实际打开线路。 */
  setRouteContext(opened: 'home' | 'away', hasBothRoutes: boolean) {
    const route = opened === 'away' ? 'away' : 'home';
    const targetKbps = route === 'away' ? s.awayKbps : s.homeKbps;
    if (s.route === route && s.hasBothRoutes === hasBothRoutes && s.kbps === targetKbps) return;
    set({ route, hasBothRoutes, kbps: targetKbps });
  },
  /** 设置指定线路（在家/在外）的网页播放码率，若恰为当前线路则同步生效；不回写旧通用键避免串味。 */
  setRouteQuality(route: 'home' | 'away', kbps: number) {
    if (!(hereRates as readonly number[]).includes(kbps)) return;
    try {
      localStorage.setItem(KBPS_HOME_KEY, String(route === 'home' ? kbps : s.homeKbps));
      localStorage.setItem(KBPS_AWAY_KEY, String(route === 'away' ? kbps : s.awayKbps));
    } catch { /* for this visit only */ }
    const changed = route === s.route && kbps !== s.kbps;
    const patch: Partial<Here> = route === 'away' ? { awayKbps: kbps } : { homeKbps: kbps };
    if (route === s.route) {
      patch.kbps = kbps;
    }
    set(patch);
    if (changed) here.again();
  },
  /** Chooses the 音质 of this browser; a song of the library playing goes on in it from where it is. */
  quality(kbps: number) {
    if (!(hereRates as readonly number[]).includes(kbps) || kbps === s.kbps) return;
    try {
      localStorage.setItem(KBPS_HOME_KEY, String(s.route === 'home' ? kbps : s.homeKbps));
      localStorage.setItem(KBPS_AWAY_KEY, String(s.route === 'away' ? kbps : s.awayKbps));
    } catch { /* for this visit only */ }
    set(s.route === 'away' ? { kbps, awayKbps: kbps } : { kbps, homeKbps: kbps });
    here.again();
  },
  /** Chooses what this browser's smaller copies are made as: MP3, or AAC (smaller for the same sound). */
  codec(codec: HereCodec) {
    if (codec === s.codec) return;
    try { localStorage.setItem(CODEC_KEY, codec); } catch { /* for this visit only */ }
    set({ codec });
    if (s.kbps) here.again();
  },
  /** A song of the library playing goes on from where it is, as now chosen. */
  again() {
    const cur = hereSong(s);
    if (!cur || cur.online || loaded !== cur.key) return;
    newIntent();
    start(s.i, Math.round(where()), s.on);
  },
  /** Plays another copy of the song on screen from where it is: same place in the list, same moment. */
  swap(x: New) {
    const cur = hereSong(s);
    if (!cur) return;
    newIntent();
    const at = Math.round(where());
    previousVersion = { song: cur, at, load: loadID + 1 };
    line?.swap({ ...x, key: `${x.key}@v${Date.now()}` });
    start(s.i, at, s.on);
  },
  jump: (key: string) => { const i = s.songs.findIndex((x) => x.key === key); if (i >= 0) { newIntent(); start(i); } },
  remove(key: string) {
    const x = s.songs.find((item) => item.key === key);
    if (!x || !line) return;
    claim();
    if (x !== hereSong(s)) { line.remove(x); return; }
    if (s.count < 2) { here.stop(); return; }
    newIntent();
    const on = s.on, then = line.removeOn();
    if (then === 'play') start(line.i, 0, on); else if (then === 'stop') park();
  },
  stop() {
    if (listen) { sleepAfter(0); source = undefined; sourceFallback = false; changed(); }
    newIntent();
    claim();
    line?.leave();
    line = undefined;
    loadID++;
    failingLoad = 0;
    wanted = null;
    loaded = '';
    clearTimeout(seekTimer);
    if (audio) pause(audio);
    audio?.removeAttribute('src');
    audio?.load();
    set({ songs: [], i: 0, count: 0, list: '', on: false, waiting: false, at: 0, total: 0, seeking: null, seekable: [], unseekable: false, buffered: [] });
    tell(null);
    keep();
  },
  /** 放回留着的一张，停在原来的歌和进度，等人按播放。 */
  async back(id: string) {
    const action = newIntent(), x = newLine();
    const at = await x.restore(id);
    if (action !== intent) { x.close(); return; }
    loadID++;
    failingLoad = 0;
    wanted = null;
    use(x);
    loaded = '';
    clearTimeout(seekTimer);
    if (audio) { pause(audio); audio.removeAttribute('src'); audio.load(); }
    if (listen) { source = undefined; sourceFallback = false; changed(); }
    claim();
    rest(x, at);
    keep(); // 先借用，播放或编辑时才问原页是否还在用
  },
};
/** 留着的几张列表，不算正在用的。 */
export const keptLists = () => PlaySession.kept(asked, line?.id);
/** 把这台设备存在服务端的列表都清掉，正在放的也停下。 */
export async function forgetLists() {
  await PlaySession.forget(asked);
  line?.close();
  here.stop();
}
addEventListener('online', () => line?.wake());

/** 放一张新列表。known 里有要放的那首时当场出声：浏览器只认点击当下的播放，等接口回来就晚了。 */
function play(make: Make, known: Known) {
  newIntent();
  const x = newLine().prepare(make, known);
  use(x);
  lookAt('here');
  start(x.i, make.position_ms ?? 0);
}

/** 单独放一首，放完接着什么由设置定；或者排到下一首、队尾。 */
export function playHere(x: New, how: 'now' | 'next' | 'last' = 'now') {
  if (how !== 'now' && line && hereSong(s)) {
    cancelPendingList();
    claim();
    line.insert({ ...x, key: songID(x) }, how === 'last');
    return true;
  }
  play({ source: { type: 'songs', songs: [wire(x)] }, start: 0, mode: s.mode, follow: true }, { songs: [{ ...x, key: songID(x) }], i: 0 });
  return false;
}

export const listedHere = (t: HereListed): New => t.online && !t.id
  ? { key: t.online, title: t.title, artist: singer(t.artist), album: singer(t.album), cover: t.cover, duration_ms: t.duration_ms, online: t.online, source: t.source as HereSong['source'], origin: t.origin }
  : ({ key: `t${t.id}`, title: t.title, artist: singer(t.artist), album: singer(t.album), album_id: t.album_id, cover: t.cover, duration_ms: t.duration_ms, track_id: t.id });
export const trackHere = (t: Track): New => listedHere({ ...t, duration_ms: t.duration_ms ?? 0 });
export const onlineHere = (o: OnlineSong): New => ({ key: o.key, title: o.title, artist: o.artist, album: o.album, cover: o.cover, duration_ms: o.duration_ms, online: o.key, source: o.source, origin: o.origin });

/** A song of a decision that was shown. */
export const routeHere = (r: { track_id?: number; title?: string; artist?: string; album?: string; cover?: string; duration_ms?: number }): New => listedHere({ id: r.track_id!, title: r.title ?? '', artist: r.artist ?? '', album: r.album, cover: r.cover, duration_ms: r.duration_ms ?? 0 });

/** 手选的几首，照给的顺序，从第 from 首开始。 */
export function playSongsHere(list: string, all: New[], from = 0) {
  const seen = new Set<string>(), on = all[from];
  const songs = all.filter((x) => !seen.has(songID(x)) && seen.add(songID(x)));
  if (!on) throw new Error('这里面没有能放的歌');
  const start = songs.findIndex((x) => songID(x) === songID(on));
  play({ source: { type: 'songs', songs: songs.map(wire) }, start, mode: s.mode, list }, { songs, i: start });
}

/** 从哪首开始、页面上已经有哪些歌。 */
export interface From { start?: number; ref?: string; at?: number; /** 列表名，页面上已有就带上 */ list?: string; /** 点的那首，页面上有它的资料 */ song?: New; /** 来源里的歌；part：只有其中一页 */ songs?: HereListed[]; part?: boolean; ordered?: boolean; /** 会接着上次放：从哪首开始只有服务端知道 */ remember?: boolean }
function sourceOf(x: Collection): Make['source'] {
  switch (x.source) {
    case 'library_random': return { type: 'random' };
    case 'library': return { type: 'library', sort: x.order };
    case 'shelf': return { type: 'shelf', seed: x.seed };
    case 'favorites': return { type: 'favorites', source: x.id };
    case 'artist': return { type: 'artist', id: x.name };
    case 'folder': return { type: 'folder', id: x.id, sort: x.order, recursive: x.only && x.only === 'recursive' };
    default: return { type: x.source, id: x.id, only: x.only, sort: x.order };
  }
}

/** 放一个来源的整份。知道第一首是哪首就当场出声，不知道的（随机播放、接着上次放）先问服务端。 */
export async function listHere(what: Collection, from: From = {}) {
  const restart = what.source === 'folder' && what.from_start;
  const mode: PlayMode = what.source === 'library_random' ? 'shuffle' : restart || from.ordered ? 'order' : s.mode;
  const picked = from.start !== undefined || from.ref !== undefined;
  const make: Make = { source: sourceOf(what), mode, position_ms: from.at, from_start: restart || undefined, track_id: from.start, ref: from.ref, list: from.list };
  const songs = (from.songs ?? []).map(listedHere);
  let i = -1;
  if (picked) i = (from.songs ?? []).findIndex((x) => (from.ref !== undefined && x.ref === from.ref) || (from.start !== undefined && x.id === from.start));
  else if (songs.length && !from.remember && from.at === undefined) i = mode === 'shuffle' ? Math.floor(Math.random() * songs.length) : 0;
  if (i < 0 && picked && from.song) { play(make, { songs: [from.song], i: 0, part: true }); return true; }
  if (i >= 0) {
    if (!picked) make.track_id = songs[i].track_id;
    play(make, { songs, i, part: from.part });
    return true;
  }
  // 趁还在点击当下，让这个播放器以后能出声
  if (!loaded) element().load();
  const action = ++pendingList, x = newLine().prepare(make);
  try { await x.open(); } catch (error) {
    x.close();
    if (action !== pendingList) return;
    throw error;
  }
  if (action !== pendingList) { x.leave(true); return; }
  newIntent();
  use(x);
  lookAt('here');
  start(x.i, x.begin);
  return true;
}

export function cancelPendingList() { pendingList++; }

// ---- the lock screen and the keys of a keyboard
const ms = 'mediaSession' in navigator ? navigator.mediaSession : null;
let bound = false;
let mvHasKeys = false;
/** MV 交还媒体键时，歌可能已经换了，按此刻的曲目和进度恢复锁屏。 */
export function setMVMediaKeys(held: boolean) {
  mvHasKeys = held;
  if (!held) {
    tell(hereSong(s));
    position();
  }
}
// The Android app is a WebView, which hands nothing of mediaSession to the phone: its lock screen
// and notification come from the app, told through this bridge, and send their taps back here.
type AppBridge = { media(json: string): void };
const app = (window as { TrackFerryApp?: AppBridge }).TrackFerryApp ?? null;
function toApp(x: HereSong | null) {
  if (!app) return;
  const art = x && coverURL(x.cover, 600);
  try {
    app.media(JSON.stringify(x ? { title: x.title, artist: x.artist, album: x.album ?? '', cover: art ? new URL(art, location.href).href : '', playing: s.on, waiting: s.on && (s.waiting || s.seeking !== null), position: Math.round(Math.max(0, Math.min(where(), s.total || Infinity))), duration: Math.round(s.total) } : {}));
  } catch { /* the app is gone */ }
}
if (app) {
  (window as { __trackferryMedia?: (cmd: string, arg?: number) => void }).__trackferryMedia = (cmd, arg) => {
    if (cmd === 'play') { if (!s.on) here.toggle(); } else if (cmd === 'pause') { if (s.on) here.toggle(); } else if (cmd === 'toggle') here.toggle();
    else if (cmd === 'next') here.next(); else if (cmd === 'previous') here.previous();
    else if (cmd === 'seek' && arg !== undefined) here.seek(arg); else if (cmd === 'stop') { if (s.on) here.toggle(); }
  };
}
let drew: { of: string; png: Promise<string> } | null = null;
/** The drawn picture of a song with no cover, as a PNG data address; '' when it cannot be made. */
function drawn(title: string, artist: string): Promise<string> {
  const of = `${title}/${artist}`;
  if (drew?.of === of) return drew.png;
  const png = new Promise<string>((done) => {
    const img = new Image();
    img.onload = () => {
      try {
        const c = document.createElement('canvas');
        c.width = c.height = 512;
        c.getContext('2d')!.drawImage(img, 0, 0, 512, 512);
        done(c.toDataURL('image/png'));
      } catch { done(''); }
    };
    img.onerror = () => done('');
    img.src = drawnArt(title, artist);
  });
  drew = { of, png };
  return png;
}
/** What stands in for a song's missing cover: the one found for it, else the drawn picture. */
async function standIn(x: HereSong): Promise<MediaImage | null> {
  const find = findCoverURL(x, 600);
  if (find) {
    try {
      const r = await fetch(find, { method: 'HEAD' });
      if (r.ok) return { src: new URL(r.url, location.href).href, sizes: '600x600' };
    } catch { /* not found: drawn */ }
  }
  const png = await drawn(x.title, x.artist);
  return png ? { src: png, sizes: '512x512', type: 'image/png' } : null;
}
function tell(x: HereSong | null) {
  toApp(x);
  if (!ms || mvHasKeys) return;
  if (!x) { ms.metadata = null; ms.playbackState = 'none'; return; }
  const art = coverURL(x.cover, 600);
  const meta = (artwork: MediaImage[]) => new MediaMetadata({ title: x.title, artist: x.artist, album: x.album ?? '', artwork });
  if (art) ms.metadata = meta([{ src: new URL(art, location.href).href, sizes: '600x600' }]);
  else {
    // No cover of its own: the lock screen shows what the page shows — the cover the server
    // finds for the same song, else the drawn picture made into a PNG (lock screens take no
    // SVG). Until one is ready, and if neither can be had, the app's icon.
    ms.metadata = meta([{ src: new URL('/icons/512.png', location.href).href, sizes: '512x512', type: 'image/png' }]);
    standIn(x).then((pic) => { if (pic && !mvHasKeys && hereSong(s)?.key === x.key) ms.metadata = meta([pic]); });
  }
  if (bound) return;
  bound = true;
  const on = (a: MediaSessionAction, f: MediaSessionActionHandler | null) => { try { ms.setActionHandler(a, f); } catch { /* not known here */ } };
  on('play', () => { if (!s.on) here.toggle(); });
  on('pause', () => { if (s.on) here.toggle(); });
  on('nexttrack', here.next);
  on('previoustrack', here.previous);
  on('seekto', (d) => { if (d.seekTime !== undefined) here.seek(d.seekTime * 1000); });
  // No seekbackward / seekforward: iOS puts ±10 s buttons in place of 上一首 / 下一首 once a page
  // offers them, on the lock screen and in Control Center. Dragging the bar (seekto) stays.
  on('seekbackward', null);
  on('seekforward', null);
  on('stop', here.stop);
}
function position() {
  if (!hereSong(s)) return;
  toApp(hereSong(s));
  if (!ms || mvHasKeys) return;
  ms.playbackState = s.on && !s.waiting && s.seeking === null ? 'playing' : 'paused';
  if (!s.total) return;
  try { ms.setPositionState({ duration: s.total / 1000, position: Math.max(0, Math.min(where(), s.total)) / 1000, playbackRate: audio?.playbackRate || 1 }); } catch { /* older browsers */ }
}

/** Capture the current entry and the last confirmed media position for handoff. A list that is not
 * all here goes by its session: sent() first, then the server hands it on itself. */
export function hereTransfer() {
  const song = hereSong(s), x = line;
  if (!song || !x || s.waiting || s.seeking !== null) return null;
  const stamp = intent, load = loadID, mode = s.mode, touched = x.touched;
  const round = s.songs.filter((item) => item.round === song.round);
  const whole = x.off || (!x.partial && round.length >= s.count);
  const queue = whole ? round.filter((item) => item === song || (!item.why && !!(item.track_id || item.online))) : [song];
  return {
    items: queue.map((item) => ({ id: item.track_id, online: item.online, title: item.title, artist: item.artist })),
    relay: whole ? undefined : async (): Promise<RelayFrom> => { await x.sent(); return { session: x.id }; },
    index: queue.indexOf(song), mode, drift: x.alone, list: s.list, playlist_id:s.playlist_id, session_ms:s.session_ms, position_ms: Math.round(where()),
    pauseIfCurrent: () => {
      if (intent !== stamp || loadID !== load || x !== line || x.touched !== touched) return false;
      if (s.on) here.toggle();
      return true;
    },
  };
}

/**
 * After a handoff the source has stopped where it was: if this device is more than a moment away
 * from there, it moves; nothing moves once anything else changed.
 */
export function correctHere(ms: number, key: string) {
  const song = hereSong(s);
  if (!song || song.key !== key || !s.on || s.waiting || s.seeking !== null || !hasSeekableRange(s.seekable)) return false;
  if (Math.abs(where() - ms) < 1500) return false;
  here.seek(ms);
  return true;
}

/** The call starts in the user's click. Confirmation comes from the media element. relay: the list is
 *  too long to come here, items is only the song that is on and the server takes the rest over.
 *  Until it is confirmed the list that was here is only put aside: it comes back if this fails. */
export function receiveHere(items: import('./api').TVTrack[], index: number, at: number, scope: QueueScope & { mode: PlayMode }, signal: AbortSignal, confirmed: () => Promise<void>, relay?: RelayFrom) {
  if (signal.aborted) return Promise.reject(signal.reason);
  if (!items[index] || items.some((item) => !item.id && !item.online)) return Promise.reject(new Error('队列中有无法识别的曲目'));
  newIntent();
  const all = items.map((item) => (item.online ? { key: item.online, online: item.online, title: item.title, artist: item.artist, duration_ms: item.duration_ms } : listedHere(item)));
  const seen = new Set<string>(), songs = all.filter((x) => !seen.has(songID(x)) && seen.add(songID(x))), i = songs.findIndex((x) => songID(x) === songID(all[index]));
  const before = { line, at: Math.round(where()), session_ms: s.session_ms };
  const x = newLine().prepare({
    source: relay ? { type: 'output', ...relay } : { type: 'songs', songs: songs.map(wire), dealt: scope.mode === 'shuffle' || undefined },
    start: relay ? undefined : i, mode: scope.mode, list: scope.list, position_ms: Math.max(0, Math.round(at)), follow: scope.drift || undefined,
  }, { songs, i, part: !!relay }, true);
  x.playlist_id = scope.playlist_id;
  line = x;
  set({ session_ms: scope.session_ms });
  const current = element();
  return new Promise<void>((resolve, reject) => {
    let firstPosition: number | undefined;
    const cleanup = () => {
      clearTimeout(timeout);
      current.removeEventListener('timeupdate', playing);
      current.removeEventListener('error', failed);
      signal.removeEventListener('abort', failed);
      if (cancelReceive === superseded) cancelReceive = undefined;
    };
    const undo = () => {
      cleanup();
      if (line === x) { // 没接上：原来的列表和进度放回来，已建的接力会话顺手删掉
        x.leave(true);
        loadID++;
        loaded = '';
        wanted = null;
        clearTimeout(seekTimer);
        pause(current);
        current.removeAttribute('src');
        current.load();
        line = before.line;
        if (line) { rest(line, before.at, { session_ms: before.session_ms }); keep(); }
        else { set({ songs: [], i: 0, count: 0, list: '', playlist_id: undefined, on: false, waiting: false, at: 0, total: 0, seeking: null }); tell(null); keep(); }
      }
    };
    const failed = () => { undo(); reject(new Error('本机没接上，电视继续放')); };
    const taken = () => { before.line?.leave(false, { ms: before.at, paused: true }); void x.open().catch(() => {}); };
    const superseded = () => { undo(); reject(new Error('本机播放已变化，电视继续播放')); };
    const playing = () => {
      if (load !== loadID) { superseded(); return; }
      if (current.paused || current.seeking || s.waiting || wanted !== null || s.seeking !== null || current.readyState < HTMLMediaElement.HAVE_FUTURE_DATA) {
        firstPosition = undefined;
        return;
      }
      const now = nativePosition(current);
      if (firstPosition === undefined) {
        if (Math.abs(now - at) > 2500) { failed(); return; }
        firstPosition = now;
        return;
      }
      if (now - firstPosition < 40) return;
      cleanup();
      const old = before.line?.id;
      // 整份要在来源停下之前接到手
      (relay ? x.open() : Promise.resolve()).then(() => { if (load === loadID) return confirmed(); throw new Error('本机播放已变化，电视继续播放'); }).then(() => {
        if (line === x) { taken(); if (old) say('已接过来，原来的列表已保留', old); }
        resolve();
      }, (e) => { undo(); reject(e); });
    };
    const load = loadID + 1;
    const timeout = setTimeout(failed, 11000);
    current.addEventListener('timeupdate', playing);
    current.addEventListener('error', failed);
    signal.addEventListener('abort', failed, { once: true });
    cancelReceive = superseded;
    start(x.i, at);
  });
}
