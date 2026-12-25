/** 本机地址填给音箱，音箱会去连它自己。 */
export const localURL = (u: string) => /^\s*(https?:\/\/)?(localhost|127\.\d+\.\d+\.\d+|\[::1\])(:|\/|\s*$)/i.test(u);

/** 常见 NAS 官方临时中继域名：端口或入口会变动，音箱和客户端无法直接取歌。 */
const RELAY_HOST_SUFFIXES: ReadonlyArray<{ suffix: string; label: string }> = [
  { suffix: '5ddd.com', label: '飞牛中继' },
  { suffix: 'fnos.net', label: '飞牛中继' },
  { suffix: 'fnnas.com', label: '飞牛中继' },
  { suffix: 'quickconnect.to', label: 'NAS 中继' },
  { suffix: 'quickconnect.cn', label: 'NAS 中继' },
  { suffix: 'ug.link', label: 'NAS 中继' },
];

function hostnameOf(raw: string): string {
  const s = raw.trim();
  if (!s) return '';
  const withProto = /^[a-z][a-z0-9+.-]*:\/\//i.test(s) ? s : `http://${s}`;
  try {
    return new URL(withProto).hostname.toLowerCase().replace(/\.$/, '');
  } catch {
    return '';
  }
}

/** 识别地址是否属于 NAS 官方中继域名，返回可读名称（如「飞牛中继」）。 */
export function relayLabel(u: string): string | null {
  const host = hostnameOf(u);
  if (!host) return null;
  for (const item of RELAY_HOST_SUFFIXES) {
    if (host === item.suffix || host.endsWith(`.${item.suffix}`)) return item.label;
  }
  return null;
}

/** 地址是否属于 NAS 官方临时中继域名。 */
export const relayURL = (u: string) => relayLabel(u) !== null;

/** 当前访问地址是否可直接作为默认/快捷取歌地址（排除本机与临时中继）。 */
export const usableOriginURL = (u: string) => !!u && !localURL(u) && !relayURL(u);

function trimSlash(u: string): string {
  return u.trim().replace(/\/+$/, '');
}

function skipKey(u: string): string {
  const clean = trimSlash(u);
  if (!clean) return '';
  return (/^[a-z][a-z0-9+.-]*:\/\//i.test(clean) ? clean : `http://${clean}`).toLowerCase();
}

/** 服务端拆开的 URL 字段，用于绕开飞牛等中继代理对响应体里内网源地址的字面改写/清空。 */
export interface URLParts {
  scheme: string;
  host: string;
  port?: string;
  path?: string;
}

/** 优先按拆开的 scheme/host/port/path 还原地址；老版本服务端没有该字段时回退到原始字符串。 */
export function resolveURLParts(raw?: string, parts?: URLParts): string {
  if (parts?.scheme && parts?.host) {
    const host = parts.host.includes(':') && !parts.host.startsWith('[') ? `[${parts.host}]` : parts.host;
    const path = (parts.path ?? '').replace(/\/+$/, '');
    return `${parts.scheme}://${host}${parts.port ? `:${parts.port}` : ''}${path}`;
  }
  return (raw ?? '').trim().replace(/\/+$/, '');
}

/** 还原候选地址列表：有拆分字段时优先使用，避免中继把局域网候选全部替换为空串。 */
export function resolveURLList(raw?: string[], parts?: URLParts[]): string[] {
  if (parts && parts.length > 0) {
    return parts.map((p) => resolveURLParts('', p)).filter(Boolean);
  }
  return (raw ?? []).map((u) => u.trim().replace(/\/+$/, '')).filter(Boolean);
}

/** 从服务端下发的局域网候选中筛出需要展示的快捷按钮地址（去重并跳过已显示项）。 */
export function lanQuickOptions(opts: {
  lanURLs?: string[];
  saved?: string;
  draft?: string;
  exclude?: string[];
  limit?: number;
}): string[] {
  const skip = new Set<string>();
  for (const item of [opts.saved, opts.draft, ...(opts.exclude ?? [])]) {
    const key = item ? skipKey(item) : '';
    if (key) skip.add(key);
  }
  const max = opts.limit ?? 3;
  const out: string[] = [];
  for (const raw of opts.lanURLs ?? []) {
    const clean = trimSlash(raw);
    const key = skipKey(clean);
    if (!clean || !key || skip.has(key) || localURL(clean) || relayURL(clean)) continue;
    skip.add(key);
    out.push(clean);
    if (out.length >= max) break;
  }
  return out;
}
