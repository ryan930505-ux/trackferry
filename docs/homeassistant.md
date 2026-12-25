# 接入 Home Assistant

[文档首页](README.md) · [上一篇 · 电视设计](android-tv.md) · [下一篇 · 自动化](homeassistant-custom.md)

把小爱音箱接成 Home Assistant 媒体播放器，就能在仪表盘看歌名、封面、进度和歌词，也能点歌、控制播放和插播提醒。口令来自音箱的识别记录，无法据此区分说话人。默认关闭。

[打开服务](#打开) → [安装集成](#安装集成) → [添加卡片](#卡片) · [自动化示例](homeassistant-custom.md#自动化示例) · [Music Assistant](#让-music-assistant-用上小爱音箱) · [接口](#接口)

## 打开

1. “设置 → 设备与安全 → Home Assistant”打开开关，点“生成令牌”。令牌只显示一次。
2. 按下面的步骤装好集成，在“设置 → 设备与服务 → 添加集成”里选 TrackFerry，填服务地址（与管理页相同，默认 `http://<NAS 地址>:18561`）和令牌。
3. 勾选要接入的音箱。不想要的取消勾选，就不会为它建设备和实体。只有一台时没有这一步。
4. 逐台确认对应的已有音箱，能认出来的已填好。选好后，TrackFerry 的实体放在那台音箱原来的设备下面，**集成页不会再列出一台新设备**，到那台音箱的设备页看；留空则单独建一台设备。

以后想换，在集成的“配置”里改：取消勾选的音箱，已有的实体和设备会一并删掉；再勾上就会回来。

## 安装集成

集成在仓库的 `custom_components/trackferry`，需要 Home Assistant 2026.11.1 或更新。

- **HACS**：右上角菜单 → 自定义存储库，填 `https://github.com/madrays/trackferry`，类别选“集成”，下载后重启 Home Assistant。
- **手动**：下载 Release 里的 `trackferry-homeassistant.zip`，解压到 Home Assistant 的配置目录，使 `custom_components/trackferry` 就位，然后重启。

集成 0.4.0 起，点歌、翻曲库、播报和念话需要同批或更新的 TrackFerry。旧服务端照常能用，只是没有这些功能。

## 卡片

集成 0.4.0 起自带一张 TrackFerry 卡片，装好就能在仪表盘里添加，不用手动加资源：

```yaml
type: custom:trackferry-card
```

一张卡片就能切换已接入的音箱，看歌词、拖进度、切歌、改播放方式和音量。还能翻曲库、搜在线音源、把歌排到下一首，或打字让音箱念出来。手机上是上下排列，宽屏变成左右两栏，深浅色跟随 Home Assistant。配置项见 [在 Home Assistant 里自由发挥](homeassistant-custom.md#trackferry-卡片)。

卡片打开、切换音箱或回到前台时，图标和无封面占位图会跟随对应服务端的[界面形象](usage.md#界面形象)。播放时进度条显示所选动画。开启系统的“减少动态效果”后显示静态图。自定义图片由集成读取小标，浏览器无需直连服务端。旧服务端继续显示锦鲤。

## 能做什么

每台音箱有三个实体：

| 实体 | 作用 |
| --- | --- |
| 媒体播放器 | 歌曲、封面、进度；播放、暂停、停止、上下首、拖动进度、音量、静音、随机、循环；浏览媒体、搜索、点歌、播报 |
| 通知 | 用音箱自己的声音念一句话，最多 300 字 |
| 唤醒按钮 | 唤醒小爱，等你说话；型号不支持时不可用 |

口令、歌名和进度不写入 Home Assistant 的历史记录。

**翻曲库**：在媒体播放器上点“浏览媒体”，有收藏、歌单、专辑、歌手、最近加入的歌、榜单和随机播放，也能搜索曲库和在线音源。Home Assistant 自己的媒体文件也在这里。

**点歌**：`media_content_id` 直接写歌名，或一句点歌的话。

```yaml
- action: media_player.play_media
  target:
    entity_id: media_player.ke_ting_music
  data:
    media_content_type: music   # 也可以是 playlist、album、artist，这时写它的名字
    media_content_id: 播放示例歌手的歌
```

加 `enqueue: next` 排到下一首，`enqueue: add` 排到最后，只对单曲有效。`media_content_id` 也可以是音频网址，会像放歌一样从头播到尾。

**播报**：加 `announce: true`，或直接用“文字转语音”。正在放的歌先停下，播完接着放。文字转语音和媒体源由 Home Assistant 取来再交给 TrackFerry；别的网址由 TrackFerry 按“允许的内网地址”去取。最大 8 MB、3 分钟。MP3 和 WAV 可以直接播，其他格式要用带 ffmpeg 的 TrackFerry 镜像。

```yaml
- action: media_player.play_media
  target:
    entity_id: media_player.ke_ting_music
  data:
    media_content_type: music
    media_content_id: media-source://media_source/local/ding.mp3
    announce: true
    extra:
      volume: 40   # 可选，只对这一次有效
```

**念一句话**：

```yaml
- action: notify.send_message
  target:
    entity_id: notify.ke_ting_say
  data:
    message: 快递到了
```

## 让 Music Assistant 用上小爱音箱

Music Assistant 只会列出支持“播放媒体”（`play_media`）的播放器。小爱音箱原有的实体没有这项能力时就不会出现，所以要选 TrackFerry 建的那个媒体播放器。

1. 按上面的步骤把集成装好或更新到 0.4.0，确认音箱在线。
2. 在 Music Assistant 的“设置 → 提供方”里添加“Home Assistant”，再添加“Home Assistant 播放器”（Home Assistant MediaPlayers）。
3. 在它的配置里勾选 TrackFerry 的那台音箱，保存。只勾 TrackFerry 的，别把同一台音箱的其他实体也勾上。

TrackFerry 要能打开 Music Assistant 给出的音频地址（默认端口 8097）：

- Home Assistant 和 Music Assistant 在同一台机器上：一般不用设置。
- 不在同一台，或集成是通过反向代理连 TrackFerry 的：在“设置 → 设备与安全 → 推送音频 → 允许的内网地址”里加上 Music Assistant 的地址，如 `192.168.1.10:8097`。不用打开推送音频。

提示“这是内网地址”时，就是要加这一条。Music Assistant 把一串歌连成一条音频送来，所以小爱说“下一首”换不了它的歌，请在 Music Assistant 里切。这条路线目前只用虚构服务测试过，实际音箱的表现因型号而异。

## 令牌和范围

令牌只能用于 `/api/ha/` 下的接口，不能登录管理页。它已经包含点歌和播报，不用再要一个推送音频的令牌；推送音频里的免打扰时段、音量上限和音箱范围也只管推送令牌，管不到这里，共用的只有“允许的内网地址”。换新令牌或关闭开关时，已有连接立即断开。关闭时这些接口一律返回 404。

只有设为“观察”或“接管”的音箱会给出状态、接受控制；“不接入”的音箱只列出名字，`state` 为 `off`。

## 接口

请求都带 `Authorization: Bearer <令牌>`。

| 接口 | 说明 |
| --- | --- |
| `GET /api/ha/state` | 一次性全量 |
| `GET /api/ha/events` | 实时推送（SSE） |
| `GET /api/ha/cover/{id}?size=160\|600\|1024` | 封面，默认 600。实际地址取 `cover` 字段 |
| `GET /api/ha/lyrics/{track_id}` | 歌词。实际地址取 `lyrics` 字段 |
| `POST /api/ha/speakers/{speaker_id}/control` | 控制 |
| `GET /api/ha/browse?id=` | 翻曲库，`id` 留空是最上层 |
| `GET /api/ha/search?q=&online=1` | 搜索；`online=1` 同时搜在线音源 |
| `POST /api/ha/speakers/{speaker_id}/play` | 点歌，或播一个音频网址 |
| `POST /api/ha/speakers/{speaker_id}/say` | 用音箱自己的声音念一句话，`{"text": "…"}`，300 字以内，成功 204 |
| `POST /api/ha/announce?device=&volume=` | 播报，请求体是音频本身 |
| `GET·DELETE /api/ha/announce/{id}` | 看播报进度，或取消 |

状态码：401 令牌不对；404 开关没开，或没有这个对象；错误体为 `{"error": "代号", "message": "说明"}`。

### 实时推送

- 连上后第一条总是 `snapshot`（全量），之后是 `speaker`（一台音箱的全量）。音箱增减时再发一次 `snapshot`。断线后直接重连即可，不需要补发。
- 每 20 秒一行 `: ` 心跳。45 秒没有任何数据就应重连，建议间隔 1、2、5、10、30 秒。
- `id` 为 `<instance_id>-<seq>`。`instance_id` 变了表示服务重启过，`seq` 重新计数。
- 只在有意义的变化时推送：状态、歌曲、音量、口令，或进度和预期差了 1.5 秒以上。正常播放不逐秒推送。

可以重放的完整样本：[samples/ha-events.sse](samples/ha-events.sse)（数据是虚构的），依次是空闲、起播、播放、和小爱说话、续播、切到线上歌、放完、小爱自己播放。

### 一台音箱

```json
{
  "schema_version": 1,
  "server_time": "2026-11-24T12:00:08.000Z",
  "instance_id": "a1b2c3d4e5f6",
  "seq": 3,
  "speakers": [
    {
      "speaker_id": "示例-1",
      "miot_did": "100000001",
      "name": "客厅音箱",
      "model": "LX06",
      "mode": "takeover",
      "online": true,
      "controls": [
        "play",
        "pause",
        "stop",
        "volume",
        "wake"
      ],
      "state": "playing",
      "activity": null,
      "source_kind": "trackferry",
      "source": "library",
      "play_id": 101,
      "track_id": 7,
      "title": "示例歌曲甲",
      "artist": "示例歌手",
      "album": "示例专辑",
      "duration_ms": 200000,
      "position_ms": 900,
      "position_updated_at": "2026-11-24T12:00:08.000Z",
      "playback_rate": 1,
      "volume": 35,
      "muted": false,
      "cover": "/api/ha/cover/c1",
      "cover_version": "c1",
      "cover_colors": [
        "#c81e1e",
        "#143cb4"
      ],
      "lyrics": "/api/ha/lyrics/7",
      "last_request": {
        "text": "播放示例歌曲甲",
        "at": "2026-11-24T12:00:05Z"
      },
      "updated_at": "2026-11-24T12:00:08.000Z",
      "stale": false
    }
  ]
}
```

| 字段 | 说明 |
| --- | --- |
| `speaker_id` · `miot_did` | TrackFerry 的编号，稳定不变；米家的 did，可用来和小米集成对应 |
| `model` · `mode` · `online` | 型号；`takeover`、`observe`、`off`；上次同步时是否在线 |
| `controls` | 这台音箱现在能用的操作：下面“控制”里的各项，以及 `media` 点歌、`announce` 播报、`say` 念话 |
| `state` | `playing`、`paused`、`idle`、`off` |
| `activity` | `starting` 正在起播，`talking` 有人在和小爱说话，`resuming` 正在续播，其余为 null |
| `source_kind` | `trackferry` 我们放的，`xiaoai` 小爱自己放的，`unknown` 分不出，没有在放为 null |
| `source` | `library` 曲库；在线歌为平台名，如 `kuwo`、`kugou`、`migu`、`netease`；Subsonic 服务器的歌为 `subsonic-<id>` |
| `play_id` | 一次播放的编号。同一首歌再放一遍也会变 |
| `title` · `artist` · `album` · `track_id` | 只有我们放的才有；小爱自己放的为 null，不猜 |
| `duration_ms` · `position_ms` · `position_updated_at` · `playback_rate` | 当前进度 = `position_ms` + （现在 − `position_updated_at`）× `playback_rate` |
| `play_mode` · `queue` | 播放方式 `loop`、`shuffle`、`one`、`order`；正在放的列表 `{"name", "at", "total"}`，没有为 null |
| `volume` · `muted` | 起播时的短暂静音不算，给的是听的人设定的音量 |
| `cover` · `cover_version` · `cover_colors` | 没有封面的歌为 null；`cover_version` 变了才需要重新取；主色最多 3 个，稍后补发，也可能为空 |
| `lyrics` | 曲库里的歌才有地址，歌词本身可能为空 |
| `last_request` | 这台音箱最近一次点歌或播放控制的口令，`at` 是说话的时间；重启后为 null |
| `stale` | 超过 30 秒没有读到音箱状态 |

以后可能增加字段，请忽略不认识的。字段含义改变时 `schema_version` 加一。

### 歌词

```json
{"schema_version": 1, "track_id": 7, "synced": true, "offset_ms": 0,
 "lines": [{"t": 1000, "text": "第一句"}, {"t": 5200, "text": "第二句"}]}
```

卡片按句高亮。已取到歌词、正在播放且卡片可见时，约每 30 秒重新取一次。换版本或改校准后，可以等下一次刷新。

曲库歌曲和网页使用同一份歌词。手选过版本就用选定的那份。自动模式优先读曲库自带的歌词，没有时再按服务端设置在线补齐。

`t` 是毫秒，歌词文件自带的偏移已经算进去。`offset_ms` 是用户另存的校准值，正数提前，负数延后。卡片用播放进度（毫秒）加上这个值判断高亮哪一句，旧服务端缺少该字段时按 0 处理。`synced` 为 false 时 `t` 为 null，只有文字。

### 控制

```json
{"action": "volume", "volume": 35}
```

| action | 作用 |
| --- | --- |
| `play` · `pause` · `stop` | 播放、暂停、停止。暂停或停止后，歌不会自己续上 |
| `next` · `previous` | 下一首、上一首。TrackFerry 没有在放歌时返回 409 |
| `mode` | 另带 `"mode"`：`loop` 顺序循环、`shuffle` 随机、`one` 单曲循环、`order` 放完就停 |
| `seek` | 另带 `"position"`（毫秒），可带 `"run_id"`（`play_id`），歌已经换了就返回 409 |
| `volume` | 0 到 100。正在短暂静音时，恢复到这个音量 |
| `wake` | 唤醒小爱，等你说话；只有 `controls` 里有 `wake` 的型号支持 |

成功返回 204。400 参数不对，404 没有这台音箱，409 没有接入或型号不支持，502 音箱没有照做。

### 曲库

```json
{"id": "album:示例", "kind": "album", "title": "示例专辑", "subtitle": "示例歌手", "cover": "/api/ha/cover/c1",
 "can_play": true, "can_open": true, "total": 12,
 "children": [{"id": "album:示例?track=7", "kind": "track", "title": "示例歌曲甲", "can_play": true, "can_open": false}]}
```

`kind` 为 `root`、`folder`、`playlist`、`album`、`artist`、`track`。`id` 原样传回即可，不要自己拼。一页最多 1000 行，`total` 是实际数量。搜索返回 `{"results": […]}`，每一项的写法相同。

### 点歌

`id`（曲库里的一项）、`text`（歌名或一句点歌的话，100 字以内）、`url`（音频网址，可带 `title`）写且只写一个。点某个列表里的歌，会从它开始接着放。`"next": true` 或 `"last": true` 只对单曲的 `id` 有效。

开始播放返回 202；排队返回 200 和 `{"queued": true}`。`url` 返回 `{"targets": [{"device_id", "name", "run_id", "error"}]}`，`run_id` 就是之后状态里的 `play_id`。错误：400 写法不对，403 `private_address` 是没有允许的内网地址，409 没找到或没有接入，502 没有播成。

音频地址的规则与推送音频相同：本机和链路本地地址一律拒绝，局域网地址要先允许。例外是发来请求的那台机器自己的地址，不用填；请求经过反向代理时没有这个例外。

### 播报

`device` 可以重复写多台，`volume` 只对这一次有效。返回 202 和任务，用 `id` 查进度。

播网址、播报和念话合计每分钟最多 30 次，超过返回 429。

### 给卡片用的命令

集成另有三条 WebSocket 命令，供自制卡片使用，令牌不会到浏览器：`trackferry/speakers` 列出音箱与对应实体，`trackferry/lyrics`（带 `entity_id`）取歌词，`trackferry/set_play_mode`（带 `entity_id` 和 `mode`）改播放方式，`mode` 同上面的“控制”。

卡片配置、实体属性、动作、自动化和自制卡片的完整说明见 [在 Home Assistant 里自由发挥](homeassistant-custom.md)。

## 时钟

`position_updated_at` 和 `server_time` 都是 TrackFerry 的 UTC 时间。Home Assistant 的时钟可能不同，收到消息时记下 `server_time` 与本地时间的差再推算进度。

## 限制

- 音箱很少报告进度，我们放的歌用自己的时钟计算，误差通常在 1 秒以内。
- 小爱自己放歌时只知道在不在放，没有歌名。
- 没有节拍和频谱数据。
- 没有人连接时，不会为此去查询音箱；连接时，我们没有在放的音箱每 5 到 10 秒查一次。
