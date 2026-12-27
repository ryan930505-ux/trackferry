import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { api, ApiError, type PlaylistSource, type WriteTarget } from '../api';
import { acquireChanged } from './Acquire';
import { Sheet } from './Sheet';
import { WriteResults } from './WriteResults';

/** Sent when a favourite or a playlist changed, so what shows it reads it again. */
export const LISTS_CHANGED = 'trackferry:lists-changed';
export const listsChanged = () => dispatchEvent(new Event(LISTS_CHANGED));

/** Reads again whenever the favourites or the playlists change. */
export function useListsChanged(f: () => void) {
  const latest = useRef(f);
  latest.current = f;
  useEffect(() => {
    const on = () => latest.current();
    addEventListener(LISTS_CHANGED, on);
    return () => removeEventListener(LISTS_CHANGED, on);
  }, []);
}

// 只记住当前报错的红心，别让整页歌曲都订阅提示变化。
let dismissHeartError: (() => void) | undefined;

/** Puts a song into the favourites: one of the library (trackID), or an online one (online, its key). */
export function Heart({ trackID, online, title, on, inline }: { trackID?: number; online?: string; title: string; on?: boolean; inline?: boolean }) {
  const [now, setNow] = useState(!!on);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ message: string; toast?: Element; dismiss: () => void } | null>(null);
  const button = useRef<HTMLButtonElement>(null);
  const sheetClosed = useRef(false);
  const [removing, setRemoving] = useState<PlaylistSource[] | null>(null);
  const [result, setResult] = useState<{ desired: boolean; targets: WriteTarget[] } | null>(null);
  // 同一颗心换了歌（播放区切到下一首）时，上一首还没回来的结果不能算到这一首头上。
  const who = `${trackID ?? ''}|${online ?? ''}`;
  const current = useRef(who);
  current.current = who;
  useEffect(() => { setRemoving(null); setResult(null); setError(null); }, [who]);
  useEffect(() => {
    if (!error) return;
    const timer = error.toast && setTimeout(error.dismiss, 12000);
    return () => {
      clearTimeout(timer);
      if (dismissHeartError === error.dismiss) dismissHeartError = undefined;
    };
  }, [error]);
  useEffect(() => {
    if (on !== undefined) { setNow(on); return; }
    let live = true;
    const ask = trackID ? api.isFavorite(trackID) : online ? api.isOnlineFavorite(online) : null;
    ask?.then((r) => live && setNow(r.favorite), () => {});
    return () => { live = false; };
  }, [trackID, online, on]);
  if (!trackID && !online) return null;
  const closeSheet = () => {
    sheetClosed.current = true;
    setError(null);
    setRemoving(null);
    setResult(null);
    if (result) listsChanged();
  };
  const setBad = (message: string) => {
    if (!button.current) return;
    dismissHeartError?.();
    const dismiss = () => setError(null);
    dismissHeartError = dismiss;
    // 内层关掉后才失败，普通提示要挂在仍打开的菜单里，挂在 body 会被模态框挡住。
    const toast = (removing || result) ? sheetClosed.current : !inline;
    setError({ message, dismiss, toast: toast ? button.current.closest('dialog') ?? document.body : undefined });
  };
  const write = async (desired: boolean, targets?: string[]) => {
    const mine = who;
    sheetClosed.current = false;
    setBusy(true);
    dismissHeartError?.();
    try {
      const r = trackID ? await api.favorite(trackID, desired, targets) : await api.favoriteOnline(online!, desired, targets);
      if (current.current !== mine) { listsChanged(); return; }
      setNow(r.favorite);
      setRemoving(null);
      if (r.targets?.some((t) => t.status === 'queued')) acquireChanged();
      if (r.targets?.some((t) => t.status === 'failed' || t.status === 'skipped')) {
        setResult({ desired, targets: r.targets });
      } else {
        setResult(null);
        listsChanged();
      }
    } catch (e) {
      if (current.current === mine) setBad((e as ApiError).message);
    } finally {
      setBusy(false);
    }
  };
  const flip = async () => {
    if (!now) return write(true);
    setBusy(true);
    dismissHeartError?.();
    try {
      const r = trackID ? await api.isFavorite(trackID) : await api.isOnlineFavorite(online!);
      if (current.current !== who) return;
      if ((r.locations?.length ?? 0) > 1) {
        setRemoving(r.locations!);
        return;
      }
      await write(false);
    } catch (e) {
      if (current.current === who) setBad((e as Error).message);
    } finally {
      setBusy(false);
    }
  };
  const bad = error?.message;
  const failed = result?.targets.filter((t) => t.status === 'failed').map((t) => t.id) ?? [];
  return (
    <>
    <button ref={button} type="button" className={`heart ${now ? 'on' : ''} ${bad ? 'bad' : ''}`} disabled={busy} aria-pressed={now} aria-label={`${now ? '取消收藏' : '收藏'}${title}`} title={bad || (now ? '取消收藏' : '收藏')} onClick={flip}>
      <svg viewBox="0 0 20 18" width="18" height="16" aria-hidden="true"><path d="M10 16.6S1.4 11.6 1.4 5.9C1.4 3.3 3.4 1.4 5.8 1.4c1.8 0 3.3 1 4.2 2.6.9-1.6 2.4-2.6 4.2-2.6 2.4 0 4.4 1.9 4.4 4.5 0 5.7-8.6 10.7-8.6 10.7z" fill={now ? 'currentColor' : 'none'} stroke="currentColor" strokeWidth="1.5" strokeLinejoin="round" /></svg>
    </button>
    {error?.toast && createPortal(<button type="button" className="play-state bad" title="点一下关闭" onClick={error.dismiss}><span role="alert">{bad}</span></button>, error.toast)}
    {inline && !error?.toast && bad && !removing && !result && <span className="field-error" role="alert">{bad}</span>}
    {removing && <Sheet title="从哪里移除收藏" onClose={closeSheet}>
      <p className="sheet-by">《{title}》</p>
      <div className="picks">
        <button type="button" disabled={busy} onClick={() => write(false)}>从所有收藏位置移除</button>
        {removing.map((source) => <button key={source.id} type="button" disabled={busy} onClick={() => write(false, [source.id])}>{source.name}</button>)}
      </div>
      {bad && <p className="field-error" role="alert">{bad}</p>}
    </Sheet>}
    {result && <Sheet title={result.desired ? '收藏结果' : '取消收藏结果'} onClose={closeSheet}>
      <WriteResults targets={result.targets} />
      {bad && <p className="field-error" role="alert">{bad}</p>}
      {failed.length > 0 && <div className="card-actions"><button className="btn btn-small" type="button" disabled={busy} onClick={() => write(result.desired, failed)}>重试失败的位置</button></div>}
    </Sheet>}
    </>
  );
}
