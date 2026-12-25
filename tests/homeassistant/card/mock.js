/* A pretend Home Assistant for looking at the card: three speakers and a small library, all made up. */
const art = (a, b, c) => `data:image/svg+xml,${encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="${a}"/><stop offset="1" stop-color="${b}"/></linearGradient></defs><rect width="120" height="120" fill="url(#g)"/><circle cx="84" cy="38" r="22" fill="${c}" opacity=".55"/><path d="M0 86c20-10 40-10 60 0s40 10 60 0v34H0z" fill="#fff" opacity=".18"/></svg>`)}`;
const covers = { 渡口: art('#1f4e5a', '#d9a35b', '#f6e3b4'), 晚潮: art('#2b2d5c', '#c75b7a', '#ffd1a8'), 灯塔: art('#0f2f3a', '#6fb7c0', '#f4c95d'), 夜航: art('#151b2e', '#4b6cb7', '#9fd3ff'), 晨间: art('#e7c7a1', '#7aa6a1', '#fff4dc') };
const songs = [
  { id: 1, title: '渡口', artist: '青岚', album: '晚潮', d: 214 }, { id: 2, title: '晚潮', artist: '青岚', album: '晚潮', d: 247 },
  { id: 3, title: '灯塔', artist: '雾港乐队', album: '灯塔', d: 198 }, { id: 4, title: '夜航', artist: '松风', album: '夜航', d: 231 },
  { id: 5, title: '石桥', artist: '松风', album: '夜航', d: 189 }, { id: 6, title: '雨巷', artist: '青岚', album: '晚潮', d: 205 },
];
const lyrics = ['雾从海面慢慢升起', '灯塔在远处一明一灭', '我数着浪花回家的路', '潮水退去又回来', '像你没说完的那句话', '船在渡口等了一夜', '风把名字吹得很远', '我们终会在岸上相见'];
const node = (kind, id, title, more = {}) => ({ title, media_class: { folder: 'directory', playlist: 'playlist', album: 'album', artist: 'artist', track: 'track' }[kind], media_content_type: kind === 'folder' ? 'folder' : kind, media_content_id: `trackferry:${id}`, can_play: kind !== 'folder', can_expand: kind !== 'track', thumbnail: null, children_media_class: null, not_shown: 0, ...more });
const track = (s) => node('track', `track?track=${s.id}`, `${s.title} - ${s.artist}`, { thumbnail: covers[s.album] ?? covers[s.title] });
const pages = {
  '': { ...node('folder', '', 'TrackFerry'), children: [node('playlist', 'favorites', '我的收藏'), node('folder', 'playlists', '歌单'), node('folder', 'albums', '专辑'), node('folder', 'artists', '歌手'), node('folder', 'tracks', '最近加入的歌'), node('folder', 'charts', '榜单'), node('playlist', 'library_random', '随机播放曲库'),
    { title: 'My media', media_class: 'directory', media_content_type: 'app', media_content_id: 'media-source://media_source', can_play: false, can_expand: true, thumbnail: null }] },
  'trackferry:favorites': { ...node('playlist', 'favorites', '我的收藏'), children: songs.slice(0, 4).map(track) },
  'trackferry:playlists': { ...node('folder', 'playlists', '歌单'), children: [node('playlist', 'playlist:1', '晨间', { thumbnail: covers.晨间 }), node('playlist', 'playlist:2', '雨天循环', { thumbnail: covers.晚潮 }), node('playlist', 'playlist:3', '夜里开车', { thumbnail: covers.夜航 })] },
  'trackferry:albums': { ...node('folder', 'albums', '专辑'), children: [node('album', 'album:1', '晚潮 - 青岚', { thumbnail: covers.晚潮 }), node('album', 'album:2', '灯塔 - 雾港乐队', { thumbnail: covers.灯塔 }), node('album', 'album:3', '夜航 - 松风', { thumbnail: covers.夜航 })] },
  'trackferry:artists': { ...node('folder', 'artists', '歌手'), children: [node('artist', 'artist:1', '青岚', { thumbnail: covers.渡口 }), node('artist', 'artist:2', '松风', { thumbnail: covers.夜航 }), node('artist', 'artist:3', '雾港乐队', { thumbnail: covers.灯塔 })] },
  'trackferry:tracks': { ...node('folder', 'tracks', '最近加入的歌'), children: songs.map(track), not_shown: 120 },
  'trackferry:charts': { ...node('folder', 'charts', '榜单'), children: [node('playlist', 'chart:1', '热歌榜'), node('playlist', 'chart:2', '新歌榜')] },
};
for (const key of ['playlist:1', 'playlist:2', 'playlist:3', 'album:1', 'album:2', 'album:3', 'artist:1', 'artist:2', 'artist:3', 'chart:1', 'chart:2']) {
  const owner = Object.values(pages).flatMap((p) => p.children ?? []).find((c) => c.media_content_id === `trackferry:${key}`);
  pages[`trackferry:${key}`] = { ...owner, children: songs.filter((_, i) => (i + key.length) % 3 !== 0).map(track) };
}

const params = new URLSearchParams(location.search);
const at = Date.now();
const speaker = (id, name, play) => ({
  entity_id: `media_player.${id}`, state: play ? 'playing' : 'idle', last_changed: '',
  attributes: {
    friendly_name: name, trackferry_id: id, supported_features: 7788045 | 2 | 16 | 32 | 32768 | 262144 | 4194304 | 2097152,
    volume_level: 0.34, is_volume_muted: false, shuffle: false, repeat: 'all',
    ...(play ? { media_title: '灯塔', media_artist: '雾港乐队', media_album_name: '灯塔', entity_picture: covers.灯塔, media_duration: 198, media_position: 41, media_position_updated_at: new Date(at).toISOString(), playback_rate: 1, source_kind: 'trackferry', source: 'library', play_id: 7, track_id: 3, has_lyrics: true, cover_colors: ['#2f7f8c', '#f4c95d', '#1b3c66'], queue: { name: '晨间', at: 3, total: 9 }, media_playlist: '晨间', last_request: { text: '播放雾港乐队的灯塔', at: new Date(at - 60000).toISOString() } } : { source_kind: null }),
  },
});
const states = {};
for (const s of [speaker('ke_ting', '客厅小爱', params.get('idle') !== '1'), speaker('shu_fang', '书房小爱音箱Pro', false), speaker('zhu_wo', '主卧音箱', false)]) states[s.entity_id] = s;
for (const id of ['ke_ting', 'shu_fang', 'zhu_wo']) { states[`button.${id}_wake`] = { state: 'unknown', attributes: {} }; states[`notify.${id}_say`] = { state: 'unknown', attributes: {} }; }

const listeners = [];
const hass = {
  states, themes: { darkMode: params.get('dark') === '1' }, hassUrl: (p) => p, log: [],
  async callWS(msg) {
    hass.log.push(msg);
    await new Promise((r) => setTimeout(r, 260));
    if (msg.type === 'trackferry/speakers') return ['ke_ting', 'shu_fang', 'zhu_wo'].map((id) => ({ entity_id: `media_player.${id}`, wake_entity_id: `button.${id}_wake`, say_entity_id: `notify.${id}_say`, name: states[`media_player.${id}`].attributes.friendly_name, mode: 'takeover', linked_entity: null, modes: true }));
    if (msg.type === 'trackferry/brand') return { preset: params.get('brand') ?? 'koi' };
    if (msg.type === 'trackferry/lyrics') return { synced: true, lines: lyrics.map((text, i) => ({ t: 30000 + i * 6000, text })) };
    if (msg.type === 'trackferry/set_play_mode') { change(msg.entity_id, { shuffle: msg.mode === 'shuffle', repeat: { one: 'one', order: 'off' }[msg.mode] ?? 'all' }); return null; }
    if (msg.type === 'media_player/browse_media') { const p = pages[msg.media_content_id ?? '']; if (!p) throw new Error('打不开这一项'); return p; }
    if (msg.type === 'call_service' && msg.service === 'search_media') {
      const q = msg.service_data.search_query;
      const hits = songs.filter((s) => s.title.includes(q) || s.artist.includes(q) || s.album.includes(q)).map(track);
      const more = Object.values(pages).flatMap((p) => p.children ?? []).filter((c) => c.can_expand && c.media_content_id !== '' && c.title.includes(q) && c.media_class !== 'directory');
      return { response: { [msg.target.entity_id]: { version: 1, result: [...hits, ...more] } } };
    }
    throw new Error(`没有这个命令 ${msg.type}`);
  },
  async callService(domain, service, data) {
    hass.log.push({ domain, service, data });
    await new Promise((r) => setTimeout(r, 200));
    const id = data.entity_id;
    if (service === 'media_pause') change(id, {}, 'paused');
    if (service === 'media_play') change(id, { media_position_updated_at: new Date().toISOString() }, 'playing');
    if (service === 'volume_set') change(id, { volume_level: data.volume_level });
    if (service === 'media_seek') change(id, { media_position: data.seek_position, media_position_updated_at: new Date().toISOString() });
    if (service === 'play_media' && !data.enqueue) {
      const s = songs.find((x) => data.media_content_id.endsWith(`track=${x.id}`)) ?? songs[0];
      change(id, { media_title: s.title, media_artist: s.artist, media_album_name: s.album, entity_picture: covers[s.album] ?? covers[s.title], media_duration: s.d, media_position: 0, media_position_updated_at: new Date().toISOString(), source_kind: 'trackferry', source: 'library', track_id: s.id, play_id: Date.now(), has_lyrics: true, cover_colors: ['#7a3b5e', '#e8a16b', '#2d4a7a'] }, 'playing');
    }
    if (service === 'send_message' && data.message.includes('失败')) throw new Error('音箱没有完成操作：音箱离线');
  },
};
function change(id, attrs, state) {
  const old = hass.states[id];
  hass.states = { ...hass.states, [id]: { ...old, state: state ?? old.state, attributes: { ...old.attributes, ...attrs } } };
  for (const f of listeners) f();
}
export function mount(card) {
  const push = () => { card.hass = { ...hass, states: hass.states }; };
  listeners.push(push);
  push();
}
