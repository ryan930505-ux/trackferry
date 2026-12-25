import { api } from './api';
import { usableOriginURL } from './publicurl-rules.ts';

export { lanQuickOptions, localURL, relayLabel, relayURL, resolveURLList, resolveURLParts, usableOriginURL, type URLParts } from './publicurl-rules.ts';

export const mobileAddressUI = () => typeof matchMedia === 'function' && matchMedia('(max-width: 760px), (pointer: coarse)').matches;

/**
 * 音箱取歌地址还没有时，用浏览器此刻的访问地址填上。
 * compose 里已经没有 TRACKFERRY_URL，全新部署全靠这一步；登录后跑一次，已有地址就什么都不动。
 * 本机地址（localhost、127.x）与飞牛等临时中继域名不填：音箱连不上或地址会变动。
 */
export async function seedPublicURL(): Promise<void> {
  if (mobileAddressUI()) return; // the phone's access route may be a relay, unrelated to the speaker LAN
  const here = window.location.origin;
  if (!usableOriginURL(here)) return;
  try {
    const cur = await api.publicURL(true);
    if (!cur.url) await api.setPublicURL(here);
  } catch { /* 设置页里还能手动填 */ }
}
