import type { PlayMode } from './api';

// 网页手里的那一段播放列表。整份列表在服务端的播放会话里（playSession.ts），怎么排、怎么打乱都由它定；
// 这里只管眼前这一段：接下来放哪首，以及用户动手后、服务端答复前先把手里的改对。

/** 列表里的一首。slot 是服务端给的条目号，还没有答复时没有；round 是第几轮，index 是这一轮的第几首。 */
export interface Entry { key: string; index: number; round?: number; slot?: number; track_id?: number; online?: string; automatic?: boolean; /** 放不了的原因 */ why?: string; /** 已经不在列表里，只是还没放完 */ stray?: boolean }
/** 连着的一段，按播放顺序，可以接到下一轮。count 是一轮共几首。 */
export interface Hand<T extends Entry> { songs: T[]; i: number; count: number; mode: PlayMode }

/** 往哪走：手里的哪一首；again 这首重来；end 到头了；more 手里的不够，要再取；last 去这一轮最后一首，它不在手里。 */
export type Turn = { to: number } | 'again' | 'end' | 'more' | 'last';

/** 同一首歌，不管它在列表的哪一条。 */
export const songID = (x: { track_id?: number; online?: string }) => (x.track_id ? `t${x.track_id}` : x.online ?? '');

/** 下一首。by：人按的，不是自己放完的。放不了的跳过。 */
export function next<T extends Entry>({ songs, i, count, mode }: Hand<T>, by: boolean): Turn {
  if (!songs[i]) return 'end';
  if (!by && mode === 'one') return 'again';
  for (let k = i + 1; k < songs.length; k++) if (!songs[k].why) return { to: k };
  const tail = songs[songs.length - 1];
  if (count <= 1) return by && mode !== 'order' ? 'again' : 'end';
  if (tail.index < count - 1) return 'more';
  if (mode === 'order') return 'end';
  // 一整轮都在手里：断了网也能自己一轮轮放下去，联网后服务端的新一轮会先接在后面。
  const first = songs.findIndex((x) => x.index === 0 && x.round === tail.round);
  if (first < 0) return 'more';
  for (let k = first; k < songs.length; k++) if (!songs[k].why && (k !== i || by)) return k === i ? 'again' : { to: k };
  return 'end';
}

/** 上一首；again 是回到这首开头。顺序播放时停在第一首，其他模式去这一轮的最后一首。 */
export function previous<T extends Entry>({ songs, i, count, mode }: Hand<T>): Turn {
  const on = songs[i];
  if (!on) return 'end';
  let k = i;
  while (k > 0 && songs[k - 1].round === on.round) if (!songs[--k].why) return { to: k };
  if (songs[k].index > 0) return 'more';
  if (mode === 'order' || count <= 1) return 'again';
  let end = i;
  while (songs[end + 1]?.round === on.round) end++;
  if (songs[end].index < count - 1) return 'last';
  for (let j = end; j > i; j--) if (!songs[j].why) return { to: j };
  return 'again';
}

/** 「接下来」：这一轮剩下的；列表循环时接着下一轮的，直到又轮到这首（design/list-rules.json）。 */
export function coming<T extends Entry>({ songs, i, count, mode }: Hand<T>): T[] {
  const on = songs[i];
  if (!on) return [];
  const rest = songs.slice(i + 1, i + count), tail = songs[songs.length - 1];
  if (mode !== 'loop') return rest.filter((x) => x.round === on.round);
  const whole = tail.round === on.round && tail.index === count - 1;
  return whole ? [...rest, ...songs.slice(0, i).filter((x) => x.round === on.round)] : rest;
}

/** 「接下来」还有没有没取来的。 */
export function hasMore<T extends Entry>(hand: Hand<T>): boolean {
  const on = hand.songs[hand.i];
  if (!on) return false;
  return coming(hand).length < (hand.mode === 'loop' ? hand.count - 1 : hand.count - 1 - on.index);
}

/** 用户动了列表：下一轮要重排，先不留；重新数一遍第几首。 */
function edited<T extends Entry>(hand: Hand<T>, songs: T[], on: T, count: number): Hand<T> {
  const from = Math.min(...hand.songs.filter((x) => x.round === on.round).map((x) => x.index));
  const mine = songs.filter((x) => x.round === on.round);
  return { ...hand, count, i: mine.indexOf(on), songs: mine.map((x, k) => (x.index === from + k ? x : { ...x, index: from + k })) };
}

/** 把一首歌排到正在放的后面，或者加到队尾（在自动接的歌之前）。已在列表里的挪过来；正在放的那首不动。 */
export function put<T extends Entry>(hand: Hand<T>, song: Omit<T, 'index'>, last = false): Hand<T> {
  const on = hand.songs[hand.i];
  if (!on || songID(on) === songID(song)) return hand;
  const rest = hand.songs.filter((x) => x.round === on.round && songID(x) !== songID(song));
  const had = hand.songs.some((x) => x.round === on.round && songID(x) === songID(song));
  const count = hand.count + (had ? 0 : 1);
  let at = rest.indexOf(on) + 1;
  if (last) {
    const auto = rest.findIndex((x, k) => k >= at && x.automatic), mine = hand.songs.filter((x) => x.round === on.round);
    // 队尾不在手里：先只记数，等服务端给
    if (auto < 0 && mine[mine.length - 1].index < hand.count - 1) return edited(hand, rest, on, count);
    at = auto < 0 ? rest.length : auto;
  }
  rest.splice(at, 0, { ...song, index: on.index, round: on.round } as T);
  return edited(hand, rest, on, count);
}

/** 移出一首不在放的。 */
export function takeOff<T extends Entry>(hand: Hand<T>, gone: T): Hand<T> {
  const on = hand.songs[hand.i];
  return edited(hand, hand.songs.filter((x) => x !== gone && (x.slot === undefined || x.slot !== gone.slot)), on, hand.count - 1);
}

/** 和前一首（-1）或后一首（1）对调。 */
export function shift<T extends Entry>(hand: Hand<T>, song: T, by: -1 | 1): Hand<T> {
  const on = hand.songs[hand.i], songs = [...hand.songs], at = songs.indexOf(song);
  [songs[at], songs[at + by]] = [songs[at + by], songs[at]];
  return edited(hand, songs, on, hand.count);
}
