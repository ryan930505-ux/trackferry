import type { Story } from './story';

/** 流转列表里的一行。chain 是音箱自己接着放的一段，songs 从新到旧；其他的一行只有一条。 */
export interface FlowRow { key: string; chain: boolean; songs: Story[] }

const listOf = (s: Story) => s.route?.list ?? '';

/** 同一台音箱接连自动放的歌收成一行，中间有口令、手动点歌或换了来源就断开。stories 从新到旧。 */
export function gather(stories: Story[]): FlowRow[] {
  const rows: FlowRow[] = [];
  const open = new Map<string, { row: FlowRow; list: string }>();
  // 接管可能晚于下一首连播。已有口令时，只按听到口令的时间断开。
  const shown = new Set(stories.filter((s) => !s.cut).map((s) => s.key));
  for (const s of stories) {
    if (s.cut && shown.has(s.key)) continue;
    const dev = s.run?.device_id ?? s.deviceId ?? '';
    const chain = open.get(dev), list = listOf(s);
    // 刚开始的歌还没有来源，跟着相邻的走。
    if (s.auto && chain && (!list || !chain.list || list === chain.list)) {
      chain.row.songs.push(s);
      chain.list ||= list;
      continue;
    }
    // 用这段之前的那条当名字，连播再往下走也不变。
    if (chain) chain.row.key = `+${s.key}`;
    open.delete(dev);
    if (s.cut) continue;
    const row = s.auto ? { key: `+${dev}`, chain: true, songs: [s] } : { key: s.key, chain: false, songs: [s] };
    if (s.auto) open.set(dev, { row, list });
    rows.push(row);
  }
  return rows;
}

/** 点开一段连播时读这台音箱多少条。 */
export const OLDER = 500;

/** 点开的那段：补上这台音箱更早的记录 older 再分一次。more 表示读满了还没到这段的开头。 */
export function openedChain(stories: Story[], older: Story[], opened: string): { songs: Story[]; more: boolean } | null {
  const have = new Set(stories.map((s) => s.key));
  const rows = gather([...stories, ...older.filter((s) => !have.has(s.key))].sort((a, b) => b.seen - a.seen));
  const row = rows.find((r) => r.chain && r.songs.some((s) => isStory(s, opened)));
  return row ? { songs: row.songs, more: older.length >= OLDER && row.key === `+${row.songs[0].deviceId}` } : null;
}

/** 点播刚开始时只有实时编号，接管后换成记录编号，两个都认。 */
export const isStory = (s: Story, key: string | null) => s.key === key || (!!s.flow && s.flow === key);
