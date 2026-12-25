import type { HereSong } from '../here';
import { songID } from '../playlist';
import type { PlayMode } from '../api';
import type { Place } from '../nav';

export interface Source { place: Place; name: string; scroll: number; query?: string; kind?: string; side?: string }
export interface HistoryItem { song: HereSong; time: number }
/** 1.31 以前整份存在浏览器里的列表，只读一次，用来搬到服务端 */
export interface OldList {
  songs: HereSong[]; i: number; at: number; list: string; drift: boolean; mode: PlayMode; volume: number;
  source?: Source; playlist_id?: string; revision?: string;
}
type Position = Omit<OldList, 'songs'> & { revision: string; schema: 1; current?: string };
let opened: Promise<IDBDatabase> | undefined;

function database() {
  return opened ??= new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open('trackferry-listen', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('player');
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
    request.onblocked = () => reject(new Error('播放器存储不可用'));
  });
}

function read<Value>(store: IDBObjectStore, key: string) {
  return new Promise<Value | undefined>((resolve, reject) => {
    const request = store.get(key);
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export async function readPlayer(scope: string) {
  const db = await database();
  const store = db.transaction('player').objectStore('player');
  const [position, queue, history] = await Promise.all([
    read<Position>(store, scope),
    read<{ revision: string; songs: HereSong[] }>(store, scope + '/queue'),
    read<HistoryItem[]>(store, scope + '/history'),
  ]);
  const valid = position?.schema === 1 && queue?.revision === position.revision && Array.isArray(queue.songs) &&
    queue.songs[position.i]?.key === position.current && ['loop', 'shuffle', 'order', 'one'].includes(position.mode);
  return {
    history: Array.isArray(history) ? history : [],
    old: valid && position && queue ? { ...position, songs: queue.songs } : undefined,
  };
}

export function safeSong(song: HereSong): HereSong {
  const { track_id, online, title, artist, album, cover, duration_ms, source, origin } = song;
  return { key: songID(song), index: 0, track_id, online, title, artist, album, cover, duration_ms, source, origin };
}

export function addHistory(entries: HistoryItem[], song: HereSong, now: number) {
  const previous = entries[0]?.song;
  const same = previous && songID(previous) === songID(song);
  return [{ song: safeSong(song), time: now }, ...entries.slice(same ? 1 : 0)].slice(0, 200);
}

/** 记一首听过的；null 是清空。 */
export async function saveHistory(scope: string, song: HereSong | null) {
  const db = await database();
  const key = scope + '/history';
  const old = await read<HistoryItem[]>(db.transaction('player').objectStore('player'), key);
  const store = db.transaction('player', 'readwrite').objectStore('player');
  store.put(song ? addHistory(old ?? [], song, Date.now()) : [], key);
}

/** 旧版存的列表已经搬到服务端，删掉。 */
export async function forgetOldList(scope: string) {
  const store = (await database()).transaction('player', 'readwrite').objectStore('player');
  store.delete(scope);
  store.delete(scope + '/queue');
}
