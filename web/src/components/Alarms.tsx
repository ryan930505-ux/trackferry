import { useCallback, useEffect, useState, type FormEvent } from 'react';
import {
  api,
  ApiError,
  type Alarm,
  type AlarmDraft,
  type AlarmEndMode,
  type AlarmPreviewItem,
  type AlarmRepeat,
  type CalendarStatus,
  type ChartPlatform,
  type Device,
  type ListInfo,
  type MusicServer,
  type OnlineSong,
  type Track,
} from '../api';
import { deviceTitle } from '../copy';
import { useSession } from '../session';
import { Notice } from './Notice';
import { Pick } from './Pick';
import { AlarmGrantsSheet } from './FamilyMembers';
import { Sheet } from './Sheet';
import { useToast } from './Toast';
import './alarms.css';

type RepeatChip = AlarmRepeat | 'year';

const REPEAT_OPTIONS: { value: RepeatChip; label: string }[] = [
  { value: 'once', label: '仅响一次' },
  { value: 'daily', label: '每天' },
  { value: 'weekly', label: '每周（选周几）' },
  { value: 'monthly_day', label: '每月（指定日 / 周几）' },
  { value: 'year', label: '每年（公历 / 农历）' },
];

// 同一组规则归并到一个顶层 chip：周几类（含法定工作日）归“每周”，公历年/农历年归“每年”。
const isWeekGroup = (k: AlarmRepeat) => k === 'weekly' || k === 'weekdays' || k === 'workweek' || k === 'cn_workday';
const isYearGroup = (k: AlarmRepeat) => k === 'solar_year' || k === 'lunar_year';
const isMonthGroup = (k: AlarmRepeat) => k === 'monthly_day' || k === 'monthly_last' || k === 'monthly_nth';

// 间隔步长单位：每天/周/月/年规则各自可选「每 N」一次。
function intervalUnitOf(k: AlarmRepeat): string {
  if (k === 'daily') return '天';
  if (isWeekGroup(k)) return '周';
  if (isYearGroup(k)) return '年';
  if (k === 'monthly_day' || k === 'monthly_last' || k === 'monthly_nth' || k === 'lunar_month') return '月';
  return '';
}

const SOLAR_MONTHS = Array.from({ length: 12 }, (_, i) => ({ value: i + 1, label: `${i + 1} 月` }));

const MONTH_DAYS = Array.from({ length: 31 }, (_, i) => i + 1);
const SOLAR_DAYS = Array.from({ length: 31 }, (_, i) => ({ value: i + 1, label: String(i + 1) }));

// 0..6 与后端 time.Weekday 对齐（单个周几）；10 起是“一类日子”的集合编码，
// 对应后端 internal/alarm/nth_set_custom.go 的 NthSet* 常量。
const NTH_WEEKDAYS = [
  { value: 0, label: '周日' },
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 10, label: '周末（周六、周日）' },
  { value: 11, label: '工作日（周一至周五）' },
  { value: 13, label: '法定工作日（含调休补班）' },
  { value: 14, label: '休息日（周末+法定放假）' },
  { value: 12, label: '整周（每天）' },
];

const NTH_OPTIONS = [
  { value: 1, label: '第一个' },
  { value: 2, label: '第二个' },
  { value: 3, label: '第三个' },
  { value: 4, label: '第四个' },
  { value: 5, label: '第五个' },
];

const LUNAR_MONTH_NAMES = ['正月', '二月', '三月', '四月', '五月', '六月', '七月', '八月', '九月', '十月', '冬月', '腊月'];

function lunarDayName(d: number): string {
  if (d < 1 || d > 30) return String(d);
  const tens = ['十', '二十', '三十'];
  if (d <= 10) return `初${['一', '二', '三', '四', '五', '六', '七', '八', '九', '十'][d - 1]}`;
  if (d <= 20) return d === 20 ? '二十' : `十${['一', '二', '三', '四', '五', '六', '七', '八', '九'][d - 11]}`;
  if (d <= 30) return d === 30 ? '三十' : `廿${['一', '二', '三', '四', '五', '六', '七', '八', '九'][d - 21]}`;
  return tens[0];
}
const LUNAR_DAYS = Array.from({ length: 30 }, (_, i) => ({ value: i + 1, label: lunarDayName(i + 1) }));

const WEEKDAYS = [
  { bit: 1 << 1, label: '一' },
  { bit: 1 << 2, label: '二' },
  { bit: 1 << 3, label: '三' },
  { bit: 1 << 4, label: '四' },
  { bit: 1 << 5, label: '五' },
  { bit: 1 << 6, label: '六' },
  { bit: 1 << 0, label: '日' },
];

type SourceTab = 'favorites' | 'list' | 'chart' | 'single';

const SOURCE_OPTIONS: { value: SourceTab; label: string }[] = [
  { value: 'favorites', label: '我的收藏' },
  { value: 'list', label: '歌单' },
  { value: 'chart', label: '平台榜单' },
  { value: 'single', label: '指定单曲' },
];

const PLATFORM_NAMES: Record<string, string> = {
  netease: '网易云',
  kuwo: '酷我',
  kugou: '酷狗',
  migu: '咪咕',
  qq: 'QQ 音乐',
};

const END_OPTIONS: { value: AlarmEndMode; label: string }[] = [
  { value: 'once', label: '整首播完即停' },
  { value: 'repeat_count', label: '循环指定次数' },
  { value: 'duration', label: '按时长播放' },
];

const HOURS = Array.from({ length: 24 }, (_, i) => ({ value: i, label: pad2(i) }));
const MINUTES = Array.from({ length: 60 }, (_, i) => ({ value: i, label: pad2(i) }));

function pad2(n: number) {
  return String(n).padStart(2, '0');
}

function intervalPrefix(interval: number, unit: string): string {
  const n = interval && interval > 1 ? interval : 1;
  return unit && n > 1 ? `每 ${n} ${unit} ` : '';
}

function repeatSummary(a: Alarm) {
  const interval = a.interval || 1;
  if (a.repeat_kind === 'once') return '仅响一次';
  if (a.repeat_kind === 'daily') return interval > 1 ? `每 ${interval} 天` : '每天';
  if (a.repeat_kind === 'workweek') return interval > 1 ? `每 ${interval} 周 · 工作日` : '工作日（周一至周五）';
  if (a.repeat_kind === 'cn_workday') return '法定工作日 · 含调休';
  if (a.repeat_kind === 'cn_restday') return '法定休息日';
  if (a.repeat_kind === 'cn_holiday') return '法定节假日';
  if (a.repeat_kind === 'monthly_day') {
    const parts: string[] = [];
    if (a.month_last) parts.push('最后一天');
    const ds = (a.month_days ?? []).map((d) => `${d} 日`);
    if (ds.length) parts.push(...ds);
    const head = intervalPrefix(interval, '月');
    return parts.length ? `${head || '每月 '}${parts.join('、')}` : `${head}未选日`;
  }
  if (a.repeat_kind === 'monthly_last') return interval > 1 ? `每 ${interval} 月最后一天` : '每月最后一天';
  if (a.repeat_kind === 'monthly_nth') {
    const wd = NTH_WEEKDAYS.find((w) => w.value === a.nth_weekday)?.label ?? '';
    const head = intervalPrefix(interval, '月') || '每月 ';
    // “整周（每天）”集合的第 N 个就是当月第 N 天，直接按日期说更自然。
    if (a.nth_weekday === 12) {
      return a.nth === 0 ? `${head}最后一天` : `${head}第 ${a.nth} 天`;
    }
    if (a.nth === 0) return `${head}最后一个${wd}`;
    return `${head}第 ${['一', '二', '三', '四', '五'][a.nth - 1] ?? a.nth} 个${wd}`;
  }
  if (a.repeat_kind === 'solar_year') {
    return `${intervalPrefix(interval, '年') || '每年 '}公历 ${a.lunar_month} 月 ${a.lunar_day} 日`;
  }
  if (a.repeat_kind === 'lunar_year' || a.repeat_kind === 'lunar_month') {
    const month = LUNAR_MONTH_NAMES[a.lunar_month - 1] ?? '';
    const day = lunarDayName(a.lunar_day);
    const unit = a.repeat_kind === 'lunar_year' ? '年' : '月';
    const head = intervalPrefix(interval, unit) || (a.repeat_kind === 'lunar_year' ? '每年 ' : '每月 ');
    return `${head}农历${month}${day}`;
  }
  const names = WEEKDAYS.filter((d) => (a.weekdays_mask & d.bit) !== 0).map((d) => d.label);
  if (names.length === 7) return interval > 1 ? `每 ${interval} 天` : '每天';
  if (names.length === 0) return '未选日期';
  return `${intervalPrefix(interval, '周')}周${names.join('、')}`;
}

function endSummary(a: Alarm) {
  if (a.end_mode === 'repeat_count') return `循环 ${a.end_value} 次`;
  if (a.end_mode === 'duration') return `最多 ${a.end_value} 分钟`;
  return '播完即停';
}

function defaultDraft(devices: Device[]): AlarmDraft {
  const first = devices.find((d) => d.in_account && d.mode !== 'off') ?? devices.find((d) => d.in_account) ?? devices[0];
  return {
    name: '早安音乐',
    enabled: true,
    device_id: first?.device_id ?? '',
    device_ids: first?.device_id ? [first.device_id] : [],
    hour: 7,
    minute: 30,
    repeat_kind: 'weekly',
    weekdays_mask: 0b0111110,
    month_day: 0,
    month_days: [1],
    month_last: false,
    interval: 1,
    skip_holiday: false,
    skip_weekend: false,
    max_runs: 0,
    runs: 0,
    nth: 1,
    nth_weekday: 0,
    lunar_month: 1,
    lunar_day: 1,
    lunar_leap: false,
    source_kind: 'favorites',
    source_ref: '{}',
    source_label: '我的收藏',
    shuffle: true,
    end_mode: 'once',
    end_value: 1,
    volume: 35,
    restore_volume: true,
    conflict_mode: 'interrupt',
    fallback_tone: true,
  };
}

export function AlarmsPanel({
  devices,
  createTick,
  onCount,
  onRescan,
}: {
  devices: Device[];
  createTick: number;
  onCount?: (n: number) => void;
  onRescan?: () => void;
}) {
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [cal, setCal] = useState<CalendarStatus>({ years: [] });
  const [calBusy, setCalBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<Alarm | 'new' | null>(null);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [grantsOpen, setGrantsOpen] = useState(false);
  const [toast, say] = useToast();
  const { canSettings, canManageSpeakerAlarm } = useSession();

  const presentDevices = devices.filter((d) => d.in_account && canManageSpeakerAlarm(d.device_id));

  useEffect(() => {
    if (createTick > 0 && presentDevices.length > 0) setEditing('new');
  }, [createTick, presentDevices.length]);

  const refreshCal = async () => {
    setCalBusy(true);
    try {
      const st = await api.refreshCalendar();
      setCal(st);
      if (!st.error) say({ tone: 'ok', text: '法定调休日历已是最新' });
      void load();
    } catch (e) {
      say({ tone: 'bad', text: (e as ApiError).message });
    } finally {
      setCalBusy(false);
    }
  };

  const load = useCallback(async () => {
    try {
      const r = await api.alarms();
      const list = r.alarms ?? [];
      setAlarms(list);
      onCount?.(list.length);
      setCal(r.calendar ?? { years: r.years ?? [] });
      setError(null);
    } catch (e) {
      setError((e as ApiError).message);
    } finally {
      setLoading(false);
    }
  }, [onCount]);

  useEffect(() => {
    void load();
    const t = setInterval(() => { if (!document.hidden) void load(); }, 4000);
    return () => clearInterval(t);
  }, [load]);

  const toggle = async (a: Alarm, enabled: boolean) => {
    setBusyId(a.id);
    try {
      await api.updateAlarm(a.id, { ...a, enabled });
      await load();
    } catch (e) {
      say({ tone: 'bad', text: (e as ApiError).message });
    } finally {
      setBusyId(null);
    }
  };

  const act = async (id: number, kind: 'test' | 'stop' | 'snooze') => {
    setBusyId(id);
    try {
      if (kind === 'test') {
        await api.testAlarm(id);
        say({ tone: 'ok', text: '正在向音箱推送试听…' });
      } else if (kind === 'stop') {
        await api.stopAlarm(id);
        say({ tone: 'ok', text: '已停止闹钟' });
      } else {
        await api.snoozeAlarm(id);
        say({ tone: 'ok', text: '已延后 5 分钟再次响铃' });
      }
      await load();
    } catch (e) {
      say({ tone: 'bad', text: (e as ApiError).message });
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div className="alarms-wrap">
      {error && <Notice tone="error" title={error} />}

      {loading ? (
        <p className="muted"><span className="spinner spinner-tiny" />正在加载…</p>
      ) : alarms.length === 0 ? (
        <div className="empty">
          {presentDevices.length === 0 ? (
            <>
              <p>{canSettings ? '请先关联小米账号并同步音箱，再创建音乐闹钟。' : '目前没有授权给你管理闹钟的音箱，请管理员在「家庭成员」中分配。'}</p>
              {canSettings && onRescan && <button type="button" className="btn btn-primary" onClick={onRescan}>关联小米账号</button>}
            </>
          ) : (
            <>
              <p>还没有音乐闹钟。可按中国法定工作日自动叫醒，直接选用收藏、歌单、榜单或 Subsonic 单曲。</p>
              <button type="button" className="btn btn-primary" onClick={() => setEditing('new')}>新建闹钟</button>
            </>
          )}
        </div>
      ) : (
        <ul className="alarm-list">
          {alarms.map((a) => {
            const isRinging = a.active?.status === 'ringing';
            const isSnoozed = a.active?.status === 'snoozed';
            const editable = a.can_edit !== false && (a.device_ids?.length ? a.device_ids.every((id) => canManageSpeakerAlarm(id)) : canManageSpeakerAlarm(a.device_id));
            return (
              <li key={a.id} className={`alarm-card ${a.enabled ? '' : 'off'} ${isRinging ? 'ringing' : ''}`}>
                {a.active && (
                  <div className="alarm-active-bar">
                    <span>
                      {isRinging
                        ? `正在响铃${a.active.current_label ? ` · ${a.active.current_label}` : ''}${a.active.round > 1 ? `（第 ${a.active.round} 轮）` : ''}`
                        : `已延后，将在 ${a.active.snooze_until ? new Date(a.active.snooze_until).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }) : '5 分钟后'} 再次响铃`}
                    </span>
                    <div className="alarm-active-acts">
                      {isRinging && (
                        <button type="button" className="btn btn-small" disabled={busyId === a.id} onClick={() => void act(a.id, 'snooze')}>延后 5 分钟</button>
                      )}
                      <button type="button" className="btn btn-small btn-primary" disabled={busyId === a.id} onClick={() => void act(a.id, 'stop')}>立即停止</button>
                    </div>
                  </div>
                )}

                <div className="alarm-clock">
                  <span className="alarm-time">{pad2(a.hour)}:{pad2(a.minute)}</span>
                  <span className="alarm-repeat">{repeatSummary(a)}</span>
                </div>

                <div className="alarm-mid">
                  <div className="alarm-title">
                    <b>{a.name}</b>
                    {a.device_name && <span className="alarm-pill">{a.device_name}</span>}
                    {a.created_by_name && <span className="alarm-pill">{a.created_by_name}建的</span>}
                    {isRinging && <span className="alarm-pill ring">响铃中</span>}
                    {isSnoozed && <span className="alarm-pill ring">延后中</span>}
                    {!a.active && a.last_status === 'failed' && <span className="alarm-pill bad" title={a.last_error}>上次失败</span>}
                    {!a.active && a.last_status === 'skipped' && <span className="alarm-pill">上次跳过</span>}
                  </div>
                  <div className="alarm-meta">
                    <span>音源：{a.source_label || a.source_kind}</span>
                    <span>{endSummary(a)}</span>
                    <span>{a.volume > 0 ? `音量 ${a.volume}%${a.restore_volume ? '（结束后恢复）' : ''}` : '沿用当前音量'}</span>
                  </div>
                  {a.last_error && a.last_status === 'failed' && (
                    <small className="field-error">上次原因：{a.last_error}</small>
                  )}
                  {a.calendar_warning && <small className="field-error">{a.calendar_warning}</small>}
                  {a.enabled && a.next && a.next.length > 0 && (
                    <div className="alarm-next">
                      {a.next.map((it) => (
                        <span key={`${it.date}-${it.time}`}>
                          {it.date.slice(5)} {it.weekday}
                          {it.note && <em>{it.note}</em>}
                        </span>
                      ))}
                    </div>
                  )}
                </div>

                <div className="alarm-side">
                  {editable ? (
                    <>
                      <button type="button" className="btn btn-small btn-quiet" disabled={busyId === a.id} onClick={() => void act(a.id, 'test')}>试听</button>
                      <button type="button" className="btn btn-small" disabled={busyId === a.id} onClick={() => setEditing(a)}>编辑</button>
                      <label className="switch">
                        <input
                          type="checkbox"
                          role="switch"
                          checked={a.enabled}
                          disabled={busyId === a.id}
                          onChange={(e) => void toggle(a, e.target.checked)}
                          aria-label={`启用闹钟 ${a.name}`}
                        />
                        <span />
                      </label>
                    </>
                  ) : (
                    <span className="muted">{a.enabled ? '已开启 · 只读' : '已关闭 · 只读'}</span>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      )}

      <p className="spk-foot muted">
        独立于小爱自带闹钟，需 NAS 与音箱在线；响铃时说「停止播放」或「关闭闹钟」即可停播，不触发随机连播。
      </p>
      {canSettings && (
        <p className="spk-foot muted alarm-cal">
          <span>家庭成员只能在你授权的音箱上设闹钟；响铃时谁都能停止、延后。</span>
          <button type="button" className="btn btn-small" onClick={() => setGrantsOpen(true)}>谁能设闹钟</button>
        </p>
      )}
      {grantsOpen && <AlarmGrantsSheet speakers={devices.filter((d) => d.in_account)} onClose={() => setGrantsOpen(false)} />}
      <p className="spk-foot muted alarm-cal">
        <span>
          {cal.years.length > 0 ? <>法定调休日历：已有 {cal.years.join(' / ')} 年</> : <>还没拿到法定调休日历，法定工作日闹钟暂按普通周一到周五响</>}
          {cal.checked_at && <>，{new Date(cal.checked_at).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })} 查过</>}
          。数据来自开源项目 holiday-cn，跟着国务院放假通知自动更新。
          {cal.error && <small className="field-error">上次更新没成功：{cal.error}</small>}
        </span>
        {canSettings && (
          <button type="button" className="btn btn-small" disabled={calBusy} onClick={refreshCal}>
            {calBusy ? '更新中…' : '立即更新'}
          </button>
        )}
      </p>

      {editing && (
        <AlarmEditor
          initial={editing === 'new' ? defaultDraft(presentDevices) : editing}
          editingId={editing === 'new' ? null : editing.id}
          devices={presentDevices}
          onClose={() => setEditing(null)}
          onSaved={async () => {
            setEditing(null);
            await load();
            say({ tone: 'ok', text: editing === 'new' ? '已创建音乐闹钟' : '已保存闹钟修改' });
          }}
          onDeleted={async () => {
            setEditing(null);
            await load();
            say({ tone: 'ok', text: '已删除闹钟' });
          }}
        />
      )}
      {toast}
    </div>
  );
}

function AlarmEditor({
  initial,
  editingId,
  devices,
  onClose,
  onSaved,
  onDeleted,
}: {
  initial: AlarmDraft;
  editingId: number | null;
  devices: Device[];
  onClose: () => void;
  onSaved: () => Promise<void>;
  onDeleted: () => Promise<void>;
}) {
  const [form, setForm] = useState<AlarmDraft>(() => {
    const base: AlarmDraft = { ...initial };
    if ((!base.device_ids || base.device_ids.length === 0) && base.device_id) {
      base.device_ids = [base.device_id];
    }
    return base;
  });
  const [preview, setPreview] = useState<AlarmPreviewItem[]>([]);
  const [calWarn, setCalWarn] = useState('');
  const [playlists, setPlaylists] = useState<ListInfo[]>([]);
  const [chartOpts, setChartOpts] = useState<{ platform: string; key: string; label: string }[]>([]);
  const [subNames, setSubNames] = useState<Record<string, string>>({});
  const [searchQ, setSearchQ] = useState('');
  const [searching, setSearching] = useState(false);
  const [libHits, setLibHits] = useState<Track[]>([]);
  const [onlineHits, setOnlineHits] = useState<OnlineSong[]>([]);
  const [prepState, setPrepState] = useState<'idle' | 'preparing' | 'ready' | 'error'>(
    initial.source_kind === 'track' || initial.source_kind === 'online' ? 'ready' : 'idle',
  );
  const [prepMsg, setPrepMsg] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const sourceTab: SourceTab = form.source_kind === 'track' || form.source_kind === 'online' ? 'single' : form.source_kind;

  const { canSettings: canReadServers } = useSession(); // 曲库服务器名字只给管理员读
  useEffect(() => {
    api.playlists().then((r) => setPlaylists(r.playlists ?? [])).catch(() => {});
    api.charts().then((r) => {
      const flat = (r.platforms ?? []).flatMap((p: ChartPlatform) =>
        (p.charts ?? []).map((c) => ({ platform: c.platform || p.key, key: c.key, label: `${p.name} · ${c.title}` })),
      );
      setChartOpts(flat);
    }).catch(() => {});
    if (canReadServers) api.servers().then((r) => {
      const map: Record<string, string> = {};
      for (const sv of (r.servers ?? []) as MusicServer[]) {
        map[sv.source] = sv.name;
      }
      setSubNames(map);
    }).catch(() => {});
  }, [canReadServers]);

  const sourceDisplayName = (src: string) => subNames[src] || PLATFORM_NAMES[src] || src;

  useEffect(() => {
    let alive = true;
    api.previewAlarm({
      hour: form.hour,
      minute: form.minute,
      repeat_kind: form.repeat_kind,
      weekdays_mask: form.weekdays_mask,
      month_day: form.month_day,
      month_days: form.month_days,
      month_last: form.month_last,
      nth: form.nth,
      nth_weekday: form.nth_weekday,
      lunar_month: form.lunar_month,
      lunar_day: form.lunar_day,
      lunar_leap: form.lunar_leap,
      interval: form.interval,
      skip_holiday: form.skip_holiday,
      skip_weekend: form.skip_weekend,
    }).then((r) => {
      if (!alive) return;
      setPreview(r.items ?? []);
      setCalWarn(r.warning ?? '');
    }).catch(() => {});
    return () => { alive = false; };
  }, [form.hour, form.minute, form.repeat_kind, form.weekdays_mask, form.month_day, form.month_days, form.month_last, form.interval, form.nth, form.nth_weekday, form.lunar_month, form.lunar_day, form.lunar_leap, form.skip_holiday, form.skip_weekend]);

  const toggleDay = (bit: number) => {
    setForm((f) => ({ ...f, weekdays_mask: f.weekdays_mask ^ bit }));
  };

  const chipActive = (v: RepeatChip) =>
    v === 'year' ? isYearGroup(form.repeat_kind)
    : v === 'weekly' ? isWeekGroup(form.repeat_kind)
    : v === 'monthly_day' ? isMonthGroup(form.repeat_kind)
    : form.repeat_kind === v;

  const pickChip = (v: RepeatChip) => {
    if (v === 'year') {
      setForm((f) => ({ ...f, repeat_kind: f.repeat_kind === 'lunar_year' ? 'lunar_year' : 'solar_year' }));
    } else if (v === 'weekly') {
      setForm((f) => ({ ...f, repeat_kind: 'weekly' }));
    } else {
      setForm((f) => ({ ...f, repeat_kind: v as AlarmRepeat }));
    }
  };

  const pickWorkday = (mode: 'fixed' | 'cn') => {
    if (mode === 'cn') {
      setForm((f) => ({ ...f, repeat_kind: 'cn_workday', weekdays_mask: 0b0111110 }));
    } else {
      setForm((f) => ({ ...f, repeat_kind: 'weekly' }));
    }
  };

  const toggleDevice = (id: string) => {
    setForm((f) => {
      const device_ids = f.device_ids.includes(id)
        ? f.device_ids.filter((x) => x !== id)
        : [...f.device_ids, id];
      return { ...f, device_ids, device_id: device_ids[0] ?? '' };
    });
  };

  const setYearCalendar = (mode: 'solar' | 'lunar') => {
    setForm((f) => {
      const lunar_day = mode === 'lunar' && f.lunar_day > 30 ? 1 : f.lunar_day;
      return {
        ...f,
        repeat_kind: mode === 'lunar' ? 'lunar_year' : 'solar_year',
        lunar_day,
        lunar_leap: mode === 'lunar' ? f.lunar_leap : false,
      };
    });
  };

  const toggleMonthDay = (d: number) => {
    setForm((f) => {
      const has = f.month_days.includes(d);
      const month_days = has
        ? f.month_days.filter((x) => x !== d)
        : [...f.month_days, d].sort((a, b) => a - b);
      return { ...f, month_days };
    });
  };

  const monthMode: 'day' | 'nth' | 'last_nth' =
    form.repeat_kind === 'monthly_nth' ? (form.nth === 0 ? 'last_nth' : 'nth') : 'day';

  const setMonthMode = (mode: 'day' | 'nth' | 'last_nth') => {
    if (mode === 'day') {
      setForm((f) => ({ ...f, repeat_kind: 'monthly_day' }));
    } else if (mode === 'nth') {
      setForm((f) => ({ ...f, repeat_kind: 'monthly_nth', nth: f.nth === 0 ? 1 : f.nth }));
    } else {
      setForm((f) => ({ ...f, repeat_kind: 'monthly_nth', nth: 0 }));
    }
  };

  const runSearch = async () => {
    const q = searchQ.trim();
    if (!q) return;
    setSearching(true);
    setError(null);
    try {
      const [lr, or] = await Promise.allSettled([
        api.searchLibrary(q),
        api.searchOnline(q, 1),
      ]);
      setLibHits(lr.status === 'fulfilled' ? (lr.value.tracks ?? []) : []);
      setOnlineHits(or.status === 'fulfilled' ? (or.value.songs ?? []) : []);
    } catch (e) {
      setError((e as ApiError).message);
    } finally {
      setSearching(false);
    }
  };

  const pickSingle = async (kind: 'track' | 'online', refObj: Record<string, unknown>, label: string) => {
    const refStr = JSON.stringify(refObj);
    setForm((f) => ({ ...f, source_kind: kind, source_ref: refStr, source_label: label }));
    setError(null);
    if (kind === 'track') {
      setPrepState('ready');
      setPrepMsg('曲库曲目已就绪，可直接保存');
      return;
    }
    setPrepState('preparing');
    setPrepMsg('正在核验并缓存音源到本地，确保响铃稳定可用…');
    try {
      const r = await api.prepareAlarm({ source_kind: kind, source_ref: refStr });
      setPrepState('ready');
      setPrepMsg(r.detail || '音源已缓存就绪');
    } catch (e) {
      setPrepState('error');
      setPrepMsg((e as ApiError).message);
    }
  };

  const changeSourceTab = (tab: SourceTab) => {
    setLibHits([]);
    setOnlineHits([]);
    setPrepState('idle');
    setPrepMsg('');
    if (tab === 'favorites') {
      setForm((f) => ({ ...f, source_kind: 'favorites', source_ref: '{}', source_label: '我的收藏' }));
    } else if (tab === 'list') {
      const first = playlists[0];
      setForm((f) => ({
        ...f,
        source_kind: 'list',
        source_ref: first ? JSON.stringify({ list_id: first.guid }) : '{}',
        source_label: first ? `歌单：${first.name}` : '',
      }));
    } else if (tab === 'chart') {
      const c = chartOpts[0];
      setForm((f) => ({
        ...f,
        source_kind: 'chart',
        source_ref: c ? JSON.stringify({ platform: c.platform, chart_key: c.key }) : '{}',
        source_label: c ? c.label : '',
      }));
    } else {
      setForm((f) => ({ ...f, source_kind: 'track', source_ref: '{}', source_label: '' }));
    }
  };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    let parsedRef: Record<string, unknown> = {};
    try { parsedRef = JSON.parse(form.source_ref || '{}'); } catch { parsedRef = {}; }
    if (!form.device_ids || form.device_ids.length === 0) {
      setError('请至少选择一台目标音箱');
      return;
    }
    if (sourceTab === 'single') {
      if (form.source_kind === 'track' && !parsedRef.track_id) {
        setError('请先搜索并选定一首单曲');
        return;
      }
      if (form.source_kind === 'online' && !parsedRef.key && !parsedRef.title) {
        setError('请先搜索并选定一首单曲');
        return;
      }
      if (prepState === 'preparing') {
        setError('正在准备与缓存音源，请稍候完成后再保存');
        return;
      }
      if (prepState === 'error') {
        setError('当前所选音源未能准备成功，请重试或换一首歌');
        return;
      }
    }
    if (form.source_kind === 'list' && !parsedRef.list_id) {
      setError('请先选择一张歌单');
      return;
    }
    if (form.source_kind === 'chart' && (!parsedRef.platform || !parsedRef.chart_key)) {
      setError('请先选择平台榜单');
      return;
    }
    setBusy(true);
    setError(null);
    // 编辑时表单带着列表行上的展示字段（设备名、下次响铃、状态等），这些后端不接收；
    // 一并去掉，避免严格 JSON 解码把它们当成未知字段退回「请求格式不对」。
    const payload: Record<string, unknown> = { ...form };
    for (const k of ['id', 'device_name', 'last_run_at', 'last_status', 'last_error', 'next', 'calendar_warning', 'active']) {
      delete payload[k];
    }
    try {
      if (editingId == null) {
        await api.createAlarm(payload as AlarmDraft);
      } else {
        await api.updateAlarm(editingId, payload as AlarmDraft);
      }
      await onSaved();
    } catch (err) {
      setError((err as ApiError).message);
    } finally {
      setBusy(false);
    }
  };

  const remove = async () => {
    if (editingId == null) return;
    setBusy(true);
    try {
      await api.deleteAlarm(editingId);
      await onDeleted();
    } catch (err) {
      setError((err as ApiError).message);
      setBusy(false);
    }
  };

  let curRef: Record<string, unknown> = {};
  try { curRef = JSON.parse(form.source_ref || '{}'); } catch { curRef = {}; }

  return (
    <Sheet title={editingId == null ? '新建音乐闹钟' : '编辑音乐闹钟'} onClose={onClose} className="alarm-sheet">
      <form className="alarm-form" onSubmit={submit}>
        <div className="alarm-time-row">
          <label className="alarm-field">
            <span>闹钟名称</span>
            <input type="text" value={form.name} maxLength={32} required onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))} />
          </label>
          <div className="alarm-field">
            <span>响铃时间</span>
            <div className="alarm-time-picks">
              <Pick label="小时" value={form.hour} choices={HOURS} onPick={(h) => setForm((f) => ({ ...f, hour: h }))} />
              <span className="alarm-time-sep" aria-hidden="true">:</span>
              <Pick label="分钟" value={form.minute} choices={MINUTES} onPick={(m) => setForm((f) => ({ ...f, minute: m }))} />
            </div>
          </div>
        </div>

        <div className="alarm-field">
          <span>目标音箱（可多选，到点同时响）</span>
          <div className="alarm-chips">
            {devices.map((d) => {
              const on = form.device_ids.includes(d.device_id);
              return (
                <button
                  key={d.device_id}
                  type="button"
                  className={`alarm-chip ${on ? 'on' : ''}`}
                  onClick={() => toggleDevice(d.device_id)}
                >
                  {deviceTitle(d)}（{d.hardware}）
                </button>
              );
            })}
          </div>
        </div>

        <div className="alarm-field">
          <span>重复规则</span>
          <div className="alarm-chips">
            {REPEAT_OPTIONS.map((opt) => (
              <button
                key={opt.value}
                type="button"
                className={`alarm-chip ${chipActive(opt.value) ? 'on' : ''}`}
                onClick={() => pickChip(opt.value)}
              >
                {opt.label}
              </button>
            ))}
          </div>
          {isWeekGroup(form.repeat_kind) && (
            <>
              <div className="alarm-chips alarm-subchips">
                <button
                  type="button"
                  className={`alarm-chip ${form.repeat_kind !== 'cn_workday' ? 'on' : ''}`}
                  onClick={() => pickWorkday('fixed')}
                >
                  固定周几
                </button>
                <button
                  type="button"
                  className={`alarm-chip ${form.repeat_kind === 'cn_workday' ? 'on' : ''}`}
                  onClick={() => pickWorkday('cn')}
                >
                  法定工作日（含调休）
                </button>
              </div>
              <div className="alarm-days">
                {WEEKDAYS.map((d) => (
                  <button
                    key={d.label}
                    type="button"
                    disabled={form.repeat_kind === 'cn_workday'}
                    className={`alarm-day ${(form.weekdays_mask & d.bit) !== 0 ? 'on' : ''}`}
                    onClick={() => toggleDay(d.bit)}
                  >
                    {d.label}
                  </button>
                ))}
              </div>
            </>
          )}
          {isMonthGroup(form.repeat_kind) && (
            <div className="alarm-month-days">
              <div className="alarm-chips alarm-subchips">
                <button
                  type="button"
                  className={`alarm-chip ${monthMode === 'day' ? 'on' : ''}`}
                  onClick={() => setMonthMode('day')}
                >
                  指定日
                </button>
                <button
                  type="button"
                  className={`alarm-chip ${monthMode === 'nth' ? 'on' : ''}`}
                  onClick={() => setMonthMode('nth')}
                >
                  第 N 个星期/类型
                </button>
                <button
                  type="button"
                  className={`alarm-chip ${monthMode === 'last_nth' ? 'on' : ''}`}
                  onClick={() => setMonthMode('last_nth')}
                >
                  最后一个星期/类型
                </button>
              </div>
              {monthMode === 'day' && (
                <>
                  <div className="alarm-days month-grid">
                    {MONTH_DAYS.map((d) => (
                      <button
                        key={d}
                        type="button"
                        className={`alarm-day ${form.month_days.includes(d) ? 'on' : ''}`}
                        onClick={() => toggleMonthDay(d)}
                      >
                        {d}
                      </button>
                    ))}
                  </div>
                  <button
                    type="button"
                    className={`alarm-chip ${form.month_last ? 'on' : ''}`}
                    onClick={() => setForm((f) => ({ ...f, month_last: !f.month_last }))}
                  >
                    最后一天
                  </button>
                </>
              )}
              {monthMode !== 'day' && (
                <div className="alarm-grid-2">
                  {monthMode === 'nth' && (
                    <Pick
                      label="第几个"
                      value={form.nth || 1}
                      choices={NTH_OPTIONS}
                      onPick={(v) => setForm((f) => ({ ...f, nth: v }))}
                    />
                  )}
                  <Pick
                    label="周几或日期类型"
                    value={form.nth_weekday}
                    choices={NTH_WEEKDAYS}
                    onPick={(v) => setForm((f) => ({ ...f, nth_weekday: v }))}
                  />
                </div>
              )}
            </div>
          )}
          {isYearGroup(form.repeat_kind) && (
            <div className="alarm-year">
              <div className="alarm-chips alarm-subchips">
                <button
                  type="button"
                  className={`alarm-chip ${form.repeat_kind === 'solar_year' ? 'on' : ''}`}
                  onClick={() => setYearCalendar('solar')}
                >
                  公历
                </button>
                <button
                  type="button"
                  className={`alarm-chip ${form.repeat_kind === 'lunar_year' ? 'on' : ''}`}
                  onClick={() => setYearCalendar('lunar')}
                >
                  农历
                </button>
              </div>
              <div className="alarm-grid-2">
                <Pick label="月份" value={form.lunar_month || 1} choices={SOLAR_MONTHS} onPick={(v) => setForm((f) => ({ ...f, lunar_month: v }))} />
                <Pick
                  label="日"
                  value={form.lunar_day || 1}
                  choices={form.repeat_kind === 'lunar_year' ? LUNAR_DAYS : SOLAR_DAYS}
                  onPick={(v) => setForm((f) => ({ ...f, lunar_day: v }))}
                />
              </div>
              {form.repeat_kind === 'lunar_year' && (
                <div className="alarm-check">
                  <span><b>闰月也响</b><small>遇到闰月的同一农历日也响</small></span>
                  <label className="switch"><input type="checkbox" role="switch" checked={form.lunar_leap} onChange={(e) => setForm((f) => ({ ...f, lunar_leap: e.target.checked }))} /><span /></label>
                </div>
              )}
            </div>
          )}
          {intervalUnitOf(form.repeat_kind) !== '' && (
            <div className="alarm-interval">
              <span>间隔</span>
              <input
                type="number"
                inputMode="numeric"
                min={1}
                max={99}
                className="alarm-interval-input"
                value={form.interval || 1}
                onChange={(e) => setForm((f) => ({ ...f, interval: Math.max(1, Math.min(99, Number(e.target.value) || 1)) }))}
              />
              <small>{intervalUnitOf(form.repeat_kind)}一次（1 表示不间隔，每{intervalUnitOf(form.repeat_kind)}都响）</small>
            </div>
          )}
          {form.repeat_kind !== 'once' && !form.repeat_kind.startsWith('cn_') && (
            <div className="alarm-grid-2">
              <div className="alarm-check">
                <span><b>跳过法定节假日</b><small>节假日当天不响铃</small></span>
                <label className="switch"><input type="checkbox" role="switch" checked={form.skip_holiday} onChange={(e) => setForm((f) => ({ ...f, skip_holiday: e.target.checked }))} /><span /></label>
              </div>
              <div className="alarm-check">
                <span><b>跳过双休日</b><small>周六、周日不响铃</small></span>
                <label className="switch"><input type="checkbox" role="switch" checked={form.skip_weekend} onChange={(e) => setForm((f) => ({ ...f, skip_weekend: e.target.checked }))} /><span /></label>
              </div>
              <label className="alarm-field">
                <span>重复次数（0 表示不限）</span>
                <input
                  type="number"
                  min={0}
                  max={999}
                  value={form.max_runs}
                  onChange={(e) => setForm((f) => ({ ...f, max_runs: Math.max(0, Math.min(999, Number(e.target.value) || 0)) }))}
                />
              </label>
            </div>
          )}
          <div className="alarm-preview">
            <small>接下来预计响铃日期</small>
            {calWarn && <small className="field-error">{calWarn}</small>}
            {preview.length > 0 ? (
              <div className="alarm-preview-list">
                {preview.map((p) => (
                  <span key={`${p.date}-${p.time}`} className="alarm-preview-item">
                    {p.date} {p.weekday} {p.time}
                    {p.note && <em>{p.note}</em>}
                  </span>
                ))}
              </div>
            ) : (
              <small className="muted">当前规则下暂无匹配的响铃日期</small>
            )}
          </div>
        </div>

        <div className="alarm-field">
          <span>响铃音源</span>
          <div className="alarm-chips">
            {SOURCE_OPTIONS.map((opt) => (
              <button
                key={opt.value}
                type="button"
                className={`alarm-chip ${sourceTab === opt.value ? 'on' : ''}`}
                onClick={() => changeSourceTab(opt.value)}
              >
                {opt.label}
              </button>
            ))}
          </div>

          {form.source_kind === 'list' && (
            playlists.length > 0 ? (
              <Pick
                label="选择歌单"
                value={String(curRef.list_id ?? playlists[0]?.guid ?? '')}
                choices={playlists.map((p) => ({ value: p.guid, label: `${p.name}（${p.trackCount} 首）` }))}
                onPick={(v) => {
                  const picked = playlists.find((p) => p.guid === v);
                  setForm((f) => ({
                    ...f,
                    source_ref: JSON.stringify({ list_id: v }),
                    source_label: picked ? `歌单：${picked.name}` : '',
                  }));
                }}
              />
            ) : (
              <small className="muted">还没有可用歌单</small>
            )
          )}

          {form.source_kind === 'chart' && (
            chartOpts.length > 0 ? (
              <Pick
                label="选择平台榜单"
                value={curRef.platform && curRef.chart_key ? `${String(curRef.platform)}:${String(curRef.chart_key)}` : `${chartOpts[0].platform}:${chartOpts[0].key}`}
                choices={chartOpts.map((c) => ({ value: `${c.platform}:${c.key}`, label: c.label }))}
                onPick={(v) => {
                  const [platform, chart_key] = v.split(':');
                  const found = chartOpts.find((c) => c.platform === platform && c.key === chart_key);
                  setForm((f) => ({
                    ...f,
                    source_ref: JSON.stringify({ platform, chart_key }),
                    source_label: found?.label ?? v,
                  }));
                }}
              />
            ) : (
              <small className="muted">正在读取平台榜单…</small>
            )
          )}

          {sourceTab === 'single' && (
            <>
              <div className="alarm-search-box">
                <input
                  type="text"
                  placeholder="同时搜索曲库、Subsonic 与在线单曲…"
                  value={searchQ}
                  onChange={(e) => setSearchQ(e.target.value)}
                  onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); void runSearch(); } }}
                />
                <button type="button" className="btn btn-small" disabled={searching} onClick={() => void runSearch()}>
                  {searching ? '搜索中…' : '搜索'}
                </button>
              </div>
              {form.source_label && (
                <div className="alarm-prep-line">
                  <small className={prepState === 'error' ? 'field-error' : prepState === 'ready' ? 'ok-text' : 'muted'}>
                    {prepState === 'preparing' && <span className="spinner spinner-tiny" />}
                    已选：{form.source_label}{prepMsg ? ` · ${prepMsg}` : ''}
                  </small>
                </div>
              )}
              {(libHits.length > 0 || onlineHits.length > 0) && (
                <div className="alarm-hits">
                  {libHits.slice(0, 8).map((t) => (
                    <button
                      key={`lib-${t.id}`}
                      type="button"
                      className={`alarm-hit ${form.source_kind === 'track' && curRef.track_id === t.id ? 'picked' : ''}`}
                      onClick={() => void pickSingle('track', { track_id: t.id, title: t.title, artist: t.artist }, `${t.title}${t.artist ? ` - ${t.artist}` : ''}`)}
                    >
                      <span className="alarm-hit-main">
                        <b>{t.title}</b>
                        <small>{[t.artist, t.album].filter(Boolean).join(' · ')}</small>
                      </span>
                      <span className="alarm-pill ok">曲库</span>
                    </button>
                  ))}
                  {onlineHits.slice(0, 10).map((s) => (
                    <button
                      key={`on-${s.key}`}
                      type="button"
                      className={`alarm-hit ${form.source_kind === 'online' && curRef.key === s.key ? 'picked' : ''}`}
                      onClick={() => void pickSingle('online', { source: s.source, key: s.key, title: s.title, artist: s.artist }, `${s.title}${s.artist ? ` - ${s.artist}` : ''}（${sourceDisplayName(s.source)}）`)}
                    >
                      <span className="alarm-hit-main">
                        <b>{s.title}</b>
                        <small>{[s.artist, s.album].filter(Boolean).join(' · ')}</small>
                      </span>
                      <span className="alarm-pill">{sourceDisplayName(s.source)}</span>
                    </button>
                  ))}
                </div>
              )}
            </>
          )}
        </div>

        <div className="alarm-grid-2">
          <div className="alarm-field">
            <span>结束方式</span>
            <Pick
              label="结束方式"
              value={form.end_mode}
              choices={END_OPTIONS}
              onPick={(v) => setForm((f) => ({ ...f, end_mode: v, end_value: v === 'duration' ? 10 : v === 'repeat_count' ? 3 : 1 }))}
            />
          </div>
          {form.end_mode !== 'once' ? (
            <label className="alarm-field">
              <span>{form.end_mode === 'repeat_count' ? '循环次数（1–20）' : '最长分钟数（1–60）'}</span>
              <input
                type="number"
                min={1}
                max={form.end_mode === 'repeat_count' ? 20 : 60}
                value={form.end_value}
                onChange={(e) => setForm((f) => ({ ...f, end_value: Math.max(1, Number(e.target.value) || 1) }))}
              />
            </label>
          ) : (
            <label className="alarm-field">
              <span>响铃音量（0 沿用当前）</span>
              <input
                type="number"
                min={0}
                max={100}
                value={form.volume}
                onChange={(e) => setForm((f) => ({ ...f, volume: Math.max(0, Math.min(100, Number(e.target.value) || 0)) }))}
              />
            </label>
          )}
        </div>

        {form.end_mode !== 'once' && (
          <label className="alarm-field">
            <span>响铃音量（0 表示沿用音箱当前音量）</span>
            <input
              type="number"
              min={0}
              max={100}
              value={form.volume}
              onChange={(e) => setForm((f) => ({ ...f, volume: Math.max(0, Math.min(100, Number(e.target.value) || 0)) }))}
            />
          </label>
        )}

        <div className="alarm-grid-2">
          <div className="alarm-check">
            <span><b>响铃后恢复原音量</b><small>停止后还回原来的音量</small></span>
            <label className="switch"><input type="checkbox" role="switch" checked={form.restore_volume} onChange={(e) => setForm((f) => ({ ...f, restore_volume: e.target.checked }))} /><span /></label>
          </div>
          <div className="alarm-check">
            <span><b>拉取失败时兜底</b><small>回退曲库随机或提示音</small></span>
            <label className="switch"><input type="checkbox" role="switch" checked={form.fallback_tone} onChange={(e) => setForm((f) => ({ ...f, fallback_tone: e.target.checked }))} /><span /></label>
          </div>
          <div className="alarm-check">
            <span><b>正在播放时跳过</b><small>音箱在播歌时不打断</small></span>
            <label className="switch"><input type="checkbox" role="switch" checked={form.conflict_mode === 'skip'} onChange={(e) => setForm((f) => ({ ...f, conflict_mode: e.target.checked ? 'skip' : 'interrupt' }))} /><span /></label>
          </div>
          {(form.source_kind === 'favorites' || form.source_kind === 'list' || form.source_kind === 'chart') && (
            <div className="alarm-check">
              <span><b>随机挑一首</b><small>每次响铃换不同的歌</small></span>
              <label className="switch"><input type="checkbox" role="switch" checked={form.shuffle} onChange={(e) => setForm((f) => ({ ...f, shuffle: e.target.checked }))} /><span /></label>
            </div>
          )}
        </div>

        {error && <p className="field-error" role="alert">{error}</p>}

        <div className="alarm-form-foot">
          {editingId != null && (
            <button type="button" className="btn btn-small btn-danger" disabled={busy} onClick={() => void remove()}>删除</button>
          )}
          <div className="alarm-form-foot-r">
            <button type="button" className="btn btn-small btn-quiet" onClick={onClose}>取消</button>
            <button type="submit" className="btn btn-small btn-primary" disabled={busy || (sourceTab === 'single' && prepState === 'preparing')}>
              {busy ? '正在保存…' : prepState === 'preparing' ? '等待缓存就绪…' : '保存闹钟'}
            </button>
          </div>
        </div>
      </form>
    </Sheet>
  );
}
