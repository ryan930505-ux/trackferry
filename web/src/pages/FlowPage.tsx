import { Fragment, useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { api, ApiError, type Command, type Device, type LayerName, type Route, type TakeoverRun } from '../api';
import { AcquireButton } from '../components/Acquire';
import { gather, isStory, OLDER, openedChain } from '../chain';
import { AddTo } from '../components/AddTo';
import { SourceIcon } from '../components/SourceIcon';
import { Cover } from '../components/Cover';
import { Ears } from '../components/Ears';
import { Heart } from '../components/Heart';
import { Notice } from '../components/Notice';
import { onlineHere, routeHere } from '../here';
import { Play, PlaybackTarget } from '../components/Play';
import type { Playback } from '../playback';
import { River } from '../components/River';
import { Basis, RouteDetail } from '../components/RouteLine';
import { RunSteps } from '../components/Run';
import { watchText } from '../components/Speaker';
import { clock, secs, singer } from '../copy';
import { useEar } from '../outputs';
import { serverNow, useLive } from '../live';
import { isServer, laneOf, learnSources, resolveOrigin, sourceDisplayName, sourceTooltip, stepLabel, stopLabel } from '../route';
import { useBrandPicture, playingPicture, useBackdrop } from '../stage/Stage';
import { after, fromCommand, fromFlow, fromPush, fromRun, phase, type Story } from '../story';

function routePlayback(r?: Route | null): Playback | null {
  if (!r || r.decision === 'native') return null;
  if (r.track_id) return { single: { source: 'track', track_id: r.track_id }, song: routeHere(r) };
  if (r.online && r.source && r.source !== 'library') {
    return {
      single: { source: 'online', id: r.online, title: r.title, artist: r.artist },
      song: onlineHere({
        key: r.online,
        source: r.source,
        origin: r.origin,
        title: r.title ?? '',
        artist: r.artist ?? '',
        album: r.album,
        cover: r.cover,
        duration_ms: r.duration_ms ?? 0,
        restricted: false,
      }),
    };
  }
  return null;
}

/** Where time went, and where to look. */
function Scrub({ story, t, now, playing, live, onSeek, onToggle }: { story: Story; t: number; now: () => number; playing: boolean; live: boolean; onSeek: (t: number) => void; onToggle: () => void }) {
  const bar = useRef<HTMLDivElement>(null);
  const head = useRef<HTMLElement>(null);
  const span = Math.max(1, story.end - story.start);
  useEffect(() => {
    let raf = 0;
    const f = () => {
      if (head.current) head.current.style.transform = `translateX(${Math.max(0, Math.min(1, (now() - story.start) / span)) * bar.current!.clientWidth}px)`;
      raf = playing ? requestAnimationFrame(f) : 0;
    };
    f();
    const o = new ResizeObserver(() => { if (!raf) f(); });
    o.observe(bar.current!);
    return () => { cancelAnimationFrame(raf); o.disconnect(); };
  }, [now, playing, span, story.start]);
  const x = (v: number) => `${Math.max(0, Math.min(100, (v - story.start) / span * 100))}%`;
  const runAt = story.run?.started_ms ?? null;
  const parts = [
    story.seen > story.start ? { from: story.start, to: story.seen, label: '听到', c: 'a' } : null,
    story.decided !== null ? { from: story.seen, to: story.decided, label: '查找', c: 'b' } : null,
    runAt !== null ? { from: runAt, to: story.landed ?? story.end - 900, label: '接管', c: 'c' } : null,
    story.landed ? { from: story.landed, to: story.end, label: '出声', c: 'd' } : null,
  ].filter((p) => p && p.to > p.from) as { from: number; to: number; label: string; c: string }[];
  const seek = (e: React.PointerEvent) => {
    const b = bar.current!.getBoundingClientRect();
    onSeek(story.start + Math.max(0, Math.min(1, (e.clientX - b.left) / b.width)) * span);
  };
  return (
    <div className="scrub">
      <button className="scrub-btn" onClick={onToggle} aria-label={playing ? '暂停' : '重放'}>{playing ? <svg viewBox="0 0 24 24" width="20" height="20"><path d="M8 5v14M16 5v14" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" /></svg> : <svg viewBox="0 0 24 24" width="20" height="20"><path d="M8 5.2v13.6L19 12z" fill="currentColor" /></svg>}</button>
      <div className="scrub-bar" ref={bar} role="slider" tabIndex={0} aria-label="经过的时间" aria-valuemin={0} aria-valuemax={Math.round(span)} aria-valuenow={Math.round(t - story.start)} aria-valuetext={`${secs(t - story.start)} 秒`}
        onPointerDown={(e) => { e.currentTarget.setPointerCapture(e.pointerId); seek(e); }} onPointerMove={(e) => { if (e.buttons) seek(e); }}
        onKeyDown={(e) => { if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') { e.preventDefault(); onSeek(t + (e.key === 'ArrowLeft' ? -200 : 200)); } }}>
        {parts.map((p) => <span key={p.c} className={`seg-${p.c}`} style={{ left: x(p.from), width: `calc(${x(p.to)} - ${x(p.from)} - 2px)` }}>{(p.to - p.from) / span > .07 && <small>{p.label}<b className="num">{secs(p.to - p.from)}</b></small>}</span>)}
        {(story.run?.steps ?? []).filter((s) => !after.has(s.step) && story.run!.started_ms + s.at_ms <= story.end).map((s, i) => <i key={i} style={{ left: x(story.run!.started_ms + s.at_ms) }} aria-label={stepLabel(s.step)} />)}
        <u ref={head} />
      </div>
      <span className="scrub-t num">{live ? <em>实时</em> : `${secs(Math.max(0, Math.min(t, story.end) - story.start))} 秒`}</span>
    </div>
  );
}

/** 列表里的一条。chain 是收起来的一段连播的名字，用最新一首的封面；inChain 是展开后的每一首。 */
function Item({ story: s, current, chain, isOpen, inChain, onClick }: { story: Story; current: boolean; chain?: string; isOpen?: boolean; inChain?: boolean; onClick: () => void }) {
  const nat = !s.route || s.route.decision === 'native';
  const sSrc = nat ? 'xiaomi' : laneOf(s.route!);
  const sUp = nat ? undefined : resolveOrigin(sSrc, s.route!.origin);
  const from = s.kind === 'try' ? '试一句' : s.kind === 'test' ? '试音' : s.kind === 'push' && !chain && !inChain ? s.route?.list ? `连播${s.route.list} ${s.device}` : `推送到${s.device}` : s.device;
  return (
    <li className={inChain ? 'in-chain' : undefined}>
      <button type="button" aria-current={current || undefined} aria-expanded={chain ? isOpen : undefined} onClick={onClick}>
        {nat ? <span className="cover nat-cover"><SourceIcon name="xiaomi" /></span> : <Cover cover={s.route!.cover} title={s.route!.title ?? ''} artist={s.route!.artist} />}
        <span>
          <b>{chain ?? s.said}</b>
          <small className="flow-item-meta">
            {!chain && <SourceIcon name={sSrc} origin={sUp} />}
            <span>{from}</span>
            <span className="num">{clock(s.seen).slice(0, 5)}</span>
          </small>
        </span>
        {chain && <svg viewBox="0 0 10 10" width="10" height="10" aria-hidden="true"><path d="M3 1l4 4-4 4" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" /></svg>}
      </button>
    </li>
  );
}

export function FlowPage({ id, devices }: { id?: string; devices: Device[] }) {
  const live = useLive();
  const [ear, setEar] = useEar(devices);
  const [cmds, setCmds] = useState<Command[] | null>(null);
  const [runs, setRuns] = useState<TakeoverRun[]>([]);
  const [activeSources, setActiveSources] = useState<LayerName[] | undefined>(undefined);
  const [picked, setPicked] = useState<string | null>(id ? (id[0] === 'r' ? id : `c${id}`) : null);
  const [fresh, setFresh] = useState(false);
  const [opened, setOpened] = useState<string | null>(null);
  // 点开连播时读到的，按音箱放，只给点开的那段用。
  const [older, setOlder] = useState<Record<string, Story[]>>({});
  const [error, setError] = useState<string | null>(null);
  const [text, setText] = useState('');
  const [trying, setTrying] = useState(false);
  const [head, setHead] = useState<{ at: number; since: number | null } | null>(null);
  const [, tick] = useState(0);

  // 看过的都留着：连播一直往下走，展开的那段也不缺歌。
  const addRuns = useCallback((got: TakeoverRun[]) => setRuns((cur) => {
    const ids = new Set(got.map((r) => r.id));
    return [...got, ...cur.filter((r) => !ids.has(r.id))];
  }), []);
  const load = useCallback(async () => {
    try {
      const [c, r, srcs] = await Promise.all([
        api.commands(0, 50),
        api.takeoverRuns(120, { keep_requests: '1' }),
        api.sources().catch(() => null),
      ]);
      if (srcs?.sources) {
        learnSources(srcs.sources);
        setActiveSources(srcs.sources.filter((s) => s.enabled).map((s) => s.source as LayerName));
      }
      setCmds(c.commands);
      addRuns(r.runs ?? []);
    } catch (e) { setError((e as ApiError).message); }
  }, [addRuns]);
  const latest = live.flows.at(-1);
  useEffect(() => { load(); }, [load, latest?.id, latest?.done]);
  const newest = live.flows.filter((f) => !ear || f.kind === 'try' || f.device_id === ear).at(-1);

  const seen = useRef<number | null>(null);
  const started = useRef('');
  useEffect(() => {
    if (!live.on) return;
    if (seen.current !== null && newest && newest.id > seen.current) {
      if (picked) setFresh(true); // 正在看点开的那条，只提示
      else setHead(null);
    }
    seen.current = newest?.id ?? 0;
  }, [live.on, newest?.id, picked]);
  const follow = () => { setPicked(null); setFresh(false); setHead(null); started.current = ''; };
  const look = (d: string) => { setEar(d); follow(); seen.current = null; };

  const all = useMemo(() => {
    const flows = live.flows.map(fromFlow).reverse();
    const have = new Set(flows.map((s) => s.key));
    const old = (cmds ?? []).map((c) => fromCommand(c, runs.find((r) => r.kind === 'command' && r.command_id === c.id))).filter((s) => !have.has(s.key));
    const sent = runs.filter((r) => r.kind === 'push' && !have.has(`r${r.id}`)).map(fromPush);
    return [...flows, ...old, ...sent].sort((a, b) => b.seen - a.seen);
  }, [live.flows, cmds, runs]);
  const stories = useMemo(() => all.filter((s) => !ear || s.kind === 'try' || s.deviceId === ear), [all, ear]);
  const cuts = useMemo(() => runs.filter((r) => r.kind !== 'push').map(fromRun), [runs]);
  const rows = useMemo(() => gather([...stories, ...cuts].sort((a, b) => b.seen - a.seen)).slice(0, 24), [stories, cuts]);
  const openRow = rows.find((r) => r.chain && r.songs.some((s) => isStory(s, opened)));
  const openDev = openRow?.songs[0].deviceId ?? '';
  const whole = useMemo(() => (opened ? openedChain([...all, ...cuts], older[openDev] ?? [], opened) : null), [all, cuts, older, openDev, opened]);
  // 点开的那条可能已经排到读取范围之外，留着继续看。
  const held = useRef<Story | null>(null);
  const found = picked ? all.find((s) => isStory(s, picked)) ?? whole?.songs.find((s) => isStory(s, picked)) : undefined;
  if (found) held.current = found;
  const story = (picked ? found ?? (held.current && isStory(held.current, picked) ? held.current : null) : stories.find((s) => ear && s.open && s.player?.phase) ?? stories[0]) ?? null;
  useEffect(() => { if (found && found.key !== picked) setPicked(found.key); }, [found, picked]);
  const pick = (s: Story) => { started.current = ''; setPicked(s.key); if (s === stories[0]) setFresh(false); };
  const openChain = async (songs: Story[], isOpen: boolean) => {
    if (isOpen) {
      setOpened(null);
      if (songs.some((s) => isStory(s, picked))) follow(); // 看的就是这一段，收起后照旧跟着最新的走
      return;
    }
    setOpened(songs[0].key);
    pick(songs[0]);
    const dev = songs[0].deviceId ?? '';
    try {
      const got = (await api.takeoverRuns(OLDER, { device_id: dev })).runs ?? [];
      setOlder((cur) => ({ ...cur, [dev]: got.map(fromRun) }));
    } catch (e) { setError((e as ApiError).message); }
  };
  const isLive = !!story && !head && (story.open || serverNow() < story.end);

  useEffect(() => {
    if (!story || started.current === story.key) return;
    started.current = story.key;
    if (story.open || serverNow() - story.seen < 4000) { setHead(null); return; }
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
    setHead(still ? { at: story.end, since: null } : { at: story.start, since: performance.now() });
  }, [story?.key]); // eslint-disable-line react-hooks/exhaustive-deps

  const now = useCallback(() => {
    if (!story) return 0;
    if (!head) return serverNow();
    return Math.min(story.end, head.since === null ? head.at : head.at + performance.now() - head.since);
  }, [story, head]);
  const t = now();
  const settled = isLive && !!story?.landed && t > story.landed + 1500;
  const moving = !!story && (isLive || (!!head && head.since !== null && t < story.end));
  useEffect(() => {
    if (!moving) return;
    const i = setInterval(() => tick((n) => n + 1), settled ? 500 : 100);
    return () => clearInterval(i);
  }, [moving, settled]);

  const r = story?.route && story.decided !== null && t >= story.decided ? story.route : null;
  const song = r && r.decision !== 'native' ? r : null;
  const fishPicture = useBrandPicture();
  useBackdrop(song ? playingPicture(song, 600) : fishPicture);

  const gone = new Set(devices.filter((d) => !d.in_account).map((d) => d.device_id));
  const pulses = Object.values(live.pulses).filter((p) => !gone.has(p.device_id));
  const ears = pulses.filter((p) => p.state === 'listening' && (!ear || p.device_id === ear));
  const command = cmds?.find((c) => c.id === story?.commandId);
  const run = story?.run;
  const playTarget = story?.route ? routePlayback(story.route) : null;
  const hitSrc = song ? laneOf(song) : 'library';
  const hitUp = resolveOrigin(hitSrc, song?.origin);

  const tryIt = async (e: FormEvent) => {
    e.preventDefault();
    if (!text.trim()) return;
    setTrying(true);
    follow(); // 自己试的，出来就看
    setError(null);
    try { await api.tryRoute(text.trim()); } catch (err) { setError((err as ApiError).message); } finally { setTrying(false); }
  };
  return (
    <div className="flow">
      <section className="flow-scene">
        <Ears devices={devices} value={ear} onChange={look} />
        <header className="flow-head">
          <h1>{story ? (story.kind === 'test' || story.kind === 'push' ? story.said : `“${story.said}”`) : '等一句话'}</h1>
          <p aria-live="polite">
            {story ? (
              <>
                <b>{phase(story, t)}</b>
                {song && story.kind !== 'test' && story.kind !== 'push' && (
                  <span>{[song.title, singer(song.artist)].filter(Boolean).join('　')}</span>
                )}
                {song && (
                  <span className="flow-from" title={sourceTooltip(hitSrc, song.origin)}>
                    <SourceIcon name={hitSrc} origin={hitUp} />
                    {sourceDisplayName(hitSrc, hitUp)}
                    {isServer(hitSrc) && hitUp && <em>经 {stopLabel[hitSrc as LayerName]}</em>}
                  </span>
                )}
                {song?.others?.length ? <span className="muted">也有{song.others.join('、')}的版本，说“放某某的”就能换</span> : null}
              </>
            ) : ears.length ? `${ears.map((p) => p.name).join('、')}在听` : '没有音箱在听'}
          </p>
        </header>
        <River story={story} now={now} listening={ears.map((p) => p.name)} activeSources={activeSources} />
        <div className="flow-foot">
          {story && <Scrub story={story} t={t} now={now} live={isLive} playing={moving}
            onSeek={(v) => setHead({ at: Math.max(story.start, Math.min(story.end, v)), since: null })}
            onToggle={() => setHead(moving ? { at: t, since: null } : { at: t >= story.end - 5 ? story.start : t, since: performance.now() })} />}
          <div className="flow-bar">
            <ul className="flow-list">
              {rows.map((row) => {
                const { key, chain } = row;
                if (!chain) return <Item key={key} story={row.songs[0]} current={row.songs[0].key === story?.key} onClick={() => pick(row.songs[0])} />;
                const isOpen = row === openRow;
                const songs = isOpen && whole ? whole.songs : row.songs;
                return (
                  <Fragment key={key}>
                    <Item story={songs[0]} chain={`连播${songs.find((s) => s.route?.list)?.route?.list ?? ''}`} isOpen={isOpen} current={!isOpen && songs.some((s) => s.key === story?.key)} onClick={() => openChain(songs, isOpen)} />
                    {isOpen && songs.map((s) => <Item key={s.key} story={s} inChain current={s.key === story?.key} onClick={() => pick(s)} />)}
                    {isOpen && whole?.more && <li className="muted">只显示最近 {OLDER} 条</li>}
                  </Fragment>
                );
              })}
            </ul>
            {picked && fresh && <button type="button" className="link" onClick={follow}>有新的，回到最新</button>}
            <form className="ask" onSubmit={tryIt}>
              <input value={text} onChange={(e) => setText(e.target.value)} placeholder="试一句，看它怎么走" aria-label="试一句点歌" maxLength={100} />
              <button disabled={trying || !text.trim()} aria-label="看它怎么走">{trying ? <span className="spinner spinner-tiny" /> : <svg viewBox="0 0 18 14" width="18" height="14" aria-hidden="true"><path d="M1 7h15M10 1l6 6-6 6" fill="none" stroke="currentColor" strokeWidth="2" /></svg>}</button>
            </form>
          </div>
        </div>
      </section>

      <section className="flow-more">
        {error && <Notice tone="error" title={error} />}
        {!live.on && cmds && <p className="muted">实时连接断开，正在重连</p>}
        <div className="flow-cols">
          {story?.route && story.kind !== 'test' && story.kind !== 'push' && (
            <div>
              {story.route.basis?.length ? <><h2>为什么这样</h2><Basis route={story.route} /></> : null}
              {story.route.layers.some((l) => l.name !== 'xiaomi') && <><h2>问过谁</h2><RouteDetail route={story.route} /></>}
              {playTarget && story.route.decision !== 'native' ? (
                <div className="flow-play">
                  <Play key={story.route.track_id || story.route.online || story.key} what={playTarget} title={story.route.title ?? ''} devices={devices} />
                  <PlaybackTarget devices={devices} />
                  <Heart trackID={story.route.track_id || undefined} online={!story.route.track_id ? story.route.online : undefined} title={story.route.title ?? ''} />
                  <AddTo song={story.route.track_id ? { track_id: story.route.track_id } : { key: story.route.online! }} title={story.route.title ?? ''} />
                  {!story.route.track_id && story.route.online && (
                    <AcquireButton song={{ key: story.route.online, title: story.route.title, artist: story.route.artist, album: story.route.album }} />
                  )}
                </div>
              ) : null}
            </div>
          )}
          {(run || command) && <div>
            {run && <><h2>接管</h2><RunSteps run={run} /></>}
            {command && <><h2>小爱</h2><p>{command.answer || '没有语音回答'}{command.answer_types.includes('AUDIO') && '（播放了音频）'}</p></>}
          </div>}
          {pulses.length > 0 && <div><h2>在听</h2><ul className="pulses">{pulses.map((p) => <li key={p.device_id}><b className={p.state === 'listening' ? 'on-dot' : 'off-dot'}>{p.name}</b><span>{watchText[p.state]}</span><span>{p.every_ms ? <>每 <b className="num">{p.every_ms / 1000}</b> 秒看一次，</> : null}上次用了 <span className="num">{p.ms} ms</span></span><span>点歌 <b className="num">{p.recorded}</b>，其他 <b className="num">{p.ignored}</b></span></li>)}</ul></div>}
        </div>
        {song && <p className="sr-only">{sourceDisplayName(song.source ?? 'library', song.origin)}</p>}
      </section>
    </div>
  );
}
