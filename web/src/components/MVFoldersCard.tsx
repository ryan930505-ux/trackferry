import { useEffect, useState } from 'react';
import { api, type MVFolders } from '../api';
import { coveredWhy, inside } from '../mv';
import { FolderPick, troubles } from './FolderPick';
import { onMVFolders, trackMVFolders } from './MV';
import { Setting } from './Setting';

const icon = <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M4 6.5h16v11H4zM10.4 9.6v4.8l4-2.4z" /></svg>;
const last = (dir: string) => dir.split('/').filter(Boolean).pop() ?? dir;

/** 单独存放的 MV 在哪。和歌放在一起的服务端自己会找，这里不列；只有找不进去时才说一句。 */
export function MVFoldersCard() {
  const [data, setData] = useState<MVFolders | null>(null);
  const [packaged, setPackaged] = useState(false);
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState('');
  const [error, setError] = useState('');
  const [note, setNote] = useState('');
  useEffect(() => {
    let alive = true;
    const off = onMVFolders((res, err) => {
      if (!alive) return;
      if (res) { setData(res); setError(''); }
      else if (err) { setData((d) => d ? { ...d, scanning: false } : d); setError(err); }
    });
    api.mvFolders().then((res) => {
      if (!alive) return;
      setData(res);
      trackMVFolders(res);
    }, (e: Error) => { if (alive) setError(e.message); });
    api.library().then((l) => { if (alive) setPackaged(!!l.packaged); }, () => {});
    return () => { alive = false; off(); };
  }, []);
  const folders = data?.folders ?? [];
  const custom = folders.filter((f) => !f.deploy).map((f) => f.dir);
  const auto = data?.auto ?? [];
  const shut = (error: string) => {
    const those = auto.filter((f) => f.error === error);
    return those.length > 0 && <p className="st-note">{those.map((f) => `「${f.dir}」`).join('、')}读不到，里面的 MV 找不出来。{packaged
      ? '到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加它，权限选只读。'
      : error === 'missing' ? '在 compose.yaml 的 volumes 里把音乐文件夹只读挂到这个路径，再执行 docker compose up -d。' : '在 NAS 上给它读取权限。'}</p>;
  };
  const save = async (dirs: string[], added = '') => {
    const before = folders.map((f) => f.dir);
    const res = await api.setMVFolders(dirs);
    setData(res);
    setError('');
    trackMVFolders(res, { saved: true });
    const covered = res.covered ?? [], twice = before.some((d) => inside(d, added) && inside(added, d)); // 加了一样的，服务端不另说
    const after = res.folders.map((f) => f.dir), found = (res.auto ?? []).map((f) => f.dir);
    setNote((covered.length || !twice ? covered : [added]).map((d) => coveredWhy(d, found, before, after)).join(''));
  };
  const remove = async (dir: string) => {
    setBusy(dir);
    try { await save(custom.filter((d) => d !== dir)); } catch (e) { setError((e as Error).message); } finally { setBusy(''); }
  };
  return (
    <Setting id="mv" icon={icon} title="MV 文件夹" state={folders.length ? `${folders.length} 个` : undefined} light={folders.some((f) => f.error === 'missing' || f.error === 'denied') ? 'warn' : folders.length ? 'ok' : 'off'}
      says="和歌放在一起的不用加"
      aside={shut('denied')}>
      <div className="st-body fold-list">
        {shut('missing') /* 没挂音乐文件夹的人多半用不上，展开了再说 */}
        {folders.length > 0 && <ul role="list">{folders.map((f) => (
          <li key={f.dir}>
            <div><b>{last(f.dir)}</b><small className="mono">{f.dir}</small>
              {f.error === 'covered' ? <small>{auto.some((a) => inside(f.dir, a.dir)) ? (f.deploy ? '这里已经会自动找' : '这里已经会自动找，可以移除') : (f.deploy ? '没有单独扫描' : '没有单独扫描，可以移除')}</small> : f.error ? <small className="fold-bad">{f.error === 'missing' ? '现在找不到' : troubles[f.error] ?? f.error}</small> : data?.scanning && f.videos === 0 ? <small>正在找视频…</small> : <small className="num">{f.videos.toLocaleString('zh-CN')} 个视频</small>}</div>
            {f.deploy
              ? <span className="fold-tag">安装时指定</span>
              : <button type="button" className="btn btn-small btn-quiet" disabled={!!busy} aria-label={`移除 ${last(f.dir)}`} onClick={() => void remove(f.dir)}>{busy === f.dir ? '正在移除…' : '移除'}</button>}
          </li>
        ))}</ul>}
        <button type="button" className="btn fold-add" disabled={!data} onClick={() => { setNote(''); setAdding(true); }}>添加文件夹</button>
        {folders.some((f) => f.deploy) && <p className="hint">{packaged ? '标着「安装时指定」的目录来自飞牛「应用设置 → MV 文件夹」，改它要去那里；在网页上添加或移除其他文件夹不受影响。' : '标着「安装时指定」的目录来自启动配置（TRACKFERRY_MV_DIR）；在网页上添加或移除其他文件夹不受影响。'}</p>}
        {note && <p className="hint" role="status">{note}</p>}
        {error && <p className="field-error" role="alert">{error}</p>}
      </div>
      {adding && <FolderPick title="添加 MV 文件夹" packaged={packaged} onClose={() => setAdding(false)} add={async (dir) => { await save([...custom, dir], dir); setAdding(false); }} />}
    </Setting>
  );
}
