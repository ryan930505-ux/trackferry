/* TrackFerry for Home Assistant: what is on, the library, search and a voice, in one card.
 * The integration serves this file and adds it to every dashboard. Colours and sizes follow
 * design/tokens.json of TrackFerry (night 夜渡深青 when Home Assistant is dark, mist 晨雾青 otherwise). */
const FISH = new URL('./fish.webp', import.meta.url).href;
const BRAND_STEP = { ferry: 520, vinyl: 280, glass_note: 360, cassette: 280, headphones: 360, soundwave: 180, kitten: 520 };
const VERSION = '0.4.0';

const THEMES = {
  night: { dark: true, bg: '#0d1417', waterTop: '#17323a', ink: '#f6f3ec', ink2: 'rgb(246 243 236 / .74)', ink3: 'rgb(246 243 236 / .5)', inkRgb: '246 243 236', inkInv: '#10181b', stone: '#f4c95d', stoneRgb: '244 201 93', stoneHi: '#f8d781', onStone: '#241503', line: 'rgb(246 243 236 / .16)', lineSoft: 'rgb(246 243 236 / .08)', glass: 'rgb(12 20 24 / .22)', glassHi: 'rgb(255 255 255 / .13)', rim: 'rgb(255 255 255 / .2)', lens: 'rgb(255 255 255 / .18)', sheet: '#1a262a', bad: '#ff8d78', teal: '#8fd3d6' },
  obsidian: { dark: true, bg: '#040506', waterTop: '#090c0f', ink: '#f2f0ea', ink2: 'rgb(242 240 234 / .74)', ink3: 'rgb(242 240 234 / .5)', inkRgb: '242 240 234', inkInv: '#06080a', stone: '#f0c050', stoneRgb: '240 192 80', stoneHi: '#f6d178', onStone: '#241503', line: 'rgb(242 240 234 / .16)', lineSoft: 'rgb(242 240 234 / .08)', glass: 'rgb(10 12 15 / .25)', glassHi: 'rgb(255 255 255 / .12)', rim: 'rgb(255 255 255 / .18)', lens: 'rgb(255 255 255 / .16)', sheet: '#13161a', bad: '#ff8d78', teal: '#8fd3d6' },
  mist: { dark: false, bg: '#eff4f3', waterTop: '#e1ecea', ink: '#152328', ink2: 'rgb(21 35 40 / .72)', ink3: 'rgb(21 35 40 / .52)', inkRgb: '21 35 40', inkInv: '#f6f9f8', stone: '#3c7c86', stoneRgb: '60 124 134', stoneHi: '#336e77', onStone: '#fffdf8', line: 'rgb(21 35 40 / .19)', lineSoft: 'rgb(21 35 40 / .13)', glass: 'rgb(255 255 255 / .35)', glassHi: 'rgb(255 255 255 / .6)', rim: 'rgb(255 255 255 / .95)', lens: 'rgb(255 255 255 / .6)', sheet: '#f4f8f7', bad: '#c8442e', teal: '#1b7a85' },
  paper: { dark: false, bg: '#f7f3eb', waterTop: '#ede6d9', ink: '#26211c', ink2: 'rgb(38 33 28 / .72)', ink3: 'rgb(38 33 28 / .52)', inkRgb: '38 33 28', inkInv: '#faf7f1', stone: '#a8613a', stoneRgb: '168 97 58', stoneHi: '#965430', onStone: '#fffdf8', line: 'rgb(38 33 28 / .19)', lineSoft: 'rgb(38 33 28 / .13)', glass: 'rgb(255 253 248 / .38)', glassHi: 'rgb(255 253 248 / .65)', rim: 'rgb(255 253 248 / .95)', lens: 'rgb(255 253 248 / .62)', sheet: '#f8f4ec', bad: '#c8442e', teal: '#2a7672' },
};

// Stroke icons drawn for TrackFerry, 24 by 24.
const PATHS = {
  play: 'M8 5.6v12.8c0 .8.9 1.3 1.6.9l10.3-6.4c.6-.4.6-1.3 0-1.7L9.6 4.8C8.9 4.3 8 4.8 8 5.6z',
  pause: 'M7.5 5h2.6v14H7.5zM13.9 5h2.6v14h-2.6z',
  prev: 'M6 5.5v13M18.5 6.4v11.2c0 .7-.8 1.1-1.4.7l-8.2-5.6a.85.85 0 0 1 0-1.4l8.2-5.6c.6-.4 1.4 0 1.4.7z',
  next: 'M18 5.5v13M5.5 6.4v11.2c0 .7.8 1.1 1.4.7l8.2-5.6a.85.85 0 0 0 0-1.4L6.9 5.7c-.6-.4-1.4 0-1.4.7z',
  loop: 'M4.5 11V9.5a3 3 0 0 1 3-3h11M15.5 3.5l3 3-3 3M19.5 13v1.5a3 3 0 0 1-3 3h-11M8.5 20.5l-3-3 3-3',
  shuffle: 'M3.5 7h3c3.6 0 5.4 10 9 10h4.5M17.5 14l2.5 3-2.5 3M3.5 17h3c1.3 0 2.4-1.3 3.3-3M13.2 10c.9-1.7 2-3 3.3-3H20M17.5 4l2.5 3-2.5 3',
  one: 'M4.5 11V9.5a3 3 0 0 1 3-3h11M15.5 3.5l3 3-3 3M19.5 13v1.5a3 3 0 0 1-3 3h-11M8.5 20.5l-3-3 3-3M11 10.5l1.4-1v5',
  order: 'M4 6.5h11M4 12h11M4 17.5h7M18 9v9M15.5 15.5l2.5 2.5 2.5-2.5',
  volume: 'M4.5 9.5h3l4.5-4v13l-4.5-4h-3zM15.5 9a4.2 4.2 0 0 1 0 6M18 6.5a7.6 7.6 0 0 1 0 11',
  mute: 'M4.5 9.5h3l4.5-4v13l-4.5-4h-3zM16 9.5l5 5M21 9.5l-5 5',
  wake: 'M12 3.5a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0v-5a3 3 0 0 1 3-3zM6 11.5a6 6 0 0 0 12 0M12 17.5v3',
  chevron: 'M7 10l5 5 5-5',
  back: 'M14.5 5.5 8 12l6.5 6.5',
  now: 'M3 14.5c2-1.6 4-1.6 6 0s4 1.6 6 0 4-1.6 6 0M3 18.5c2-1.6 4-1.6 6 0s4 1.6 6 0 4-1.6 6 0M9.5 10.8V4.2l6 1.6v2.6l-6-1.6',
  library: 'M4 4.5v15M8.5 4.5v15M13 5.2l3.4-.9 4 14.3-3.4 1z',
  search: 'M10.8 4.2a6.6 6.6 0 1 1 0 13.2 6.6 6.6 0 0 1 0-13.2zM15.7 15.7l4.6 4.6',
  say: 'M12 4.5c4.7 0 8.5 3 8.5 6.8s-3.8 6.7-8.5 6.7c-1 0-2-.1-2.9-.4L5 19.5l.9-3.6c-1.5-1.2-2.4-2.8-2.4-4.6 0-3.8 3.8-6.8 8.5-6.8zM8.5 11.3h.01M12 11.3h.01M15.5 11.3h.01',
  more: 'M6 12h.01M12 12h.01M18 12h.01',
  next_up: 'M4 6.5h10M4 11.5h10M4 16.5h6M15 14l5 3-5 3z',
  add_end: 'M4 6.5h11M4 11.5h11M4 16.5h7M18 13.5v6M15 16.5h6',
  close: 'M6.5 6.5l11 11M17.5 6.5l-11 11',
  send: 'M4.5 12 19.5 5l-4 14-3.5-5.5zM12 13.5l7.5-8.5',
  heart: 'M12 19.5s-7-4.3-7-9.5a3.9 3.9 0 0 1 7-2.4A3.9 3.9 0 0 1 19 10c0 5.2-7 9.5-7 9.5z',
  folder: 'M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v7.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z',
  disc: 'M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM12 10a2 2 0 1 1 0 4 2 2 0 0 1 0-4z',
  person: 'M12 4.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM5 19.5c.8-3.6 3.6-5.5 7-5.5s6.2 1.9 7 5.5',
  list: 'M8.5 6.5h11M8.5 12h11M8.5 17.5h11M4.5 6.5h.01M4.5 12h.01M4.5 17.5h.01',
  chart: 'M4 20V13M9.5 20V8M15 20v-5M20.5 20V4M3 20.5h18',
  dice: 'M5.5 4.5h13a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-13a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1zM9 9h.01M15 15h.01M12 12h.01',
  sparkle: 'M12 4v4M12 16v4M4 12h4M16 12h4M7 7l2 2M15 15l2 2M17 7l-2 2M9 15l-2 2',
  home: 'M4 11.5 12 4.5l8 7M6 10v9.5h12V10',
  speaker: 'M7 3.5h10a1.5 1.5 0 0 1 1.5 1.5v14a1.5 1.5 0 0 1-1.5 1.5H7A1.5 1.5 0 0 1 5.5 19V5A1.5 1.5 0 0 1 7 3.5zM12 11a3 3 0 1 1 0 6 3 3 0 0 1 0-6zM12 6.5h.01',
  check: 'M5 12.5l4.5 4.5L19 7.5',
};
const FILLED = new Set(['play', 'pause']);
const icon = (name, size = 24) => `<svg viewBox="0 0 24 24" width="${size}" height="${size}" aria-hidden="true" class="i ${FILLED.has(name) ? 'f' : ''}"><path d="${PATHS[name]}"/></svg>`;

const FEATURE = { pause: 1, seek: 2, volume: 4, previous: 16, next: 32, play_media: 512, stop: 4096, play: 16384, shuffle: 32768, browse: 131072, repeat: 262144, enqueue: 2097152, search: 4194304 };
const MODES = [
  ['loop', '顺序循环', 'loop'], ['shuffle', '随机播放', 'shuffle'], ['one', '单曲循环', 'one'], ['order', '放完就停', 'order'],
];
const SOURCES = { library: '曲库', kuwo: '酷我', kugou: '酷狗', migu: '咪咕', netease: '网易云', qq: 'QQ 音乐', tx: 'QQ 音乐', kw: '酷我', kg: '酷狗', mg: '咪咕', wy: '网易云' };
const ACTIVITY = { starting: '正在起播', talking: '小爱在听你说话', resuming: '正在续播' };
const ROOT_ICONS = { 我的收藏: 'heart', 歌单: 'list', 专辑: 'disc', 歌手: 'person', 最近加入的歌: 'sparkle', 榜单: 'chart', 随机播放曲库: 'dice' };
const PHRASES = ['开饭啦', '该出门了', '快递到了', '早点休息'];
const OURS = 'trackferry:';

const clock = (s) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`;
const colorOk = (value) => typeof value === 'string' && /^#[0-9a-f]{6}$/i.test(value);

function h(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value == null || value === false) continue;
    if (key === 'class') node.className = value;
    else if (key === 'html') node.innerHTML = value;
    else if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else node.setAttribute(key, value === true ? '' : value);
  }
  for (const child of children.flat()) if (child != null && child !== false) node.append(child);
  return node;
}

const STYLE = `
:host{display:block;container-type:inline-size;--ease:cubic-bezier(.2,.8,.2,1);--spring:cubic-bezier(.34,1.36,.64,1);font-family:"MiSans VF","MiSans",-apple-system,BlinkMacSystemFont,"PingFang SC","Helvetica Neue","Microsoft YaHei",sans-serif;-webkit-font-smoothing:antialiased}
*{box-sizing:border-box}
[hidden]{display:none!important}
button,input,textarea{font:inherit;color:inherit}
button{border:0;background:none;padding:0;cursor:pointer;-webkit-tap-highlight-color:transparent}
button:disabled{cursor:default;opacity:.36}
:focus-visible{outline:2px solid var(--stone);outline-offset:2px}
.i{fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round;flex:none;display:block}
.i.f{fill:currentColor;stroke:none}
.card{position:relative;overflow:hidden;isolation:isolate;height:var(--height,600px);border-radius:var(--ha-card-border-radius,24px);color:var(--ink);background:var(--bg);display:grid;grid-template-rows:auto minmax(0,1fr);box-shadow:var(--ha-card-box-shadow,none),inset 0 0 0 .8px var(--lineSoft)}
.water{position:absolute;inset:0;z-index:-1;background:linear-gradient(180deg,var(--waterTop),var(--bg) 62%);overflow:hidden}
.water i{position:absolute;width:78%;aspect-ratio:1;border-radius:50%;filter:blur(64px);opacity:0;transition:opacity 1.2s var(--ease),background 1.2s;will-change:transform}
.water i:nth-child(1){left:-22%;top:-26%;background:var(--c1)}
.water i:nth-child(2){right:-28%;top:18%;background:var(--c2)}
.water i:nth-child(3){left:12%;bottom:-38%;background:var(--c3)}
.card.tinted .water i{opacity:var(--tint,.34)}
.card.tinted.playing .water i{animation:drift 26s ease-in-out infinite alternate}
.card.tinted.playing .water i:nth-child(2){animation-duration:31s;animation-delay:-9s}
.card.tinted.playing .water i:nth-child(3){animation-duration:37s;animation-delay:-17s}
@keyframes drift{0%{transform:translate(0,0) scale(1)}50%{transform:translate(7%,5%) scale(1.08)}100%{transform:translate(-5%,8%) scale(.96)}}
.glass{background:var(--glass);-webkit-backdrop-filter:blur(18px) saturate(1.85);backdrop-filter:blur(18px) saturate(1.85);box-shadow:inset 0 .8px 0 var(--rim),inset 0 0 0 .8px var(--lineSoft),0 8px 24px rgb(0 0 0 / ${'var(--shadow,.06)'})}
/* top */
.top{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:14px 14px 6px 14px;position:relative;z-index:3}
.pill{display:flex;align-items:center;gap:10px;min-width:0;height:44px;padding:0 10px 0 0;border-radius:14px;text-align:left;transition:background .2s}
.pill:not(:disabled):hover{background:rgb(var(--inkRgb) / .05)}
.pill:disabled{opacity:1}
.badge{position:relative;flex:none;width:38px;height:38px;border-radius:12px;display:grid;place-items:center}
.emblem{display:block;aspect-ratio:1;background:var(--emblem,url("${FISH}")) no-repeat 0 0/contain}
.badge .emblem{width:30px;height:30px}
.atlas .emblem{background-size:200% 200%}
.card.atlas.playing .track .fish,.card.atlas.playing .cover .emblem{animation:brand-frames var(--cycle) steps(1,end) infinite}
@keyframes brand-frames{0%,100%{background-position:0 0}25%{background-position:100% 0}50%{background-position:0 100%}75%{background-position:100% 100%}}
.badge .eq{position:absolute;right:-3px;bottom:-3px;height:14px;padding:3px 3px 2px;border-radius:7px;background:var(--stone);box-shadow:0 0 0 2px var(--bg)}
.badge .eq b{background:var(--onStone);width:2px}
.who{display:flex;flex-direction:column;min-width:0}
.who strong{display:flex;align-items:center;gap:3px;font-size:15px;line-height:20px;font-weight:600;letter-spacing:-.005em;white-space:nowrap}
.who strong span{overflow:hidden;text-overflow:ellipsis}
.who small{font-size:12px;line-height:16px;color:var(--ink3);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.who .i{width:15px;height:15px;color:var(--ink3)}
.eq{display:inline-flex;align-items:flex-end;gap:2px;height:12px;flex:none}
.eq b{width:2.5px;border-radius:2px;background:var(--stone);animation:eq 1s ease-in-out infinite alternate}
.eq b:nth-child(1){height:60%}.eq b:nth-child(2){height:100%;animation-delay:-.4s}.eq b:nth-child(3){height:40%;animation-delay:-.7s}
@keyframes eq{to{height:25%}}
.menu{position:absolute;top:60px;left:12px;z-index:9;min-width:220px;max-width:calc(100% - 28px);padding:6px;border-radius:20px;background:var(--sheet);box-shadow:0 18px 48px rgb(0 0 0 / .28),inset 0 0 0 .8px var(--lineSoft);transform-origin:top left;animation:pop .28s var(--spring)}
@keyframes pop{from{opacity:0;transform:scale(.92) translateY(-6px)}}
.menu button{display:flex;align-items:center;gap:12px;width:100%;min-height:52px;padding:6px 12px;border-radius:14px;text-align:left}
.menu button:hover,.menu button[aria-checked=true]{background:rgb(var(--inkRgb) / .07)}
.menu .i{width:20px;height:20px;color:var(--ink2)}
.menu div{flex:1;min-width:0}
.menu strong{display:block;font-size:15px;font-weight:520;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.menu small{display:block;font-size:12px;color:var(--ink3);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.menu .tick{color:var(--stone)}
/* stage */
.stage{position:relative;min-height:0;display:grid;grid-template-columns:minmax(0,1fr)}
.deck{min-height:0;display:flex;flex-direction:column;padding:6px 20px 0}
.side{min-height:0;position:relative}
.view{position:absolute;inset:0;display:flex;flex-direction:column;min-height:0;animation:viewIn .42s var(--ease)}
@keyframes viewIn{from{opacity:0;transform:translateY(10px)}}
.card:not(.wide)[data-tab=now] .side{display:none}
.card:not(.wide):not([data-tab=now]) .deck{display:none}
/* now */
.hero{display:grid;grid-template-columns:112px minmax(0,1fr);gap:18px;align-items:center;margin-top:6px}
.cover{position:relative;aspect-ratio:1;border-radius:14px;overflow:hidden;background:rgb(var(--inkRgb) / .07);box-shadow:0 18px 36px -14px var(--glow,rgb(0 0 0 / .4)),0 2px 6px rgb(0 0 0 / .08),inset 0 0 0 .8px var(--lineSoft);display:grid;place-items:center;transition:transform .5s var(--spring),box-shadow .8s}
.card:not(.playing) .cover.has{transform:scale(.94)}
.cover img.art{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;opacity:0;transition:opacity .5s}
.cover img.art.on{opacity:1}
.cover .mark{width:64%;opacity:.9}
.cover.has img.mark{display:none}
.meta{min-width:0}
.title{margin:0;font-size:21px;line-height:27px;font-weight:620;letter-spacing:-.01em;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere}
.artist{margin:2px 0 0;font-size:15px;line-height:21px;color:var(--ink2);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.chips{display:flex;flex-wrap:wrap;align-items:center;gap:4px 0;margin-top:10px;font-size:12px;line-height:18px;color:var(--ink3)}
.chip{white-space:nowrap;max-width:100%;overflow:hidden;text-overflow:ellipsis}
.chip+.chip::before{content:"·";margin:0 6px;color:var(--ink3)}
.chip.live{height:20px;padding:0 8px;margin-right:8px;border-radius:10px;font-weight:560;line-height:20px;color:var(--onStone);background:var(--stone)}
.chip.live+.chip::before{content:none}
.lyrics{position:relative;flex:1;min-height:72px;margin:20px -4px 4px;overflow:hidden;-webkit-mask:linear-gradient(transparent,#000 24%,#000 66%,transparent);mask:linear-gradient(transparent,#000 24%,#000 66%,transparent)}
.lyrics ol{list-style:none;margin:0;padding:0 4px;transition:transform .7s var(--ease)}
.lyrics li{padding:6px 0;font-size:19px;line-height:27px;font-weight:560;color:var(--ink3);opacity:.55;transform-origin:left center;transition:opacity .5s,color .5s,transform .6s var(--spring),filter .5s;overflow-wrap:anywhere}
.lyrics li.near{opacity:.75}
.lyrics li.far{filter:blur(.6px)}
.lyrics li[aria-current]{color:var(--ink);opacity:1;font-weight:640;transform:scale(1.04)}
.lyrics.plain{overflow-y:auto;scrollbar-width:none}
.lyrics.plain li{opacity:.8}
.request{font-size:13px;line-height:18px;color:var(--ink3);margin:10px 0 0;overflow-wrap:anywhere}
.request q{color:var(--ink2)}
.empty{flex:1;display:flex;flex-direction:column;justify-content:center;gap:12px}
.empty p{margin:0;font-size:15px;line-height:22px;color:var(--ink2)}
.cta{align-self:flex-start;display:inline-flex;align-items:center;gap:8px;height:44px;padding:0 18px;border-radius:22px;font-size:15px;font-weight:520;color:var(--onStone);background:var(--stone);box-shadow:0 8px 22px rgb(0 0 0 / .14);transition:transform .3s var(--spring)}
.cta:active{transform:scale(.96)}
.cta .i{width:18px;height:18px}
/* seek */
.seek{display:grid;grid-template-columns:40px minmax(0,1fr) 40px;align-items:center;gap:6px;margin-top:6px;font-size:12px;font-variant-numeric:tabular-nums;color:var(--ink3);touch-action:none}
.seek span:last-child{text-align:right}
.track{position:relative;height:36px;cursor:pointer}
.track.locked{cursor:default}
.track .line{position:absolute;left:0;right:0;top:50%;height:4px;margin-top:-2px;border-radius:2px;background:var(--line);overflow:hidden}
.track .line i{position:absolute;inset:0;background:var(--ink2);transform-origin:0 50%;transform:scaleX(var(--p,0))}
.track .fish{position:absolute;top:50%;left:calc(var(--p,0) * 100%);width:30px;height:30px;margin:-19px 0 0 -12px;pointer-events:none;transition:transform .3s var(--spring);filter:drop-shadow(0 3px 6px rgb(0 0 0 / .18))}
.track.drag .fish{transform:scale(1.18)}
.card:not(.playing) .track .fish{animation:none}
.card.playing .track .fish{animation:bob 2.4s ease-in-out infinite}
@keyframes bob{50%{translate:0 -2px;rotate:-4deg}}
/* controls */
.controls{display:grid;grid-template-columns:repeat(5,1fr);align-items:center;justify-items:center;margin:2px auto 4px;width:100%;max-width:340px}
.controls button{width:48px;height:48px;border-radius:50%;display:grid;place-items:center;color:var(--ink);transition:transform .3s var(--spring),background .2s}
.controls button:not(:disabled):active{transform:scale(.88)}
.controls button:not(:disabled):hover{background:rgb(var(--inkRgb) / .06)}
.controls .side-btn{color:var(--ink2)}
.controls .side-btn .i{width:22px;height:22px}
.controls .skip .i{width:26px;height:26px}
.controls .main{width:60px;height:60px;color:var(--inkInv);background:var(--ink);box-shadow:0 10px 24px -8px rgb(0 0 0 / .45)}
.controls .main:not(:disabled):hover{background:var(--ink);transform:scale(1.04)}
.controls .main .i{width:28px;height:28px}
.controls .main[data-paused] .i{margin-left:3px}
.controls .mode[data-mode=loop]{color:var(--ink3)}
.controls .mode:not([data-mode=loop]){color:var(--stone)}
.foot{display:flex;align-items:center;gap:10px;padding:2px 0 16px}
.vol{flex:1;display:flex;align-items:center;gap:10px;height:40px;padding:0 4px;min-width:0}
.vol button{color:var(--ink2);display:grid;place-items:center;width:28px;height:28px}
.vol .i{width:20px;height:20px}
.vol output{width:28px;text-align:right;font-size:12px;color:var(--ink3);font-variant-numeric:tabular-nums}
input[type=range]{-webkit-appearance:none;appearance:none;flex:1;min-width:0;height:28px;background:none;margin:0;--v:0%}
input[type=range]::-webkit-slider-runnable-track{height:4px;border-radius:3px;background:linear-gradient(90deg,var(--ink2) var(--v),var(--line) var(--v))}
input[type=range]::-moz-range-track{height:4px;border-radius:3px;background:linear-gradient(90deg,var(--ink2) var(--v),var(--line) var(--v))}
input[type=range]::-webkit-slider-thumb{-webkit-appearance:none;width:18px;height:18px;margin-top:-7px;border-radius:50%;background:var(--inkInv);box-shadow:0 0 0 .8px var(--line),0 2px 8px rgb(0 0 0 / .25)}
input[type=range]::-moz-range-thumb{width:18px;height:18px;border:0;border-radius:50%;background:var(--inkInv);box-shadow:0 0 0 .8px var(--line),0 2px 8px rgb(0 0 0 / .25)}
.round{flex:none;width:44px;height:44px;border-radius:50%;display:grid;place-items:center;color:var(--ink2);transition:transform .3s var(--spring)}
.round:not(:disabled):active{transform:scale(.9)}
.round .i{width:20px;height:20px}
/* panes */
.pane-head{display:flex;align-items:center;gap:6px;padding:4px 14px 8px 8px;min-height:52px}
.pane-head .back{width:40px;height:40px;border-radius:50%;display:grid;place-items:center;color:var(--ink2)}
.pane-head .back:hover{background:rgb(var(--inkRgb) / .07)}
.pane-head .back .i{width:22px;height:22px}
.pane-title{flex:1;min-width:0;padding-left:10px}
.pane-head .back+.pane-title{padding-left:0}
.pane-title h2{margin:0;font-size:19px;line-height:24px;font-weight:560;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.pane-title p{margin:1px 0 0;font-size:12px;color:var(--ink3);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.play-all{display:inline-flex;align-items:center;gap:6px;height:36px;padding:0 14px 0 11px;border-radius:18px;font-size:14px;font-weight:520;color:var(--onStone);background:var(--stone);flex:none;transition:transform .3s var(--spring)}
.play-all:active{transform:scale(.94)}
.play-all .i{width:16px;height:16px}
.scroll{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;padding:0 14px 28px;scrollbar-width:none;-webkit-mask:linear-gradient(#000 calc(100% - 26px),transparent);mask:linear-gradient(#000 calc(100% - 26px),transparent)}
.scroll::-webkit-scrollbar{display:none}
.detail{display:grid;grid-template-columns:112px minmax(0,1fr);gap:16px;align-items:end;padding:2px 4px 14px}
.detail .art{border-radius:14px;box-shadow:0 14px 30px rgb(0 0 0 / .25)}
.detail.artist .art{border-radius:50%}
.detail h2{margin:0;font-size:22px;line-height:28px;font-weight:600;letter-spacing:-.01em;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.detail p{margin:2px 0 12px;font-size:14px;color:var(--ink2);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.cats{display:grid;grid-template-columns:repeat(auto-fill,minmax(140px,1fr));gap:10px;padding:2px 4px 6px}
.cat{position:relative;display:flex;flex-direction:column;justify-content:space-between;gap:14px;min-height:96px;padding:12px 14px 14px;border-radius:20px;text-align:left;overflow:hidden;transition:transform .35s var(--spring)}
.cat:active{transform:scale(.96)}
.cat .dot{width:38px;height:38px;border-radius:50%;display:grid;place-items:center;color:var(--stone);background:rgb(var(--inkRgb) / .07)}
.cat .dot .i{width:21px;height:21px}
.cat strong{font-size:15px;line-height:20px;font-weight:560}
.cat small{display:block;margin-top:1px;font-size:12px;font-weight:440;color:var(--ink3)}
.cat .go{position:absolute;right:12px;top:14px;width:28px;height:28px;border-radius:50%;display:grid;place-items:center;color:var(--onStone);background:var(--stone)}
.cat .go .i{width:13px;height:13px;margin-left:1px}
.cat.lead{grid-column:1/-1;flex-direction:row;align-items:center;justify-content:flex-start;gap:14px;min-height:84px;background:linear-gradient(120deg,rgb(var(--stoneRgb) / .3),rgb(var(--stoneRgb) / .06) 70%),var(--glass)}
.cat.lead .dot{width:52px;height:52px;color:var(--onStone);background:var(--stone);box-shadow:0 8px 20px rgb(var(--stoneRgb) / .35)}
.cat.lead .dot .i{width:26px;height:26px}
.cat.lead strong{font-size:17px}
.cat.quiet{background:none;box-shadow:inset 0 0 0 .8px var(--line)}
.cat.quiet .dot{color:var(--ink2)}
.pane-head.root h2{font-size:26px;line-height:32px;font-weight:600;letter-spacing:-.01em}
.tiles{display:grid;grid-template-columns:repeat(auto-fill,minmax(118px,1fr));gap:14px 12px;padding:2px 4px 6px}
.tile{display:flex;flex-direction:column;gap:7px;text-align:left;min-width:0;transition:transform .35s var(--spring)}
.tile:active{transform:scale(.96)}
.art{position:relative;aspect-ratio:1;border-radius:14px;overflow:hidden;background:rgb(var(--inkRgb) / .08);display:grid;place-items:center;color:var(--ink3);box-shadow:0 6px 18px rgb(0 0 0 / .1)}
.art img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}
.art .i{width:34%;height:34%}
.tile.round-art .art{border-radius:50%}
.tile strong{font-size:14px;line-height:19px;font-weight:520;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.tile small{font-size:12px;color:var(--ink3);margin-top:-5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.rows{display:flex;flex-direction:column}
.row{position:relative;display:grid;grid-template-columns:48px minmax(0,1fr) auto;align-items:center;gap:12px;min-height:66px;padding:8px 4px;border-radius:14px;text-align:left}
.row:hover{background:rgb(var(--inkRgb) / .05)}
.row+.row::before{content:"";position:absolute;left:64px;right:4px;top:0;height:.8px;background:var(--lineSoft)}
.row .art{border-radius:8px;box-shadow:none}
.row .art .i{width:46%;height:46%}
.row strong{display:block;font-size:15px;line-height:21px;font-weight:520;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row small{display:block;font-size:13px;line-height:18px;color:var(--ink3);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row.on strong{color:var(--stone)}
.row .acts{display:flex;align-items:center}
.row .acts button{width:40px;height:40px;border-radius:50%;display:grid;place-items:center;color:var(--ink3)}
.row .acts button:hover{color:var(--ink);background:rgb(var(--inkRgb) / .07)}
.row .acts .i{width:20px;height:20px}
.section{margin:14px 4px 8px;font-size:13px;font-weight:560;color:var(--ink3);letter-spacing:.04em}
.note{margin:14px 4px;font-size:13px;line-height:18px;color:var(--ink3);text-align:center}
.shimmer{height:66px;margin:4px;border-radius:14px;background:linear-gradient(90deg,rgb(var(--inkRgb) / .05),rgb(var(--inkRgb) / .1),rgb(var(--inkRgb) / .05));background-size:200% 100%;animation:shim 1.2s linear infinite}
@keyframes shim{to{background-position:-200% 0}}
.searchbox{display:flex;align-items:center;gap:10px;height:52px;margin:4px 18px 8px;padding:0 8px 0 16px;border-radius:26px}
.searchbox .i{width:20px;height:20px;color:var(--ink3)}
.searchbox input{flex:1;min-width:0;height:100%;border:0;background:none;outline:none;font-size:16px}
.searchbox input::placeholder{color:var(--ink3)}
.searchbox button{width:36px;height:36px;border-radius:50%;display:grid;place-items:center;color:var(--ink3)}
.strip{display:grid;grid-auto-flow:column;grid-auto-columns:112px;gap:12px;overflow-x:auto;padding:2px 4px 8px;scrollbar-width:none}
.say{flex:1;display:flex;flex-direction:column;gap:14px;padding:6px 18px 18px;min-height:0}
.say-intro{margin:0;font-size:15px;line-height:22px;color:var(--ink2)}
.say-box{position:relative;border-radius:22px;padding:14px 16px 56px}
.say-box textarea{width:100%;min-height:96px;border:0;background:none;outline:none;resize:none;font-size:19px;line-height:27px;font-weight:520}
.say-box textarea::placeholder{color:var(--ink3);font-weight:440}
.say-box .count{position:absolute;left:16px;bottom:18px;font-size:12px;color:var(--ink3);font-variant-numeric:tabular-nums}
.say-box .send{position:absolute;right:8px;bottom:8px;height:44px;padding:0 18px 0 14px;border-radius:22px;display:inline-flex;align-items:center;gap:7px;font-size:15px;font-weight:560;color:var(--onStone);background:var(--stone);transition:transform .3s var(--spring),opacity .2s}
.say-box .send:not(:disabled):active{transform:scale(.94)}
.say-box .send .i{width:18px;height:18px}
.phrases{display:flex;flex-wrap:wrap;gap:8px}
.phrases button{height:36px;padding:0 14px;border-radius:18px;font-size:14px;color:var(--ink2);background:rgb(var(--inkRgb) / .07)}
.phrases button:hover{color:var(--ink)}
.said{margin:auto 0 0;font-size:13px;color:var(--ink3);display:flex;align-items:center;gap:6px}
.said .i{width:16px;height:16px;color:var(--stone)}
/* dock */
.tabs{position:relative;flex:none;display:grid;grid-template-columns:repeat(4,40px);height:40px;padding:3px;border-radius:20px}
.lens{position:absolute;top:3px;bottom:3px;left:3px;width:calc((100% - 6px) / 4);border-radius:17px;background:var(--lens);box-shadow:inset 0 .8px 0 var(--rim),0 2px 8px rgb(0 0 0 / .08);transform:translateX(calc(var(--at,0) * 100%));transition:transform .46s var(--spring)}
.tabs button{position:relative;z-index:1;display:flex;align-items:center;justify-content:center;gap:5px;border-radius:17px;font-size:13px;line-height:16px;font-weight:560;color:var(--ink3);transition:color .3s}
.tabs button:hover{color:var(--ink2)}
.tabs button[aria-selected=true]{color:var(--ink)}
.tabs .i{width:19px;height:19px}
.tabs .label{display:none}
.toast{position:absolute;left:50%;bottom:20px;z-index:8;max-width:calc(100% - 40px);padding:10px 16px;border-radius:20px;font-size:14px;line-height:20px;color:var(--inkInv);background:var(--ink);box-shadow:0 12px 30px rgb(0 0 0 / .25);transform:translateX(-50%);animation:toast .4s var(--spring);text-align:center}
.toast.bad{background:var(--bad);color:#fff}
@keyframes toast{from{opacity:0;transform:translate(-50%,12px) scale(.96)}}
.fallback{padding:16px;color:var(--secondary-text-color)}
/* wide: what is on stays at the left, the right holds lyrics, library, search or the voice */
@container (min-width:720px){
  .card{height:var(--height,500px)}
  .card.wide .stage{grid-template-columns:minmax(300px,.92fr) minmax(0,1.08fr);gap:4px}
  .card.wide .deck{padding:4px 12px 0 24px}
  .card.wide .deck .lyrics{display:none}
  .card.wide .hero{grid-template-columns:clamp(136px,40%,180px) minmax(0,1fr);gap:20px;align-items:end;margin-top:12px}
  .card.wide .title{font-size:24px;line-height:31px}
  .card.wide .deck .request{margin-top:18px}
  .card.wide .spacer{flex:1}
  .card.wide .side{border-left:.8px solid var(--lineSoft);margin:4px 0 12px}
  .card.wide .side .lyrics{margin:6px 20px 0 24px}
  .card.wide .side .lyrics li{font-size:22px;line-height:30px}
  .card.wide .top{padding:16px 16px 6px 18px}
  .card.wide .tabs{grid-template-columns:repeat(4,76px)}
  .card.wide .tabs .label{display:inline}
}
@media(prefers-reduced-motion:reduce){*,*::before,*::after{animation:none!important;transition:none!important}}
`;

class TrackFerryCard extends HTMLElement {
  static getStubConfig() { return {}; }

  // The card editor of Home Assistant draws this form itself: nothing to install, no YAML.
  static getConfigForm() {
    const pick = (options) => ({ select: { mode: 'dropdown', options } });
    return {
      schema: [
        { name: 'entity', selector: { entity: { domain: 'media_player', integration: 'trackferry' } } },
        { type: 'grid', name: '', schema: [
          { name: 'theme', selector: pick([{ value: 'auto', label: '跟随 Home Assistant' }, { value: 'night', label: '夜渡深青' }, { value: 'obsidian', label: '玄墨纯黑' }, { value: 'mist', label: '晨雾青' }, { value: 'paper', label: '暖宣纸' }]) },
          { name: 'tab', selector: pick([{ value: 'now', label: '此刻' }, { value: 'library', label: '曲库' }, { value: 'search', label: '搜索' }, { value: 'say', label: '传声' }]) },
        ] },
        { name: 'height', selector: { text: {} } },
      ],
      computeLabel: (field) => ({ entity: '音箱', theme: '配色', tab: '打开时先看', height: '高度' })[field.name],
      computeHelper: (field) => ({
        entity: '不选就显示全部接入的音箱，点卡片上的音箱名切换',
        height: '留空自动；填数字是像素，如 560',
      })[field.name],
    };
  }

  constructor() {
    super();
    this.attachShadow({ mode: 'open' });
    this.tab = 'now';
    this.speakers = null;
    this.stack = [];          // the folders opened in the library, the last on top
    this.pages = new Map();   // folder id → what Home Assistant gave
    this.thumbs = new Map();  // the picture a folder had where it was opened
    this.broken = new Map();  // folder id → why it did not open; tried again only by a press
    this.lyricsKey = '';
    this.line = -1;
    this.onVisibility = () => {
      this.tick();
      if (!document.hidden && this.entityId()) this.loadBrand(this.entityId());
    };
  }

  setConfig(config) {
    this.config = { ...config };
    this.tab = ['now', 'library', 'search', 'say'].includes(config.tab) ? config.tab : 'now';
    this.build();
  }

  getCardSize() { return 8; }
  getGridOptions() { return { columns: 'full', rows: 'auto', min_columns: 6 }; }

  connectedCallback() {
    document.addEventListener('visibilitychange', this.onVisibility);
    this.seen = new IntersectionObserver((rows) => { this.onScreen = rows.at(-1).isIntersecting; this.tick(); });
    this.seen.observe(this);
    this.sized = new ResizeObserver(([row]) => this.setWide(row.contentRect.width >= 720));
    this.sized.observe(this);
    if (this._hass) { this.loadSpeakers(); this.update(); }
  }

  disconnectedCallback() {
    document.removeEventListener('visibilitychange', this.onVisibility);
    this.seen?.disconnect();
    this.sized?.disconnect();
    clearTimeout(this.timer);
    clearTimeout(this.toastTimer);
    this.onScreen = false;
    this.brandFor = this.brandRequest = null;
  }

  set hass(value) {
    const before = this._hass;
    this._hass = value;
    if (this.fallback) this.fallback.hass = value;
    if (!this.config) return;
    // Looking through every entity is dear in a big home: only when one of ours went away, and
    // otherwise at most once a minute for ones that came.
    if (!before || (before.states !== value.states && this.speakersChanged(value))) this.loadSpeakers();
    if (!before || before.themes?.darkMode !== value.themes?.darkMode) this.paint();
    if (!before) this.renderSide();
    const id = this.entityId();
    if (!before || before.states[id] !== value.states[id]
        || (this.speakers ?? []).some((row) => before.states[row.entity_id] !== value.states[row.entity_id])) this.update();
  }

  $(selector) { return this.shadowRoot.querySelector(selector); }

  speakersChanged(hass) {
    if (this.speakers?.some((row) => !hass.states[row.entity_id])) return true;
    if (Date.now() - (this.lookedAt ?? 0) < 60000) return false;
    this.lookedAt = Date.now();
    let count = 0;
    for (const id in hass.states) if (id.startsWith('media_player.') && hass.states[id].attributes?.trackferry_id) count += 1;
    return count !== this.speakers?.length;
  }

  // Speakers

  async loadSpeakers() {
    const asked = this.asked = {};
    let rows = [];
    try { rows = await this._hass.callWS({ type: 'trackferry/speakers' }); } catch { /* the integration is not there */ }
    if (asked !== this.asked) return;
    this.speakers = rows;
    this.lookedAt = Date.now();
    this.update();
    if (this.tab === 'say') this.renderSay();
    else if (this.tab === 'search') this.renderSearch(); // it said "update TrackFerry" before it knew
    else if (this.tab === 'library' && !this.pages.has(this.stack.at(-1)?.id ?? '')) this.renderLibrary();
  }

  shown() {
    const rows = this.speakers ?? [];
    const { entity, entities, linked_entity: linked } = this.config;
    if (entity) return rows.filter((row) => row.entity_id === entity);
    if (Array.isArray(entities) && entities.length) return entities.map((id) => rows.find((row) => row.entity_id === id)).filter(Boolean);
    if (linked) return rows.filter((row) => row.linked_entity === linked);
    return rows.filter((row) => row.mode !== 'off');
  }

  entityId() {
    const rows = this.shown();
    if (rows.some((row) => row.entity_id === this.selected)) return this.selected;
    const playing = rows.find((row) => this._hass?.states[row.entity_id]?.state === 'playing');
    return (playing ?? rows[0])?.entity_id;
  }

  speaker() { return this.speakers?.find((row) => row.entity_id === this.entityId()); }
  state() { return this._hass?.states[this.entityId()]; }

  can(name) {
    const state = this.state();
    return Boolean(state && !['unavailable', 'unknown'].includes(state.state) && (state.attributes.supported_features ?? 0) & FEATURE[name]);
  }

  // Building

  paint() {
    const card = this.$('.card');
    if (!card) return;
    const wanted = this.config.theme in THEMES ? this.config.theme : this._hass?.themes?.darkMode ? 'night' : 'mist';
    const theme = THEMES[wanted];
    for (const [key, value] of Object.entries(theme)) if (key !== 'dark') card.style.setProperty(`--${key}`, value);
    card.style.setProperty('--tint', theme.dark ? '.3' : '.26');
    card.style.setProperty('--shadow', theme.dark ? '.18' : '.06');
    card.dataset.theme = wanted;
    if (this.config.height) card.style.setProperty('--height', /^\d+$/.test(String(this.config.height)) ? `${this.config.height}px` : this.config.height);
  }

  async loadBrand(id) {
    const request = this.brandRequest = {};
    const card = this.$('.card');
    if (id !== this.brandFor) {
      card.classList.remove('atlas');
      card.style.removeProperty('--emblem');
      this.brandFor = id;
    }
    let brand;
    try { brand = await this._hass.callWS({ type: 'trackferry/brand', entity_id: id }); }
    catch { return; } // 旧集成继续显示默认锦鲤
    if (request !== this.brandRequest || id !== this.entityId()) return;
    const step = Object.hasOwn(BRAND_STEP, brand?.preset) ? BRAND_STEP[brand.preset] : 0;
    let url = FISH;
    if (step) url = new URL('./' + brand.preset + '-atlas.webp', import.meta.url).href;
    else if (brand?.preset === 'custom' && /^[A-Za-z0-9+/]+=*$/.test(brand.png ?? '')) url = 'data:image/png;base64,' + brand.png;
    card.classList.toggle('atlas', !!step);
    card.style.setProperty('--cycle', step * 4 + 'ms');
    card.style.setProperty('--emblem', 'url("' + url + '")');
  }

  build() {
    this.brandFor = this.brandRequest = null;
    const tabs = [['now', '此刻', 'now'], ['library', '曲库', 'library'], ['search', '搜索', 'search'], ['say', '传声', 'say']];
    this.shadowRoot.innerHTML = `<style>${STYLE}</style><div class="fallback" hidden></div>
<section class="card" data-tab="${this.tab}" aria-label="TrackFerry">
  <div class="water" aria-hidden="true"><i></i><i></i><i></i></div>
  <header class="top">
    <button class="pill" type="button" aria-haspopup="menu" aria-expanded="false">
      <span class="badge glass"><span class="emblem" aria-hidden="true"></span></span>
      <span class="who"><strong><span class="name"></span>${icon('chevron')}</strong><small></small></span>
    </button>
    <div class="tabs glass" role="tablist" aria-label="TrackFerry">
      <span class="lens" aria-hidden="true"></span>
      ${tabs.map(([key, label, glyph]) => `<button type="button" role="tab" data-tab="${key}" aria-selected="false" aria-label="${label}" title="${label}">${icon(glyph)}<span class="label">${label}</span></button>`).join('')}
    </div>
  </header>
  <div class="stage">
    <div class="deck">
      <div class="hero">
        <div class="cover"><span class="emblem mark" aria-hidden="true"></span><img class="art" alt=""></div>
        <div class="meta"><h3 class="title"></h3><p class="artist"></p><div class="chips"></div></div>
      </div>
      <div class="lyrics" aria-label="歌词"><ol></ol></div>
      <div class="empty" hidden><p></p><button class="cta" type="button" data-go="library">${icon('library')}去曲库挑一首</button></div>
      <p class="request" hidden></p>
      <div class="spacer"></div>
      <div class="seek"><span>0:00</span><div class="track" role="slider" aria-label="播放进度" tabindex="0"><div class="line"><i></i></div><span class="emblem fish" aria-hidden="true"></span></div><span>0:00</span></div>
      <div class="controls" role="group" aria-label="播放控制">
        <button class="side-btn mode" type="button" data-act="mode"></button>
        <button class="skip" type="button" data-act="previous" aria-label="上一首" title="上一首">${icon('prev')}</button>
        <button class="main" type="button" data-act="toggle"></button>
        <button class="skip" type="button" data-act="next" aria-label="下一首" title="下一首">${icon('next')}</button>
        <button class="side-btn" type="button" data-act="wake" aria-label="唤醒小爱" title="唤醒小爱">${icon('wake')}</button>
      </div>
      <div class="foot"><label class="vol"><button type="button" data-act="mute" aria-label="静音">${icon('volume')}</button><input type="range" min="0" max="100" step="1" aria-label="音量"><output></output></label></div>
    </div>
    <div class="side"></div>
  </div>
</section>`;
    this.paint();
    const card = this.$('.card');
    card.addEventListener('click', (event) => {
      const go = event.target.closest('[data-go]');
      if (go) this.go(go.dataset.go);
      if (!event.target.closest('.menu, .pill')) this.closeMenu();
    });
    this.$('.tabs').addEventListener('click', (event) => { const b = event.target.closest('[data-tab]'); if (b) this.go(b.dataset.tab); });
    this.$('.pill').addEventListener('click', () => this.toggleMenu());
    this.$('.controls').addEventListener('click', (event) => { const b = event.target.closest('[data-act]'); if (b) this.act(b.dataset.act); });
    this.$('[data-act=mute]').addEventListener('click', (event) => { event.preventDefault(); this.act('mute'); });
    const volume = this.$('.vol input');
    volume.addEventListener('input', () => { this.sliding = true; this.showVolume(Number(volume.value)); });
    volume.addEventListener('change', () => {
      this.sliding = false;
      this.service('media_player', 'volume_set', { volume_level: Number(volume.value) / 100 });
    });
    const art = this.$('.cover .art');
    art.addEventListener('load', () => { art.classList.add('on'); this.$('.cover').classList.add('has'); });
    art.addEventListener('error', () => { art.classList.remove('on'); this.$('.cover').classList.remove('has'); });
    this.bindSeek();
    this.showTab();
    this.update();
  }

  setWide(wide) {
    const card = this.$('.card');
    if (!card || card.classList.contains('wide') === wide) return;
    card.classList.toggle('wide', wide);
    this.showTab();
  }

  go(tab) {
    if (tab === this.tab && tab === 'library' && this.stack.length) { this.stack = []; this.renderSide(); return; }
    if (tab === this.tab) return;
    this.tab = tab;
    this.showTab();
  }

  showTab() {
    const card = this.$('.card');
    card.dataset.tab = this.tab;
    const order = ['now', 'library', 'search', 'say'];
    this.$('.lens').style.setProperty('--at', order.indexOf(this.tab));
    for (const b of this.$('.tabs').children) if (b.dataset.tab) b.setAttribute('aria-selected', String(b.dataset.tab === this.tab));
    // On a narrow card the lyrics live with what is on; on a wide one they take the right side.
    const lyrics = this.$('.lyrics');
    if (this.tab === 'now' && card.classList.contains('wide')) {
      this.$('.side').replaceChildren(h('div', { class: 'view' }, lyrics));
    } else if (lyrics.parentElement !== this.$('.deck')) {
      this.$('.hero').after(lyrics);
    }
    this.renderSide();
    this.line = -1;
    this.tick();
  }

  renderSide() {
    if (!this._hass) return;
    if (this.tab === 'library') this.renderLibrary();
    else if (this.tab === 'search') this.renderSearch();
    else if (this.tab === 'say') this.renderSay();
    else if (!this.$('.card').classList.contains('wide')) this.$('.side').replaceChildren();
  }

  // What is on

  update() {
    if (!this._hass || !this.config || !this.$('.card')) return;
    const id = this.entityId();
    const state = this.state();
    const missing = !state;
    const fallback = this.$('.fallback');
    this.$('.card').hidden = missing;
    fallback.hidden = !missing || !this.speakers;
    if (missing) {
      if (this.speakers && this.config.fallback_card) this.showFallback();
      else if (this.speakers) fallback.textContent = '还没有接入 TrackFerry 音箱。装好 TrackFerry 集成后，这里会出现音箱。';
      this.hidden = Boolean(this.speakers) && !this.config.fallback_card && Boolean(this.config.linked_entity);
      clearTimeout(this.timer);
      return;
    }
    this.hidden = false;
    if (id !== this.brandFor) this.loadBrand(id);
    if (id !== this.showing) {
      this.showing = id;
      this.sliding = false;
      if (this.tab === 'search') this.renderSearch();
      if (this.tab === 'say') this.renderSay();
      if (this.tab === 'library' && !this.pages.has(this.stack.at(-1)?.id ?? '')) this.renderLibrary();
    }
    const a = state.attributes;
    const card = this.$('.card');
    const available = !['unavailable', 'unknown'].includes(state.state);
    const playing = state.state === 'playing';
    const ours = available && a.source_kind === 'trackferry' && a.media_title;
    const going = ['playing', 'paused', 'buffering'].includes(state.state);
    card.classList.toggle('playing', playing);
    this.renderPill();

    // Title, cover and colours
    const title = this.$('.title');
    title.textContent = !available ? '音箱暂时连不上' : ours ? a.media_title
      : playing ? (a.source_kind === 'xiaoai' ? '小爱正在放歌' : '正在播放') : state.state === 'paused' ? '已暂停' : '没有在放歌';
    this.$('.artist').textContent = ours ? [a.media_artist, a.media_album_name].filter(Boolean).join(' · ')
      : available && playing && a.source_kind === 'xiaoai' ? '小爱自己放的歌没有歌名' : available ? this.speaker()?.name ?? '' : '';
    const chips = [];
    if (available && a.activity && ACTIVITY[a.activity]) chips.push(h('span', { class: 'chip live' }, ACTIVITY[a.activity]));
    if (ours && a.source) chips.push(h('span', { class: 'chip' }, SOURCES[a.source] ?? (a.source.startsWith('subsonic') ? '音乐服务器' : a.source)));
    if (ours && a.queue?.total > 1) chips.push(h('span', { class: 'chip' }, `${a.queue.name || a.media_playlist || '播放列表'} · ${a.queue.at}/${a.queue.total}`));
    if (available && a.stale) chips.push(h('span', { class: 'chip' }, '状态可能不是最新'));
    this.$('.chips').replaceChildren(...chips);

    const picture = ours && a.entity_picture ? this.url(a.entity_picture) : '';
    if (picture !== this.picture) {
      this.picture = picture;
      const art = this.$('.cover .art');
      art.classList.remove('on');
      this.$('.cover').classList.remove('has');
      if (picture) art.src = picture; else art.removeAttribute('src');
    }
    const colors = (ours ? a.cover_colors ?? [] : []).filter(colorOk);
    card.classList.toggle('tinted', colors.length > 0 && going);
    if (colors.length) ['--c1', '--c2', '--c3'].forEach((name, i) => card.style.setProperty(name, colors[i % colors.length]));
    if (colors.length) card.style.setProperty('--glow', `${colors[0]}b3`); else card.style.removeProperty('--glow');

    // Nothing on: say so, and point at the library
    const idle = available && !going && !ours;
    this.$('.empty').hidden = !idle && available;
    this.$('.empty p').textContent = !available ? '音箱离线，或 TrackFerry 连不上。恢复后这里会自己更新。'
      : '点一首歌，它会在这台音箱上响起来。';
    this.$('.empty .cta').hidden = !available || !this.can('browse');

    // Controls
    const toggle = this.$('[data-act=toggle]');
    toggle.innerHTML = icon(playing ? 'pause' : 'play');
    toggle.toggleAttribute('data-paused', !playing);
    toggle.setAttribute('aria-label', playing ? '暂停' : '播放');
    toggle.disabled = !this.can(playing ? 'pause' : 'play') || this.busy;
    for (const name of ['previous', 'next']) this.$(`[data-act=${name}]`).disabled = !this.can(name) || this.busy;
    const mode = this.mode();
    const modeButton = this.$('[data-act=mode]');
    const [, label, glyph] = MODES.find(([key]) => key === mode);
    modeButton.innerHTML = icon(glyph);
    modeButton.dataset.mode = mode;
    modeButton.setAttribute('aria-label', `播放方式：${label}，点一下换`);
    modeButton.title = label;
    modeButton.disabled = !available || state.state === 'off' || this.busy || !this.speaker()?.modes;
    const wake = this._hass.states[this.speaker()?.wake_entity_id];
    this.$('[data-act=wake]').disabled = !wake || wake.state === 'unavailable' || this.busy;

    const hasVolume = Number.isFinite(a.volume_level) && available;
    this.$('.vol').hidden = !hasVolume;
    this.$('.vol input').disabled = !this.can('volume');
    if (hasVolume && !this.sliding) {
      this.$('.vol input').value = Math.round(a.volume_level * 100);
      this.showVolume(Math.round(a.volume_level * 100));
    }

    const request = available && a.last_request?.text;
    const at = request && new Date(a.last_request.at);
    const said = this.$('.request');
    said.hidden = !request || idle;
    said.replaceChildren(...(request ? [Number.isFinite(at?.getTime()) ? `${at.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })} 有人说 ` : '有人说 ', h('q', {}, request)] : []));

    this.loadLyrics(id, ours && a.has_lyrics ? `${id}|${a.play_id}|${a.track_id}` : '');
    if (this.tab === 'library' && this.nowKey !== `${a.play_id}|${a.track_id}`) {
      this.nowKey = `${a.play_id}|${a.track_id}`;
      this.markPlaying();
    }
    this.tick();
  }

  mode() {
    const a = this.state()?.attributes ?? {};
    if (a.play_mode && MODES.some(([key]) => key === a.play_mode)) return a.play_mode;
    if (a.shuffle) return 'shuffle';
    return { one: 'one', off: 'order' }[a.repeat] ?? 'loop';
  }

  showVolume(value) {
    const input = this.$('.vol input');
    input.style.setProperty('--v', `${value}%`);
    this.$('.vol output').textContent = value;
    this.$('[data-act=mute]').innerHTML = icon(value ? 'volume' : 'mute', 20);
  }

  renderPill() {
    const rows = this.shown();
    const pill = this.$('.pill');
    const current = this.speaker();
    const state = this.state();
    pill.querySelector('.name').textContent = current?.name ?? '音箱';
    const playing = state?.state === 'playing';
    const doing = !state || ['unavailable', 'unknown'].includes(state.state) ? '连不上' : playing ? '正在播放'
      : state.state === 'paused' ? '已暂停' : '空闲';
    pill.querySelector('small').textContent = rows.length > 1 ? `${doing} · 共 ${rows.length} 台` : doing;
    pill.disabled = rows.length < 2;
    pill.querySelector('.who .i').style.display = rows.length < 2 ? 'none' : '';
    const badge = pill.querySelector('.badge');
    const bars = badge.querySelector('.eq');
    if (playing && !bars) badge.append(h('span', { class: 'eq', 'aria-hidden': 'true' }, h('b'), h('b'), h('b')));
    if (!playing && bars) bars.remove();
    pill.setAttribute('aria-label', `正在看 ${current?.name ?? '音箱'}${rows.length > 1 ? '，点一下换音箱' : ''}`);
    if (this.$('.menu')) this.renderMenu();
  }

  toggleMenu() {
    if (this.$('.menu')) this.closeMenu(); else this.renderMenu(true);
  }

  closeMenu() {
    this.$('.menu')?.remove();
    this.$('.pill').setAttribute('aria-expanded', 'false');
  }

  renderMenu(focus) {
    const state = (id) => this._hass.states[id];
    const words = (s) => !s || ['unavailable', 'unknown'].includes(s.state) ? '连不上'
      : s.state === 'playing' ? (s.attributes.media_title ? `正在放 ${s.attributes.media_title}` : '正在播放')
        : s.state === 'paused' ? '已暂停' : s.state === 'off' ? '没有接入' : '空闲';
    const menu = h('div', { class: 'menu', role: 'menu', 'aria-label': '换音箱' }, ...this.shown().map((row) => {
      const s = state(row.entity_id);
      const on = row.entity_id === this.entityId();
      return h('button', {
        type: 'button', role: 'menuitemradio', 'aria-checked': String(on),
        onclick: () => { this.selected = row.entity_id; this.closeMenu(); this.update(); },
      }, h('span', { html: s?.state === 'playing' ? '<span class="eq"><b></b><b></b><b></b></span>' : icon('speaker') }),
      h('div', {}, h('strong', {}, row.name ?? '音箱'), h('small', {}, words(s))), on ? h('span', { class: 'tick', html: icon('check', 18) }) : null);
    }));
    this.$('.menu')?.remove();
    this.$('.top').after(menu);
    this.$('.pill').setAttribute('aria-expanded', 'true');
    if (focus) menu.querySelector('[aria-checked=true]')?.focus();
  }

  // Lyrics and time

  async loadLyrics(id, key, refresh = false) {
    if (key !== this.lyricsKey) {
      this.lyricsKey = key;
      this.lyrics = null;
      this.renderLyrics();
    } else if (!refresh) return;
    if (!key) return;
    this.lyricsRefreshAt = Date.now() + 30000;
    try {
      const data = await this._hass.callWS({ type: 'trackferry/lyrics', entity_id: id });
      if (key !== this.lyricsKey) return;
      const lyrics = data?.lines?.some((line) => line.text.trim()) ? data : null;
      if (refresh && JSON.stringify(lyrics) === JSON.stringify(this.lyrics)) return;
      this.lyrics = lyrics;
      this.renderLyrics();
      this.tick();
    } catch { /* Keep the current lyrics if a refresh fails. */ }
  }

  renderLyrics() {
    const host = this.$('.lyrics');
    this.line = -1;
    host.hidden = !this.lyrics;
    host.classList.toggle('plain', Boolean(this.lyrics && !this.lyrics.synced));
    const list = host.querySelector('ol');
    list.style.transform = '';
    list.replaceChildren(...(this.lyrics?.lines ?? []).map((line) => h('li', {}, line.text || ' ')));
    const wide = this.$('.card').classList.contains('wide');
    if (wide && this.tab === 'now') {
      // Without lyrics, the right side still says what is on.
      const view = this.$('.side .view');
      view?.querySelector('.no-lyrics')?.remove();
      if (!this.lyrics && view) view.append(h('p', { class: 'note no-lyrics' }, this.state()?.state === 'playing' ? '这首歌没有歌词' : ''));
    }
  }

  position() {
    const state = this.state();
    const a = state?.attributes ?? {};
    if (this.dragAt != null) return this.dragAt;
    if (!Number.isFinite(a.media_position)) return null;
    const at = Date.parse(a.media_position_updated_at);
    const rate = state.state === 'playing' ? Number(a.playback_rate ?? 1) || 0 : 0;
    const gone = Number.isFinite(at) ? Math.max(0, (Date.now() - at) / 1000) * rate : 0;
    return Math.min(a.media_position + gone, Number.isFinite(a.media_duration) ? a.media_duration : Infinity);
  }

  // One timer, only while something moves and the card can be seen.
  tick() {
    clearTimeout(this.timer);
    const state = this.state();
    if (!state || !this.isConnected) return;
    const a = state.attributes;
    const position = ['unavailable', 'unknown'].includes(state.state) ? null : this.position();
    const duration = a.media_duration;
    const shown = position != null && Number.isFinite(duration) && duration > 0;
    const seek = this.$('.seek');
    seek.style.visibility = shown ? '' : 'hidden';
    if (shown) {
      seek.firstElementChild.textContent = clock(position);
      seek.lastElementChild.textContent = clock(duration);
      const part = Math.max(0, Math.min(1, position / duration));
      const track = this.$('.track');
      track.style.setProperty('--p', part.toFixed(4));
      track.setAttribute('aria-valuenow', String(Math.round(position)));
      track.setAttribute('aria-valuemax', String(Math.round(duration)));
      track.setAttribute('aria-valuetext', `${clock(position)} / ${clock(duration)}`);
      track.classList.toggle('locked', !this.can('seek'));
    }
    const lines = this.lyrics?.synced ? this.lyrics.lines : [];
    const lyricTime = position * 1000 + (this.lyrics?.offset_ms ?? 0);
    let line = -1;
    if (position != null) while (line + 1 < lines.length && lines[line + 1].t <= lyricTime + 120) line += 1;
    if (lines.length && line !== this.line) {
      const items = [...this.$('.lyrics ol').children];
      this.line = line;
      items.forEach((item, i) => {
        const gap = Math.abs(i - Math.max(line, 0));
        if (i === line) item.setAttribute('aria-current', 'true'); else item.removeAttribute('aria-current');
        item.classList.toggle('near', gap === 1);
        item.classList.toggle('far', gap > 2);
      });
      const target = items[Math.max(line, 0)];
      const host = this.$('.lyrics');
      const list = this.$('.lyrics ol');
      if (target && host.clientHeight) {
        // The line being sung rests a little above the middle, the first one included.
        const rest = Math.round(host.clientHeight * 0.42);
        list.style.padding = `${rest - 20}px 4px ${host.clientHeight - rest}px`;
        const top = target.offsetTop + target.offsetHeight / 2 - rest;
        list.style.transform = `translateY(${-top}px)`;
      }
    }
    const rate = Number(a.playback_rate ?? 1) || 0;
    if (state.state !== 'playing' || !rate || position == null || document.hidden || this.onScreen === false) return;
    // Changing the offset or picking another version does not change play_id.
    if (this.lyrics && this.lyricsKey && Date.now() >= this.lyricsRefreshAt) this.loadLyrics(this.entityId(), this.lyricsKey, true);
    const next = lines[line + 1] ? (lines[line + 1].t - lyricTime) / rate : 1000;
    this.timer = setTimeout(() => this.tick(), Math.max(60, Math.min(1000, next)));
  }

  bindSeek() {
    const track = this.$('.track');
    const at = (event) => {
      const box = track.getBoundingClientRect();
      const duration = this.state()?.attributes.media_duration;
      return Math.max(0, Math.min(1, (event.clientX - box.left) / box.width)) * duration;
    };
    track.addEventListener('pointerdown', (event) => {
      if (!this.can('seek') || !(this.state()?.attributes.media_duration > 0)) return;
      track.setPointerCapture(event.pointerId);
      track.classList.add('drag');
      this.dragAt = at(event);
      this.tick();
    });
    track.addEventListener('pointermove', (event) => {
      if (this.dragAt == null) return;
      this.dragAt = at(event);
      this.tick();
    });
    const end = (event) => {
      if (this.dragAt == null) return;
      const to = at(event);
      this.dragAt = null;
      track.classList.remove('drag');
      this.service('media_player', 'media_seek', { seek_position: Math.round(to) });
      this.tick();
    };
    track.addEventListener('pointerup', end);
    track.addEventListener('pointercancel', () => { this.dragAt = null; track.classList.remove('drag'); this.tick(); });
    track.addEventListener('keydown', (event) => {
      const step = { ArrowLeft: -10, ArrowRight: 10 }[event.key];
      const now = this.position();
      if (!step || now == null || !this.can('seek')) return;
      event.preventDefault();
      this.service('media_player', 'media_seek', { seek_position: Math.max(0, Math.round(now + step)) });
    });
  }

  // Doing

  act(name) {
    const state = this.state();
    if (!state) return;
    if (name === 'toggle') this.service('media_player', state.state === 'playing' ? 'media_pause' : 'media_play');
    else if (name === 'previous') this.service('media_player', 'media_previous_track');
    else if (name === 'next') this.service('media_player', 'media_next_track');
    else if (name === 'wake') this.run(() => this._hass.callService('button', 'press', { entity_id: this.speaker()?.wake_entity_id }), '小爱在听了');
    else if (name === 'mode') {
      const at = MODES.findIndex(([key]) => key === this.mode());
      const [mode, label] = MODES[(at + 1) % MODES.length];
      this.run(() => this._hass.callWS({ type: 'trackferry/set_play_mode', entity_id: this.entityId(), mode }), label);
    } else if (name === 'mute') {
      const level = state.attributes.volume_level;
      if (level > 0) { this.loud = level; this.service('media_player', 'volume_set', { volume_level: 0 }); }
      else this.service('media_player', 'volume_set', { volume_level: this.loud ?? 0.3 });
    }
  }

  service(domain, name, data = {}, done) {
    const id = this.entityId();
    if (!id) return undefined;
    return this.run(() => this._hass.callService(domain, name, { entity_id: id, ...data }), done);
  }

  /** Does one thing at a time; true when it was done, false when it failed or another was going. */
  async run(action, done) {
    if (this.busy) return false;
    this.busy = true;
    this.update();
    if (this.tab === 'say') this.renderSay();
    try {
      await action();
      if (done) this.toast(done);
      return true;
    } catch (error) {
      this.toast(error?.message || '没有办成，再试一次', true);
      return false;
    } finally {
      this.busy = false;
      this.update();
      if (this.tab === 'say') this.renderSay();
    }
  }

  toast(text, bad) {
    clearTimeout(this.toastTimer);
    this.$('.toast')?.remove();
    const node = h('div', { class: `toast${bad ? ' bad' : ''}`, role: bad ? 'alert' : 'status' }, text);
    this.$('.card').append(node);
    this.toastTimer = setTimeout(() => node.remove(), bad ? 4200 : 2200);
  }

  url(path) { return this._hass?.hassUrl ? this._hass.hassUrl(path) : path; }

  async play(item, enqueue) {
    const what = { media_content_id: item.media_content_id, media_content_type: item.media_content_type };
    if (enqueue) what.enqueue = enqueue;
    const [name] = this.split(item);
    const ok = await this.service('media_player', 'play_media', what,
      enqueue === 'next' ? `《${name}》排在下一首` : enqueue === 'add' ? `《${name}》加到了最后` : null);
    // A song that did not start keeps the list where it was, with what went wrong on it.
    if (ok && !enqueue && !this.$('.card').classList.contains('wide')) setTimeout(() => this.go('now'), 280);
  }

  // Library

  async open(id, type, title) {
    const key = id ?? '';
    if (!this.pages.has(key)) {
      // Browsing asks a speaker: none is known yet, so wait for them (loadSpeakers draws again).
      if (!this.entityId()) { this.renderLibrary(true); return; }
      const asked = this.opening = key;
      this.broken.delete(key);
      this.renderLibrary(true);
      try {
        const page = await this._hass.callWS({
          type: 'media_player/browse_media', entity_id: this.entityId(),
          ...(id ? { media_content_id: id, media_content_type: type } : {}),
        });
        this.pages.set(key, { ...page, thumbnail: page.thumbnail || this.thumbs.get(key) || null });
      } catch (error) {
        if (asked === this.opening) {
          this.toast(error?.message || '打不开这一项', true);
          if (id && this.stack.at(-1)?.id === id) this.stack.pop();
          else this.broken.set(key, error?.message || '打不开曲库'); // asked again only by a press
        }
      }
      if (asked !== this.opening) return;
    }
    this.renderLibrary();
  }

  renderLibrary(loading) {
    if (this.tab !== 'library') return;
    const top = this.stack.at(-1);
    const key = top?.id ?? '';
    const page = this.pages.get(key);
    const broken = !page && !loading && this.broken.get(key);
    if (!page && !loading && !broken) { this.open(top?.id, top?.type, top?.title); return; }
    // A list with a picture gets a header of its own, like an album sleeve.
    const sleeve = page && this.stack.length && page.thumbnail && page.media_class !== 'directory';
    const count = page?.children?.length ? `${page.children.length + (page.not_shown || 0)} 首` : '';
    const [name, who] = this.split({ title: top?.title ?? '曲库' });
    const head = h('div', { class: `pane-head${this.stack.length ? '' : ' root'}` },
      this.stack.length ? h('button', { class: 'back', type: 'button', 'aria-label': '返回', html: icon('back'), onclick: () => { this.stack.pop(); this.renderLibrary(); } }) : null,
      h('div', { class: 'pane-title' }, sleeve ? null : h('h2', {}, top?.title ?? '曲库'), page && this.stack.length && !sleeve && page.children?.length ? h('p', {}, `${page.children.length + (page.not_shown || 0)} 项`) : null),
      page?.can_play && this.stack.length && !sleeve ? h('button', { class: 'play-all', type: 'button', html: `${icon('play')}播放`, onclick: () => this.play(page) }) : null);
    const body = h('div', { class: 'scroll' });
    if (broken) {
      body.append(h('p', { class: 'note' }, broken),
        h('button', { class: 'play-all', type: 'button', onclick: () => this.open(top?.id, top?.type, top?.title) }, '再试一次'));
    } else if (!page) body.append(...Array.from({ length: 5 }, () => h('div', { class: 'shimmer' })));
    else {
      if (sleeve) {
        body.append(h('div', { class: `detail ${page.media_class}` }, this.artOf(page, page.media_class === 'artist' ? 'person' : 'disc'),
          h('div', {}, h('h2', {}, name), h('p', {}, [who, count].filter(Boolean).join(' · ')),
            page.can_play ? h('button', { class: 'play-all', type: 'button', html: `${icon('play')}播放`, onclick: () => this.play(page) }) : null)));
      }
      body.append(...this.items(page, !this.stack.length));
    }
    this.$('.side').replaceChildren(h('div', { class: 'view' }, head, body));
    this.markPlaying();
  }

  items(page, root) {
    let children = page.children ?? [];
    if (root) {
      const ours = children.filter((c) => c.media_content_id.startsWith(OURS));
      const theirs = children.filter((c) => !c.media_content_id.startsWith(OURS));
      const cats = ours.map((c, i) => this.category(c, ROOT_ICONS[c.title] ?? 'folder', i === 0 ? 'lead' : ''));
      if (theirs.length) {
        const folder = { title: 'Home Assistant 媒体', media_content_id: '', media_content_type: '', can_expand: true, children: theirs };
        cats.push(h('button', { class: 'cat quiet', type: 'button', onclick: () => { this.pages.set('ha-media', { ...folder }); this.stack.push({ id: 'ha-media', title: folder.title }); this.renderLibrary(); } },
          h('span', { class: 'dot', html: icon('home') }), h('strong', {}, 'Home Assistant', h('small', {}, '本机的媒体和语音'))));
      }
      return [h('div', { class: 'cats' }, cats)];
    }
    const out = [];
    const tracks = children.filter((c) => !c.can_expand);
    const folders = children.filter((c) => c.can_expand);
    if (folders.length) out.push(h('div', { class: 'tiles' }, folders.map((c) => this.tile(c))));
    if (tracks.length) out.push(h('div', { class: 'rows' }, tracks.map((c) => this.row(c))));
    if (!children.length) out.push(h('p', { class: 'note' }, '这里还是空的'));
    if (page.not_shown) out.push(h('p', { class: 'note' }, `还有 ${page.not_shown} 项，到 TrackFerry 里看全部`));
    return out;
  }

  enter(item) {
    if (item.media_content_id === '' && item.children) return;
    this.stack.push({ id: item.media_content_id, type: item.media_content_type, title: item.title });
    if (item.thumbnail && !this.pages.has(item.media_content_id)) this.thumbs.set(item.media_content_id, item.thumbnail);
    if (this.tab !== 'library') { this.tab = 'library'; this.showTab(); } else this.renderLibrary();
  }

  category(item, glyph, kind) {
    const playOnly = !item.can_expand;
    const hint = kind === 'lead' ? '点开挑歌，或整份播放' : playOnly ? '点一下就放' : '';
    return h('button', { class: `cat glass ${kind}`, type: 'button', 'aria-label': playOnly ? `播放${item.title}` : item.title, onclick: () => (playOnly ? this.play(item) : this.enter(item)) },
      h('span', { class: 'dot', html: icon(glyph) }), h('strong', {}, item.title, hint ? h('small', {}, hint) : null),
      playOnly ? h('span', { class: 'go', html: icon('play') }) : null);
  }

  artOf(item, glyph) {
    const box = h('div', { class: 'art', html: icon(glyph) });
    if (item.thumbnail) {
      const img = h('img', { alt: '', loading: 'lazy', decoding: 'async', src: this.url(item.thumbnail) });
      img.addEventListener('error', () => img.remove());
      box.append(img);
    }
    return box;
  }

  split(item) {
    // The service writes "title - who" on one line; show who on the second.
    const at = item.title.lastIndexOf(' - ');
    return at > 0 ? [item.title.slice(0, at), item.title.slice(at + 3)] : [item.title, ''];
  }

  tile(item) {
    const artist = item.media_class === 'artist';
    const [title, who] = this.split(item);
    return h('button', { class: `tile${artist ? ' round-art' : ''}`, type: 'button', onclick: () => this.enter(item) },
      this.artOf(item, artist ? 'person' : item.media_class === 'album' ? 'disc' : 'list'),
      h('strong', {}, title), who ? h('small', {}, who) : null);
  }

  row(item) {
    const [title, who] = this.split(item);
    const actions = h('div', { class: 'acts' });
    if (item.can_play && item.media_content_id.startsWith(OURS) && this.can('enqueue')) {
      actions.append(h('button', { type: 'button', title: '下一首播放', 'aria-label': `下一首播放 ${title}`, html: icon('next_up'), onclick: (e) => { e.stopPropagation(); this.play(item, 'next'); } }));
      // Only a song of the library goes to the end of the list: TrackFerry turns an online one away.
      if (/[?&]track=\d+/.test(item.media_content_id)) {
        actions.append(h('button', { type: 'button', title: '加到最后', 'aria-label': `加到最后 ${title}`, html: icon('add_end'), onclick: (e) => { e.stopPropagation(); this.play(item, 'add'); } }));
      }
    }
    return h('button', {
      class: 'row', type: 'button', 'data-id': item.media_content_id, disabled: !item.can_play && !item.can_expand,
      onclick: () => (item.can_expand ? this.enter(item) : this.play(item)),
    }, this.artOf(item, 'disc'), h('div', {}, h('strong', {}, title), who ? h('small', {}, who) : null), actions);
  }

  markPlaying() {
    const track = this.state()?.attributes.track_id;
    for (const row of this.shadowRoot.querySelectorAll('.row[data-id]')) {
      const m = /[?&]track=(\d+)/.exec(row.dataset.id);
      row.classList.toggle('on', Boolean(track && m && Number(m[1]) === track));
    }
  }

  // Search

  renderSearch() {
    if (this.tab !== 'search') return;
    const input = h('input', { type: 'search', placeholder: '歌名、歌手、专辑', 'aria-label': '搜索曲库和在线音源', enterkeyhint: 'search', value: this.words ?? '' });
    const clear = h('button', { type: 'button', 'aria-label': '清空', html: icon('close', 18), hidden: !this.words, onclick: () => { input.value = ''; this.words = ''; this.found = null; this.foundFor = ''; this.searching = false; this.asking = null; this.renderSearch(); this.$('.searchbox input').focus(); } });
    input.addEventListener('input', () => {
      this.words = input.value;
      clear.hidden = !input.value;
      clearTimeout(this.searchTimer);
      this.asking = null; // what comes back for older words is dropped
      if (!input.value.trim()) {
        const shown = this.found || this.searching;
        this.found = null; this.foundFor = ''; this.searching = false;
        if (shown) { this.wantFocus = true; this.renderSearch(); }
        return;
      }
      this.searchTimer = setTimeout(() => this.search(), 600);
    });
    input.addEventListener('keydown', (event) => { if (event.key === 'Enter') { clearTimeout(this.searchTimer); this.search(); } });
    const box = h('label', { class: 'searchbox glass' }, h('span', { html: icon('search') }), input, clear);
    const body = h('div', { class: 'scroll' });
    if (this.searching) body.append(...Array.from({ length: 4 }, () => h('div', { class: 'shimmer' })));
    else if (this.found && !this.found.length) body.append(h('p', { class: 'note' }, `没有找到“${this.foundFor}”`));
    else if (this.found) {
      const songs = this.found.filter((c) => !c.can_expand);
      const groups = [['artist', '歌手'], ['album', '专辑'], ['playlist', '歌单']];
      if (songs.length) body.append(h('p', { class: 'section' }, '歌曲'), h('div', { class: 'rows' }, songs.map((c) => this.row(c))));
      for (const [cls, label] of groups) {
        const list = this.found.filter((c) => c.can_expand && c.media_class === cls);
        if (list.length) body.append(h('p', { class: 'section' }, label), h('div', { class: 'strip' }, list.map((c) => this.tile(c))));
      }
    } else body.append(h('p', { class: 'note' }, !this.state() ? '正在找音箱' : this.can('search') ? '曲库和在线音源一起搜' : '这台音箱还不能搜索，请更新 TrackFerry'));
    this.$('.side').replaceChildren(h('div', { class: 'view' }, h('div', { class: 'pane-head root' }, h('div', { class: 'pane-title' }, h('h2', {}, '搜索'))), box, body));
    this.markPlaying();
    if (this.wantFocus) { input.focus(); this.wantFocus = false; }
  }

  async search() {
    const words = (this.words ?? '').trim();
    if (!words || (words === this.foundFor && !this.searching) || !this.can('search')) return;
    const asked = this.asking = {};
    this.foundFor = words;
    this.searching = true;
    this.wantFocus = this.shadowRoot.activeElement?.tagName === 'INPUT';
    this.renderSearch();
    try {
      const answer = await this._hass.callWS({
        type: 'call_service', domain: 'media_player', service: 'search_media',
        service_data: { search_query: words }, target: { entity_id: this.entityId() }, return_response: true,
      });
      if (asked !== this.asking) return;
      this.found = answer?.response?.[this.entityId()]?.result ?? [];
    } catch (error) {
      if (asked !== this.asking) return;
      this.found = null;
      this.foundFor = '';
      this.toast(error?.message || '搜索失败', true);
    }
    this.searching = false;
    this.wantFocus = true;
    this.renderSearch();
  }

  // Voice

  renderSay() {
    if (this.tab !== 'say') return;
    const who = this.speaker();
    const sayer = who?.say_entity_id && this._hass.states[who.say_entity_id];
    const ready = sayer && sayer.state !== 'unavailable';
    const area = h('textarea', { rows: '3', maxlength: '300', placeholder: '想让它说什么？', 'aria-label': '要念的话', disabled: !ready });
    area.value = this.draft ?? '';
    const count = h('span', { class: 'count' }, `${area.value.length}/300`);
    const send = h('button', { class: 'send', type: 'button', html: `${icon('send')}${this.busy ? '正在念' : '念出来'}`, disabled: !ready || this.busy || !area.value.trim() });
    area.addEventListener('input', () => { this.draft = area.value; count.textContent = `${area.value.length}/300`; send.disabled = !ready || this.busy || !area.value.trim(); });
    area.addEventListener('keydown', (event) => { if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) send.click(); });
    send.addEventListener('click', async () => {
      const text = area.value.trim();
      if (!text) return;
      const done = await this.run(() => this._hass.callService('notify', 'send_message', { entity_id: who.say_entity_id, message: text }));
      if (!done) return; // the words stay, to send again
      this.lastSaid = { text, to: who.name };
      if ((this.draft ?? '').trim() === text) this.draft = '';
      this.renderSay();
    });
    const phrases = h('div', { class: 'phrases' }, PHRASES.map((p) => h('button', { type: 'button', disabled: !ready, onclick: () => { this.draft = p; this.renderSay(); this.$('.say textarea')?.focus(); } }, p)));
    const view = h('div', { class: 'view' },
      h('div', { class: 'pane-head root' }, h('div', { class: 'pane-title' }, h('h2', {}, '传声'), h('p', {}, `用 ${who?.name ?? '音箱'} 自己的声音说`))),
      h('div', { class: 'say' },
        h('p', { class: 'say-intro' }, ready ? '正在放的歌会先停一下，说完接着放。' : '这台音箱还不能传声，请更新 TrackFerry 和集成。'),
        h('div', { class: 'say-box glass' }, area, count, send), phrases,
        this.lastSaid ? h('p', { class: 'said', html: `${icon('check')}<span></span>` }) : null));
    this.$('.side').replaceChildren(view);
    if (this.lastSaid) view.querySelector('.said span').textContent = `${this.lastSaid.to} 说了：${this.lastSaid.text}`;
  }

  async showFallback() {
    if (this.fallback || this.fallbackLoading) return;
    this.fallbackLoading = true;
    try {
      const helpers = await window.loadCardHelpers();
      this.fallback = helpers.createCardElement(this.config.fallback_card);
      this.fallback.hass = this._hass;
      this.$('.fallback').replaceChildren(this.fallback);
      this.$('.fallback').hidden = false;
    } finally { this.fallbackLoading = false; }
  }
}

if (!customElements.get('trackferry-card')) {
  customElements.define('trackferry-card', TrackFerryCard);
  window.customCards = window.customCards || [];
  window.customCards.push({
    type: 'trackferry-card', name: 'TrackFerry', preview: true,
    description: '小爱音箱正在放的歌、歌词，翻曲库、搜索、点歌，让音箱说话。',
    documentationURL: 'https://github.com/madrays/trackferry/blob/main/docs/homeassistant.md',
  });
  console.info(`%c TrackFerry %c 卡片 ${VERSION} `, 'color:#241503;background:#f4c95d;border-radius:3px 0 0 3px;padding:1px 4px', 'color:#f6f3ec;background:#17323a;border-radius:0 3px 3px 0;padding:1px 4px');
}
