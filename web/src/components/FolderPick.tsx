import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { api, ApiError, type ExtraFolder, type FolderBrowse, type FolderChange, type RootReport } from '../api';
import { Sheet } from './Sheet';

export const troubles: Record<string, string> = { missing: '现在找不到，歌先留着', denied: '没有读取权限', empty: '是空的' };

/** 曲库读的全部文件夹：主文件夹和另外添加的，可以随时加、随时移除。 */
export function FolderList({ main, mainNote, extras, roots, packaged, changed, onError }: {
  main: string; mainNote?: string; extras: ExtraFolder[]; roots: RootReport[]; packaged: boolean;
  changed: (res: FolderChange) => void; onError: (text: string) => void;
}) {
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState('');
  const remove = async (f: ExtraFolder) => {
    if (!confirm(`把「${f.name}」移出曲库？文件不会动。以后再加回来，收藏和歌单还认得这些歌。`)) return;
    setBusy(f.name);
    try { changed(await api.removeFolder(f.name)); } catch (e) { onError((e as ApiError).message); } finally { setBusy(''); }
  };
  return (
    <div className="st-body fold-list">
      {(main || extras.length > 0) && (
        <ul role="list">
          {main && <li><div><b>{main.split('/').pop()}</b><small className="mono">{main}</small>{mainNote && <small className="fold-bad">{mainNote}</small>}</div><span className="fold-tag">主文件夹</span></li>}
          {extras.map((f) => {
            const songs = roots.find((r) => r.name === f.name)?.tracks;
            return (
              <li key={f.name}>
                <div><b>{f.name}</b><small className="mono">{f.dir}</small>
                  {f.error ? <small className="fold-bad">{troubles[f.error] ?? f.error}</small> : songs !== undefined && <small className="num">{songs.toLocaleString('zh-CN')} 首</small>}</div>
                <button type="button" className="btn btn-small btn-quiet" disabled={!!busy} aria-label={`移除 ${f.name}`} onClick={() => void remove(f)}>{busy === f.name ? '正在移除…' : '移除'}</button>
              </li>
            );
          })}
        </ul>
      )}
      <button type="button" className="btn fold-add" onClick={() => setAdding(true)}>添加文件夹</button>
      {adding && <FolderPick packaged={packaged} onClose={() => setAdding(false)} add={async (dir) => { const res = await api.addFolder(dir); setAdding(false); changed(res); }} />}
    </div>
  );
}

/** 挑一个文件夹。add 失败时把原因留在这里，可以改了再试。 */
export function FolderPick({ packaged, onClose, add: put, title = '添加文件夹' }: { packaged: boolean; onClose: () => void; add: (dir: string) => Promise<void>; title?: string }) {
  const [at, setAt] = useState<FolderBrowse | null>(null);
  const [path, setPath] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const open = useCallback(async (dir: string) => {
    setError('');
    setBusy(true);
    try {
      const next = await api.browseFolders(dir);
      setAt(next);
      setPath(next.dir);
    } catch (e) {
      setError((e as ApiError).message);
      if (dir) setPath(dir); // 看不了里面，仍可能已经授权，留着让人直接添加
    } finally {
      setBusy(false);
    }
  }, []);
  useEffect(() => { void open(''); }, [open]);
  const add = async (e: FormEvent) => {
    e.preventDefault();
    if (!path.trim() || busy) return;
    setBusy(true);
    setError('');
    try { await put(path.trim()); } catch (err) { setError((err as ApiError).message); setBusy(false); }
  };
  const row = (f: { name: string; path: string }) => (
    <li key={f.path}><button type="button" disabled={busy} onClick={() => void open(f.path)}>
      <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinejoin="round" /></svg>
      <span>{f.name}</span></button></li>
  );
  return (
    <Sheet title={title} className="fold-sheet" onClose={onClose}>
      <form onSubmit={add}>
        <label className="field"><span>文件夹路径</span>
          <input type="text" value={path} onChange={(e) => { setPath(e.target.value); setError(''); }} placeholder={packaged ? '/vol2/1000/Live' : '/music-live'} autoComplete="off" spellCheck={false} autoCapitalize="none" />
        </label>
        {error && <p className="field-error" role="alert">{error}</p>}
        <button className="btn btn-primary" type="submit" disabled={busy || !path.trim()}>{busy ? '请稍等…' : '添加这个文件夹'}</button>
      </form>
      {!!at?.authorized.length && <><h3>已授权给 TrackFerry</h3><ul role="list" className="fold-browse">{at.authorized.map((f) => row({ ...f, name: f.path }))}</ul></>}
      <h3>{at?.dir || (packaged ? '存储空间' : '容器里的文件夹')}</h3>
      <ul role="list" className="fold-browse">
        {at?.dir && <li><button type="button" disabled={busy} onClick={() => void open(at.parent)}><span>← 上一层</span></button></li>}
        {at?.dirs.map(row)}
      </ul>
      {at && !at.dirs.length && <p className="hint">里面没有文件夹了。</p>}
      <p className="hint">{packaged
        ? '看不到或读不了的文件夹，先到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。'
        : '这里只能看到挂进容器的文件夹。没有的话，先在 compose.yaml 的 volumes 里加一行，例如 /vol2/1000/Live:/music-live:ro，执行 docker compose up -d，再回来选 /music-live。'}</p>
    </Sheet>
  );
}
