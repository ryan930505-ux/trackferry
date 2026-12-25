import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { api, type TVCommand, type TVOutput, type TVTrack } from '../api';
import { commandTV } from '../tv';
import { QUEUE_MAX_QUEUE } from '../listRules';
import { Deck, playModes } from './Deck';
import { TVQueue } from './Queue';
import { useToast } from './Toast';

export interface TVItems { items?: Record<number, TVTrack>; error?: string; need?: (at: number) => void }

/** Metadata for the current queue, scoped to the television and the queue revision. A list too
 *  long to hold comes in pages: need asks for the one that begins at a place of the list. */
export function useTVItems(device: TVOutput | undefined, retry: number): TVItems | undefined {
  const id = device?.id, revision = device?.playback.revision, count = device?.playback.count ?? 0, index = device?.playback.index ?? 0;
  const long = count > QUEUE_MAX_QUEUE;
  const [result, setResult] = useState<{ id: string; revision: string; items?: Record<number, TVTrack>; error?: string }>();
  useEffect(() => {
    if (!id || !revision || !count || long) return;
    const job = new AbortController();
    api.tvSnapshot(id, job.signal).then((snapshot) => {
      if (job.signal.aborted || snapshot.playback.revision !== revision) return;
      setResult(snapshot.items.length === count ? { id, revision, items: snapshot.items } : { id, revision, error: '暂时读不到电视的播放列表' });
    }, (e: Error) => {
      if (!job.signal.aborted) setResult({ id, revision, error: e.message });
    });
    return () => job.abort();
  }, [id, revision, count, long, retry]);
  const asking = useRef<{ of: string; at: number }>(undefined);
  const of = `${id}/${revision}`;
  const now = useRef(of);
  now.current = of;
  useEffect(() => () => { now.current = ''; }, []);
  const need = useCallback((at: number) => {
    if (!id || !revision || asking.current?.of === of && asking.current.at === at) return;
    const ask = asking.current = { of, at };
    api.tvSnapshotPage(id, at).then((page) => {
      if (now.current !== of || page.playback.revision !== revision) return;
      setResult((r) => {
        const items = { ...(r?.id === id && r.revision === revision ? r.items : undefined) };
        page.items.forEach((x, n) => { items[page.from + n] = x; });
        return { id, revision, items };
      });
    }, (e: Error) => {
      if (now.current === of) setResult((r) => ({ id, revision, items: r?.id === id && r.revision === revision ? r.items : undefined, error: e.message }));
    }).finally(() => { if (asking.current === ask) asking.current = undefined; });
  }, [id, revision, of]);
  const mine = count && result?.id === id && result?.revision === revision ? result : undefined;
  const missing = long && !mine?.items?.[index];
  useEffect(() => { if (missing) need(index); }, [missing, need, index, retry]);
  return long ? { ...mine, need } : mine;
}

export function TVButtons({ device, items, need, queueError, onQueue, foot, tail }: {
  device: TVOutput; items?: TVItems['items']; need?: TVItems['need']; queueError?: string; onQueue: () => void; foot: ReactNode; tail: ReactNode;
}) {
  const p = device.playback;
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [toast, say] = useToast();
  const op = useRef<AbortController>(undefined);
  useEffect(() => () => op.current?.abort(), []);
  const active = p.phase === 'playing' || p.phase === 'buffering';
  const send = async (cmd: TVCommand, row?: string) => {
    if (op.current) return;
    const job = op.current = new AbortController();
    setBusy(row ?? cmd.action);
    setError(null);
    const guard = cmd.action === 'volume' ? {} : { revision: p.revision, entry: p.entry };
    try {
      await commandTV(device.id, { ...guard, ...cmd }, job.signal);
      if (cmd.mode) say({ tone: 'ok', text: playModes[cmd.mode].name });
    } catch (e) {
      if (!job.signal.aborted) {
        const text = (e as Error).message;
        if (row !== undefined) setError(text);
        else say({ tone: 'bad', text });
      }
    } finally {
      if (op.current === job) {
        op.current = undefined;
        if (!job.signal.aborted) setBusy('');
      }
    }
  };
  return <>
    <Deck name={device.name} state={active ? 'playing' : p.count ? 'paused' : 'idle'} waiting={p.phase === 'buffering'} busy={busy}
      off={!p.count} alone={p.count < 2} mode={p.mode} count={p.count}
      onMode={(mode) => void send({ action: 'mode', mode })} onToggle={() => void send({ action: active ? 'pause' : 'play' })}
      onPrevious={() => void send({ action: 'previous' })} onNext={() => void send({ action: 'next' })}
      onList={() => { setError(null); onQueue(); setOpen(true); }}
      vol={typeof p.volume === 'number' ? { value: p.volume, set: (volume) => void send({ action: 'volume', volume }) } : null} foot={foot} tail={tail} />
    {open && <TVQueue device={device} items={items} need={need} busy={busy} error={error ?? queueError ?? null} send={send} onClose={() => setOpen(false)} />}
    {toast}
  </>;
}
