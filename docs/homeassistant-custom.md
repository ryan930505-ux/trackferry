# 在 Home Assistant 里自由发挥

[文档首页](README.md) · [上一篇 · 智能家居](homeassistant.md) · [下一篇 · 排查](troubleshooting.md)

装好 [TrackFerry 集成](homeassistant.md) 以后，音箱就是 Home Assistant 里普通的实体：卡片、自动化、脚本、模板和自己写的前端都能用。本文把能用的东西列全，示例里的实体 ID 换成你自己的。

在“开发者工具 → 状态”里搜 `trackferry_id`，就能看到每台音箱的媒体播放器和它现在的全部属性。

## 目录

- [TrackFerry 卡片](#trackferry-卡片)
- [实体](#实体)
- [媒体播放器的属性](#媒体播放器的属性)
- [动作（服务）](#动作服务)
- [自动化示例](#自动化示例)
- [模板示例](#模板示例)
- [WebSocket 命令](#websocket-命令)
- [自己写卡片](#自己写卡片)
- [常见问题](#常见问题)

## TrackFerry 卡片

集成会把卡片自动加到所有仪表盘，不用手动添加资源。编辑仪表盘 → 添加卡片 → 搜 “TrackFerry”，或者在 YAML 里写：

```yaml
type: custom:trackferry-card
```

一张卡片管所有音箱，右上角切换。手机宽度是上下排列，底部四个标签：此刻、曲库、搜索、传声。卡片宽于 720 像素时变成左右两栏，左边一直是正在播放，右边放歌词、曲库、搜索或传声。

| 配置项 | 说明 | 默认 |
| --- | --- | --- |
| `entity` | 只显示这一台音箱（TrackFerry 的媒体播放器） | 全部接入的音箱 |
| `entities` | 只显示这几台，按写的顺序 | 全部接入的音箱 |
| `linked_entity` | 只显示对应这个实体的音箱，比如小米集成的 `media_player.xiaomi_xxx`。放在原音箱的详情或房间页里很方便 | 无 |
| `fallback_card` | 找不到 TrackFerry 音箱时改显示的卡片，写法同普通卡片 | 无 |
| `tab` | 一打开显示哪一页：`now`、`library`、`search`、`say` | `now` |
| `theme` | `night` 夜渡深青、`obsidian` 玄墨纯黑、`mist` 晨雾青、`paper` 暖宣纸 | 跟随 Home Assistant 的深浅色 |
| `height` | 卡片高度，数字是像素，也可以写 CSS 长度 | 窄屏 640，宽屏 540 |

```yaml
# 客厅页：只看客厅那台，没装集成时退回原来的媒体卡
type: custom:trackferry-card
linked_entity: media_player.xiaomi_lx06_living_room
fallback_card:
  type: media-control
  entity: media_player.xiaomi_lx06_living_room
```

```yaml
# 平板墙上：宽屏，默认打开曲库，固定纸色
type: custom:trackferry-card
tab: library
theme: paper
height: 600
```

卡片做的事都通过下面列出的公开接口完成，令牌不会进浏览器，也能按 Home Assistant 用户权限限制。

## 实体

每台音箱三个实体：

| 实体 | 作用 |
| --- | --- |
| `media_player.*` | 播放状态、歌曲、封面、进度；控制、点歌、浏览、搜索、播报 |
| `notify.*` | 用音箱自己的声音念一句话 |
| `button.*` | 唤醒小爱，等你说话 |

不想要某台音箱，在集成的“配置”里取消勾选，它的三个实体会一起删掉。

## 媒体播放器的属性

Home Assistant 标准属性照常有：`media_title`、`media_artist`、`media_album_name`、`media_duration`、`media_position`、`media_position_updated_at`、`volume_level`、`is_volume_muted`、`shuffle`、`repeat`、`media_playlist`、`entity_picture`、`supported_features`。下面是 TrackFerry 另外给的：

| 属性 | 说明 |
| --- | --- |
| `trackferry_id` | 音箱在 TrackFerry 里的编号，不会变 |
| `source_kind` | `trackferry` 我们放的；`xiaoai` 小爱自己放的；`unknown` 分不出；没在放为 null |
| `activity` | `starting` 正在起播；`talking` 有人在和小爱说话；`resuming` 正在续播；其余为 null |
| `play_id` | 一次播放的编号，同一首歌重放也会变。用它判断“换歌了没有” |
| `track_id` | 曲库里的歌的编号；在线歌和小爱自己放的为 null |
| `playback_rate` | 播放速度，暂停时为 0 |
| `play_mode` | `loop` 顺序循环、`shuffle` 随机、`one` 单曲循环、`order` 放完就停 |
| `queue` | 正在放的列表 `{"name", "at", "total"}`，没有列表为 null |
| `cover_colors` | 封面主色，最多 3 个 `#rrggbb`，可能稍后才有 |
| `has_lyrics` | 这首歌有没有歌词 |
| `last_request` | 最近一句点歌口令 `{"text", "at"}` |
| `stale` | 超过 30 秒没读到音箱状态 |
| `linked_entity` | 对应的已有音箱实体 |

这些属性都不写进历史记录，历史里只留播放状态。自动化照样能用它们触发。

## 动作（服务）

### 播放和控制

都是标准的 `media_player.*` 动作：`media_play`、`media_pause`、`media_stop`、`media_next_track`、`media_previous_track`、`media_seek`、`volume_set`、`volume_up`、`volume_down`、`volume_mute`、`shuffle_set`、`repeat_set`。

播放方式和 Home Assistant 的随机、循环这样对应：

| TrackFerry | `shuffle` | `repeat` |
| --- | --- | --- |
| 顺序循环 `loop` | false | `all` |
| 随机播放 `shuffle` | true | `all` |
| 单曲循环 `one` | false | `one` |
| 放完就停 `order` | false | `off` |

静音是把音量设成 0，取消静音恢复到之前的音量。

### 点歌：`media_player.play_media`

| `media_content_id` 写什么 | 效果 |
| --- | --- |
| 歌名或一句话，如 `晴天`、`播放周杰伦的歌` | 和对小爱说一样，找到就放 |
| 名字，配合 `media_content_type: playlist`、`album`、`artist` | 放这个歌单、专辑或歌手 |
| `trackferry:…` | 曲库里的某一项，来自浏览或搜索，原样照抄 |
| `http://…`、`https://…` | 播这个音频网址，从头播到尾 |
| `media-source://…` | Home Assistant 的媒体，比如本机文件、文字转语音 |

```yaml
action: media_player.play_media
target:
  entity_id: media_player.ke_ting_xiao_ai
data:
  media_content_type: playlist
  media_content_id: 晨间
```

排队：加 `enqueue: next` 排到下一首，`enqueue: add` 排到最后。网址不能排队；写名字时排的是搜索到的第一首歌。

```yaml
action: media_player.play_media
target:
  entity_id: media_player.ke_ting_xiao_ai
data:
  media_content_type: music
  media_content_id: 晴天
  enqueue: next
```

曲库里某一项的 `trackferry:` 编号，在“开发者工具 → 动作”里调用 `media_player.browse_media` 或 `media_player.search_media`（勾选“返回响应”）就能看到。

### 播报：`play_media` 加 `announce: true`

正在放的歌先停下，播完接着放。Home Assistant 自己的地址（文字转语音、媒体源）由它取来再交给 TrackFerry，别的网址由 TrackFerry 去取，家里的地址要先加进“推送音频 → 允许的内网地址”；最大 8 MB、3 分钟；MP3 和 WAV 可以直接播，其他格式要用带 ffmpeg 的 TrackFerry 镜像。曲库里的歌不能当播报。`extra.volume` 是只对这一次有效的音量。

```yaml
action: media_player.play_media
target:
  entity_id: media_player.ke_ting_xiao_ai
data:
  media_content_type: music
  media_content_id: media-source://media_source/local/doorbell.mp3
  announce: true
  extra:
    volume: 45
```

`media_content_id` 写文字时会直接念出来，效果和下面的通知一样。

“文字转语音”的 `tts.speak` 也能直接用 TrackFerry 的媒体播放器当目标，会自动走播报。

### 念一句话：`notify.send_message`

用小爱自己的声音念，最多 300 字。写了 `title` 会先念标题。

```yaml
action: notify.send_message
target:
  entity_id: notify.ke_ting_xiao_ai_say
data:
  message: 快递到了，在门口
```

### 唤醒小爱：`button.press`

```yaml
action: button.press
target:
  entity_id: button.ke_ting_xiao_ai_wake
```

只有支持的型号能用，不支持时按钮不可用。

## 自动化示例

门铃响了就在所有音箱上播报：

```yaml
alias: 门铃播报
triggers:
  - trigger: state
    entity_id: event.doorbell
actions:
  - action: media_player.play_media
    target:
      entity_id:
        - media_player.ke_ting_xiao_ai
        - media_player.shu_fang_xiao_ai
    data:
      media_content_type: music
      media_content_id: media-source://media_source/local/doorbell.mp3
      announce: true
```

工作日早上放歌单，音量小一点：

```yaml
alias: 起床歌单
triggers:
  - trigger: time
    at: "07:20:00"
conditions:
  - condition: time
    weekday: [mon, tue, wed, thu, fri]
actions:
  - action: media_player.volume_set
    target:
      entity_id: media_player.zhu_wo_yin_xiang
    data:
      volume_level: 0.25
  - action: media_player.play_media
    target:
      entity_id: media_player.zhu_wo_yin_xiang
    data:
      media_content_type: playlist
      media_content_id: 晨间
```

放歌时把灯调成封面的颜色：

```yaml
alias: 灯跟着封面变色
triggers:
  - trigger: state
    entity_id: media_player.ke_ting_xiao_ai
    attribute: play_id
conditions:
  - condition: template
    value_template: "{{ state_attr('media_player.ke_ting_xiao_ai', 'cover_colors') | default([], true) | count > 0 }}"
actions:
  - action: light.turn_on
    target:
      entity_id: light.ke_ting_deng_dai
    data:
      rgb_color: >
        {% set c = state_attr('media_player.ke_ting_xiao_ai', 'cover_colors')[0] %}
        {{ [c[1:3] | int(base=16), c[3:5] | int(base=16), c[5:7] | int(base=16)] }}
```

主色可能比换歌晚一两秒才到。想每次都等到，可以改成监听 `cover_colors` 属性变化。

有人对小爱说了某句话就做点别的：

```yaml
alias: 说晚安就关灯
triggers:
  - trigger: state
    entity_id: media_player.zhu_wo_yin_xiang
    attribute: last_request
conditions:
  - condition: template
    value_template: "{{ '晚安' in (trigger.to_state.attributes.last_request.text | default('')) }}"
actions:
  - action: light.turn_off
    target:
      area_id: zhu_wo
```

## 模板示例

```jinja
{# 正在放什么 #}
{% set p = 'media_player.ke_ting_xiao_ai' %}
{{ state_attr(p, 'media_title') }} - {{ state_attr(p, 'media_artist') }}

{# 是不是 TrackFerry 在放（不是小爱自己放的） #}
{{ is_state('media_player.ke_ting_xiao_ai', 'playing') and state_attr('media_player.ke_ting_xiao_ai', 'source_kind') == 'trackferry' }}

{# 家里哪些音箱在放歌 #}
{{ states.media_player | selectattr('attributes.trackferry_id', 'defined') | selectattr('state', 'eq', 'playing') | map(attribute='name') | join('、') }}
```

## WebSocket 命令

给前端和自己写的卡片用，令牌留在 Home Assistant 里。都按 Home Assistant 的用户权限检查：读需要能看这个实体，改播放方式需要能控制它。

| 命令 | 参数 | 返回 |
| --- | --- | --- |
| `trackferry/speakers` | 无 | 每台音箱：`entity_id`、`wake_entity_id`、`say_entity_id`、`name`、`mode`（`takeover`、`observe`、`off`）、`linked_entity` |
| `trackferry/lyrics` | `entity_id` | 正在放的歌的歌词 `{"track_id", "play_id", "synced", "offset_ms", "lines": [{"t", "text"}]}`，`t` 是毫秒，不同步时为 null。`offset_ms` 是用户校准的毫秒数，正数提前，负数延后，旧服务端缺字段时为 0 |
| `trackferry/set_play_mode` | `entity_id`、`mode` | 改播放方式，`mode` 见上表 |

Home Assistant 自带的也能用：`media_player/browse_media`（翻曲库，带 `media_content_id` 和 `media_content_type` 往里翻）和 `call_service` 调 `media_player.search_media`（`return_response: true`）。

## 自己写卡片

最小的例子：列出音箱，显示正在放的歌，点一下暂停或继续。

```js
class MyMusic extends HTMLElement {
  setConfig() {}
  set hass(hass) {
    this._hass = hass;
    if (!this.speakers) {
      this.speakers = [];
      hass.callWS({ type: 'trackferry/speakers' }).then((rows) => { this.speakers = rows; this.render(); });
    }
    this.render();
  }
  render() {
    this.replaceChildren(...this.speakers.map((row) => {
      const s = this._hass.states[row.entity_id];
      const button = document.createElement('button');
      button.textContent = `${row.name}：${s?.attributes.media_title ?? s?.state ?? '…'}`;
      button.onclick = () => this._hass.callService('media_player', 'media_play_pause', { entity_id: row.entity_id });
      return button;
    }));
  }
}
customElements.define('my-music', MyMusic);
```

几点经验：

- **进度**：只在有意义的变化时更新。现在的位置要自己算：`media_position + (现在 − media_position_updated_at) × playback_rate`。
- **歌词**：`play_id` 变了就重新取词。调整偏移或换歌词版本不会改变 `play_id`。自带卡片已有歌词时，播放中且卡片可见才会约每 30 秒重新取一次。没有歌词时不会定时重试。
- **封面**：用 `entity_picture`，经 `hass.hassUrl()` 转一下。浏览结果里的 `thumbnail` 也一样。
- **深浅色**：看 `hass.themes.darkMode`。
- **点歌、播报、念话**：调用上面的动作，不需要另外的接口。

想参考完整的写法，TrackFerry 卡片的源码在仓库的 `custom_components/trackferry/www/trackferry-card.js`，一个文件，不依赖任何库。

## 常见问题

**卡片没出现**：清一次浏览器缓存，或在手机 App 里“设置 → 伴侣应用 → 调试 → 重置前端缓存”。卡片随集成更新，地址带版本，正常不会缓存旧的。

**曲库里看不到某个歌单**：浏览列出 TrackFerry 里的歌单。新建的歌单刷新一下浏览页即可。一页最多 1000 行，更多的到 TrackFerry 里看。

**提示“播得太频繁了”**：播网址、播报和念话合计每分钟最多 30 次。

**点歌没反应**：音箱要设为“接管”或“观察”；设为“不接入”的音箱只列出名字。搜索在线音源要在 TrackFerry 里开着音源。

**播报提示“这是内网地址”**：文字转语音和 Home Assistant 媒体源由 Home Assistant 自己取，不会有这个提示。其他网址（不管带不带 `announce`）都由 TrackFerry 去取，家里设备上的音频要先在“推送音频 → 允许的内网地址”里加上它的地址和端口；和 Home Assistant 在同一台机器上的服务不用加。
