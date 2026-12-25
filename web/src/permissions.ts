import type { Session, SessionCan, SessionUser } from './api.ts';

export type SettingNavGroup = readonly [string, readonly (readonly [string, string])[]];

export const ADMIN_SETTING_GROUPS: SettingNavGroup[] = [
  ['曲库', [['feiniu', '飞牛音乐'], ['navidrome', 'Navidrome'], ['jellyfin', 'Jellyfin'], ['emby', 'Emby'], ['folder', '音乐文件夹'], ['order', '来源顺序'], ['lists', '收藏和歌单'], ['folders-view', '文件夹视图'], ['mv', 'MV 文件夹']]],
  ['播放', [['experience', '使用模式'], ['quality', '音质'], ['connection', '连接']]],
  ['小爱音箱', [['xiaomi', '小米账号'], ['address', '取歌地址'], ['listen', '听歌识别'], ['playing', '连续播放'], ['voice-format', '点歌格式']]],
  ['找歌', [['sources', '在线音源'], ['servers', 'Subsonic 服务器'], ['acquire', '转存'], ['comments', '歌曲热评']]],
  ['设备与安全', [['storage', '缓存与空间'], ['me', '这台设备'], ['brand', '界面形象'], ['family', '家庭成员'], ['home', 'Home Assistant'], ['hooks', '事件推送'], ['push', '推送音频'], ['logs', '运行日志'], ['backup', '备份与恢复'], ['password', '我的账号']]],
  ['', [['about', '关于']]],
];

/** 判断登录页是否显示用户名输入框。 */
export function shouldShowUsernameField(session: Pick<Session, 'multi_user'> | null | undefined): boolean {
  return !!session?.multi_user;
}

/** 按角色返回设置页可见分组。 */
export function visibleSettingGroups(canSettings: boolean, canManageAnyAlarm: boolean, canChangeMode = false): SettingNavGroup[] {
  if (canSettings) return canChangeMode ? ADMIN_SETTING_GROUPS :
    ADMIN_SETTING_GROUPS.map(([title, items]) => [title, items.filter(([key]) => key !== 'experience')]);
  const groups: SettingNavGroup[] = [
    ['播放', canChangeMode ? [['experience', '使用模式'], ['quality', '本机音质'], ['connection', '连接']] : [['quality', '本机音质'], ['connection', '连接']]],
    ['设备与安全', [['me', '这台设备'], ['password', '我的账号']]],
  ];
  if (canManageAnyAlarm) {
    groups.push(['闹钟', [['alarms', '音乐闹钟']]]);
  }
  groups.push(['', [['about', '关于']]]);
  return groups;
}

export interface SessionCapabilities {
  session: Session | null;
  user: SessionUser | null;
  can: SessionCan;
  isAdmin: boolean;
  canSettings: boolean;
  canManageAnyAlarm: boolean;
  canManageSpeakerAlarm: (deviceId: string) => boolean;
}

const defaultCan: SessionCan = {
  settings: true,
  alarm_devices: '*',
  manage_lists: 'all',
};

export function resolveSessionCapabilities(session: Session | null): SessionCapabilities {
  const can: SessionCan = session?.can ?? defaultCan;
  const user = session?.user ?? null;
  const isAdmin = user ? user.role === 'admin' : can.settings;
  const canSettings = !!can.settings && session?.experience?.mode !== 'local_player';
  const canManageAnyAlarm = can.alarm_devices === '*' || (Array.isArray(can.alarm_devices) && can.alarm_devices.length > 0);
  const canManageSpeakerAlarm = (deviceId: string) =>
    can.alarm_devices === '*' || (Array.isArray(can.alarm_devices) && can.alarm_devices.includes(deviceId));
  return { session, user, can, isAdmin, canSettings, canManageAnyAlarm, canManageSpeakerAlarm };
}

/**
 * 「此刻」能不能画出来。听歌状态和点歌记录只有能进设置的人拿得到；家人账号拿不到，
 * 只等记录（给的是空的），不能等听歌状态，否则页面一直转圈。
 */
export function homeReady(p: { listen: boolean; tv: boolean; canSettings: boolean; observer: boolean; commands: boolean }): boolean {
  if (p.listen || p.tv) return true;
  return p.commands && (p.observer || !p.canSettings);
}
