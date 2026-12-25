import { Fragment, useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { playerScope } from '../experience';
import { useSession } from '../session';
import { api, ApiError, type LayerName, type LyricCandidate, type LyricResolved } from '../api';
import { stopLabel } from '../route';
import { SourceIcon } from './SourceIcon';
import { length } from '../copy';
import { position, type Sounding } from '../live';
import { lineAt, parseLRC, plainLyrics, progressOf, restAt, type Line } from '../lyrics';
import { Fish } from './Fish';
import { Sheet } from './Sheet';
import { useToast } from './Toast';
import type { MediaRange } from '../media-clock';

export interface Words {
  lines: Line[];
  timed: boolean;
  /** How much sooner the lines come, in ms. */
  offset: number;
  setOffset: (ms: number) => void;
  saveError?: boolean;
  /** The platform they came from, when the song has none of its own. */
  from?: string;
  origin?: 'builtin' | 'online' | '';
  choice?: string;
  trackID?: number;
  onlineKey?: string;
  applyResolved?: (res: LyricResolved) => void;
}

/** The words of a library or online song; null until they are known, or when there are none. */
/** Sets a custom property on one element, only when it changed. */
function mark(el: HTMLElement | undefined, name: string, value: string) {
  if (el && el.style.getPropertyValue(name) !== value) el.style.setProperty(name, value);
}

function lyricsTrackKey(trackID?: number, online?: string): string {
  return trackID ? `t${trackID}` : online ?? '';
}

export function useWords(trackID?: number, online?: string): Words | null {
  const key = lyricsTrackKey(trackID, online);
  const { isAdmin } = useSession();
  const localOffset = playerScope() && !isAdmin ? `trackferry.offset.${playerScope()}.${key}` : '';
  const [got, setGot] = useState<{ id: string; lines: Line[]; timed: boolean; offset: number; from: string; origin: 'builtin' | 'online' | ''; choice: string } | null>(null);
  const writes = useRef(new Map<number, { timer?: ReturnType<typeof setTimeout>; pending?: number; saving: boolean }>());
  const [saveError, setSaveError] = useState<number>();
  const applyResolved = useCallback((r: LyricResolved) => {
    const lines = parseLRC(r.lyrics ?? '');
    setGot((prev) => {
      let offset = r.offset_ms ?? prev?.offset ?? 0;
      if (localOffset) { try { offset = Number(localStorage.getItem(localOffset) ?? offset); } catch {} }
      return {
        id: key,
        lines: lines.length ? lines : plainLyrics(r.lyrics ?? ''),
        timed: lines.length > 0,
        offset,
        from: r.from ?? '',
        origin: r.origin ?? (r.from ? 'online' : 'builtin'),
        choice: r.choice ?? prev?.choice ?? 'auto',
      };
    });
  }, [key, localOffset]);
  useEffect(() => {
    if (!key) return;
    let on = true, timer: ReturnType<typeof setTimeout> | undefined;
    // 歌刚开始放时服务器正忙着找这首，歌词可能一时读不到：隔几秒再问，最多问四次
    const ask = (n: number) => (trackID ? api.lyrics(trackID) : api.onlineLyrics(online!)).then((r) => {
      if (!on) return;
      // 按歌名找的歌：开头那会儿还不知道放的是哪一份，空着回来的过一会儿再问一次
      if (!r.lyrics?.trim() && online?.startsWith('name:') && n < 2) { timer = setTimeout(() => ask(2), 8_000); return; }
      const lines = parseLRC(r.lyrics ?? '');
      let offset = r.offset_ms ?? 0;
      if (localOffset) { try { offset = Number(localStorage.getItem(localOffset) ?? offset); } catch {} }
      setGot({ id: key, lines: lines.length ? lines : plainLyrics(r.lyrics ?? ''), timed: lines.length > 0, offset, from: r.from ?? '', origin: r.origin ?? (r.from ? 'online' : 'builtin'), choice: r.choice ?? 'auto' });
    }).catch(() => { if (on && n < 3) timer = setTimeout(() => ask(n + 1), [3_000, 8_000, 20_000][n]); });
    ask(0);
    return () => { on = false; clearTimeout(timer); };
  }, [key]); // eslint-disable-line react-hooks/exhaustive-deps
  const setOffset = useCallback((ms: number) => {
    const to = Math.max(-60000, Math.min(60000, ms));
    setGot((g) => g?.id === key ? { ...g, offset: to } : g);
    if (localOffset) { try { localStorage.setItem(localOffset, String(to)); } catch {} return; }
    // An online song's lyrics move for this listen only: there is no song of the library to keep it on.
    if (!trackID) return;
    setSaveError(undefined);
    const jobs = writes.current;
    const job = jobs.get(trackID) ?? { saving: false };
    jobs.set(trackID, job);
    if (job.timer) clearTimeout(job.timer);
    job.pending = to;
    const flush = async () => {
      job.timer = undefined;
      if (job.saving || job.pending === undefined) return;
      const value = job.pending;
      job.pending = undefined;
      job.saving = true;
      try {
        await api.setLyricsOffset(trackID, value);
      } catch {
        if (job.pending === undefined) setSaveError(trackID);
      } finally {
        job.saving = false;
        if (job.pending === undefined) jobs.delete(trackID);
        else if (!job.timer) void flush();
      }
    };
    job.timer = setTimeout(flush, 350);
  }, [trackID, key]);
  useEffect(() => {
    if (!key) return;
    const onPicked = (e: Event) => {
      const detail = (e as CustomEvent<{ key: string; res: LyricResolved }>).detail;
      if (detail?.key === key) applyResolved(detail.res);
    };
    addEventListener('trackferry:lyrics-picked', onPicked);
    return () => removeEventListener('trackferry:lyrics-picked', onPicked);
  }, [key, applyResolved]);
  return key && got?.id === key && got.lines.length
    ? { lines: got.lines, timed: got.timed, offset: got.offset, from: got.from, origin: got.origin, choice: got.choice, trackID, onlineKey: online, applyResolved, setOffset, saveError: !!trackID && saveError === trackID }
    : null;
}

/** 无歌词时的极简手动找词入口：点击打开选词弹窗，采用后实时同步给当前播放页。 */
export function FindLyricsButton({ trackID, onlineKey, title }: { trackID?: number; onlineKey?: string; title?: string }) {
  const [open, setOpen] = useState(false);
  const key = lyricsTrackKey(trackID, onlineKey);
  if (!key) return null;
  const stub: Words = {
    lines: [],
    timed: false,
    offset: 0,
    trackID,
    onlineKey,
    applyResolved: (res) => {
      dispatchEvent(new CustomEvent('trackferry:lyrics-picked', { detail: { key, res } }));
    },
    setOffset: () => {},
    saveError: false,
  };
  return (
    <>
      <button type="button" className="act-btn" aria-haspopup="dialog" aria-label="手动查找歌词" title="手动查找歌词" onClick={() => setOpen(true)}>
        <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <path d="M4 6h11M4 11h8M4 16h6" />
          <circle cx="17.5" cy="15.5" r="3.2" />
          <path d="M20 18l2 2" />
        </svg>
      </button>
      {open && <LyricsPickerSheet words={stub} songTitle={title} close={() => setOpen(false)} />}
    </>
  );
}

const SIZE = 'trackferry.lyrics.size';
const sizes = [{ v: 'small', label: '小' }, { v: '', label: '中' }, { v: 'large', label: '大' }];

/** All of the words. The line being sung stays in view unless the reader has scrolled away; a tap on a line goes there. */
export function LyricSheet({ words, now, big, seek, own, songTitle }: { words: Words; now: Sounding | null; big: boolean; seek?: (ms: number) => void; /** 这首歌实际放的音源：歌词就来自它时不用再注明 */ own?: string; songTitle?: string }) {
  const box = useRef<HTMLOListElement>(null);
  const [i, setI] = useState(-1);
  const line = useRef(-1);
  // The line the music is heading for during an interlude: its dots fill as the interlude passes.
  const [rest, setRest] = useState(-1);
  const resting = useRef(-1);
  const flights = useRef<Animation[]>([]);
  const [free, setFree] = useState(false);
  const [tools, setTools] = useState(false);
  const [pickerOpen, setPickerOpen] = useState(false);
  const [size, setSize] = useState(() => { try { return localStorage.getItem(SIZE) ?? ''; } catch { return ''; } });
  const canPick = !!(words.trackID || words.onlineKey);
  const currentSourceBadge = words.origin === 'builtin'
    ? '内置歌词'
    : words.from
      ? (stopLabel[words.from as LayerName] ?? words.from)
      : '网络歌词';
  const { lines, timed, offset } = words;
  const follow = !!now && timed;
  useEffect(() => {
    if (!now || !timed) { line.current = -1; setI(-1); resting.current = -1; setRest(-1); return; }
    let frame = 0;
    let last = -Infinity;
    const sample = (time: number) => {
      if (time - last >= 33) {
        last = time;
        const at = position(now) + offset;
        const next = lineAt(lines, at), r = restAt(lines, next, at), rk = r ? r.next : -1;
        if (next !== line.current) { line.current = next; setI(next); }
        if (rk !== resting.current) { resting.current = rk; setRest(rk); }
        // How far the singing is, as two numbers the styles read: no React work on every frame.
        // Written on the one line that uses each, never on the list: a value set on the list
        // restyles every line thirty times a second, which is what made phones stutter.
        const b = box.current;
        if (b) {
          mark(b.children[rk] as HTMLElement | undefined, '--rest', r ? ((at - r.from) / (r.to - r.from)).toFixed(2) : '0');
          mark(b.children[next] as HTMLElement | undefined, '--p', next >= 0 ? progressOf(lines, next, at).toFixed(2) : '0');
        }
      }
      if (now.phase === 'playing' && !document.hidden) frame = requestAnimationFrame(sample);
    };
    const resume = () => { cancelAnimationFrame(frame); last = -Infinity; sample(performance.now()); };
    resume();
    document.addEventListener('visibilitychange', resume);
    return () => { cancelAnimationFrame(frame); document.removeEventListener('visibilitychange', resume); };
  }, [lines, offset, now?.phase, now?.at, now?.since, now?.read]); // eslint-disable-line react-hooks/exhaustive-deps
  const returnTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useEffect(() => () => clearTimeout(returnTimer.current), []);
  // During an interlude the coming line takes the middle, with its dots.
  const focus = rest >= 0 ? rest : i;
  useEffect(() => () => flights.current.forEach((a) => a.cancel()), []);
  useEffect(() => {
    const b = box.current, el = b?.children[Math.max(focus, 0)] as HTMLElement | undefined;
    if (!b || !el || !follow || free) return;
    const want = focus < 0 ? 0 : el.offsetTop + el.offsetHeight / 2 - b.clientHeight * .42;
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const delta = Math.max(0, Math.min(want, b.scrollHeight - b.clientHeight)) - b.scrollTop;
    flights.current.forEach((a) => a.cancel());
    flights.current = [];
    if (calm || Math.abs(delta) < 1 || Math.abs(delta) > b.clientHeight || typeof el.animate !== 'function') {
      b.scrollTo({ top: want, behavior: calm ? 'auto' : 'smooth' });
      return;
    }
    // Lines move one after another, the upper ones first, like a sheet of paper settling:
    // the box jumps at once and every line in sight is carried from where it was.
    b.scrollTo({ top: want, behavior: 'auto' });
    const from = b.scrollTop - Math.abs(delta) - 40, to = b.scrollTop + b.clientHeight + Math.abs(delta) + 40, at = Math.max(focus, 0);
    for (let k = 0; k < b.children.length; k++) {
      const li = b.children[k] as HTMLElement;
      if (li.offsetTop + li.offsetHeight < from) continue;
      if (li.offsetTop > to) break;
      const lag = Math.max(0, Math.min(9, k - at + 2)) * 42;
      flights.current.push(li.animate([{ translate: `0 ${delta}px` }, { translate: '0 0' }], { duration: 680, delay: lag, easing: 'cubic-bezier(.2, 1.1, .32, 1)', fill: 'backwards' }));
    }
  }, [focus, big, size, follow, free]);
  useEffect(() => { clearTimeout(returnTimer.current); setFree(false); }, [lines]);
  const mine = () => {
    if (!follow) return;
    setFree(true);
    clearTimeout(returnTimer.current);
    returnTimer.current = setTimeout(() => setFree(false), 4000);
  };
  const go = (l: Line) => { clearTimeout(returnTimer.current); setFree(false); seek!(Math.max(0, l.at - offset)); };
  const jump = timed && seek;
  const sized = (v: string) => { setSize(v); try { localStorage.setItem(SIZE, v); } catch { /* for this visit only */ } };
  return (
    <div className={`lyric ${size ? `lyric-${size}` : ''}`}>
      <ol ref={box} className={`sheet-words ${follow ? 'follow' : ''} ${free ? 'free' : ''} ${jump ? 'jump' : ''}`} aria-label="歌词" tabIndex={0} onWheel={mine} onTouchMove={mine} onKeyDown={mine}>
        {lines.map((l, k) => {
          const sung = k === i && rest < 0;
          const words = l.text.split('\n').map((part, j) => (
            <Fragment key={j}>{j > 0 && <br />}<span className="w" dir="auto">{part}</span></Fragment>
          ));
          return (
            <li key={k} className={sung ? 'now' : k === rest ? 'next' : ''} aria-current={k === i || undefined} style={{ '--d': follow ? Math.min(5, Math.abs(k - Math.max(focus, 0))) : 0 } as React.CSSProperties}>
              {k === rest && <span className="rest" aria-hidden="true"><i /><i /><i /></span>}
              {jump ? <button type="button" onClick={() => go(l)} aria-label={`跳到 ${length(l.at) || '0:00'}：${l.text}`}>{words}</button> : words}
            </li>
          );
        })}
      </ol>
      {words.from && words.from !== own && (
        canPick ? (
          <button type="button" className="lyric-from lyric-from-btn" onClick={() => setPickerOpen(true)} title="点击切换歌词来源">
            <span>歌词来自</span>
            <SourceIcon name={words.from} />
            <span>{stopLabel[words.from as LayerName] ?? words.from}{words.choice && words.choice !== 'auto' ? ' · 已指定' : ''}</span>
            <svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M6 4l4 4-4 4" /></svg>
          </button>
        ) : (
          <p className="lyric-from">歌词来自<SourceIcon name={words.from} />{stopLabel[words.from as LayerName]}，这首歌自己没有</p>
        )
      )}
      {tools ? (
        <div className="lyric-tools" role="group" aria-label="调整歌词">
          {timed && <div><button type="button" onClick={() => words.setOffset(offset - 100)} aria-label="歌词延后 0.1 秒">−0.1 秒</button><button type="button" className="num" onClick={() => words.setOffset(words.saveError ? offset : 0)} disabled={!offset && !words.saveError} aria-label={words.saveError ? '重试保存歌词校准' : '歌词时间还原'}>{words.saveError ? '重试保存' : offset ? `${offset > 0 ? '提前' : '延后'} ${Math.abs(offset / 1000).toFixed(1)} 秒` : '还原'}</button><button type="button" onClick={() => words.setOffset(offset + 100)} aria-label="歌词提前 0.1 秒">+0.1 秒</button></div>}
          <div>{sizes.map((x) => <button key={x.v} type="button" aria-pressed={size === x.v} onClick={() => sized(x.v)} aria-label={`${x.label}号字`}>{x.label}</button>)}</div>
          {canPick && (
            <div>
              <button type="button" aria-pressed={!!(words.choice && words.choice !== 'auto')} onClick={() => setPickerOpen(true)} aria-label="选择歌词来源">
                词源
              </button>
            </div>
          )}
          <button type="button" className="lyric-x" onClick={() => setTools(false)} aria-label="收起"><svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true"><path d="M2 2l12 12M14 2L2 14" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /></svg></button>
        </div>
      ) : (
        <div className="lyric-corner">
          {canPick && (
            <button
              type="button"
              className={`lyric-open${words.choice && words.choice !== 'auto' ? ' is-lit' : ''}`}
              onClick={() => setPickerOpen(true)}
              aria-label={`选择歌词来源（当前：${currentSourceBadge}）`}
              title={`切换歌词来源 · 当前：${currentSourceBadge}`}
            >
              <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <path d="M4 6h11M4 11h8M4 16h6" />
                <path d="M16 12l2.5-2.5L21 12M18.5 9.5V18" />
                <path d="M14 15.5L16.5 18L19 15.5" opacity=".0" />
              </svg>
            </button>
          )}
          <button type="button" className="lyric-open" onClick={() => setTools(true)} aria-label="调整歌词" title="调整歌词"><svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" aria-hidden="true"><path d="M4 7h9M19 7h1M4 17h1M11 17h9" /><circle cx="16" cy="7" r="2.4" /><circle cx="8" cy="17" r="2.4" /></svg></button>
        </div>
      )}
      {pickerOpen && canPick && (
        <LyricsPickerSheet
          words={words}
          songTitle={songTitle}
          close={() => setPickerOpen(false)}
        />
      )}
    </div>
  );
}

/** 清理 LRC 时间标签用于全文预览，保留清晰段落换行。 */
function formatLyricPreviewLines(raw: string): { ts: string; text: string }[] {
  const out: { ts: string; text: string }[] = [];
  for (const line of raw.replace(/\r\n/g, '\n').split('\n')) {
    const trimmed = line.trim();
    if (!trimmed || /^\[[a-zA-Z]{2,8}:.*\]$/.test(trimmed)) continue;
    const m = trimmed.match(/^\[(\d{1,2}:\d{2})(?:[.:]\d{1,3})?\]/);
    const body = trimmed.replace(/\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?\]/g, '').replace(/<\d{1,2}:\d{2}(?:[.:]\d{1,3})?>/g, '').trim();
    if (!body) continue;
    out.push({ ts: m ? m[1] : '', text: body });
  }
  return out;
}

/** 歌词多候选来源选择器弹窗：聚焦搜索条、快速切纯歌名、去框化编辑级列表与原位全文预览。 */
function LyricsPickerSheet({ words, songTitle, close }: { words: Words; songTitle?: string; close: () => void }) {
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [query, setQuery] = useState('');
  const [defaultQuery, setDefaultQuery] = useState('');
  const [candidates, setCandidates] = useState<LyricCandidate[]>([]);
  const [filter, setFilter] = useState<'all' | 'builtin' | 'online'>('all');
  const [expandedId, setExpandedId] = useState('');
  const [savingId, setSavingId] = useState('');
  const [selectedId, setSelectedId] = useState(words.choice || 'auto');
  const activeCtrlRef = useRef<AbortController | null>(null);

  const load = useCallback((q?: string) => {
    activeCtrlRef.current?.abort();
    const ac = new AbortController();
    activeCtrlRef.current = ac;
    setLoading(true);
    setError('');
    setExpandedId('');
    const req = words.trackID
      ? api.lyricsCandidates(words.trackID, q, ac.signal)
      : api.onlineLyricsCandidates(words.onlineKey!, q, ac.signal);
    req.then((res) => {
      if (ac.signal.aborted) return;
      setCandidates(res.candidates ?? []);
      if (q === undefined) {
        setQuery(res.query ?? '');
        setDefaultQuery(res.query ?? '');
      }
      if (res.selected) setSelectedId(res.selected);
    }).catch((e) => {
      if (ac.signal.aborted) return;
      setCandidates([]);
      setError(e instanceof ApiError ? e.message : '歌词候选加载失败');
    }).finally(() => {
      if (!ac.signal.aborted) setLoading(false);
    });
    return () => ac.abort();
  }, [words.trackID, words.onlineKey]);

  useEffect(() => {
    const cancel = load();
    return () => {
      cancel();
      activeCtrlRef.current?.abort();
    };
  }, [load]);

  const counts = useMemo(() => {
    let builtin = 0, online = 0;
    for (const c of candidates) {
      if (c.origin === 'builtin') builtin++;
      else online++;
    }
    return { all: candidates.length, builtin, online };
  }, [candidates]);

  const visible = useMemo(() => {
    if (filter === 'all') return candidates;
    return candidates.filter((c) => c.origin === filter);
  }, [candidates, filter]);

  // 优先使用完整歌名作为一键「仅搜歌名」，若已有明确完整歌名绝不按空格截断多词歌名
  const shortTitle = useMemo(() => {
    const full = (songTitle ?? '').trim();
    if (full) return full !== defaultQuery.trim() ? full : '';
    const parts = defaultQuery.trim().split(/\s+/);
    return parts.length >= 2 ? parts[0] : '';
  }, [songTitle, defaultQuery]);

  const onSearch = (e: FormEvent) => {
    e.preventDefault();
    if (query.trim()) load(query.trim());
  };

  const choose = async (c: LyricCandidate) => {
    setSavingId(c.id);
    setError('');
    try {
      let res: LyricResolved;
      if (words.trackID) {
        res = await api.saveLyricsChoice(words.trackID, {
          mode: c.origin === 'builtin' ? 'builtin' : 'online',
          candidate_id: c.id,
          source: c.source,
          source_label: c.source_label,
          lyrics: c.lyrics,
        });
      } else {
        res = await api.saveOnlineLyricsChoice({
          key: words.onlineKey!,
          source: c.source,
          lyrics: c.lyrics,
        });
      }
      words.applyResolved?.(res);
      close();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '切换歌词失败');
    } finally {
      setSavingId('');
    }
  };

  const resetAuto = async () => {
    if (!words.trackID) return;
    setSavingId('auto');
    setError('');
    try {
      const res = await api.saveLyricsChoice(words.trackID, { mode: 'auto' });
      words.applyResolved?.(res);
      close();
    } catch (e) {
      setError(e instanceof ApiError ? e.message : '恢复自动匹配失败');
    } finally {
      setSavingId('');
    }
  };

  return (
    <Sheet title="歌词来源" className="sheet-wide" onClose={close}>
      <div className="lp-wrap">
        <form className="lp-searchbar" onSubmit={onSearch}>
          <svg className="lp-search-ic" viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" aria-hidden="true">
            <circle cx="9" cy="9" r="5.8" />
            <path d="M13.5 13.5L17 17" />
          </svg>
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="输入歌名或歌手重新匹配…"
            aria-label="搜索歌词关键词"
          />
          {query && (
            <button type="button" className="lp-clear" aria-label="清空搜索词" onClick={() => setQuery('')}>
              <svg viewBox="0 0 16 16" width="11" height="11" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true"><path d="M3 3l10 10M13 3L3 13" /></svg>
            </button>
          )}
          <button type="submit" className="lp-go" disabled={loading || !query.trim()}>
            {loading ? <span className="spinner spinner-tiny" /> : '搜索'}
          </button>
        </form>

        <div className="lp-bar">
          <div className="lp-seg" role="tablist" aria-label="筛选歌词来源">
            {([
              ['all', '全部', counts.all],
              ['builtin', '内置', counts.builtin],
              ['online', '网络', counts.online],
            ] as const).map(([k, label, n]) => (
              <button
                key={k}
                type="button"
                role="tab"
                aria-selected={filter === k}
                className={`lp-seg-btn${filter === k ? ' is-on' : ''}`}
                onClick={() => setFilter(k)}
              >
                <span>{label}</span>
                {!loading && <em className="num">{n}</em>}
              </button>
            ))}
          </div>
          {shortTitle && query.trim() !== shortTitle && !loading && (
            <button
              type="button"
              className="lp-quick-q"
              onClick={() => { setQuery(shortTitle); load(shortTitle); }}
            >
              仅搜「{shortTitle}」
            </button>
          )}
        </div>

        {error && <p className="field-error" role="alert">{error}</p>}

        {loading ? (
          <ul className="lp-skel" aria-busy="true" aria-label="正在加载歌词候选">
            {[0, 1, 2].map((n) => (
              <li key={n}><i style={{ width: '58%' }} /><i style={{ width: '36%' }} /><i style={{ width: '82%' }} /></li>
            ))}
          </ul>
        ) : visible.length === 0 ? (
          <div className="lp-empty">
            <p>{filter === 'builtin' ? '这首歌暂无内置歌词' : '没有找到匹配的歌词'}</p>
            <small>{filter === 'builtin' ? '可切到「网络」挑选在线平台的匹配结果' : '试试只保留歌名或去掉括号副标题后重搜'}</small>
          </div>
        ) : (
          <ul className="lp-list">
            {visible.map((c) => {
              const isSelected = c.selected || c.id === selectedId;
              const isExpanded = expandedId === c.id;
              const busy = savingId === c.id;
              const fullLines = isExpanded ? formatLyricPreviewLines(c.lyrics) : null;
              return (
                <li key={c.id} className={`lp-row${isSelected ? ' is-selected' : ''}${isExpanded ? ' is-open' : ''}`}>
                  <div className="lp-row-hit" role="button" tabIndex={0} onClick={() => !savingId && void choose(c)} onKeyDown={(e) => { if ((e.key === 'Enter' || e.key === ' ') && !savingId) { e.preventDefault(); void choose(c); } }}>
                    <div className="lp-row-head">
                      <span className="lp-title">
                        <b>{c.title || '当前曲目'}</b>
                        {c.artist && <small> — {c.artist}</small>}
                      </span>
                      <span className="lp-right">
                        {c.duration_ms ? <em className="lp-dur num">{length(c.duration_ms)}</em> : null}
                        {busy ? (
                          <span className="spinner spinner-tiny" />
                        ) : isSelected ? (
                          <span className="lp-checked" aria-label="当前使用">
                            <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M3.2 8.4l3.2 3.2L12.8 4.8" /></svg>
                          </span>
                        ) : null}
                      </span>
                    </div>

                    <div className="lp-sub">
                      <span className="lp-src">
                        <SourceIcon name={c.source === 'local' ? 'library' : c.source} origin={c.origin_platform} />
                        <span>{c.source_label}</span>
                      </span>
                      <span className="lp-dot" aria-hidden="true">·</span>
                      <span className={`lp-fmt lp-fmt-${c.format}`}>{c.format_label}</span>
                      <span className="lp-dot" aria-hidden="true">·</span>
                      <span className="num">{c.line_count} 行</span>
                      {c.album && (
                        <>
                          <span className="lp-dot" aria-hidden="true">·</span>
                          <span className="lp-album">{c.album}</span>
                        </>
                      )}
                    </div>

                    {c.preview && !isExpanded && (
                      <p className="lp-quote">{c.preview}</p>
                    )}
                  </div>

                  <div className="lp-row-foot">
                    <button
                      type="button"
                      className="lp-expand-btn"
                      onClick={(e) => { e.stopPropagation(); setExpandedId(isExpanded ? '' : c.id); }}
                    >
                      {isExpanded ? '收起预览' : '预览全文'}
                    </button>
                    {!isSelected && (
                      <button
                        type="button"
                        className="lp-use-btn"
                        disabled={!!savingId}
                        onClick={(e) => { e.stopPropagation(); void choose(c); }}
                      >
                        {busy ? '应用中…' : '采用'}
                      </button>
                    )}
                  </div>

                  {isExpanded && fullLines && (
                    <div className="lp-full" aria-label="歌词全文预览">
                      {fullLines.map((ln, idx) => (
                        <div key={idx} className="lp-full-line">
                          {ln.ts && <em className="num">{ln.ts}</em>}
                          <span>{ln.text}</span>
                        </div>
                      ))}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        )}

        <footer className="lp-foot">
          <span className="lp-foot-state">
            {words.trackID && selectedId && selectedId !== 'auto' ? '当前为手动指定歌词' : '当前为自动匹配模式'}
          </span>
          {words.trackID && selectedId && selectedId !== 'auto' && (
            <button type="button" className="lp-reset" disabled={!!savingId} onClick={() => void resetAuto()}>
              {savingId === 'auto' ? '恢复中…' : '恢复自动匹配'}
            </button>
          )}
        </footer>
      </div>
    </Sheet>
  );
}

/** Where the listener has put a song, shown until it is there. One request at a time, the newest place wins. */
export function useSeek(key: string | number | undefined, to: ((ms: number, signal: AbortSignal) => Promise<void>) | null) {
  const [aim, setAim] = useState<{ key: typeof key; ms: number } | null>(null);
  const [toast, say] = useToast();
  const abort = useRef<AbortController | null>(null);
  useEffect(() => () => { abort.current?.abort(); abort.current = null; }, [key]);
  const seek = async (ms: number) => {
    if (!to) return;
    abort.current?.abort();
    const controller = abort.current = new AbortController();
    setAim({ key, ms });
    try {
      await to(ms, controller.signal);
    } catch (e) {
      if (!controller.signal.aborted) say({ tone: 'bad', text: (e as ApiError).message });
    } finally {
      if (abort.current === controller) { abort.current = null; setAim(null); }
    }
  };
  return { seek: to ? seek : undefined, aim: aim && aim.key === key ? aim.ms : undefined, toast };
}

/** How far the song is; it can be dragged. The fish swims at its head. */
export function Progress({ now, total, seek, aim, buffered = [], estimated = false, waiting = false, unseekableReason, label = estimated ? '音箱估算播放进度' : '播放进度', turned = false }: { now: Sounding; total?: number; seek?: (ms: number) => void; aim?: number | null; buffered?: MediaRange[]; estimated?: boolean; waiting?: boolean; unseekableReason?: string; label?: string; /** 整个页面顺时针转了 90 度：屏幕上的竖着拖才是沿着条拖 */ turned?: boolean }) {
  const [at, setAt] = useState(() => position(now));
  const [drag, setDrag] = useState<number | null>(null);
  const [hover, setHover] = useState<number | null>(null);
  const [hint, setHint] = useState<string | null>(null);
  const bar = useRef<HTMLDivElement>(null);
  const grip = useRef<number | null>(null);
  const hintTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  useEffect(() => {
    const f = () => setAt(position(now));
    f();
    const t = now.phase === 'playing' ? setInterval(f, 100) : undefined;
    document.addEventListener('visibilitychange', f);
    return () => { clearInterval(t); document.removeEventListener('visibilitychange', f); };
  }, [now.phase, now.at, now.since, now.read]); // eslint-disable-line react-hooks/exhaustive-deps
  const here = Math.max(0, total ? Math.min(at, total) : at);
  const can = !!seek && !!total;
  const loading = waiting || now.phase === 'resuming';
  const locked = !!total && !can && !loading;
  useEffect(() => {
    if (can) { clearTimeout(hintTimer.current); setHint(null); }
  }, [can]);
  useEffect(() => () => clearTimeout(hintTimer.current), []);
  const preview = (can ? drag : null) ?? aim ?? (can ? hover : null);
  const under = (e: React.PointerEvent) => { const r = bar.current!.getBoundingClientRect(); return Math.max(0, Math.min(1, turned ? (e.clientY - r.top) / Math.max(1, r.height) : (e.clientX - r.left) / Math.max(1, r.width))) * total!; };
  const noticeReason = locked ? (unseekableReason || '当前音频暂不支持拖动进度') : loading ? (unseekableReason || '正在缓冲，稍候即可拖动') : '';
  const down = (e: React.PointerEvent) => {
    if (e.button) return;
    if (!can) {
      if (total && noticeReason) {
        e.stopPropagation();
        clearTimeout(hintTimer.current);
        setHint(noticeReason);
        hintTimer.current = setTimeout(() => setHint(null), 2200);
      }
      return;
    }
    e.stopPropagation();
    grip.current = e.pointerId;
    try { e.currentTarget.setPointerCapture(e.pointerId); } catch { /* synthetic or unsupported capture */ }
    setDrag(under(e));
  };
  const move = (e: React.PointerEvent) => {
    if (grip.current === e.pointerId) setDrag(under(e));
    else if (can && e.pointerType === 'mouse') setHover(under(e));
  };
  const up = (e: React.PointerEvent) => {
    if (grip.current !== e.pointerId) return;
    grip.current = null;
    setDrag(null);
    setHover(null);
    if (e.type === 'pointerup') seek?.(under(e));
  };
  const key = (e: React.KeyboardEvent) => {
    if (!can) return;
    const live = position(now);
    const from = aim ?? Math.max(0, total ? Math.min(live, total) : live);
    const to = { ArrowLeft: from - 5000, ArrowRight: from + 5000, ArrowDown: from - 5000, ArrowUp: from + 5000, PageDown: from - 30000, PageUp: from + 30000, Home: 0, End: total! }[e.key];
    if (to === undefined) return;
    e.preventDefault();
    const ms = Math.max(0, Math.min(total!, to));
    seek!(ms);
  };
  return (
    <div className={`swim ${now.phase} ${can ? 'can' : ''} ${locked ? 'locked' : ''} ${drag !== null ? 'held' : ''} ${loading ? 'is-waiting' : ''}`}>
      <span className="num" title={estimated ? '按取流和音箱回读估算，可能有延迟' : undefined}>{estimated && '≈'}{length(here) || '0:00'}</span>
      <div ref={bar} style={{ '--f': total ? here / total : 0 } as React.CSSProperties} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up} onLostPointerCapture={up} onPointerLeave={() => setHover(null)} onDragStart={(e) => e.preventDefault()} onKeyDown={key}
        title={locked ? noticeReason : undefined}
        {...(can
          ? { role: 'slider', tabIndex: 0, 'aria-label': label, 'aria-valuemin': 0, 'aria-valuemax': Math.round(total! / 1000), 'aria-valuenow': Math.round(here / 1000), 'aria-valuetext': `${length(here) || '0:00'}，共 ${length(total)}` }
          : locked ? { role: 'progressbar', 'aria-label': noticeReason, 'aria-disabled': true, 'aria-valuemin': 0, 'aria-valuemax': Math.round(total! / 1000), 'aria-valuenow': Math.round(here / 1000), 'aria-valuetext': `${length(here) || '0:00'}，共 ${length(total)}，不可拖动` } : {})}>
        {total ? <>{buffered.filter((range) => range.from < total).map((range) => <span key={range.from} className="swim-buffer" style={{ left: `${range.from / total * 100}%`, width: `${(Math.min(total, range.to) - range.from) / total * 100}%` }} aria-hidden="true" />)}{loading && <span className="swim-shimmer" aria-hidden="true" />}<i /><b><Fish mood={loading ? 'searching' : now.phase === 'playing' ? 'idle' : 'waiting'} /></b>{preview != null ? <span className="swim-preview" style={{ left: `${Math.max(0, Math.min(total, preview)) / total * 100}%` }}><em className="num">{aim != null && drag === null ? '跳到 ' : ''}{length(preview) || '0:00'}</em></span> : hint != null ? <span className="swim-preview swim-hint" style={{ left: '50%' }}><em role="status">{hint}</em></span> : null}</> : null}
      </div>
      <span className="num">{total ? length(total) : ''}</span>
      {aim != null && <span className="sr-only" role="status">正在定位到 {length(aim) || '0:00'}</span>}
    </div>
  );
}
