import { useEffect, useState } from 'react';
import { api, type Device, type PlayMode } from '../api';
import { deviceTitle } from '../copy';
import { connected, HERE } from '../ear';
import { startFerry } from '../ferry';
import { useTarget } from '../outputs';
import { here, hereName, useHereMode } from '../here';
import { playOn, type Playback } from '../playback';
import { SpeakerChip } from './SpeakerChip';
import { useToast } from './Toast';
import { activeTV, commandTV, tvID, useTVOutputs } from '../tv';
import { tookNote } from '../took';

function playbackTitle(what: Playback): string | undefined {
  if ('single' in what) return what.song.title;
  if ('online' in what) return what.online.songs[what.start]?.title || what.online.list;
  if ('rows' in what) return what.rows.songs[what.start]?.title || what.rows.list;
  if ('picks' in what) return what.picks.list;
  return what.snapshot?.list;
}

export function PlaybackTarget({ devices }: { devices: Device[] }) {
  const [target, setTarget] = useTarget(devices);
  return <SpeakerChip devices={devices} value={target} onChange={setTarget} title="播放到" showTitle televisions />;
}

/** The play mode of an output: in shuffle a list does not keep its order. */
export function useOutputMode(target: string): PlayMode | '' {
  const mine = useHereMode();
  useTVOutputs();
  const [speaker, setSpeaker] = useState<PlayMode | ''>('');
  const tv = tvID(target);
  useEffect(() => {
    setSpeaker('');
    if (target === HERE || tv) return;
    let live = true;
    api.controls(target).then((c) => { if (live) setSpeaker(c.mode); }).catch(() => {});
    return () => { live = false; };
  }, [target]);
  if (target === HERE) return mine;
  if (tv) return activeTV(target)?.playback.mode ?? '';
  return speaker;
}

/** Puts an output back to playing lists in their order. */
async function inOrder(target: string) {
  if (target === HERE) { here.mode('loop'); return; }
  const tv = tvID(target);
  if (tv) await commandTV(tv, { action: 'mode', mode: 'loop' });
  else await api.press(target, 'mode', { mode: 'loop' });
}

/** Sends something to the output chosen, and says how it went. */
export function usePlayOn(devices: Device[]) {
  const [target] = useTarget(devices);
  const [busy, setBusy] = useState(false);
  const [toast, say] = useToast();
  const speaker = connected(devices).find((d) => d.device_id === target);
  const tv = activeTV(target);
  const output = tv?.name ?? (speaker ? deviceTitle(speaker) : hereName);
  const go = async (what: Playback, ordered = false) => {
    setBusy(true);
    const ferry = target !== HERE
      ? startFerry({ to: output, title: playbackTitle(what), stage: `正在渡往 ${output}…` })
      : null;
    try {
      if (ordered && 'collection' in what && what.collection.source === 'folder') {
        what = { collection: { ...what.collection, from_start: true } };
      } else if (ordered) {
        await inOrder(target);
      }
      const res = await playOn(target, what);
      if (res && ferry) ferry.done(tv ? `${output} 已确认播放` : `已送往 ${output}${tookNote()}`);
      else ferry?.fail();
      return true;
    } catch (error) {
      const msg = (error as Error).message;
      ferry?.fail(msg);
      if (!ferry) say({ tone: 'bad', text: msg });
      return false;
    } finally {
      setBusy(false);
    }
  };
  return { target, output, busy, toast, go };
}

export const playGlyph = (
  <svg className="play-glyph" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
    <path d="M8.1 6.72c0-1.26 1.38-2.04 2.46-1.38l8.66 5.28c1.04.63 1.04 2.13 0 2.76l-8.66 5.28c-1.08.66-2.46-.12-2.46-1.38V6.72z" fill="currentColor" />
  </svg>
);

/** ordered: a list with an order of its own; while the output shuffles, a second button plays it
 *  in that order (and leaves the output so). */
export function Play({ what, title, devices, label, ordered }: { what: Playback; title: string; devices: Device[]; label?: string; ordered?: string }) {
  const { target, output, busy, toast, go } = usePlayOn(devices);
  const icon = busy ? <span className="spinner spinner-tiny" /> : playGlyph;
  return <span className={`play ${label ? 'play-label' : ''}`}>
    <button type="button" className={label ? 'btn btn-small' : 'play-hit'} disabled={busy} aria-label={`播放${title}，${output}`} title={`播放到${output}`} onClick={() => go(what)}>
      {label ? icon : <span className="play-btn">{icon}</span>}
      {label}
    </button>
    {label && ordered && <InOrder folder={'collection' in what && what.collection.source === 'folder'} target={target} output={output} busy={busy} onPlay={() => go(what, true)} text={ordered} />}
    {toast}
  </span>;
}

function InOrder({ target, output, busy, onPlay, text, folder }: { folder: boolean; target: string; output: string; busy: boolean; onPlay: () => void; text: string }) {
  if (useOutputMode(target) !== 'shuffle' && !folder) return null;
  return <button type="button" className="btn btn-small btn-quiet" disabled={busy} title={`在${output}按顺序从头放`} onClick={onPlay}>{text}</button>;
}
