import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { api, ApiError, reportOf, songsIn, type ExtraFolder, type FolderChange, type LibrarySources, type LibraryStatus, type MusicFolder, type RootReport } from '../api';
import { SOURCES_CHANGED, sourcesChanged } from './Feiniu';
import { FolderList } from './FolderPick';
import { Notice } from './Notice';
import { Pick } from './Pick';
import { Setting, type Light } from './Setting';
import { SourceIcon } from './SourceIcon';
import { clock, day } from '../copy';

const n = (value: number) => value.toLocaleString('zh-CN');
const scanIntervals = [
  { value: 15, label: '每 15 分钟' },
  { value: 30, label: '每 30 分钟' },
  { value: 60, label: '每 1 小时' },
  { value: 180, label: '每 3 小时' },
  { value: 360, label: '每 6 小时' },
  { value: 720, label: '每 12 小时' },
  { value: 1440, label: '每 24 小时' },
  { value: 0, label: '关' },
];
const skipLabels: Record<string, string> = {
  cue: 'CUE 分轨',
  format: '暂不支持的音频格式',
  dts: 'DTS 编码',
};

/** 音乐文件夹：本地目录曲库，支持 Docker 挂载与飞牛商店版自定义路径，可与音乐服务器同时开启。 */
export function FolderCard({ onLight }: { onLight: (l: Light) => void }) {
  const [lib, setLib] = useState<LibraryStatus | null>(null);
  const [folder, setFolder] = useState<MusicFolder | null>(null);
  const [use, setUse] = useState<LibrarySources | null>(null);
  const [packaged, setPackaged] = useState(false);
  const [configuredDir, setConfiguredDir] = useState('');
  const [envDir, setEnvDir] = useState('');
  const [mainDir, setMainDir] = useState('');
  const [extras, setExtras] = useState<ExtraFolder[]>([]);
  const [dirInput, setDirInput] = useState('');
  const [dirDirty, setDirDirty] = useState(false);
  const [dirMsg, setDirMsg] = useState<{ ok: boolean; text: string; canEnable?: boolean } | null>(null);
  const [move, setMove] = useState(false);
  const [savingDir, setSavingDir] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [flip, setFlip] = useState<boolean | null>(null);
  // 轮询的回调拿的是发出时的状态：用 ref 读「正在改」，免得刚开始打字就被一次晚到的刷新盖掉；
  // 序号让保存之后，保存前发出的那次刷新不再把旧路径写回来。
  const dirtyRef = useRef(false);
  const loadSeq = useRef(0);
  const edits = useRef(0);
  const editDir = (value: string) => {
    dirtyRef.current = true;
    edits.current++;
    setDirInput(value);
    setMove(false);
    setDirDirty(true);
    setDirMsg(null); // 上一个路径的「检测通过」不能挂在新路径下面
  };

  const load = useCallback(async () => {
    const mine = ++loadSeq.current;
    try {
      const l = await api.library();
      if (mine !== loadSeq.current) return;
      setLib({ ...l.library, every_minutes: l.every_minutes });
      setFolder(l.folder ?? null);
      setUse(l.use ?? null);
      setPackaged(!!l.packaged);
      const saved = l.folder_configured_dir ?? '';
      const fromEnv = l.folder_env_dir ?? '';
      setConfiguredDir(saved);
      setMainDir(l.folder_main_dir ?? '');
      setExtras(l.folder_extra ?? []);
      setEnvDir(fromEnv);
      setDirInput((cur) => {
        if (dirtyRef.current) return cur;
        if (saved) return saved;
        if (fromEnv) return fromEnv;
        return cur;
      });
      setError(null);
    } catch (e) {
      if (mine !== loadSeq.current) return;
      setError((e as ApiError).message);
    }
  }, []);

  const running = lib?.running ?? false;
  useEffect(() => {
    load();
    const t = setInterval(() => { if (!document.hidden) load(); }, running ? 1500 : 20000);
    return () => clearInterval(t);
  }, [load, running]);
  useEffect(() => {
    addEventListener(SOURCES_CHANGED, load);
    return () => removeEventListener(SOURCES_CHANGED, load);
  }, [load]);

  const unconfigured = use?.folder_why === 'unconfigured' || use?.folder_why === 'packaged';
  const notDocker = !packaged && use?.folder_why === 'not_docker';
  const serving = !!use?.folder;
  const missing = !unconfigured && (!folder || folder.error === 'missing' || use?.folder_why === 'missing');
  const empty = !unconfigured && !missing && folder!.readable && folder!.top_level_entries === 0;
  const last = reportOf(lib?.last, 'files');
  const report = running && reportOf(lib?.progress, 'files') || last;
  const many = (use?.order.length ?? 0) > 1;
  // 没有主文件夹时服务端仍报默认的 /music，那不是用户的文件夹。
  const ownMain = mainDir === '/music' && (packaged || missing || folder?.path !== mainDir) ? '' : mainDir;
  const own = many ? songsIn(last) : lib?.tracks ?? 0;
  const roots = report?.roots ?? [];
  const affected = roots.filter((root) => root.unreadable > 0 || root.damaged > 0 || root.error).length;
  const light: Light | null = !lib || !use ? null
    : !serving ? 'off'
    : unconfigured || missing || empty ? 'warn'
    : !folder!.readable ? 'bad'
    : affected > 0 || (!packaged && !folder!.read_only) ? 'warn' : 'ok';
  useEffect(() => { if (light) onLight(light); }, [light, onLight]);

  if (!lib || !use) return <Setting id="folder" icon={<SourceIcon name="folder" />} title="音乐文件夹">{error ? <Notice tone="error" title={error} /> : <span className="spinner" />}</Setting>;

  const scan = async () => {
    setBusy(true);
    try { await api.scanLibrary(); await load(); } catch (e) { setError((e as ApiError).message); } finally { setBusy(false); }
  };
  const forget = async () => {
    if (!confirm(`把曲库里来自文件夹的 ${n(own)} 首歌清掉？文件夹恢复后重新扫描会再读进来。`)) return;
    setBusy(true);
    try { await api.forgetEmpty(); await load(); } catch (e) { setError((e as ApiError).message); } finally { setBusy(false); }
  };
  const every = async (m: number) => {
    setLib((x) => x && { ...x, every_minutes: m });
    try { await api.setEvery(m); } catch (e) { setError((e as ApiError).message); }
  };
  const toggle = async (next: boolean) => {
    setError(null);
    setFlip(next);
    setBusy(true);
    try {
      await api.setLibrarySource('folder', next);
      await load();
      sourcesChanged();
    } catch (e) {
      setError((e as ApiError).message);
    } finally {
      setFlip(null);
      setBusy(false);
    }
  };
  const saveDir = async (nextDir: string) => {
    setSavingDir(true);
    setDirMsg(null);
    setError(null);
    ++loadSeq.current; // 保存前发出的刷新作废
    const editsBefore = edits.current;
    try {
      const res = await api.setFolderDir(nextDir.trim(), !!nextDir.trim() && move && serving && dirDirty && nextDir.trim() !== folder?.path);
      setMove(false);
      setConfiguredDir(res.folder_configured_dir ?? '');
      setMainDir(res.dir);
      const editedSince = edits.current !== editsBefore; // 保存途中又改了：留住新草稿，也不报旧路径的结果
      if (!editedSince) {
        dirtyRef.current = false;
        setDirInput(res.folder_configured_dir || (res.dir !== '/music' ? res.dir : ''));
        setDirDirty(false);
      }
      setFolder(res.folder ?? null);
      setUse(res.use ?? null);
      setLib((cur) => cur ? { ...cur, ...res.library } : res.library);
      sourcesChanged();
      if (editedSince) return;
      if (!nextDir.trim()) {
        setDirMsg({ ok: true, text: envDir ? '已恢复应用设置路径' : '已清空自定义路径' });
      } else if (res.folder?.error === 'missing') {
        setDirMsg({ ok: false, text: '目录不可用，请检查挂载和读取权限' });
      } else if (res.folder && !res.folder.readable) {
        setDirMsg({ ok: false, text: '目录存在但暂不可读：请先到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加该目录并设为只读' });
      } else {
        setDirMsg({
          ok: true,
          text: res.use?.folder ? '路径检测通过，已开始扫描音乐文件夹' : '路径检测通过！点击「立即开启并扫描」即可使用',
          canEnable: !res.use?.folder,
        });
      }
    } catch (e) {
      setDirMsg({ ok: false, text: (e as ApiError).message });
    } finally {
      setSavingDir(false);
    }
  };
  const foldersChanged = async (res: FolderChange) => {
    ++loadSeq.current;
    setError(null);
    setExtras(res.folder_extra);
    setFolder(res.folder);
    setUse(res.use);
    setLib((cur) => cur ? { ...cur, ...res.library } : res.library);
    // 加了文件夹就是要用它：音乐文件夹还关着时顺手打开。
    if (res.folder_extra.length > extras.length && !res.use.folder) await toggle(true);
    else { sourcesChanged(); await load(); }
  };
  const onSubmitDir = (e: FormEvent) => {
    e.preventDefault();
    if (dirInput.trim() && !savingDir) void saveDir(dirInput);
  };

  const on = flip ?? serving;
  const locked = unconfigured || notDocker || missing;
  const state = unconfigured ? '待设置路径'
    : notDocker ? '仅限 Docker / 飞牛'
    : missing ? (packaged ? '目录不存在' : '没有挂载')
    : !serving ? '已关'
    : !folder!.readable ? '未授权读取'
    : empty ? '目录是空的'
    : running ? '正在扫描'
    : `${n(own)} 首`;
  const says = unconfigured ? '先在飞牛「应用设置 → 授权目录」授予只读权限，再在下方添加文件夹'
    : notDocker ? '音乐文件夹支持 Docker 挂载或飞牛商店版配置路径后打开'
    : missing ? (packaged ? '填写的音乐目录当前不存在，请核对路径，或在下方添加别的文件夹' : '在 compose.yaml 里挂上音乐文件夹后即可打开')
    : !serving ? '打开后扫描音乐文件夹，读取标签、曲目序、封面与歌词，支持文件夹视图浏览'
    : !folder!.readable ? (packaged ? '目录存在但没有读取权限，请到飞牛「应用设置 → 授权目录」添加该目录' : '目录在，但程序没有读取权限')
    : empty ? '目录已连通，放进音频文件就会自动扫到'
    : undefined;
  const none = use.order.length === 0;
  const skippedEntries = Object.entries(last?.skipped_by ?? {}).filter(([, count]) => count > 0);

  return (
    <Setting id="folder" icon={<SourceIcon name="folder" />} title="音乐文件夹" light={light ?? 'off'} state={state} says={says}
      toggle={{ on, onToggle: toggle, disabled: locked && !on, busy: busy && flip !== null, expand: !notDocker && (unconfigured || missing), canExpand: !notDocker, label: on ? '关掉音乐文件夹' : '用音乐文件夹当曲库' }}
      aside={<>
        {!packaged && missing && !notDocker && (
          <details className="howto howto-fold">
            <summary>怎么挂载音乐文件夹</summary>
            <p>在 compose.yaml 的 volumes 里加一行（改成你的路径，末尾的 <code>:ro</code> 别删），再执行 <code>docker compose up -d</code>：</p>
            <pre>{'- /vol1/1000/Music:/music:ro'}</pre>
            <p>还有别的文件夹，每个多写一行，右边各起一个名字：</p>
            <pre>{'- /vol2/1000/Live:/music-live:ro\n- /vol3/1000/儿歌:/music-kids:ro'}</pre>
            <p className="hint">重建容器后，点「添加文件夹」，选 /music-live，再选 /music-kids。若挂载 CloudDrive2 / rclone 等网盘目录，末尾请写成 <code>:ro,rslave</code> 以支持挂载传播。</p>
          </details>
        )}
        {none && <p className="st-note">曲库的来源都关着：曲库现在是空的，点歌只会去线上找。</p>}
        {error && <p className="field-error" role="alert">{error}</p>}
      </>}>
      {!notDocker && (
        <FolderList main={ownMain} mainNote={ownMain && folder?.path === ownMain && !missing && !folder.readable ? '没有读取权限' : ownMain && folder?.path !== ownMain && !!folder ? '现在找不到' : undefined}
          extras={extras} roots={roots} packaged={packaged} changed={(res) => void foldersChanged(res)} onError={setError} />
      )}
      {packaged && (
        <div className="st-body">
          {ownMain && <details className="howto howto-fold" open={dirDirty || !!dirMsg || undefined}><summary>更换主文件夹</summary>
          <form className="form form-inline" onSubmit={onSubmitDir}>
            <label className="field">
              <span>主文件夹路径</span>
              <input
                type="text"
                value={dirInput}
                disabled={savingDir}
                onChange={(e) => editDir(e.target.value)}
                placeholder="/vol1/1000/Music"
                autoComplete="off"
                spellCheck={false}
                autoCapitalize="none"
              />
            </label>
              <div className="card-actions">
                <button className="btn btn-primary" type="submit" disabled={savingDir || !dirInput.trim()}>{savingDir ? '正在检测…' : '保存并检测'}</button>
                {configuredDir && (
                  <button className="btn btn-quiet" type="button" disabled={savingDir} onClick={() => void saveDir('')}>
                    {envDir ? '恢复应用设置路径' : '清空'}
                  </button>
                )}
              </div>
            </form>
            {configuredDir && envDir && configuredDir !== envDir && (
              <p className="hint">当前正使用网页设置的路径（已覆盖飞牛应用设置里的 <code className="mono">{envDir}</code>）。</p>
            )}
            {dirMsg && (
              <div className={`folder-dir-status ${dirMsg.ok ? 'ok' : 'bad'}`} role="status">
                <span>{dirMsg.text}</span>
                {dirMsg.canEnable && !serving && (
                  <button
                    type="button"
                    className="btn btn-small btn-primary"
                    disabled={busy}
                    onClick={() => { setDirMsg(null); void toggle(true); }}
                  >
                    立即开启并扫描
                  </button>
                )}
              </div>
            )}
          {dirDirty && dirInput.trim() && dirInput.trim() !== folder?.path && serving && (
            <label className="hint"><input type="checkbox" checked={move} disabled={savingDir} onChange={(e) => setMove(e.target.checked)} /> 原曲库整体搬迁，沿用收藏、文件夹规则和进度。仅在歌曲与相对路径都没变时勾选。</label>
          )}
          <p className="hint">默认按新曲库扫描。原目录的歌单和规则会保留，切回原目录后可继续使用。只是想多读一个文件夹的话，用上面的「添加文件夹」。</p>
          </details>}
          <details className="howto howto-fold" open={unconfigured || missing || (serving && !!folder && !folder.readable) || undefined}>
            <summary>飞牛商店版配置方法（两步完成）</summary>
            <ol>
              <li><b>先在飞牛授予目录权限</b>：打开飞牛桌面「应用中心」→ 找到 <b>TrackFerry</b> → 点「应用设置」→「授权目录」→ 添加你的音乐文件夹，权限选<b>只读</b>即可（如需把在线歌下载转存进该目录再选读写）。</li>
              <li><b>再添加文件夹</b>：点上方「添加文件夹」选中它；也可以在飞牛「文件管理」右键文件夹 →「详细信息」复制原始路径（如 <code>/vol1/1000/Music</code>）粘贴进去。加几个都行，加完就开始扫描。</li>
            </ol>
            <p className="hint">飞牛「应用设置 → 音乐文件夹」里填的是主文件夹；网页里的改动马上生效，不用重启应用。</p>
          </details>
        </div>
      )}
      {serving && empty && own > 0 && lib.empty_since ? (
        <Notice tone="warn" title={`曲库里还留着 ${n(own)} 首文件夹里的歌`}>
          <p>{day(lib.empty_since)} {clock(lib.empty_since).slice(0, 5)} 起这个文件夹就读不到歌了。可能是网络共享掉线，所以先不删；连续 24 小时都是空的才自动清掉。确实不要了可以现在清。</p>
          <div className="notice-actions"><button className="btn btn-small" disabled={busy || running} onClick={forget}>现在清掉</button></div>
        </Notice>
      ) : null}
      {serving && folder && !missing && !unconfigured && !empty && (
        <>
          {!folder.readable && (
            <Notice tone="error" title="程序读不了这个文件夹">
              <p>{packaged ? '目录存在但缺少读取权限。请到飞牛「应用中心 → TrackFerry → 应用设置 → 授权目录」添加该目录（只读）后重试。' : `${folder.error}。确认挂载的目录对容器的运行身份（PUID/PGID）可读。`}</p>
            </Notice>
          )}
          {folder.readable && !folder.read_only && (
            <Notice tone="warn" title={packaged ? '当前为可写权限' : '挂载成了可写'}>
              <p>{packaged ? 'TrackFerry 不会改动你的音乐文件；如果不需要把在线歌曲下载转存进这里，建议在飞牛「应用设置 → 授权目录」改为只读。' : 'TrackFerry 不会改动你的音乐，但建议在挂载路径末尾加上 :ro。'}</p>
            </Notice>
          )}
          <div className="folder-scan">
            <div className="folder-toolbar">
              <div className="folder-interval">
                <span>自动扫描</span>
                <Pick label="自动扫描" value={lib.every_minutes ?? 360} choices={scanIntervals} onPick={every} />
              </div>
              {folder.readable && (
                <button type="button" className="btn" disabled={running || busy} onClick={scan}>
                  {running ? <><span className="spinner spinner-tiny" />正在扫描</> : '立即扫描'}
                </button>
              )}
            </div>
            <div className="folder-meta num">
              {running && <span>已读 {n(many ? songsIn(report) : lib.seen)} 首</span>}
              <span>{many ? '合并曲库共 ' : ''}{n(lib.artists)} 位歌手</span>
              {!running && last?.finished_ms ? <span>最近扫描 {day(last.finished_ms)} {clock(last.finished_ms).slice(0, 5)}</span> : null}
              {!running && last && last.added > 0 ? <span>新读到 {n(last.added)} 首</span> : null}
              {!running && last && (last.skipped ?? 0) > 0 ? <span>跳过 {n(last.skipped!)} 个不支持文件</span> : null}
            </div>
          </div>
          {last?.error && <p className="field-error">{last.error}</p>}
          {skippedEntries.length > 0 && (
            <details className="st-more">
              <summary><span>跳过的文件</span><small>{n(last?.skipped ?? 0)} 个</small></summary>
              <dl className="kv">
                {skippedEntries.map(([why, count]) => (
                  <div key={why}>
                    <dt>{skipLabels[why] ?? why}</dt>
                    <dd>
                      <span className="num">{n(count)} 个</span>
                      {!!last?.skipped_some?.[why]?.length && <small className="mono">（例：{last.skipped_some[why].join('、')}）</small>}
                    </dd>
                  </div>
                ))}
              </dl>
            </details>
          )}
          <div className="folder-details">
            {roots.length > 0 && <ScanDetails roots={roots} affected={affected} />}
            <details className="st-more">
              <summary>文件夹信息</summary>
              <dl className="kv">
                <div><dt>{packaged ? '当前读取路径' : '容器里的路径'}</dt><dd className="mono">{folder.path}</dd></div>
                <div><dt>读取内容</dt><dd>曲目标签、曲目号/碟号、内嵌封面、同目录封面图片和 .lrc 歌词</dd></div>
                <div><dt>支持格式</dt><dd>MP3、FLAC、M4A、AAC、OGG、WAV、STRM 网盘直链、M3U8（自动识别 HLS 音频流与文件夹歌单）</dd></div>
                <div><dt>专辑分组</dt><dd>按专辑名分。同名专辑看专辑艺术家，没写就看是否在同一文件夹。</dd></div>
                <div><dt>自动扫描</dt><dd>只读新增或改过的文件。目录读不了时，会保留该目录已收录的歌曲。</dd></div>
              </dl>
            </details>
          </div>
        </>
      )}
    </Setting>
  );
}

function ScanDetails({ roots, affected }: { roots: RootReport[]; affected: number }) {
  const [query, setQuery] = useState('');
  const term = query.trim().toLowerCase();
  const filtered = term ? roots.filter((root) => (root.name || '根目录').toLowerCase().includes(term)) : roots;

  return (
    <details className="st-more">
      <summary>
        <span>扫描明细</span>
        <small>{n(roots.length)} 个目录</small>
        {affected > 0 && <small className="folder-warning">{n(affected)} 个需检查</small>}
      </summary>
      {roots.length > 8 && (
        <input className="folder-search" type="search" aria-label="搜索目录" placeholder="搜索目录"
          value={query} onChange={(event) => setQuery(event.target.value)} />
      )}
      {filtered.length > 0 ? (
        <div className="folder-roots" role="region" aria-label="已扫描目录" tabIndex={0} key={term}>
          <ul role="list">
            {filtered.map((root) => (
              <li key={root.name}>
                <div className="folder-root">
                  <b>{root.name || '根目录'}</b>
                  <span className="num">{n(root.tracks)} 首</span>
                </div>
                {root.by_name > 0 && <small>{n(root.by_name)} 首没有标签，按文件名认</small>}
                {root.unreadable > 0 && <small className="folder-warning">{n(root.unreadable)} 个没有读取权限</small>}
                {root.damaged > 0 && <small className="folder-warning">{n(root.damaged)} 个内容认不出</small>}
                {root.error && <small className="folder-warning">{root.error}</small>}
                {!!root.samples?.length && (
                  <details className="folder-samples">
                    <summary>查看问题路径</summary>
                    <ul>{root.samples.map((path) => <li key={path} className="mono">{path}</li>)}</ul>
                  </details>
                )}
              </li>
            ))}
          </ul>
        </div>
      ) : <p role="status">没有匹配的目录</p>}
    </details>
  );
}
