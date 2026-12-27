import type { MVFolders, MVItem } from './api.ts';

// 歌曲的 MV：这个浏览器放不放得了、选哪一个，以及看的时候原来的歌怎么停、看完怎么接。
// 这里不碰页面和播放器，真正的暂停、继续由调用的人给进来，方便测试。

/** 浏览器对一种格式的说法，就是 canPlayType；空字符串是放不了。 */
export type Can = (type: string) => string;

const boxes: Record<string, string> = { mp4: 'video/mp4', mov: 'video/quicktime', mkv: 'video/x-matroska', webm: 'video/webm', avi: 'video/x-msvideo', ts: 'video/mp2t', mpeg: 'video/mpeg', wmv: 'video/x-ms-wmv', flv: 'video/x-flv' };
const pictures: Record<string, { name: string; types: string[] }> = {
  h264: { name: 'H.264', types: ['video/mp4; codecs="avc1.640028"'] },
  hevc: { name: 'HEVC（H.265）', types: ['video/mp4; codecs="hvc1.1.6.L120.90"', 'video/mp4; codecs="hev1.1.6.L120.90"'] },
  av1: { name: 'AV1', types: ['video/mp4; codecs="av01.0.08M.08"'] },
  vp9: { name: 'VP9', types: ['video/webm; codecs="vp9"', 'video/mp4; codecs="vp09.00.40.08"'] },
  vp8: { name: 'VP8', types: ['video/webm; codecs="vp8"'] },
  mpeg4: { name: 'MPEG-4', types: ['video/mp4; codecs="mp4v.20.9"'] },
};
const sounds: Record<string, { name: string; types: string[] }> = {
  aac: { name: 'AAC', types: ['audio/mp4; codecs="mp4a.40.2"'] },
  mp3: { name: 'MP3', types: ['audio/mpeg'] },
  opus: { name: 'Opus', types: ['audio/webm; codecs="opus"', 'audio/ogg; codecs="opus"', 'audio/mp4; codecs="opus"'] },
  vorbis: { name: 'Vorbis', types: ['audio/webm; codecs="vorbis"', 'audio/ogg; codecs="vorbis"'] },
  flac: { name: 'FLAC', types: ['audio/flac', 'audio/mp4; codecs="flac"'] },
  ac3: { name: 'AC3', types: ['audio/mp4; codecs="ac-3"'] },
  eac3: { name: 'E-AC3', types: ['audio/mp4; codecs="ec-3"'] },
  dts: { name: 'DTS', types: ['audio/mp4; codecs="dtsc"'] },
  truehd: { name: 'TrueHD', types: ['audio/mp4; codecs="mlpa"'] },
};

export interface Verdict {
  /** yes：能放；try：说不准，放放看；no：放不了 */
  fit: 'yes' | 'try' | 'no';
  /** 放不了的是哪一样 */
  part?: 'picture' | 'sound' | 'box';
  /** 那一样叫什么 */
  what?: string;
}

/** 开始之前就要判断：声音不认识时，浏览器常常照样出画面，既没声音也不报错。 */
export function verdict(v: Pick<MVItem, 'container' | 'video' | 'audio'>, can: Can): Verdict {
  const known = (types: string[]) => types.some((t) => can(t) !== '');
  const picture = pictures[v.video], sound = sounds[v.audio];
  if (picture && !known(picture.types)) return { fit: 'no', part: 'picture', what: picture.name };
  if (sound && !known(sound.types)) return { fit: 'no', part: 'sound', what: sound.name };
  const box = boxes[v.container];
  // Chromium 能放 MOV，却不肯承认，所以只当说不准。
  if (box && can(box) === '') return v.container === 'mov' ? { fit: 'try' } : { fit: 'no', part: 'box', what: v.container.toUpperCase() };
  return { fit: picture && (sound || !v.audio) ? 'yes' : 'try' };
}

const rank = { yes: 0, try: 1, no: 2 };
/** 先选放得了的，再选清晰的；一样时听服务端的，它把默认的排在第一个。 */
export function choose(items: MVItem[], can: Can): MVItem | null {
  const fits = items.map((v) => ({ v, r: rank[verdict(v, can).fit] })).filter((x) => x.r < 2);
  fits.sort((a, b) => a.r - b.r || b.v.width * b.v.height - a.v.width * a.v.height);
  return fits[0]?.v ?? null;
}

/** 为什么放不了，说给听歌的人。 */
export function whyNot(v: Pick<MVItem, 'container' | 'video' | 'audio'>, can: Can): string {
  const { fit, part, what } = verdict(v, can);
  if (fit !== 'no') return '这个浏览器解不开这个 MV，文件也可能不完整。';
  if (part === 'sound') return `这个 MV 的声音是 ${what} 格式，这个浏览器只能放出画面，放不出声音。`;
  if (part === 'picture') return `这个 MV 的画面是 ${what} 格式，这个浏览器放不了。`;
  return `这个 MV 是 ${what} 文件，这个浏览器打不开。`;
}

/** 清晰度的叫法。电影画幅上下裁过，按宽来算；竖屏的反过来。 */
export function sharpness(width: number, height: number): string {
  const long = Math.max(width, height), short = Math.min(width, height);
  if (!short) return '';
  if (long >= 3800) return '4K';
  for (const [edge, name] of [[2500, 1440], [1900, 1080], [1270, 720]]) if (long >= edge || short >= name) return `${name}p`;
  return `${short}p`;
}

/** 手机横屏看这个比例的视频时，默认要不要铺满屏宽（上下略裁）。竖版、4:3，或铺满裁掉超过四分之一时默认完整画面。 */
export function autoCropMV(videoRatio: number, viewRatio: number): boolean {
  if (!(videoRatio > 1.4) || !(viewRatio > 1)) return false;
  const keep = Math.min(videoRatio / viewRatio, viewRatio / videoRatio);
  return 1 - keep <= 0.25;
}

/** 正在别的设备上放着的同一首歌。 */
export interface Far {
  name: string;
  /** 停下来，确认停了才算成 */
  stop(): Promise<void>;
  /** 现在怎样：held 真停在这首；playing 在响；busy 小爱在说话、正要接着放，说不准；gone 已经不在了；other 换了别的歌 */
  state(): 'held' | 'playing' | 'busy' | 'gone' | 'other';
  resume(): Promise<void>;
  next(): Promise<void>;
}
export interface Player {
  /** 本机队列里眼前这首；没有是 null */
  song(): { key: string; track?: number; on: boolean; count: number } | null;
  toggle(): void;
  next(): void;
}

export interface Leave {
  readonly far: Far | null;
  /** 请别处的歌停下，确认停稳了才有结果；失败了可以再叫一次，已经停了的不再去请。本机的歌当场就停了，不用等。 */
  hush(): Promise<void>;
  /** 中途关掉：回到原来的歌和秒数 */
  back(): void;
  /** 完整看完：原来放着这首的放下一首，原来就停着的还停着，从别处点进来的回到原来的歌 */
  done(): void;
  /** 什么都不接：歌已经在别处响了，或睡眠定时到了 */
  drop(): void;
  /** 看的人自己按了播放或暂停，以最后一次为准：停着的，关掉或看完都不再响 */
  want(on: boolean): void;
  readonly wants: boolean;
  /** 关掉后马上又重开：收回还没办成的「接着放」，把停歌的记录交给下一次；没有可收回的是 null */
  recall(): Carry | null;
  readonly over: boolean;
}
/** 上一次交过来的：哪台设备、它放的是哪首、请它停到哪一步；sent 是已经发出去的「接着放」，要等它办完再停。 */
export interface Carry { far: Far; track: number; quiet: Promise<void> | null; sent: Promise<void> | null }

/** 让正在放的歌停下，给 MV 让出声音，并记住怎么回去。必须在点击当中调用。 */
export function leave(track: number, player: Player, far: Far | null, tell: (text: string) => void, again: () => Far | null = () => null, carry: Carry | null = null): Leave {
  const song = player.song();
  const was = !!song?.on, mine = !!song && song.track === track;
  if (was) player.toggle();
  let refused = false; // 上次没请停
  const asked = (p: Promise<void>) => p.catch((e) => { quiet = null; refused = true; throw e; });
  let quiet: Promise<void> | null = null; // 没请它停过，就不用管它
  let farTrack = track, sent: Promise<void> | null = null, waiting = false; // waiting：等它停稳，还没请它接着放
  if (carry) {
    ({ far, track: farTrack } = carry);
    if (carry.quiet) { quiet = asked(carry.quiet); quiet.catch(() => {}); }
  }
  let over = false, wants = true;
  const once = (f: () => void) => () => { if (!over) { over = true; f(); } };
  /** 停的时候是哪首，现在还是哪首、还停着，才动它。 */
  const same = () => { const now = player.song(); return !!now && !!song && now.key === song.key && !now.on; };
  const resume = () => { if (was && wants && same()) player.toggle(); };
  const farGoes = (f: Far, how: 'resume' | 'next') => { waiting = !!quiet; void quiet?.then(async () => {
    if (!waiting) return; // 又重开了，不接
    waiting = false;
    const state = f.state();
    if (state === 'gone') tell(`${f.name}上的歌已经停了，要听就重新点一次`);
    if (state === 'gone' || state === 'other') return;
    const going = f[how]().catch((e: Error) => tell(`${f.name}没能接着放：${e.message}`));
    if (how === 'resume') sent = going;
    await going;
    sent = null;
  }, () => { waiting = false; }); };
  return {
    get far() { return far; },
    hush: () => {
      if (quiet) return quiet;
      const state = refused ? far?.state() : undefined; // 再试时可能已经有人把它停了，或换了别的歌
      if (state === 'gone' || state === 'other') { far = again(); farTrack = track; }
      const f = far, before = carry?.sent;
      return quiet = asked(!f || state === 'held' ? Promise.resolve() : before ? before.then(() => f.stop()) : f.stop());
    },
    back: once(() => { resume(); if (far && wants) farGoes(far, 'resume'); }),
    done: once(() => {
      if (!wants) return;
      if (far && quiet) { farGoes(far, farTrack === track ? 'next' : 'resume'); if (!mine) resume(); return; }
      if (!mine) resume();
      else if (was && same() && player.song()!.count > 1) player.next(); // 只有这一首时没有下一首，就停在这里
    }),
    drop: once(() => {}),
    want(on) { wants = on; },
    get wants() { return wants; },
    recall() {
      if (!far || !waiting && !sent) return null;
      const got = { far, track: farTrack, quiet: waiting ? quiet : null, sent };
      waiting = false;
      sent = null;
      return got;
    },
    get over() { return over; },
  };
}

/** 要加的文件夹为什么没有单独保存，说给管理员听。before、after 是保存前后的「MV 文件夹」，auto 是自动找的音乐文件夹。 */
export function coveredWhy(dir: string, auto: string[], before: string[], after: string[]): string {
  const last = (d: string) => d.split('/').filter(Boolean).pop() ?? d;
  if (auto.some((d) => inside(dir, d))) return `「${last(dir)}」在音乐文件夹里，已经会自动找，不用加。`;
  const holder = after.find((d) => inside(dir, d));
  if (!holder) return `「${last(dir)}」没有保存。`;
  if (inside(holder, dir)) return `「${last(dir)}」已经添加过了。`;
  return before.some((d) => inside(d, dir) && inside(dir, d)) ? `原来的「${last(dir)}」已包含在「${last(holder)}」里。` : `「${last(dir)}」已经包含在「${last(holder)}」里，不用加。`;
}
/** dir 就是 parent，或者在它里面。 */
export function inside(dir: string, parent: string): boolean {
  const [a, b] = [dir, parent].map((d) => d.replace(/\/+$/, '') + '/');
  return a.startsWith(b);
}

/** 扫 MV 文件夹时的再取间隔：前几次快一些，大文件夹放慢到 5 秒继续等，不自己放弃。 */
export const mvScanWaits = [1000, 1000, 1500, 2000, 3000, 5000] as const;

export interface MVScanWatch {
  /** 拿到新结果（打开页面或保存后）；还在扫就继续等，扫完或旧服务端没带 scanning 就停。 */
  feed(res: MVFolders, opts?: { saved?: boolean }): void;
  /** 页面切到后台先不问，回到前台立刻核对一次。 */
  visible(shown: boolean): void;
  /** 立刻停止等待，不再发请求。 */
  stop(): void;
}

/** 在扫描 MV 文件夹期间按退避间隔再取，扫完、出错或关掉页面立刻停下。 */
export function watchMVScan(opts: {
  fetch: () => Promise<MVFolders>;
  onData: (res: MVFolders) => void;
  onRefresh: () => void;
  onError: (err: Error) => void;
  waits?: readonly number[];
  hidden?: () => boolean;
}): MVScanWatch {
  const waits = opts.waits ?? mvScanWaits;
  const hidden = opts.hidden ?? (() => typeof document !== 'undefined' && document.hidden);
  const countOf = (r: MVFolders) => r.folders.reduce((n, f) => n + f.videos, 0) + (r.auto ?? []).reduce((n, f) => n + f.videos, 0);
  let timer: ReturnType<typeof setTimeout> | null = null;
  let gen = 0, step = 0, waiting = false, inFlight = false;
  let prevCount: number | null = null;
  const clear = () => { if (timer !== null) { clearTimeout(timer); timer = null; } };
  const schedule = () => {
    clear();
    if (!waiting || inFlight || hidden()) return;
    const ms = waits[Math.min(step, waits.length - 1)];
    const myGen = gen;
    timer = setTimeout(() => { timer = null; poll(myGen); }, ms);
  };
  const poll = (myGen: number) => {
    if (!waiting || myGen !== gen || inFlight || hidden()) return;
    inFlight = true;
    step++;
    void opts.fetch().then((res) => {
      if (myGen === gen) inFlight = false;
      if (!waiting || myGen !== gen) return;
      const count = countOf(res), grew = prevCount !== null && count !== prevCount;
      prevCount = count;
      opts.onData(res);
      if (res.scanning) {
        if (grew) opts.onRefresh();
        schedule();
      } else {
        waiting = false;
        clear();
        opts.onRefresh();
      }
    }, (e: unknown) => {
      if (myGen === gen) inFlight = false;
      if (!waiting || myGen !== gen) return;
      waiting = false;
      clear();
      opts.onError(e instanceof Error ? e : new Error(String(e)));
    });
  };
  return {
    feed(res, { saved = false } = {}) {
      const wasWaiting = waiting;
      gen++;
      inFlight = false;
      clear();
      prevCount = countOf(res);
      if (res.scanning) {
        waiting = true;
        step = 0;
        if (saved) opts.onRefresh();
        schedule();
      } else {
        waiting = false;
        if (saved || wasWaiting) opts.onRefresh();
      }
    },
    visible(shown) {
      if (!waiting) return;
      if (!shown) { clear(); return; }
      if (timer === null && !inFlight) poll(gen);
    },
    stop() {
      gen++;
      waiting = false;
      inFlight = false;
      clear();
    },
  };
}
