import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, ApiError, type Account as AccountT, type Device, type LinkResult, type UpdateStatus } from '../api';
import { useSession } from '../session';
import { ADMIN_SETTING_GROUPS, visibleSettingGroups } from '../permissions';
import { Notice } from '../components/Notice';
import { FeiniuCard } from '../components/Feiniu';
import { FolderCard } from '../components/Folder';
import { FoldersSettingCard } from '../components/FoldersSettingCard';
import { MVFoldersCard } from '../components/MVFoldersCard';
import { LibraryOrderCard } from '../components/LibraryOrder';
import { ListsSettings } from '../components/ListsSettings';
import { LibraryServerCard } from '../components/LibraryServer';
import { HomeAssistant } from '../components/HomeAssistant';
import { HooksCard } from '../components/Hooks';
import { PushAudioCard } from '../components/PushAudio';
import { BackupCard, LogsCard } from '../components/OpsCards';
import { MyAccountCard } from '../components/MyAccount';
import { FamilyMembersCard } from '../components/FamilyMembers';
import { AlarmsPanel } from '../components/Alarms';
import { LibraryStackIcon, LinkIcon, NotesIcon, OPEN_SETTING, openSetting, PushIcon, Setting, SettingDeck, SettingGroup, ShieldUsersIcon, SparkIcon, useSlidingPill, WavesIcon, WrenchIcon, type Light } from '../components/Setting';
import { ModeRow, ModeSheet, type ModeActions } from './Experience';
import { SourceIcon } from '../components/SourceIcon';
import { useInstall } from '../pwa';
import { Signature } from '../components/Signature';
import { Playing } from '../components/Playing';
import { NonMusicCard } from '../components/NonMusicCard';
import { VoiceFormat } from '../components/VoiceFormat';
import { Listening } from '../components/Listening';
import { AddressCard } from '../components/AddressCard';
import { ConnectionCard } from '../components/ConnectionCard';
import { ThisDevice } from '../components/ThisDevice';
import { BrandSetting } from '../components/BrandSetting';
import { Sources } from '../components/Sources';
import { QualityCard } from '../components/QualityCard';
import { ServersCard } from '../components/Servers';
import { AcquireCard } from '../components/AcquireCard';
import { StorageCard } from '../components/Storage';
import { CommentsCard } from '../components/Comments';
import { useBackdrop } from '../stage/Stage';
import { LinkAccount } from '../components/LinkAccount';
import { AppsDownload } from '../components/AppsDownload';
import { explainSync, qqGroup, timeAgo } from '../copy';
import { useBrand } from '../brand';
import word from '../assets/brand/wordmark.svg';
import { Funding } from '../components/Funding';
import laozuArt from '../assets/brand/laozu.webp';
import qrQQ from '../assets/brand/qr-qq.webp';
import qrWX from '../assets/brand/qr-wx.webp';
import './settings.css';

// 设置分成几组，侧栏和正文一一对应。卡片默认收起，只露一行要点。
const allGroups = ADMIN_SETTING_GROUPS;
const parts = [...allGroups.flatMap(([, ps]) => [...ps]), ['alarms', '音乐闹钟'] as const];
type Part = string;
const libKeys = ['feiniu', 'navidrome', 'jellyfin', 'emby', 'folder'] as const;
type LibSource = (typeof libKeys)[number];
type LibKey = LibSource | 'order';
// 哪些曲库没启用要等几个接口都回来才知道；记下上次的结果，弱网下首屏就按它折好，不再先全列出来再收起
const LIBS_SEEN = 'tf-settings-libs';
const seenLibs = (): Partial<Record<LibKey, Light>> => { try { return JSON.parse(localStorage.getItem(LIBS_SEEN) || '{}') ?? {}; } catch { return {}; } };

export function Account({ account, devices = [], build, startScanning, onChanged, onLogout, modeActions }: {
  modeActions: ModeActions;
  account: AccountT;
  devices?: Device[];
  build: { version: string; commit: string };
  startScanning: boolean;
  onChanged: () => Promise<void>;
  onLogout: () => void;
}) {
  useBackdrop();
  const { canSettings, canManageAnyAlarm, session } = useSession();
  const [modeOpen, setModeOpen] = useState(false);
  const groups = visibleSettingGroups(canSettings, canManageAnyAlarm, session?.experience?.can_change_mode);
  const [alarmCreateTick, setAlarmCreateTick] = useState(0);
  const [scanning, setScanning] = useState(startScanning);
  const [linkedNow, setLinkedNow] = useState<LinkResult | null>(null);
  const [confirmUnlink, setConfirmUnlink] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const onLinked = async (qr: LinkResult) => {
    setLinkedNow(qr);
    setScanning(false);
    await onChanged();
  };

  const unlink = async () => {
    setBusy(true);
    setError(null);
    try {
      await api.unlink();
      setConfirmUnlink(false);
      setLinkedNow(null);
      await onChanged();
    } catch (e) {
      setError((e as ApiError).message);
    } finally {
      setBusy(false);
    }
  };

  const [lights, setLights] = useState<Partial<Record<Part, Light>>>({});
  const feiniuLight = useCallback((l: Light) => { setLights((x) => ({ ...x, feiniu: l })); setLibs((x) => ({ ...x, feiniu: l })); }, []);
  const navidromeLight = useCallback((l: Light) => { setLights((x) => ({ ...x, navidrome: l === 'off' ? undefined : l })); setLibs((x) => ({ ...x, navidrome: l })); }, []);
  const jellyfinLight = useCallback((l: Light) => { setLights((x) => ({ ...x, jellyfin: l === 'off' ? undefined : l })); setLibs((x) => ({ ...x, jellyfin: l })); }, []);
  const embyLight = useCallback((l: Light) => { setLights((x) => ({ ...x, emby: l === 'off' ? undefined : l })); setLibs((x) => ({ ...x, emby: l })); }, []);
  const folderLight = useCallback((l: Light) => { setLights((x) => ({ ...x, folder: l === 'off' ? undefined : l })); setLibs((x) => ({ ...x, folder: l })); }, []);
  const orderLight = useCallback((l: Light) => { setLights((x) => ({ ...x, order: l === 'off' ? undefined : l })); setLibs((x) => ({ ...x, order: l })); }, []);
  const sourceLight = useCallback((l: Light) => setLights((x) => ({ ...x, sources: l })), []);
  const serverLight = useCallback((l: Light) => setLights((x) => ({ ...x, servers: l })), []);
  const acquireLight = useCallback((l: Light) => setLights((x) => ({ ...x, acquire: l === 'ok' ? undefined : l })), []);
  const addressLight = useCallback((l: Light) => setLights((x) => ({ ...x, address: l === 'ok' ? undefined : l })), []);
  const storageLight = useCallback((l: Light) => setLights((x) => ({ ...x, storage: l === 'ok' ? undefined : l })), []);
  const homeLight = useCallback((l: Light) => setLights((x) => ({ ...x, home: l })), []);
  const pushLight = useCallback((l: Light) => setLights((x) => ({ ...x, push: l })), []);
  const hooksLight = useCallback((l: Light) => setLights((x) => ({ ...x, hooks: l === 'off' ? undefined : l })), []);
  const aboutLight = useCallback((l: Light | null) => setLights((x) => ({ ...x, about: l ?? undefined })), []);
  const [live, setLibs] = useState<Partial<Record<LibKey, Light>>>({});
  const [seen] = useState(seenLibs);
  const libs: Partial<Record<LibKey, Light>> = { ...seen, ...live };
  const libsKey = JSON.stringify(libs);
  const settled = libKeys.every((k) => live[k]) && live.order !== undefined;
  useEffect(() => { if (settled) { try { localStorage.setItem(LIBS_SEEN, JSON.stringify(live)); } catch { /* 存不下就下次再全列 */ } } }, [settled, live]);
  const defaultLibTab = libKeys.find((k) => libs[k] && libs[k] !== 'off') ?? 'feiniu';
  const hide = (k: string) => k === 'order' ? libs.order === 'off' : false;
  const mine: Light = !account.linked ? 'warn' : account.relink_required ? 'bad' : 'ok';
  const [activeGroup, setActiveGroup] = useState<string>('all');
  const groupBarRef = useRef<HTMLDivElement>(null);
  const groupPill = useSlidingPill(groupBarRef, activeGroup);
  const groupTabs = useMemo(() => groups.map(([g, ps]) => ({
    key: g || 'about',
    label: g || '关于',
    items: ps.map(([p]) => p),
  })), [groups]);

  // 聚合每个分组内最需要关注的状态（故障优先于提醒），方便在顶部分组胶囊上一眼发现。
  const groupAlert = (itemKeys: readonly string[]): 'bad' | 'warn' | undefined => {
    let warn = false;
    for (const p of itemKeys) {
      const l = p === 'xiaomi' ? mine : lights[p as Part];
      if (l === 'bad') return 'bad';
      if (l === 'warn') warn = true;
    }
    return warn ? 'warn' : undefined;
  };

  // 其他卡片通过 openSetting(id) 跨组跳转时，如果目标项不在当前筛选分组内，自动切回“全部”确保能定位到。
  useEffect(() => {
    const onOpen = (e: Event) => {
      const id = (e as CustomEvent<string>).detail;
      if (!id) return;
      setActiveGroup((cur) => {
        if (cur === 'all') return cur;
        const tab = groupTabs.find((t) => t.key === cur);
        return tab?.items.includes(id) ? cur : 'all';
      });
    };
    addEventListener(OPEN_SETTING, onOpen);
    return () => removeEventListener(OPEN_SETTING, onOpen);
  }, [groupTabs]);

  // 若权限变化导致当前选中的分组不再可见，自动回退到“全部”。
  useEffect(() => {
    if (activeGroup !== 'all' && !groupTabs.some((t) => t.key === activeGroup)) {
      setActiveGroup('all');
    }
  }, [activeGroup, groupTabs]);

  const selectGroup = (key: string, el?: HTMLButtonElement | null) => {
    const next = activeGroup === key && key !== 'all' ? 'all' : key;
    setActiveGroup(next);
    el?.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' });
    if (scrollY > 120) {
      const smooth = !matchMedia('(prefers-reduced-motion: reduce)').matches;
      scrollTo({ top: 0, behavior: smooth ? 'smooth' : 'auto' });
    }
  };
  const showGroup = (key: string) => activeGroup === 'all' || activeGroup === key;

  const [at, setAt] = useState<Part>(canSettings ? 'feiniu' : session?.experience?.can_change_mode ? 'experience' : 'quality');
  const navLockUntil = useRef(0);
  const navTimer = useRef<number | null>(null);
  useEffect(() => () => { if (navTimer.current !== null) window.clearTimeout(navTimer.current); }, []);
  useEffect(() => {
    const f = () => {
      if (Date.now() < navLockUntil.current) return;
      const tops = parts.flatMap(([p]) => {
        const element = document.getElementById(`set-${p}`);
        if (!element) return [];
        const target = element.offsetParent ? element : element.closest('.st');
        if (!target || !(target as HTMLElement).offsetParent) return [];
        return [[p, target.getBoundingClientRect().top] as const];
      }).sort((a, b) => a[1] - b[1]);
      const first = tops[0]?.[0] ?? (canSettings ? 'feiniu' : 'quality');
      const end = innerHeight + scrollY >= document.documentElement.scrollHeight - 4 && scrollY > 0;
      setAt(end ? (tops.at(-1)?.[0] ?? 'about') : (tops.filter(([, y]) => y <= 148).at(-1)?.[0] ?? first));
    };
    f();
    addEventListener('scroll', f, { passive: true });
    return () => removeEventListener('scroll', f);
  }, [libsKey, canSettings, activeGroup]);
  const go = (p: Part) => {
    if (activeGroup !== 'all') {
      const tab = groupTabs.find((t) => t.key === activeGroup);
      if (!tab?.items.includes(p)) setActiveGroup('all');
    }
    setAt(p);
    navLockUntil.current = Date.now() + 650;
    openSetting(p);
    const smooth = !matchMedia('(prefers-reduced-motion: reduce)').matches;
    const alignTarget = (behavior: ScrollBehavior) => {
      const raw = document.getElementById(`set-${p}`);
      const deck = raw?.closest('.st-deck') as HTMLElement | null;
      const target = (deck ?? raw) as HTMLElement | null;
      if (!target) return;
      const offset = 104;
      const top = Math.max(0, window.scrollY + target.getBoundingClientRect().top - offset);
      window.scrollTo({ top, behavior });
    };
    requestAnimationFrame(() => requestAnimationFrame(() => alignTarget(smooth ? 'smooth' : 'auto')));
    if (navTimer.current !== null) window.clearTimeout(navTimer.current);
    // 卡片/合并页签展开有 ~260ms 过渡，高度稳定后若被上方展开挤偏则补一次精准校正
    navTimer.current = window.setTimeout(() => {
      navTimer.current = null;
      const raw = document.getElementById(`set-${p}`);
      const target = (raw?.closest('.st-deck') ?? raw) as HTMLElement | null;
      if (!target) return;
      const rectTop = target.getBoundingClientRect().top;
      if (rectTop < 88 || rectTop > 132) alignTarget('auto');
    }, 340);
  };

  const explanation = linkedNow?.sync ? explainSync(linkedNow.sync) : null;

  return (
    <div className="settings">
      <header className="page-head">
        <h1>设置</h1>
      </header>
      {groupTabs.length > 1 && (
        <div className="st-group-bar-wrap">
          <div className="st-group-dock glass dock-glass">
            <div ref={groupBarRef} className="st-group-bar" role="tablist" aria-label="设置分组">
              <span
                className={`st-group-indicator${groupPill.ready ? ' is-ready' : ''}`}
                aria-hidden="true"
                style={{ transform: `translateX(${groupPill.left}px)`, width: `${groupPill.width}px` }}
              />
              <button
                type="button"
                role="tab"
                aria-selected={activeGroup === 'all'}
                className={`st-gtab${activeGroup === 'all' ? ' on' : ''}`}
                onClick={(e) => selectGroup('all', e.currentTarget)}
              >
                全部
              </button>
              {groupTabs.map((t) => {
                const alert = groupAlert(t.items);
                const on = activeGroup === t.key;
                return (
                  <button
                    key={t.key}
                    type="button"
                    role="tab"
                    aria-selected={on}
                    className={`st-gtab${on ? ' on' : ''}`}
                    onClick={(e) => selectGroup(t.key, e.currentTarget)}
                  >
                    <span>{t.label}</span>
                    {alert && <i className={alert} aria-label={alert === 'bad' ? '需要处理' : '有提醒'} />}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}
      <div className="st-cols">
      <nav className="st-nav" aria-label="设置分类">
        {groups.map(([g, ps]) => (
          <div key={g || 'end'} className="st-nav-group">
            {g && <small>{g}</small>}
            {ps.filter(([p]) => !canSettings || !hide(p)).map(([p, name]) => { const l = p === 'xiaomi' ? mine : lights[p as Part]; return <button key={p} type="button" aria-current={at === p || undefined} onClick={() => go(p as Part)}>{name}{l && <i className={l} />}</button>; })}
          </div>
        ))}
      </nav>
      <div className="st-list">
      {explanation && <Notice tone={explanation.tone} title={`已关联新的登录，${explanation.title}`}>{explanation.body && <p>{explanation.body}</p>}</Notice>}

      {canSettings && (
      <SettingGroup title="曲库" hidden={!showGroup('曲库')}>
        <SettingDeck
          id="library-sources"
          icon={<LibraryStackIcon />}
          title="曲库来源"
          says="连接飞牛、Navidrome、Jellyfin、Emby 或音乐文件夹，并可排序"
          defaultTab={defaultLibTab}
          summarize={(reports) => {
            const names: Record<string, string> = { feiniu: '飞牛音乐', navidrome: 'Navidrome', jellyfin: 'Jellyfin', emby: 'Emby', folder: '音乐文件夹' };
            const activeNames: string[] = [];
            let worst: Light | undefined;
            for (const k of libKeys) {
              const l = reports[k]?.light ?? libs[k];
              if (l === 'bad') worst = 'bad';
              else if (l === 'warn' && worst !== 'bad') worst = 'warn';
              else if (l === 'ok' && !worst) worst = 'ok';
              if (l && l !== 'off') activeNames.push(names[k]);
            }
            const label = activeNames.length === 0 ? '未启用'
              : activeNames.length <= 2 ? activeNames.join(' · ')
              : `${activeNames[0]} 等 ${activeNames.length} 个`;
            return { state: label, light: worst ?? 'off' };
          }}
          tabs={[
            { id: 'feiniu', label: '飞牛音乐', content: <FeiniuCard onLight={feiniuLight} /> },
            { id: 'navidrome', label: 'Navidrome', content: <LibraryServerCard kind="navidrome" onLight={navidromeLight} /> },
            { id: 'jellyfin', label: 'Jellyfin', content: <LibraryServerCard kind="jellyfin" onLight={jellyfinLight} /> },
            { id: 'emby', label: 'Emby', content: <LibraryServerCard kind="emby" onLight={embyLight} /> },
            { id: 'folder', label: '音乐文件夹', content: <FolderCard onLight={folderLight} /> },
            { id: 'order', label: '来源顺序', hidden: libs.order === 'off', content: <LibraryOrderCard onLight={orderLight} /> },
          ]}
        />
        <ListsSettings />
        <FoldersSettingCard />
        <MVFoldersCard />
      </SettingGroup>
      )}

      <SettingGroup title="播放" hidden={!showGroup('播放')}>
      {session?.experience?.can_change_mode && <>
        <ModeRow onClick={() => setModeOpen(true)} />
        {modeOpen && <ModeSheet session={session} {...modeActions} close={() => setModeOpen(false)} />}
      </>}
      <QualityCard />
      <ConnectionCard />
      </SettingGroup>

      {canSettings && (
      <SettingGroup title="小爱音箱" hidden={!showGroup('小爱音箱')}>
        <SettingDeck
          id="speaker-link"
          icon={<LinkIcon />}
          title="音箱连接"
          says="关联小米账号并配置音箱取歌地址，让小爱能听懂且放出声"
          tabs={[
            {
              id: 'xiaomi',
              label: '小米账号',
              content: (
                <Setting id="xiaomi" force={scanning} icon={<SourceIcon name="xiaomi" />} title="小米账号" light={mine} state={account.linked ? (account.relink_required ? '登录已失效' : '已关联') : '未关联'}
                  says={account.last_sync && account.linked ? explainSync(account.last_sync).title : '用来读取音箱听到的话和控制播放'}
                  actions={scanning ? undefined : <><button className={`btn ${account.linked && !account.relink_required ? '' : 'btn-primary'}`} onClick={() => setScanning(true)}>{account.linked ? '重新登录' : '关联小米账号'}</button>{account.linked && !confirmUnlink && <button className="btn btn-quiet" onClick={() => setConfirmUnlink(true)}>解除关联</button>}</>}>
                    {account.linked && <dl className="kv">
                      {account.user_id && <div><dt>小米 ID</dt><dd className="mono">{account.user_id}</dd></div>}
                      {account.linked_at && <div><dt>关联</dt><dd>{timeAgo(account.linked_at)}</dd></div>}
                      {account.token_obtained_at && <div><dt>访问令牌</dt><dd>{timeAgo(account.token_obtained_at)}更新，到期前自动续期</dd></div>}
                      {account.last_sync && <div><dt>读取音箱</dt><dd>{timeAgo(account.last_sync.at)}</dd></div>}
                    </dl>}
                    {confirmUnlink && (
                      <div className="confirm">
                        <p>解除后会删除 NAS 上的小米登录凭据，不再读取口令。音箱设置会保留，下次关联后恢复。</p>
                        <div className="card-actions">
                          <button className="btn btn-danger" onClick={unlink} disabled={busy}>{busy ? '正在解除…' : '确认解除'}</button>
                          <button className="btn btn-quiet" onClick={() => setConfirmUnlink(false)}>取消</button>
                        </div>
                      </div>
                    )}
                    {error && <p className="field-error" role="alert">{error}</p>}
                    {scanning && (
                      <div className="linking">
                        {account.linked && <p className="hint">登录成功后替换现在的登录。<button className="link" onClick={() => { api.cancelQR().catch(() => {}); api.cancelPassword().catch(() => {}); setScanning(false); }}>取消</button></p>}
                        <LinkAccount onLinked={onLinked} />
                      </div>
                    )}
                </Setting>
              ),
            },
            { id: 'address', label: '取歌地址', content: <AddressCard onLight={addressLight} /> },
          ]}
        />
        <SettingDeck
          id="speaker-voice"
          icon={<NotesIcon />}
          title="语音与点歌"
          says="听歌识别频率、播完续播规则、点歌格式与非音乐放行关键词"
          tabs={[
            { id: 'listen', label: '听歌识别', content: <Listening /> },
            { id: 'playing', label: '连续播放', content: <Playing /> },
            { id: 'voice-format', label: '点歌格式', content: <VoiceFormat /> },
            { id: 'non-music', label: '非音乐放行', content: <NonMusicCard /> },
          ]}
        />
      </SettingGroup>
      )}

      {canSettings && (
      <SettingGroup title="找歌" hidden={!showGroup('找歌')}>
        <SettingDeck
          id="find-sources"
          icon={<WavesIcon />}
          title="外部找歌"
          says="曲库里没有的歌，按顺位从在线音源与 Subsonic 服务器补齐"
          tabs={[
            { id: 'sources', label: '在线音源', content: <Sources onLight={sourceLight} /> },
            { id: 'servers', label: 'Subsonic', content: <ServersCard onLight={serverLight} /> },
          ]}
        />
        <SettingDeck
          id="find-extra"
          icon={<SparkIcon />}
          title="转存与热评"
          says="把喜欢的在线歌曲转存进曲库，以及播放页展示歌曲热评"
          tabs={[
            { id: 'acquire', label: '下载转存', content: <AcquireCard onLight={acquireLight} /> },
            { id: 'comments', label: '歌曲热评', content: <CommentsCard /> },
          ]}
        />
      </SettingGroup>
      )}

      <SettingGroup title="设备与安全" hidden={!showGroup('设备与安全')}>
        <ThisDevice />
        {canSettings && <BrandSetting />}
        {canSettings ? (
          <SettingDeck
            id="account-family"
            icon={<ShieldUsersIcon />}
            title="账号与成员"
            says="管理当前账号密码、已登录设备与家庭成员权限"
            tabs={[
              { id: 'password', label: '我的账号', content: <MyAccountCard onLogout={onLogout} /> },
              { id: 'family', label: '家庭成员', content: <FamilyMembersCard devices={devices} /> },
            ]}
          />
        ) : (
          <MyAccountCard onLogout={onLogout} />
        )}
        {canSettings && (
          <SettingDeck
            id="automation-push"
            icon={<PushIcon />}
            title="联动与推送"
            says="接入 Home Assistant、事件 Webhook 通知与定时/外部音频推送"
            tabs={[
              { id: 'home', label: 'Home Assistant', content: <HomeAssistant onLight={homeLight} /> },
              { id: 'hooks', label: '事件推送', content: <HooksCard onLight={hooksLight} /> },
              { id: 'push', label: '推送音频', content: <PushAudioCard onLight={pushLight} /> },
            ]}
          />
        )}
        {canSettings && (
          <SettingDeck
            id="ops-storage"
            icon={<WrenchIcon />}
            title="空间与维护"
            says="查看缓存占用、系统运行日志以及配置备份与恢复"
            tabs={[
              { id: 'storage', label: '缓存与空间', content: <StorageCard onLight={storageLight} /> },
              { id: 'logs', label: '运行日志', content: <LogsCard /> },
              { id: 'backup', label: '备份与恢复', content: <BackupCard onChanged={onChanged} /> },
            ]}
          />
        )}
      </SettingGroup>

      {!canSettings && canManageAnyAlarm && (
        <SettingGroup title="闹钟" hidden={!showGroup('闹钟')}>
          <Setting
            id="alarms"
            icon={<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><circle cx="12" cy="13" r="7.5" /><path d="M12 9.5v3.8l2.5 1.5M5 4.5 2.8 6.7M19 4.5l2.2 2.2" /></svg>}
            title="音乐闹钟"
            says="管理已授权给你的音箱上的闹钟"
            actions={<button type="button" className="btn btn-primary" onClick={() => setAlarmCreateTick((n) => n + 1)}>新建闹钟</button>}
          >
            <AlarmsPanel devices={devices} createTick={alarmCreateTick} />
          </Setting>
        </SettingGroup>
      )}

      <div className="st-about-wrap" hidden={!showGroup('about')}>
        <About build={build} onLight={aboutLight} />
      </div>
      </div>
      </div>
    </div>
  );
}

export function About({ build, onLight }: { build: { version: string; commit: string }; onLight?: (l: Light | null) => void }) {
  const install = useInstall();
  const { canSettings } = useSession(); // 检查和安装更新只有管理员能做，成员不发这个请求
  const [up, setUp] = useState<UpdateStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => { if (canSettings) api.update().then(setUp).catch(() => {}); }, [canSettings]);
  useEffect(() => { onLight?.(up?.newer ? 'warn' : null); }, [up?.newer, onLight]);
  const check = async () => {
    setBusy(true);
    setError(null);
    try { setUp(await api.checkUpdate()); } catch (e) { setError((e as ApiError).message); } finally { setBusy(false); }
  };
  const brand = useBrand();
  return (
    <section className="st" id="set-about">
      <div className="st-about">
        <img src={brand.markUrl} alt="" width={96} height={96} />
        <div>
          <img src={word} alt="TrackFerry" width={150} />
          <p>小爱点歌，曲库优先</p>
          <small className="num">版本 {build.version}{build.commit && build.commit !== 'unknown' && `（${build.commit}）`}{up && !up.newer && up.checked_ms ? up.error ? `，${up.error}` : '，已是最新' : ''}</small>
          {up?.failed && !up.newer && <small className="field-error">{up.failed} 没能启动，已退回</small>}
        </div>
        {install && <button className="btn" onClick={install}>装到桌面</button>}
        {canSettings && <button className="btn" onClick={check} disabled={busy}>{busy ? <><span className="spinner spinner-tiny" />正在检查</> : '检查更新'}</button>}
      </div>
      {error && <p className="field-error st-body">{error}</p>}
      {up && <div id="update-proxy"><UpdateProxy saved={up.proxy ?? ''} onStatus={setUp} /></div>}
      {up?.newer && (
        <div className="st-body st-update">
          <h3><b className="num">{up.latest}</b>{up.published && <small>{new Date(up.published).toLocaleDateString('zh-CN')}发布</small>}{up.url && <a href={up.url} target="_blank" rel="noreferrer">更新说明</a>}</h3>
          {up.notes && <pre className="st-notes">{up.notes.replace(/^#+ +/gm, '').replace(/^[-*] +/gm, '· ')}</pre>}
          {up.packaged && !up.installable && <PackagedWays latest={up.latest ?? ''} />}
          <Install up={up} running={build.version} onStatus={setUp} />
          {up.packaged ? up.installable && <p className="hint">应用中心里的版本号会暂时显示旧的，属正常。等应用中心更新到同一版或更新的版本，会自动换回应用中心的版本。</p>
            : up.image === 'ffmpeg'
            ? <div><p>你用的是带 ffmpeg 的镜像，不提供页面内更新，只能拉新镜像：在 compose.yaml 所在目录执行下面的命令，数据不受影响。镜像写了固定版本号的，先改成 ffmpeg 或 <span className="num">{up.latest}-ffmpeg</span>：</p><pre>docker compose pull &amp;&amp; docker compose up -d</pre></div>
            : <div><p>{up.installable && '也可以用命令更新：'}在 compose.yaml 所在目录执行下面的命令，数据不受影响。镜像写了固定版本号的，先改成 latest 或 <span className="num">{up.latest}</span>：</p><pre>docker compose pull &amp;&amp; docker compose up -d</pre></div>}
        </div>
      )}
      {up?.packaged && <EarlySwitch up={up} onStatus={setUp} />}
      <AppsDownload className="st-body apps-dl-in" />
      <Funding crew={<Crew />} />
      <div className="st-sig"><Signature /></div>
    </section>
  );
}

/** The QQ group, WeChat Laozu group teaser and the tip jar, drawn as part of the about card. */
function Crew() {
  return (
    <div className="crew">
      <div className="crew-invite">
        <div className="crew-master">
          <svg className="crew-echo" aria-hidden="true" viewBox="0 0 280 70" fill="none" strokeWidth="0.9" stroke="currentColor">
            <path d="M1 45 Q50 0 112 38 T243 28 Q260 20 280 27" />
            <path d="M1 53Q56 7 110 39T228 41Q253 25 278 31" opacity=".5" />
            <path d="M5 60Q52 19 110 45T248 35" opacity=".3" />
          </svg>
          <img src={laozuArt} alt="戴着发髻、踩着黑胶唱片的老祖鱼" width={384} height={256} loading="lazy" decoding="async" />
        </div>
        <div className="crew-copy">
          <div className="crew-kicker">道友，来摸鱼啊！</div>
          <div className="crew-name">
            <h3>老祖群</h3>
            <span className="crew-where">
              <svg viewBox="0 0 24 20" fill="currentColor" aria-hidden="true"><path fillRule="evenodd" d="M9 1C4.1 1 .5 4.1.5 8c0 2.2 1.3 4.1 3.4 5.5L3 16.4l3.3-1.8a12 12 0 003.1.4c-2.4-4.5 2.1-9.3 8.1-9.1C16.4 3 13 1 9 1ZM5 6.2a1.2 1.2 0 102.4 0 1.2 1.2 0 10-2.4 0ZM11 6.2a1.2 1.2 0 102.4 0 1.2 1.2 0 10-2.4 0Z" /><path fillRule="evenodd" d="M16.9 7c3.8 0 6.8 2.4 6.8 5.4 0 1.8-1 3.3-2.8 4.4l.8 2.3-2.6-1.5c-.7.2-1.5.3-2.2.3-3.7 0-6.8-2.5-6.8-5.5S13.2 7 16.9 7Zm-3.7 4.2a1 1 0 102 0 1 1 0 10-2 0Zm5 0a1 1 0 102 0 1 1 0 10-2 0Z" /></svg>
              微信交流群
            </span>
          </div>
          <p className="crew-perks">和同好深聊音箱玩法，群友需求优先考虑。</p>
          <p className="crew-gate">微信赞赏<strong>满 <b className="num">20</b> 元</strong>，即可凭单号自助入群</p>
        </div>
      </div>
      <div className="crew-codes">
        <figure className="crew-code crew-qq">
          <img src={qrQQ} alt="QQ 交流群二维码" width={333} height={333} loading="lazy" />
          <figcaption>
            <b>QQ 交流群</b>
            <small>群号 <span className="num" style={{ userSelect: 'all' }}>126231567</span></small>
            <a className="crew-join" href={qqGroup} target="_blank" rel="noreferrer" aria-label="一键加入 QQ 交流群">
              <span className="crew-join-ico">
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M21.395 15.035a39.548 39.548 0 0 0-.803-2.264l-1.079-2.695c.001-.032.014-.562.014-.836C19.526 4.632 17.351 0 12 0S4.474 4.632 4.474 9.241c0 .274.013.804.014.836l-1.08 2.695a38.97 38.97 0 0 0-.802 2.264c-1.021 3.283-.69 4.643-.438 4.673.54.065 2.103-2.472 2.103-2.472 0 1.469.756 3.387 2.394 4.771-.612.188-1.363.479-1.845.835-.434.32-.379.646-.301.778.343.578 5.883.369 7.482.189 1.6.18 7.14.389 7.483-.189.078-.132.132-.458-.3-.778-.483-.356-1.234-.646-1.846-.836 1.637-1.384 2.393-3.302 2.393-4.771 0 0 1.563 2.537 2.103 2.472.251-.03.581-1.39-.438-4.673z" /></svg>
                QQ 群
              </span>
              <span className="crew-join-go">
                一键加群
                <svg className="crew-join-arr" viewBox="0 0 16 16" aria-hidden="true"><path d="M6 3.5 10.5 8 6 12.5" /></svg>
              </span>
            </a>
          </figcaption>
        </figure>
        <figure className="crew-code crew-wx">
          <img src={qrWX} alt="微信赞赏二维码" width={333} height={333} loading="lazy" />
          <figcaption>
            <b>微信赞赏码</b>
            <small>V50 随缘 · 满 ¥20 领群码</small>
            <a className="crew-join crew-join-wx" href="https://tfapi.iuio.de/claim" target="_blank" rel="noreferrer" aria-label="凭单号自助领取老祖群二维码或修改登船证">
              <span className="crew-join-ico">老祖群</span>
              <span className="crew-join-go">
                自助入群
                <svg className="crew-join-arr" viewBox="0 0 16 16" aria-hidden="true"><path d="M6 3.5 10.5 8 6 12.5" /></svg>
              </span>
            </a>
          </figcaption>
        </figure>
      </div>
    </div>
  );
}

/** Installs the new version and waits until it answers. */
function Install({ up, running, onStatus }: { up: UpdateStatus; running: string; onStatus: (u: UpdateStatus) => void }) {
  const [asking, setAsking] = useState(false);
  const [waiting, setWaiting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const on = up.install && !up.install.error ? up.install : null;
  const active = waiting || !!on;
  useEffect(() => {
    if (!active) return;
    let gone = false, down = false;
    const began = Date.now();
    const tick = async () => {
      try {
        const s = await api.session();
        if (gone) return;
        if (s.build.version !== running) return location.reload();
        const u = await api.update();
        if (gone) return;
        if (u.install?.error) { setWaiting(false); onStatus(u); return; }
        if (!u.install) { // it restarted, and this is still the old version
          if (u.failed) { setWaiting(false); setError(`${u.failed} 启动不了，已退回 ${running}，数据也已还原`); onStatus({ ...up, install: undefined, failed: u.failed }); return; }
        } else if (!down) onStatus(u);
      } catch { down = true; }
      if (gone) return;
      if (Date.now() - began > 35 * 60e3) { setWaiting(false); setError('等了很久没有结果，请看容器日志'); return; }
      timer = setTimeout(tick, 1000);
    };
    let timer = setTimeout(tick, 600);
    return () => { gone = true; clearTimeout(timer); };
  }, [active]);

  // 应用中心装的版本（飞牛 fpk）没打开抢先更新时，怎么更新由 PackagedWays 说。
  if (!up.installable) return null;
  const start = async () => {
    setAsking(false);
    setError(null);
    try { onStatus(await api.installUpdate()); setWaiting(true); } catch (e) { setError((e as ApiError).message); }
  };
  const percent = on?.total && on.total > 0 && on.done ? Math.min(99, Math.round(on.done / on.total * 100)) : 0;
  const says = !on || on.phase === 'restart' ? '正在重启' : on.phase === 'check' ? '正在校验' : `正在下载${percent ? ` ${percent}%` : ''}`;
  const problem = error ?? up.install?.error ?? (up.failed === up.latest ? `${up.failed} 上次没能启动，已退回 ${running}` : null);
  return (
    <div>
      {active ? <p className="st-progress" role="status"><span className="spinner spinner-tiny" /><span className="num">{says}</span></p>
        : asking ? <div className="confirm">
          <p>会先备份数据库，再换上 {up.latest} 并重启，正在放的歌会停。新版本起不来时自动退回。</p>
          <div className="card-actions"><button className="btn btn-primary" onClick={start}>确认更新</button><button className="btn btn-quiet" onClick={() => setAsking(false)}>取消</button></div>
        </div>
        : <button className="btn btn-primary" onClick={() => setAsking(true)}>更新到 <span className="num">{up.latest}</span></button>}
      {problem && !active && <p className="field-error" role="alert">{problem}</p>}
    </div>
  );
}

/**
 * 应用中心装的版本有新版时的几条路。应用中心要审核，通常比发布晚一天左右：
 * 等它、自己下载安装包手动装、或者打开抢先更新在这页装。
 */
function PackagedWays({ latest }: { latest: string }) {
  const ok = /^\d+\.\d+\.\d+$/.test(latest);
  const base = `https://github.com/madrays/trackferry/releases/download/v${latest}`;
  return (
    <div className="up-ways">
      <p>应用中心要先审核新版本，通常比这里晚一天左右上架。到时在应用中心找到 TrackFerry 点「更新」就行，数据不会动。</p>
      <p className="up-ways-lead">等不及的话，有两个办法：</p>
      <ol>
        <li>
          <b>下载安装包，在应用中心手动安装</b>
          <small>按 NAS 的处理器选一个下载，再到应用中心用「手动安装」选这个文件。和应用中心更新一样，版本号也会对上。</small>
          {ok && <span className="app-get">
            <a href={`${base}/trackferry-${latest}-fnos-x86.fpk`} target="_blank" rel="noreferrer" title="Intel、AMD 处理器，绝大多数飞牛">x86</a>
            <a href={`${base}/trackferry-${latest}-fnos-arm.fpk`} target="_blank" rel="noreferrer" title="ARM64 处理器的飞牛">ARM</a>
          </span>}
        </li>
        <li>
          <b>打开下面的「抢先更新」，在这页一键装</b>
          <small>不用下载文件。适合想每次都第一时间用上新版本的人。</small>
        </li>
      </ol>
    </div>
  );
}

/** 应用中心装的版本可以打开抢先更新：新版本一发布就在这页装，不等应用中心审核。 */
function EarlySwitch({ up, onStatus }: { up: UpdateStatus; onStatus: (u: UpdateStatus) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const on = !!up.early;
  const set = async (next: boolean) => {
    setBusy(true);
    setError(null);
    try { onStatus(await api.earlyUpdate(next)); } catch (e) { setError((e as ApiError).message); } finally { setBusy(false); }
  };
  return (
    <div className="st-body st-early">
      <div className="kept">
        <div>
          <b>抢先更新</b>
          <small>{on
            ? '已打开：有新版本时这里会出现「更新到」按钮。'
            : '新版本一发布就能在这里装，装前自动备份，起不来会自动退回。'}</small>
          {on && <small>个别版本改的是安装包本身（比如端口、权限），那部分仍要等应用中心更新才生效，更新说明里会写明。</small>}
        </div>
        <label className="switch"><input type="checkbox" role="switch" checked={on} disabled={busy || !!up.install} onChange={(e) => void set(e.target.checked)} aria-label="抢先更新" /><span /></label>
      </div>
      {error && <p className="field-error">{error}</p>}
    </div>
  );
}

/** Where update checks and downloads go through; nothing else uses it. */
function UpdateProxy({ saved, onStatus }: { saved: string; onStatus: (u: UpdateStatus) => void }) {
  const [open, setOpen] = useState(false);
  const [value, setValue] = useState(saved);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);
  const save = async (next: string) => {
    setBusy(true);
    setMsg(null);
    try {
      const u = await api.updateProxy(next.trim());
      onStatus(u);
      setOpen(false);
      setMsg(u.error ? { ok: false, text: `已保存，但${u.error}` } : { ok: true, text: next.trim() ? '已保存，经代理连得上 GitHub' : '已改为直接连接' });
    } catch (e) {
      setMsg({ ok: false, text: (e as ApiError).message });
    } finally {
      setBusy(false);
    }
  };
  return (
    <div className="st-body st-proxy">
      {!open && <p className="hint">{saved ? <>更新代理 <span className="num">{saved}</span></> : '连不上 GitHub 时可以设置代理，只用于检查和下载更新'}<button className="link" onClick={() => { setValue(saved); setMsg(null); setOpen(true); }}>{saved ? '修改' : '设置代理'}</button></p>}
      {open && (
        <form className="form form-inline" onSubmit={(e) => { e.preventDefault(); void save(value); }}>
          <label className="field"><span>更新代理（http、https 或 socks5）</span><input type="text" value={value} onChange={(e) => setValue(e.target.value)} placeholder="http://192.168.1.2:7890" autoComplete="off" spellCheck={false} autoCapitalize="none" /></label>
          <div className="card-actions">
            <button className="btn btn-primary" disabled={busy}>{busy ? '正在测试…' : '保存并测试'}</button>
            {saved && <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => void save('')}>不用代理</button>}
            <button type="button" className="btn btn-quiet" disabled={busy} onClick={() => setOpen(false)}>取消</button>
          </div>
        </form>
      )}
      {msg && <p className={msg.ok ? 'ok-text' : 'field-error'} role="status">{msg.text}</p>}
    </div>
  );
}
