import { scrollBehavior } from '../nav';
import { Children, createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';

export type Light = 'ok' | 'warn' | 'bad' | 'off';

/** A switch on the right of a card's head. The card's body follows it: shown when on. */
export interface CardSwitch {
  on: boolean;
  onToggle: (next: boolean) => void;
  /** Words for the switch when it can't be flipped; the card's `says` explains why. */
  disabled?: boolean;
  busy?: boolean;
  label: string;
  /** Show the body although the switch is off (a form that turns it on, for one). */
  expand?: boolean;
  /** Allow clicking the header to unfold even while off (e.g. linked server that can still be unlinked). */
  canExpand?: boolean;
}

/** Ask a card to open: the side navigation sends it before scrolling there. */
export const OPEN_SETTING = 'trackferry:open-setting';
export const openSetting = (id: string) => dispatchEvent(new CustomEvent(OPEN_SETTING, { detail: id }));

export function goToSetting(id: string) {
  openSetting(id);
  requestAnimationFrame(() => document.getElementById(`set-${id}`)?.scrollIntoView({ behavior: scrollBehavior(), block: 'start' }));
}

interface EmbedReport {
  id: string;
  title: string;
  light?: Light;
  stateText?: string;
  urgent?: boolean;
}

interface EmbedCtx {
  report: (r: EmbedReport) => void;
}

const SettingEmbedContext = createContext<EmbedCtx | null>(null);

const textOf = (node: ReactNode): string => {
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  return '';
};

/**
 * 测量横向分段/分组栏中激活按钮的坐标与宽度，驱动弹簧滑块透镜无缝跟随。
 */
export function useSlidingPill(containerRef: React.RefObject<HTMLElement | null>, activeKey: string) {
  const [pill, setPill] = useState<{ left: number; width: number; ready: boolean }>({ left: 0, width: 0, ready: false });

  const measure = useCallback(() => {
    const el = containerRef.current;
    if (!el) return;
    const btn = el.querySelector<HTMLElement>('[aria-selected="true"]');
    if (!btn) {
      setPill((p) => (p.ready ? { ...p, ready: false } : p));
      return;
    }
    const left = btn.offsetLeft;
    const width = btn.offsetWidth;
    if (width > 0) {
      setPill((p) => (p.left === left && p.width === width && p.ready ? p : { left, width, ready: true }));
    }
  }, [containerRef]);

  useLayoutEffect(() => {
    measure();
    const el = containerRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, [measure, activeKey, containerRef]);

  return pill;
}

/**
 * One subject of the settings page. Folded it is one line: what it is, how it stands, the gist.
 * A tap on the head opens it. What needs an answer now is open already.
 *
 * 当嵌套在 SettingDeck 内时，自动渲染为无框通栏子页，彻底杜绝「卡片套卡片」与重复展开箭头。
 */
export function Setting({ id, icon, title, says, light, state, actions, force = false, toggle, aside, children }: {
  id: string; icon: ReactNode; title: string; says?: ReactNode; light?: Light; state?: ReactNode; actions?: ReactNode; children?: ReactNode;
  /** Something in it needs an answer now. */
  force?: boolean;
  /** Makes it a switched card: a switch on the head; the body exists only while it is on. */
  toggle?: CardSwitch;
  /** Always shown, folded or not: what the reader must know even with the switch off. */
  aside?: ReactNode;
}) {
  const embed = useContext(SettingEmbedContext);
  const need = force || light === 'bad' || !!toggle?.expand;
  const [open, setOpen] = useState(need);
  useEffect(() => { if (need) setOpen(true); }, [need]);
  useEffect(() => {
    const f = (e: Event) => { if ((e as CustomEvent).detail === id) setOpen(true); };
    addEventListener(OPEN_SETTING, f);
    return () => removeEventListener(OPEN_SETTING, f);
  }, [id]);

  const stateText = textOf(state);
  useEffect(() => {
    if (!embed) return;
    embed.report({ id, title, light, stateText, urgent: need });
  }, [embed, id, title, light, stateText, need]);

  // 嵌入式子页模式：无边框通栏排版（极简说明 + 状态/开关 + 发丝线 + 正文），零双层嵌套感。
  if (embed) {
    const showBody = !toggle || toggle.on || !!toggle.expand || !!toggle.canExpand;
    const hasHead = !!says || !!state || !!toggle;
    return (
      <div className={`st-pane${toggle?.disabled ? ' st-locked' : ''}`} id={`set-${id}`}>
        {hasHead && (
          <div className="st-pane-head">
            <div className="st-pane-meta">
              <div className="st-pane-title-row">
                <span className="st-pane-icon">{icon}</span>
                <h4>{title}</h4>
                {state && <em className={`st-state ${light ?? 'off'}`}>{state}</em>}
              </div>
              {says && <p>{says}</p>}
            </div>
            {toggle && (
              <button
                type="button"
                className={`switch st-switch ${toggle.busy ? 'busy' : ''}`}
                role="switch"
                aria-checked={toggle.on}
                aria-label={toggle.label}
                title={toggle.label}
                disabled={toggle.disabled || toggle.busy}
                onClick={() => toggle.onToggle(!toggle.on)}
              >
                <span />
              </button>
            )}
          </div>
        )}
        {aside && <div className="st-pane-aside">{aside}</div>}
        {actions && showBody && <div className="st-pane-actions">{actions}</div>}
        {showBody && children && <div className="st-pane-body">{children}</div>}
      </div>
    );
  }

  // 独立折叠卡片模式：头部固定单行，右侧旋转箭头永不漂移/消失；展开体采用 CSS Grid 0fr->1fr 平滑折展。
  const hasChildren = Children.toArray(children).length > 0;
  const hasBody = hasChildren || !!actions;
  const foldable = hasBody && (!toggle || toggle.on || !!toggle.expand || !!toggle.canExpand);
  const shown = foldable && open;

  return (
    <section className={`st ${shown ? 'open' : ''} ${foldable ? 'st-foldable' : 'st-nofold'} ${toggle ? 'st-switched' : ''} ${toggle?.disabled ? 'st-locked' : ''}`} id={`set-${id}`}>
      <header className="st-head">
        {foldable && (
          <button
            type="button"
            className="st-toggle"
            aria-expanded={shown}
            aria-label={`${shown ? '收起' : '展开'}${title}`}
            onClick={() => setOpen(!open)}
          />
        )}
        <span className="st-icon">{icon}</span>
        <div className="st-sum">
          <h2>
            <span className="st-title-text">{title}</span>
            {state && <em className={`st-state ${light ?? 'off'}`}>{state}</em>}
          </h2>
          {says && <p>{says}</p>}
        </div>
        <div className="st-trail">
          {toggle && (
            <button
              type="button"
              className={`switch st-switch ${toggle.busy ? 'busy' : ''}`}
              role="switch"
              aria-checked={toggle.on}
              aria-label={toggle.label}
              title={toggle.label}
              disabled={toggle.disabled || toggle.busy}
              onClick={() => toggle.onToggle(!toggle.on)}
            >
              <span />
            </button>
          )}
          {!toggle && !foldable && actions && <div className="st-actions">{actions}</div>}
          {foldable && (
            <span className="st-chev" aria-hidden="true">
              <svg viewBox="0 0 12 8" width="12" height="8"><path d="M1 1.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg>
            </span>
          )}
        </div>
      </header>
      {aside && <div className="st-aside">{aside}</div>}
      {foldable && (
        <div className={`st-collapse${shown ? ' is-open' : ''}`} aria-hidden={!shown}>
          <div className="st-collapse-inner">
            {actions && <div className="st-body st-actions-row">{actions}</div>}
            {hasChildren && <div className="st-body">{children}</div>}
          </div>
        </div>
      )}
    </section>
  );
}

export interface DeckTab {
  id: string;
  label: string;
  content: ReactNode;
  hidden?: boolean;
}

/**
 * 合并相似设置项的多页签主卡：外层保持舒展的液态玻璃卡与唯一旋转箭头，
 * 展开时平滑滑开，内部配弹性滑块透镜切签与无框通栏子页。
 */
export function SettingDeck({
  id,
  icon,
  title,
  says,
  tabs,
  defaultTab,
  summarize,
}: {
  id: string;
  icon: ReactNode;
  title: string;
  says: string;
  tabs: DeckTab[];
  defaultTab?: string;
  summarize?: (reports: Record<string, EmbedReport>) => { state?: string; light?: Light };
}) {
  const visibleTabs = tabs.filter((t) => !t.hidden);
  const firstId = defaultTab && visibleTabs.some((t) => t.id === defaultTab) ? defaultTab : (visibleTabs[0]?.id ?? '');
  const [active, setActive] = useState(firstId);
  const [open, setOpen] = useState(false);
  const [reports, setReports] = useState<Record<string, EmbedReport>>({});
  const tabBarRef = useRef<HTMLDivElement>(null);
  const slider = useSlidingPill(tabBarRef, `${open ? '1' : '0'}:${active}:${visibleTabs.length}`);

  useEffect(() => {
    if (!visibleTabs.some((t) => t.id === active) && firstId) {
      setActive(firstId);
    }
  }, [active, firstId, visibleTabs]);

  // 监听子项深链 openSetting(childId)：自动展开大卡并切到对应页签。
  const tabIdsKey = tabs.map((t) => t.id).join(',');
  useEffect(() => {
    const ids = new Set(tabs.map((t) => t.id));
    const onOpen = (e: Event) => {
      const target = (e as CustomEvent<string>).detail;
      if (target === id) {
        setOpen(true);
      } else if (ids.has(target)) {
        setActive(target);
        setOpen(true);
      }
    };
    addEventListener(OPEN_SETTING, onOpen);
    return () => removeEventListener(OPEN_SETTING, onOpen);
  }, [id, tabIdsKey]); // eslint-disable-line react-hooks/exhaustive-deps

  const ctx = useMemo<EmbedCtx>(() => ({
    report: (r) => {
      setReports((prev) => {
        const old = prev[r.id];
        if (old && old.light === r.light && old.stateText === r.stateText && old.urgent === r.urgent && old.title === r.title) {
          return prev;
        }
        return { ...prev, [r.id]: r };
      });
    },
  }), []);

  const urgentId = visibleTabs.find((t) => reports[t.id]?.urgent)?.id ?? '';
  const lastUrgent = useRef('');
  useEffect(() => {
    if (urgentId && urgentId !== lastUrgent.current) {
      lastUrgent.current = urgentId;
      setActive(urgentId);
      setOpen(true);
    } else if (!urgentId) {
      lastUrgent.current = '';
    }
  }, [urgentId]);

  const summary = useMemo(() => {
    if (summarize) return summarize(reports);
    let worst: Light | undefined;
    const states: string[] = [];
    for (const t of visibleTabs) {
      const r = reports[t.id];
      if (!r) continue;
      if (r.light === 'bad') worst = 'bad';
      else if (r.light === 'warn' && worst !== 'bad') worst = 'warn';
      else if (r.light === 'ok' && !worst) worst = 'ok';
      if (r.stateText) states.push(r.stateText);
    }
    const label = states.length > 0 ? states.slice(0, 2).join(' · ') : `${visibleTabs.length} 项`;
    return { state: label, light: worst };
  }, [reports, summarize, visibleTabs]);

  const pickTab = (tabId: string, el: HTMLButtonElement) => {
    setActive(tabId);
    el.scrollIntoView({ behavior: scrollBehavior(), inline: 'center', block: 'nearest' });
  };

  return (
    <section className={`st st-deck ${open ? 'open' : ''} st-foldable`} id={`set-${id}`}>
      <header className="st-head">
        <button
          type="button"
          className="st-toggle"
          aria-expanded={open}
          aria-label={`${open ? '收起' : '展开'}${title}`}
          onClick={() => setOpen((v) => !v)}
        />
        <span className="st-icon">{icon}</span>
        <div className="st-sum">
          <h2>
            <span className="st-title-text">{title}</span>
            {summary.state && <em className={`st-state ${summary.light ?? 'off'}`}>{summary.state}</em>}
          </h2>
          <p>{says}</p>
        </div>
        <div className="st-trail">
          <span className="st-chev" aria-hidden="true">
            <svg viewBox="0 0 12 8" width="12" height="8"><path d="M1 1.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg>
          </span>
        </div>
      </header>
      <SettingEmbedContext.Provider value={ctx}>
        <div className={`st-collapse${open ? ' is-open' : ''}`} aria-hidden={!open}>
          <div className="st-collapse-inner">
            <div className="st-deck-shell">
              {visibleTabs.length > 1 && (
                <div ref={tabBarRef} className="st-deck-tabs" role="tablist" aria-label={`${title}子项`}>
                  <span
                    className={`st-deck-slider${slider.ready ? ' is-ready' : ''}`}
                    aria-hidden="true"
                    style={{ transform: `translateX(${slider.left}px)`, width: `${slider.width}px` }}
                  />
                  {visibleTabs.map((t) => {
                    const l = reports[t.id]?.light;
                    const on = active === t.id;
                    return (
                      <button
                        key={t.id}
                        type="button"
                        role="tab"
                        aria-selected={on}
                        className={`st-dtab${on ? ' on' : ''}`}
                        onClick={(e) => pickTab(t.id, e.currentTarget)}
                      >
                        <span>{t.label}</span>
                        {l && l !== 'off' && <i className={l} />}
                      </button>
                    );
                  })}
                </div>
              )}
              <div className="st-deck-panes">
                {tabs.map((t) => {
                  const isActive = !t.hidden && active === t.id;
                  return (
                    <div key={t.id} className={`st-deck-pane${isActive ? ' is-active' : ''}`} hidden={!isActive}>
                      {t.content}
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      </SettingEmbedContext.Provider>
    </section>
  );
}

/** A heading over a few settings that belong together. */
export function SettingGroup({ title, hidden = false, children }: { title: string; hidden?: boolean; children: ReactNode }) {
  return (
    <div className="st-group" hidden={hidden}>
      <h3 className="st-group-title">{title}</h3>
      <div className="st-group-box">{children}</div>
    </div>
  );
}

const draw = (d: ReactNode) => <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{d}</svg>;
export const LockIcon = () => draw(<><rect x="5" y="10.5" width="14" height="9.5" rx="2" /><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5M12 14.5v2" /></>);
export const DiskIcon = () => draw(<><ellipse cx="12" cy="6.5" rx="7.5" ry="2.8" /><path d="M4.5 6.5v11c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8v-11M4.5 12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8" /></>);
export const WavesIcon = () => draw(<path d="M3 8.5c3-2.4 6-2.4 9 0s6 2.4 9 0M3 15.5c3-2.4 6-2.4 9 0s6 2.4 9 0" />);
export const HouseIcon = () => draw(<path d="M4 11.5 12 4.5l8 7M6 10v9.5h12V10M12 19.5v-5M9 12.5l3 2 3-2" />);
export const NotesIcon = () => draw(<><path d="M9 18V6l10-2v12" /><circle cx="6.5" cy="18" r="2.5" /><circle cx="16.5" cy="16" r="2.5" /></>);
export const PhoneIcon = () => draw(<><rect x="7" y="3" width="10" height="18" rx="2.2" /><path d="M11 17.5h2" /></>);
export const PushIcon = () => draw(<><path d="M4 12h10M10 7.5 14.5 12 10 16.5" /><path d="M18.5 5v14" /></>);
/** Sound let in from outside: a wave going into a speaker. */
export const SoundInIcon = () => draw(<><path d="M12.5 4.5h6a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-6" /><path d="M3.5 10.5v3M6.8 8v8M10.1 10v4M13.4 11.2v1.6" /><path d="M17 8.2h.01" /></>);
export const LinkIcon = () => draw(<><path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1.2 1.2" /><path d="M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1.2-1.2" /></>);
export const LibraryStackIcon = () => draw(<><path d="M4 18.5h16M6 14.5h12M8 5.5h8l2 5H6l2-5z" /><path d="M6 10.5v4M18 10.5v4" /></>);
export const SparkIcon = () => draw(<><path d="M12 3.5 14.2 9.8 20.5 12l-6.3 2.2L12 20.5l-2.2-6.3L3.5 12l6.3-2.2z" /></>);
export const ShieldUsersIcon = () => draw(<><circle cx="9.5" cy="8.5" r="3.2" /><path d="M3.5 18.5c.8-3 3.2-4.5 6-4.5s5.2 1.5 6 4.5" /><circle cx="17.5" cy="9.5" r="2.2" /><path d="M16.5 14.2c1.8.4 3.4 1.5 4 3.8" /></>);
export const WrenchIcon = () => draw(<><path d="M14.5 6.5a4.2 4.2 0 0 0-5.4 5.4L4.3 16.7a1.8 1.8 0 0 0 2.5 2.5l4.8-4.8a4.2 4.2 0 0 0 5.4-5.4l-2.3 2.3-2.5-2.5z" /></>);
