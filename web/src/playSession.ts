import type { HereSong } from './here';
import type { PlayMode } from './api';
import * as list from './playlist.ts';
import { songID, type Hand, type Turn } from './playlist.ts';

// 这台设备的播放列表，存在服务端（docs/api.md「播放会话」），手里只有眼前一段。
//
// 先放后报：按了什么，手里的先改、声音先走，再把操作排队发出去。没网时照样用手里的往下放，
// 连上后补发；每个操作带着自己的 key，重发不会做两遍。位置只报最新的，所以补报不会把人拉回旧位置。
// 出声、存盘都在 here.ts；这里不碰音频和页面，好单独测。

const BASE = '/api/client/v1/play-sessions';
const BEFORE = 50, AFTER = 200;
/** 后面能放的少于这么多首，就去取下一段。 */
const LOW = 80;
/** 一次找能放的歌，最多往后取几段：整份都放不了时不会一直找。 */
const TRIES = 5;

/** 从哪建：来源和从哪首开始，字段见 docs/api.md。 */
export interface Make {
  source: Record<string, unknown> & { type: string };
  start?: number; track_id?: number; ref?: string; online?: string; from_start?: boolean;
  mode: PlayMode; position_ms?: number; follow?: boolean; list?: string;
}
interface Seen { slot: number; index: number; round: number; kind: 'listed' | 'queued' | 'auto'; id?: number; online?: string; source?: string; origin?: string; title?: string; artist?: string; album?: string; album_id?: string; cover?: string; duration_ms?: number; playable: boolean; why?: string }
interface View {
  id: string; rev: number; total: number; mode: PlayMode; at: number; index: number; round: number; position_ms: number; seq: number;
  step?: 'keep' | 'play' | 'stop'; window?: Seen[]; check?: string; current?: Seen; gone?: number[]; skipped?: number; list?: string; playlist_id?: string; resumed?: boolean;
  source?: Make['source']; follow?: boolean; // 只在放回的答复里
}
/** 留着的一张列表，给「放回」看的。 */
export interface Kept { id: string; list: string; title: string; artist: string; cover?: string; index: number; total: number }

/** 一个还没做完的操作。条目号在发的时候才换：点下去时服务端可能还没答复过。on 是当时正在放的，插播、重排都以它为准。 */
interface Op { on?: Ref & { round?: number }; op: 'insert' | 'remove' | 'move' | 'swap' | 'mode' | 'clear_upcoming'; key: string; entry?: Ref; after?: Ref; song?: Wire; source?: { type: 'songs'; songs: Wire[] }; where?: 'next' | 'end'; mode?: PlayMode }
interface Ref { slot?: number; id: string }

export interface Host {
  ask<T>(method: string, path: string, body?: unknown, last?: boolean): Promise<T>;
  /** 正在放的那首到了哪 */
  position(): { ms: number; paused: boolean };
  /** 手里的列表变了 */
  changed(): void;
  /** 正在放的那首被删了，换到现在这首从头放 */
  play(): void;
  /** 后面没有了 */
  stop(): void;
  said(text: string): void;
  /** 会话在服务端建好了（含断网重试或刷新后建好） */
  made?(id: string): void;
  /** 借用的会话要第一次写时，问别的标签页是不是还在用；true 表示没有别页在用，可直接接管 */
  claimSession?(id: string): Promise<boolean>;
}
export interface Saved {
  id: string; key: string; make?: Make; edited: boolean; rev: number; check: string; seq: number; round: number; ops: Op[]; past?: Op[];
  songs: HereSong[]; i: number; count: number; mode: PlayMode; list: string; playlist_id?: string; shared?: boolean;
}
/** 点播放时页面上已经有的歌。part：来源里还有别的。 */
export interface Known { songs: Omit<HereSong, 'index'>[]; i: number; part?: boolean }
interface Problem { status?: number; code?: string; message?: string }

const newKey = () => `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
/** 过一会儿再试就可能好的：没网、服务在重启。来源读不到（lists）不算，那是这个操作办不成。 */
const passing = (e: Problem) => !e.status || e.status === 429 || e.status >= 500 && e.code !== 'lists';
/** 服务端太旧，没有这个接口。 */
const unknown = (e: Problem) => e.code === 'not_found' || (e.status === 404 || e.status === 405) && !!e.code?.startsWith('http_');

/** 一首歌在接口里的写法。 */
export const wire = (x: Omit<HereSong, 'index'>) => (x.track_id ? { id: x.track_id } : {
  online: x.online, source: x.source, origin: x.origin, title: x.title.slice(0, 100), artist: x.artist.slice(0, 100), album: x.album?.slice(0, 100), cover: x.cover, duration_ms: Math.max(0, Math.round(x.duration_ms || 0)),
});

function songOf(x: Seen): HereSong {
  return {
    key: '', slot: x.slot, index: x.index, round: x.round, track_id: x.id, online: x.id ? undefined : x.online, source: x.source as HereSong['source'], origin: x.origin,
    title: x.title || (x.playable ? '' : '放不了的歌'), artist: x.artist ?? '', album: x.album, album_id: x.album_id, cover: x.cover, duration_ms: x.duration_ms ?? 0,
    automatic: x.kind === 'auto' || undefined, why: x.playable ? undefined : x.why || '放不了',
  };
}

type Wire = ReturnType<typeof wire>;
/** 条目号不知道时，告诉服务端是哪首歌。 */
const named = (id: string) => (/^t\d+$/.test(id) ? { id: Number(id.slice(1)) } : { online: id });
/** 会话重建后条目号和轮次都换了，只有歌还认得。 */
const stripped = (ops: Op[]) => {
  const bare = (r?: Ref) => r && { id: r.id };
  return ops.map((x) => ({ ...x, on: bare(x.on), entry: bare(x.entry), after: bare(x.after) }));
};
const wireID = (x: Wire) => songID({ track_id: x.id, online: x.online });

export class PlaySession implements Hand<HereSong> {
  id = '';
  songs: HereSong[] = [];
  i = 0;
  count = 0;
  mode: PlayMode = 'loop';
  list = '';
  playlist_id?: string;
  /** 从哪一秒开始：接着上次放的不是 0 */
  begin = 0;
  /** 用户动过几次列表：接力时拿来看这中间变没变 */
  touched = 0;
  /** 服务端没有这个功能，只能放手里的 */
  off = false;

  private host: Host;
  private key = newKey();
  private make?: Make;
  private edited = false;
  private rev = 0;
  private check = '';
  private seq = 0;
  private round = 0;
  private ops: Op[] = [];
  private past: Op[] = []; // 服务端做过的改动，按原来的来源重建时照着再做一遍
  private slots = new Map<string, number>(); // 建好前就在手里的歌 → 条目号
  private moved = 0;    // 位置变过几次
  private told = 0;     // 报到第几次
  private around = false; // 手里的对不上了，要重取一段
  private turned = '';  // 正在放的那首被删了，等服务端说换到哪
  private dry = '';     // 在这里要过更多，没有了
  private gone = false; // 会话没了，再用到时重建
  private one = false;  // 上一批里有一个做不成，一个一个来
  private busy = false;
  private left = false;
  private drop = false;
  private fails = 0;
  private timer?: ReturnType<typeof setTimeout>;
  private waiting: { done: () => void; fail: (e: unknown) => void; want: 'made' | 'sent' | 'more' | 'last'; dry?: string }[] = [];
  private lastPage?: Hand<HereSong>;
  private first?: string; // 从哪首建的
  private held = false;
  private part = false; // 建好之前：手里的不是全部
  private parting?: { ms: number; paused: boolean }; // 离开时放到哪
  private shared = false; // 从别的标签页记录恢复：未播放或改列表前不写也不新建
  private borrowed = new Set<Op>(); // 原页没收到答复的操作，只有接管同一份时才补发
  private syncedMode?: PlayMode; // 上次从服务端同步下来的模式

  constructor(host: Host) { this.host = host; }

  get on(): HereSong | undefined { return this.songs[this.i]; }
  /** 单独点的一首，后面的随机歌还没接上 */
  get alone() { return !this.id && !!this.make?.follow; }
  /** 建好会话前手里还不是整份列表 */
  get partial() { return !this.id && !this.off && this.part; }
  get source() { return this.make && !this.edited ? JSON.stringify(this.make.source) : ''; }
  get migrating() { return this.key.startsWith('migrate:'); }
  /** 这页正独占着指定会话（非借用、未离开）。 */
  owns(id: string) { return !!id && this.id === id && !this.shared && !this.left && !this.gone; }
  /** 发现别的标签页正用着同一份：退回借用态，下次操作建自己的。 */
  markShared() { if (this.id && !this.left) this.shared = true; }

  // ---- 建、恢复、放回

  /** 准备一份新的。known 是已经知道的歌：点的那首当下就能放，不用等服务端。
   *  held：等 open() 才去建，接力时先看声音接没接上。key：迁移旧列表时用固定键防止建两份。 */
  prepare(make: Make, known?: Known, held = false, key?: string) {
    this.held = held;
    this.make = make;
    this.mode = make.mode;
    this.list = make.list ?? '';
    if (key) this.key = key;
    if (known) this.hold(known);
    this.first = this.on && songID(this.on);
    return this;
  }
  /** 去服务端建。答复后返回；没网时一直重试，第一次没成就先报错。 */
  open(): Promise<void> { this.held = false; const p = this.want('made'); this.pump(); return p; }

  private hold({ songs, i, part }: Known) {
    // 随机时后面怎么排由服务端定，先只留点的这首
    const one = this.mode === 'shuffle' && !this.make?.source.dealt && songs.length > 1;
    this.songs = (one ? [songs[i]] : songs).map((x, index) => ({ ...x, index }));
    this.i = one ? 0 : i;
    this.count = songs.length;
    this.part = one || !!part;
  }

  save(): Saved {
    const from = this.songs.length > 1000 ? Math.max(0, this.i - BEFORE) : 0;
    return { id: this.id, key: this.key, make: this.make, edited: this.edited, rev: this.rev, check: this.check, seq: this.seq, round: this.round, ops: this.ops, past: this.past,
      songs: from || this.songs.length > 1000 ? this.songs.slice(from, this.i + AFTER) : this.songs, i: this.i - from, count: this.count, mode: this.mode, list: this.list, playlist_id: this.playlist_id,
      ...(this.shared ? { shared: true } : {}) };
  }
  load(x: Saved, shared = false) {
    const { id, key, make, edited, rev, check, seq, round, ops, past = [], songs, i, count, mode, list, playlist_id, shared: wasShared } = x;
    Object.assign(this, { id, key, make, edited, rev, check, seq, round, ops, past, songs, i, count, mode, list, playlist_id });
    this.syncedMode = mode;
    this.shared = !!id && (shared || !!wasShared);
    if (this.shared) {
      this.borrowed = new Set(ops);
      this.around = false;
    } else {
      if (shared && !id && !this.key.startsWith('migrate:')) this.key = newKey();
      this.around = !!id; // 停着的时候可能变过
    }
    return this;
  }
  /** 刷新后和服务端核对；借用态等第一次操作或翻页再连服务端。 */
  resume() { if (!this.shared) this.pump(); }

  /** 放回留着的一张，停在原来的歌和进度。 */
  async restore(id: string): Promise<number> {
    const v = await this.host.ask<View>('POST', `${BASE}/${id}/restore`);
    this.id = v.id;
    this.shared = true;
    if (v.source) this.make = { source: v.source, mode: v.mode, list: v.list, follow: v.follow };
    this.adopt(v);
    return v.position_ms;
  }
  /** 这次登录留着的几张，不算正在用的。 */
  static async kept(ask: Host['ask'], but?: string): Promise<Kept[]> {
    const r = await ask<{ sessions: View[] }>('GET', BASE);
    return r.sessions.filter((x) => x.id !== but && x.current).map((x) => ({ id: x.id, list: x.list ?? '', title: x.current!.title ?? '', artist: x.current!.artist ?? '', cover: x.current!.cover, index: x.index, total: x.total }));
  }
  static forget = (ask: Host['ask']) => ask<void>('DELETE', BASE);

  /** 换成别的列表了：最后报一次位置，之后不再动它。drop：不用留着。 */
  leave(drop = false, at = this.host.position()) {
    if (this.shared) {
      this.left = true;
      clearTimeout(this.timer);
      this.settleAll(new Error('已经换了列表'));
      return;
    }
    if (this.left) { this.drop ||= drop; if (drop) this.pump(); return; }
    this.drop = drop || !this.id; // 还没建好就换走的，建好也删掉，不占「上一张」的位置
    this.parting = at;
    this.left = true;
    this.settleAll(new Error('已经换了列表'));
    if (this.id && !this.gone) this.tell();
    this.pump();
  }

  // ---- 往哪放

  next(by: boolean): Turn {
    const t = list.next(this, by);
    if (typeof t === 'object' || t === 'again' && !by) return t;
    // 后面的歌还在路上
    if (!this.id && !this.off && !this.gone && (this.alone || this.part)) return 'more';
    return t === 'more' && (this.off || this.dry === this.spot()) ? 'end' : t;
  }
  previous(): Turn { const t = list.previous(this); return typeof t === 'string' && t !== 'end' && this.off ? 'again' : t; }

  /** 手里的不够时，取到能放的为止。找不到就是 end。 */
  async seek(dir: 1 | -1, by: boolean): Promise<Turn> {
    for (let n = 0; n < TRIES; n++) {
      const t = dir === 1 ? this.next(by) : this.previous();
      if (t === 'last') {
        await this.ask('last');
        const page = this.lastPage;
        if (!page) return 'again';
        for (let k = page.songs.length - 1; k >= 0; k--) if (!page.songs[k].why) { this.songs = page.songs; this.i = k; this.emit(); return { to: k }; }
        return 'again';
      }
      if (t !== 'more') return t;
      if (dir === -1) this.around = true;
      await this.ask(this.id ? 'more' : 'made');
    }
    return 'end';
  }
  private spot() { const x = this.songs[this.songs.length - 1]; return `${this.rev}/${x?.round}/${x?.index}`; }
  /** 面板翻到底了，多取一段。 */
  more = () => this.ask('more').catch(() => {});
  get hasMore() { return !!this.id && !this.borrowed.size && this.dry !== this.spot() && list.hasMore(this); }
  get coming() { return list.coming(this); }

  /** 换到手里的第几首。 */
  to(i: number) { this.i = i; this.turned = ''; this.tell(); this.emit(); }
  private emit() { if (!this.left) this.host.changed(); }
  /** 位置变了：换歌、暂停、拖动，或者过了一阵。 */
  tell() { this.moved++; if (this.gone) this.remake(); this.pump(); }
  /** 页面要关了：赶在关之前把位置送出去，没做完的操作留在存盘里。 */
  flush() {
    if (this.shared) return;
    const at = this.id && !this.gone && this.where();
    if (at) void this.host.ask('POST', `${BASE}/${this.id}/ops`, { rev: this.rev, check: this.check, ops: [at] }, true).catch(() => {});
  }

  // ---- 用户动列表。手里的先改，再发

  insert(song: Omit<HereSong, 'index'>, last: boolean): boolean {
    if (!this.on || songID(this.on) === songID(song)) return false;
    this.take(list.put(this, { ...song, slot: this.slotOf({ id: songID(song) }), automatic: undefined, why: undefined }, last));
    this.push({ op: 'insert', where: last ? 'end' : 'next', source: { type: 'songs', songs: [wire(song)] } });
    return true;
  }
  /** 移出一首不在放的。 */
  remove(song: HereSong) {
    const entry = this.refOf(song);
    this.take(list.takeOff(this, song));
    this.slots.delete(entry.id);
    this.push({ op: 'remove', entry });
  }
  /** 移出正在放的那首。play：手里已经换到下一首；stop：后面没有了，停在前一首；wait：等服务端说换到哪。 */
  removeOn(): 'play' | 'stop' | 'wait' {
    const gone = this.on!, t = this.next(true), op = { op: 'remove' as const, entry: this.refOf(gone) };
    if (typeof t === 'object' || t === 'end' && this.i > 0) {
      this.i = typeof t === 'object' ? t.to : this.i - 1;
      this.take(list.takeOff(this, gone));
      this.push(op);
      return typeof t === 'object' ? 'play' : 'stop';
    }
    this.turned = newKey();
    this.push(op, this.turned);
    return 'wait';
  }
  move(song: HereSong, by: -1 | 1) {
    const at = this.songs.indexOf(song), last = this.songs[at + by];
    if (at <= this.i || at + by <= this.i || !last || last.round !== this.on?.round) return;
    const after = by === 1 ? last : this.songs[at - 2];
    this.take(list.shift(this, song, by));
    this.push({ op: 'move', entry: this.refOf(song), after: this.refOf(after) });
  }
  swap(song: Omit<HereSong, 'index'>) {
    const was = this.on!;
    this.songs = this.songs.map((x, k) => (k === this.i ? { ...song, slot: was.slot, index: was.index, round: was.round, automatic: was.automatic, why: undefined } : x));
    this.push({ op: 'swap', entry: this.refOf(was), song: wire(song) });
  }
  clear() {
    const on = this.on;
    if (!on) return;
    this.take({ ...this, songs: [{ ...on, index: 0 }], i: 0, count: 1 });
    if (this.make?.follow && !this.id) this.make = { ...this.make, follow: false };
    this.push({ op: 'clear_upcoming' });
  }
  setMode(mode: PlayMode) {
    if (mode === this.mode) return;
    const on = this.on;
    this.mode = mode;
    this.syncedMode = undefined; // 模式变化会重排，不能再拼旧窗口
    // 新的顺序由服务端排，答复前手里的照用；顺序播放没有下一轮
    if (on && mode === 'order') this.take({ ...this, songs: this.songs.filter((x) => x.round === on.round), i: this.songs.filter((x) => x.round === on.round).indexOf(on) });
    this.ops = this.ops.filter((x) => x.op !== 'mode' || x.key === this.flying);
    this.push({ op: 'mode', mode }, undefined, false);
  }
  private take(h: { songs: HereSong[]; i: number; count: number }) { this.songs = h.songs; this.i = h.i; this.count = h.count; this.touched++; }
  private push(op: Omit<Op, 'key'>, key = newKey(), changes = true) {
    this.touched++;
    this.moved++;
    this.edited ||= changes;
    const on = this.on;
    if (!this.off) this.ops.push({ ...op, key, on: on && !on.stray ? { ...this.refOf(on), round: on.round } : undefined });
    if (this.gone) this.remake();
    this.emit();
    this.pump();
  }

  // ---- 和服务端对话：一次一件，先建、再发操作和位置、再取要用的

  private want(want: 'made' | 'sent' | 'more' | 'last') {
    const p = new Promise<void>((done, fail) => { this.waiting.push({ done, fail, want }); });
    p.catch(() => {}); // 没人等也不算没接住
    return p;
  }
  private ask(want: 'made' | 'more' | 'last') { const p = this.want(want); if (this.gone) this.remake(); this.pump(); return p; }
  /** 都发出去了再返回，接力前用。 */
  sent(): Promise<void> { const p = this.want('sent'); this.pump(); return p; }
  /** 换了账号：不再和服务端说话。 */
  close() { this.left = this.gone = true; clearTimeout(this.timer); this.settleAll(new Error('已经换了账号')); }
  private settle(...want: string[]) {
    const now = this.waiting.filter((x) => want.includes(x.want));
    this.waiting = this.waiting.filter((x) => !want.includes(x.want));
    now.forEach((x) => x.done());
  }
  private settleAll(e: unknown) { const all = this.waiting; this.waiting = []; all.forEach((x) => x.fail(e)); }
  /** 网回来了，马上再试。 */
  wake() { this.fails = 0; clearTimeout(this.timer); this.timer = undefined; this.pump(); }

  private flying = ''; // 正在路上的那批里，最后一次换模式
  private low() {
    if (this.dry === this.spot()) return false;
    let n = 0;
    for (let k = this.i + 1; k < this.songs.length && n < LOW; k++) if (!this.songs[k].why) n++;
    const on = this.on;
    return !!on && n < LOW && this.songs.length - this.i < TRIES * AFTER && on.slot !== undefined && this.songs.length - this.i - 1 < (this.count > 1 && this.mode !== 'order' ? this.count : 0) + this.count - 1 - on.index;
  }

  private pump() { if (!this.busy && this.timer === undefined) void this.run(); }
  private async run() {
    this.busy = true;
    let refreshed = false;
    try {
      for (;;) {
        if (this.off || this.gone) { this.settleAll(new Error(this.off ? '服务端还没有这个功能' : '列表已经不在了')); break; }
        if (this.shared) {
          if (this.left) break;
          if (this.told !== this.moved || this.ops.some((op) => !this.borrowed.has(op))) {
            const id = this.id;
            const keep = (await this.host.claimSession?.(id)) === true;
            if (this.left || this.id !== id) continue;
            if (!keep) {
              this.ops = this.ops.filter((op) => !this.borrowed.has(op));
              this.remake();
            } else {
              await this.readAround(); // 接管原会话前先同步最新的 seq 和窗口；断网重试时也先同步
            }
            this.borrowed.clear();
            this.shared = false;
            this.emit();
            continue;
          }
          this.settle('sent', 'made');
          if (!this.waiting.length) break;
          // 未补发的编辑不能拼旧窗口。翻页对不上时只重新对齐一次，原页一直改也能结束。
          if (this.ops.length || this.around && refreshed) { this.lastPage = undefined; this.settle('more', 'last'); break; }
          if (this.around) { refreshed = true; await this.readAround(); }
          else if (this.waiting.some((x) => x.want === 'last')) await this.readLast();
          else await this.readMore();
          this.fails = 0;
          continue;
        }
        if (!this.id) {
          if (this.left || this.held) break;
          await this.create();
        } else if (this.left && this.drop) {
          await this.host.ask('DELETE', `${BASE}/${this.id}`);
          break;
        } else if (this.ops.length || this.told !== this.moved && this.where()) await this.post();
        else if (this.left) break;
        else {
          this.told = this.moved;
          this.settle('sent', 'made');
          if (this.waiting.some((x) => x.want === 'last')) await this.readLast();
          else if (this.around) await this.readAround();
          else if (this.waiting.length || this.low()) await this.readMore();
          else break;
        }
        this.fails = 0;
      }
    } catch (e) {
      if ((e as DOMException).name === 'AbortError') { this.settleAll(e); return; } // 换了登录，这份列表已经不归这里管
      this.settleAll(e);
      this.fails++;
      if (this.left && this.fails > 3) return;
      const wait = Math.min(30_000, 1000 * 2 ** Math.min(this.fails - 1, 5));
      this.timer = setTimeout(() => { this.timer = undefined; this.pump(); }, (e as Problem).status === 401 ? 30_000 : wait);
    } finally { this.busy = false; }
  }

  private async create() {
    const make = this.make;
    if (!make) { this.gone = true; return; }
    let v: View;
    try {
      v = await this.host.ask<View>('POST', BASE, { ...make, key: this.key });
    } catch (e) {
      const p = e as Problem;
      if ((e as DOMException).name === 'AbortError' || passing(p) || p.status === 401) throw e;
      if (p.code === 'stale_create') { this.gone = true; this.settleAll(e); return; } // 晚到的重发：丢掉，手里的照放
      if (unknown(p)) {
        this.off = true;
        const text = '服务端版本太旧，只能放到眼前这几首。升级 TrackFerry 后就能整份播放';
        if (this.on) this.host.said(text);
        this.settleAll(new Error(text));
        this.emit();
        return;
      }
      if (this.left) { this.id = ''; this.off = true; return; }
      // 来源变了，或者点的那首已不在里面：手里有歌就用手里的建
      if (this.on && make.source.type !== 'songs') { this.host.said(p.message || '这份列表没能建好'); this.remake(true); return; }
      this.off = true;
      if (this.on) this.host.said(p.message || '这份列表没能建好');
      this.settleAll(e);
      return;
    }
    this.id = v.id;
    this.begin = v.position_ms;
    this.seq = Math.max(this.seq, v.seq);
    this.round = v.round;
    this.list = v.list || this.list;
    this.playlist_id = v.playlist_id ?? this.playlist_id;
    this.slots.clear();
    for (const x of v.window ?? []) if (x.round === v.round) this.slots.set(songID({ track_id: x.id, online: x.online }), x.slot);
    if (this.first) this.slots.set(this.first, v.at); // 按名字找的歌，服务端给的可能是另一个来源
    const on = this.on;
    // 建的时候按了下一首：以现在放的为准，再报一次
    this.told = !on || this.slots.get(songID(on)) === v.at ? this.moved : this.moved - 1;
    // 建会话期间用户改了列表或模式：先不覆盖本地，等紧接着发完待发操作再同步窗口
    if (!this.ops.length) this.adopt(v);
    else this.emit();
    this.host.made?.(v.id);
    this.settle('made');
  }

  private get suppliedSongs() {
    const songs = this.make?.source.type === 'songs' ? this.make.source.songs as Wire[] : undefined;
    return this.make?.follow && songs?.length === 1 ? undefined : songs; // 单点一首后面接的是服务端的随机歌
  }

  /** 记下已确认的编辑，没发完的只在重建时算进去。手选和旧版迁移的歌没有别的来源，直接改在整份里。 */
  private rememberSongs(ops: Op[]) {
    const make = this.make, original = this.suppliedSongs;
    if (!make || !ops.some((x) => x.op !== 'mode')) return;
    if (!original) { this.past = [...this.past, ...stripped(ops.filter((x) => x.op !== 'mode'))]; return; }
    const songs = original.slice();
    const index = (id?: string) => songs.findIndex((x) => wireID(x) === id);
    for (const x of ops) {
      if (x.op === 'clear_upcoming') {
        const on = songs[index(x.on?.id)];
        if (on) songs.splice(0, songs.length, on);
      } else if (x.op === 'insert') {
        const song = x.source!.songs[0], old = index(wireID(song));
        if (old >= 0) songs.splice(old, 1);
        songs.splice(x.where === 'end' ? songs.length : index(x.on?.id) + 1, 0, song);
      } else if (x.entry) {
        const at = index(x.entry.id);
        if (at < 0) continue;
        if (x.op === 'remove') songs.splice(at, 1);
        if (x.op === 'swap') songs[at] = x.song!;
        if (x.op === 'move') {
          const [song] = songs.splice(at, 1);
          songs.splice(index(x.after?.id) + 1, 0, song);
        }
      }
    }
    this.make = { ...make, source: { ...make.source, songs } };
  }

  /** 会话没了，用新的 key 重建。 */
  private remake(hand = false) {
    this.id = '';
    this.key = newKey();
    this.gone = false;
    this.dry = '';
    this.slots.clear();
    const on = this.on;
    if (!on) { this.gone = true; return; }
    const at = this.host.position(), mine = this.songs.filter((x) => x.round === on.round);
    const whole = mine.length >= this.count;
    const base = { mode: this.mode, position_ms: Math.max(0, Math.round(at.ms)), list: this.list };
    if (!whole && this.suppliedSongs) this.rememberSongs(this.ops);
    const start = whole ? -1 : this.suppliedSongs?.findIndex((x) => wireID(x) === songID(on)) ?? -1;
    if (start >= 0 && this.make) {
      this.make = { ...base, source: this.make.source, start, follow: this.make.follow };
      this.ops = [];
      this.edited = false;
    } else if (!hand && this.make && this.make.source.type !== 'songs' && (!this.edited || !whole)) {
      this.make = { ...base, source: this.make.source, follow: this.make.follow, ...(on.track_id ? { track_id: on.track_id } : { online: on.online }) };
      // 按原来源重建：做过的和待发的编辑都再做一遍（模式已写入 base）
      this.ops = [...this.past, ...stripped(this.ops.filter((x) => x.op !== 'mode'))];
      this.edited = this.ops.length > 0;
    } else {
      const songs = mine.filter((x) => !x.why || x === on);
      this.make = { ...base, source: { type: 'songs', songs: songs.map(wire), dealt: this.mode === 'shuffle' || undefined }, start: songs.indexOf(on), follow: this.alone || undefined };
      this.ops = []; // 手里的已经改过了
      this.edited = false;
    }
    this.past = [];
    this.first = songID(on);
    this.songs = this.songs.map((x) => ({ ...x, slot: undefined }));
  }

  private refOf(x: HereSong): Ref { const id = songID(x); return { slot: x.slot ?? this.slots.get(id), id }; }
  private slotOf(x: Ref) { return x.slot ?? this.slots.get(x.id) ?? this.songs.find((y) => y.slot !== undefined && songID(y) === x.id)?.slot; }
  private where() {
    const on = this.on;
    if (!on || on.stray || this.turned) return null;
    const slot = this.slotOf(this.refOf(on));
    if (slot === undefined) return null;
    const { ms, paused } = this.parting ?? this.host.position();
    return { op: 'at', slot, round: on.round ?? this.round, position_ms: Math.max(0, Math.round(ms)), seq: ++this.seq, paused };
  }

  private async post() {
    const sending = this.ops.slice(0, this.one ? 1 : 80);
    let said = '';
    const told = this.moved, ops: Record<string, unknown>[] = [];
    for (const { on, entry, after, ...x } of sending) {
      // 条目号还不知道（前面刚插的，或重建后在窗口外）就说是哪首，服务端做到这一步时再找
      const there = on && this.slotOf(on), spot = `${there ?? on?.id}/${on?.round}`;
      const slot = entry && this.slotOf(entry), to = after && this.slotOf(after);
      if (on && spot !== said) { said = spot; ops.push({ op: 'at', slot: there, entry: there === undefined ? named(on.id) : undefined, round: on.round ?? this.round, position_ms: 0, seq: ++this.seq }); }
      ops.push({ ...x, slot, entry: entry && slot === undefined ? named(entry.id) : undefined, after: to, after_entry: after && to === undefined ? named(after.id) : undefined });
    }
    const at = sending.length === this.ops.length || this.one ? this.where() : null;
    if (at) ops.push(at);
    const done = () => { this.ops = this.ops.filter((x) => !sending.includes(x)); };
    if (!ops.length) { done(); this.told = told; return; }
    let v: View;
    this.flying = sending.filter((x) => x.op === 'mode').pop()?.key ?? '';
    try {
      v = await this.host.ask<View>('POST', `${BASE}/${this.id}/ops`, { rev: this.rev, check: this.check, ops });
    } catch (e) {
      const p = e as Problem;
      if ((e as DOMException).name === 'AbortError' || passing(p) || p.status === 401) throw e;
      if (p.code === 'no_session') { this.lost(); return; }
      if (sending.length > 1) { this.one = true; return; }
      done();
      this.one = false;
      this.told = told;
      this.turned = '';
      this.around = true;
      if (sending.length) this.host.said(p.message || '列表没能改好');
      return;
    } finally { this.flying = ''; }
    this.rememberSongs(sending);
    done();
    if (!this.ops.length) this.one = false;
    this.told = told;
    this.seq = Math.max(this.seq, v.seq);
    this.round = v.round;
    for (const x of v.window ?? []) if (x.round === v.round) this.slots.set(songID({ track_id: x.id, online: x.online }), x.slot);
    // 放的是刚插进来的，这一批还说不出是哪条：现在知道了，补报
    if (!at && this.where()) this.moved++;
    const lost = !!at && !!v.gone?.includes(at.slot);
    if (lost && v.round !== at.round && this.on?.slot === at.slot && this.on.round === at.round) {
      // 条目还在，只是轮次对不上（断网时自己转了几轮）：按服务端的轮次再报一次
      this.songs = this.songs.map((x, k) => (k === this.i ? { ...x, round: v.round } : x));
      this.around = true;
      this.moved++;
      return;
    }
    if (this.turned && sending.some((x) => x.key === this.turned)) {
      this.turned = '';
      if (v.step !== 'keep' || v.gone?.length) {
        this.songs = [];
        this.adopt(v);
        if (v.step === 'stop' || !this.songs.length) this.host.stop(); else this.host.play();
        return;
      }
    }
    // 后面还有没发的：答复里没有它们，等发完那批再换；rev 不动，下次还会给
    if (v.window && !this.ops.length) this.adopt(v, lost ? at.slot : undefined);
  }

  private lost() {
    if (this.left) { this.id = ''; this.gone = true; return; }
    if (this.host.position().paused && !this.ops.length) { this.id = ''; this.gone = true; return; } // 停着，等再用到时重建
    this.remake();
  }
  private async read(query: string): Promise<View | null> {
    try { return await this.host.ask<View>('GET', `${BASE}/${this.id}/window?${query}`); } catch (e) {
      if ((e as Problem).code !== 'no_session') throw e;
      this.around = false;
      if (this.shared && this.told === this.moved) { this.settleAll(e); return null; }
      this.lost();
      return null;
    }
  }
  private async readAround() {
    const slot = this.on && !this.on.stray ? this.slotOf(this.refOf(this.on)) : undefined;
    const v = await this.read(`before=${BEFORE}&after=${AFTER}${slot === undefined ? '' : `&around=${slot}`}`);
    if (!v) return;
    this.around = false;
    this.seq = Math.max(this.seq, v.seq);
    if (this.ops.length) { this.around = true; return; }
    if (this.on && slot !== undefined && v.round !== (this.on.round ?? v.round)) this.songs = this.songs.map((x, k) => (k === this.i ? { ...x, round: v.round } : x));
    this.adopt(v, v.gone?.[0]);
    if (!this.shared) this.settle('more');
  }
  private matches(v: View) {
    return v.rev === this.rev && v.check === this.check && (!this.shared || v.round === this.round);
  }
  private async readMore() {
    const tail = this.songs.filter((x) => x.slot !== undefined).pop(), spot = this.spot();
    // 服务端在哪一轮和手里的接不上：整段重取
    if (!tail || tail.round! < this.round || tail.round! > this.round + 1) { this.around = true; return; }
    const v = await this.read(`from=${(tail.round! - this.round) * this.count + tail.index + 1}&limit=${AFTER}`);
    if (!v) return;
    if (this.ops.length || this.spot() !== spot) return;
    if (!this.matches(v)) { this.around = true; return; }
    const seen = new Set(this.songs.map((x) => x.key));
    const add = (v.window ?? []).map((x) => this.keyed(songOf(x), seen));
    if (!add.length) this.dry = this.spot();
    const cut = Math.max(0, this.i - 2 * BEFORE);
    this.songs = [...this.songs.slice(cut), ...add];
    this.i -= cut;
    this.settle('more');
    this.emit();
  }
  private async readLast() {
    const from = Math.max(0, this.count - BEFORE), v = await this.read(`from=${from}&limit=${this.count - from}`);
    if (!v) return;
    if (this.shared && !this.matches(v)) { this.around = true; return; }
    const seen = new Set<string>();
    this.lastPage = { ...this, songs: (v.window ?? []).map((x) => this.keyed(songOf(x), seen)), i: 0 };
    this.settle('last');
  }

  /** 每首在页面上的标识：同一条、同一轮总是同一个，换窗口时不会闪。 */
  private keyed(x: HereSong, seen: Set<string>) {
    x.key = `${songID(x) || `s${x.slot}`}${x.round ? `@${x.round}` : ''}`;
    if (seen.has(x.key)) x.key += `.${x.slot}`;
    seen.add(x.key);
    return x;
  }

  /** 换成服务端给的一段，正在放的不变。gone 是已经不在列表里的条目。 */
  private adopt(v: View, gone?: number) {
    if (!v.window) return;
    const was = this.songs, on = this.on, same = this.shared ? this.matches(v) : v.check === this.check;
    const round = on?.round ?? v.round;
    const slot = !on || on.stray ? undefined : this.slotOf(this.refOf(on)) ?? v.window.find((x) => x.round === round && songID({ track_id: x.id, online: x.online }) === songID(on))?.slot;
    let i = on ? v.window.findIndex((x) => x.slot === slot && x.round === round) : v.window.findIndex((x) => x.slot === v.at && x.round === v.round);
    if (i < 0 && slot !== undefined && slot !== gone) { this.around = true; return; } // 这一段里没有正在放的那首，按它再取
    const seen = new Set(on ? [on.key] : []);
    const songs = v.window.map((x, k) => {
      const song = songOf(x);
      if (!on || k !== i) return this.keyed(song, seen);
      // 正在放的那首保留原来的标识和时长，音频还认它
      return { ...song, key: on.key, title: song.title || on.title, duration_ms: song.duration_ms || on.duration_ms, album_id: song.album_id ?? on.album_id, why: undefined };
    });
    if (on && i < 0) { // 正在放的被别处删了：把它放完，再从服务端停的那首接着
      i = Math.max(0, v.window.findIndex((x) => x.slot === v.at && x.round === v.round));
      songs.splice(i, 0, { ...on, slot: undefined, round: v.round, index: v.window[i]?.index ?? 0, stray: true });
    } else if (same && v.mode === this.syncedMode && v.total === this.count && this.edited) { // 面板翻出来的那一长段还对得上，接在后面
      const tail = songs[songs.length - 1], at = tail ? was.findIndex((x) => x.slot !== undefined && x.slot === tail.slot && x.round === tail.round && x.index === tail.index) : -1;
      if (at >= 0 && was.every((x) => x.slot !== undefined)) {
        const has = new Set(songs.map((x) => `${x.slot}@${x.round}`));
        const more = was.slice(at + 1);
        if (more.every((x) => !has.has(`${x.slot}@${x.round}`))) songs.push(...more);
      }
    }
    this.songs = songs;
    this.i = Math.max(0, i);
    this.count = v.total;
    this.mode = v.mode;
    this.syncedMode = v.mode;
    this.round = v.round;
    this.rev = v.rev;
    this.seq = Math.max(this.seq, v.seq);
    this.check = v.check ?? '';
    this.list = v.list || this.list;
    this.playlist_id = v.playlist_id ?? this.playlist_id;
    this.emit();
  }
}
