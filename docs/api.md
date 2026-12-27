# 接口

[文档首页](README.md) · [上一篇 · 原生核心](../native-core/README.md) · [下一篇 · 致谢](credits.md)

这里是管理页使用的 JSON 接口，脚本也能调用。接口可能随版本调整。

- **接客户端**　[鉴权与角色](#鉴权与角色) · [安卓和 Windows 契约](openapi-client-v1.yaml) · [电视](#android-tv) · [连接地址](#在家和在外的地址)
- **控制播放**　[点歌与音箱](#点歌与音箱) · [曲库与音源](#曲库与音源) · [MV](#mv) · [播放会话](#播放会话) · [列表与榜单](#列表与榜单) · [电视遥控与投放](#电视遥控与投放)
- **做自动化**　[事件推送](#事件推送) · [推送音频](#推送音频) · [Home Assistant](homeassistant.md#接口) · [音乐闹钟](#音乐闹钟)

## 播放体验

登录网页或原生客户端后，当前设备可使用「纯听模式」或「全功能模式」。
账号策略由管理员设置，设备当前模式由当前会话或设备令牌保存。

网页使用 `PUT /api/me/experience`，原生客户端使用
`PUT /api/client/v1/me/experience`。网页只接受带防跨站请求头的当前 Cookie，原生只接受设备令牌。请求只传 `mode`。

```json
{"mode":"local_player"}
```

`local_player` 只允许当前设备本机播放。`home_control` 沿用家庭设备、
投放和接力功能。被管理员锁定为纯听的账号无法写入
`home_control`。模式接口只改变当前登录设备，不会停止已经在家庭设备上
播放的歌曲。

`GET /api/session` 和 `GET /api/client/v1/me` 带 `X-TrackFerry-Experience: 1` 时，已登录的个人身份会增加 `server_id` 和 `experience`。`experience` 含 `policy`、`mode`、`can_change_mode`。写入模式返回 `{"experience":{"policy":"switchable","mode":"local_player","can_change_mode":true}}`。同一 Cookie 的页面共享选择，不同凭据各自保存。

全功能管理员使用同一请求头读取 `GET /api/users`，每人增加 `experience_policy`。`POST /api/users`、`PATCH /api/users/{id}` 可提交 `local_only` 或 `switchable`。新建未传默认可切换，修改未传保留原值。收回权限会将成员全部凭据切入纯听并终止家庭订阅，解除后保留各端纯听状态。尝试锁定管理员返回 `409 admin_protected`。非法策略或模式分别返回 `400 bad_experience_policy` 和 `400 bad_experience_mode`。

服务端在角色和 CSRF 校验后执行模式校验，兼容旧客户端。纯听时家庭操作、快照和事件流返回 `403 local_only`。`GET /api/devices`、`GET /api/client/v1/outputs` 返回 `200` 和空列表。曲库、在线来源、本机取流、共享歌单、收藏、本人登录设备管理和应用更新仍按原授权使用。

## 鉴权与角色

- 浏览器：登录后的会话 Cookie，写操作加请求头 `X-Requested-With: trackferry`。
- 原生客户端：通过 `/api/client/v1/auth` 或配对换取的设备专属 `Authorization: Bearer <设备令牌>`，按所属用户角色鉴权。
- 脚本：`Authorization: Bearer <data/private/admin_token 的内容>`，权限等同管理员。

所有接口在服务端按角色表划分 `member`（成员可用）与 `admin`（仅管理员）；成员访问管理员接口统一返回 `403 forbidden`（「这需要管理员来做」）；歌单删改受管理者保护时返回 `403 list_locked`。错误统一返回 `{"error": "代号", "message": "给人看的说明"}`。

## 原生客户端更新

原生客户端通过 `/api/client/v1/update` 查看版本。安卓使用 `platform=android&arch=universal`，Windows 使用 `platform=windows&arch=x64`。状态分为 `server` 和 `app`。成员可更新自己的 App，只有管理员可通过 `POST /api/client/v1/update/server/check` 和 `POST /api/client/v1/update/server/install` 检查、安装服务端更新。

`POST /api/client/v1/update/app` 准备服务端当前版本的安装包，`GET /api/client/v1/update/app/file` 下载。安装包就绪时返回 SHA-256 和签名，下载响应支持 `Range`、`If-Range`，`ETag` 为包的 SHA-256。已登录的网页也可以准备和下载安装包。实时连接携带平台参数时，状态变化通过 `update` 事件发送。细节见 [原生客户端 API](openapi-client-v1.yaml)。

## 无需登录

| 接口 | 说明 |
| --- | --- |
| `GET /healthz/live` | 进程在运行 |
| `GET /healthz/ready` | 数据库与目录可用，含版本 |
| `GET /api/session` | 登录状态与版本 |
| `GET /api/brand` · `/api/brand/image` · `/api/brand/mark` | 当前全端统一的界面形象预设（8 套内置预设清单或 `custom`）及自定义图片（固定 512×512 主图与 160×160 小标 PNG） |
| `POST /api/setup` · `/api/login` · `/api/logout` | 初始化、登录、退出。登录可带 `remember`：`true` 180 天，`false` 随浏览器关闭失效（最长 12 小时），不写 30 天。有家庭成员时必须带 `username`，否则返回 `400 username_required`；`/api/client/v1/auth` 同样如此 |
| `GET /stream/<令牌>` | 音箱取歌 |

## 点歌与音箱

| 接口 | 说明 |
| --- | --- |
| `GET /api/commands?limit=&before=` | 点歌记录 |
| `PATCH /api/commands/{id}` | 标注小爱当时的反应 |
| `POST /api/route/try` `{"text":"播放晴天"}` | 试一句，不出声 |
| `GET /api/intent` · `POST /api/intent` | 说法示例；解释一句话 |
| `GET /api/devices` · `POST /api/devices/sync` · `PATCH /api/devices/{id}` | 音箱列表、同步、改模式、别名，或压住小爱的方式 `{"hush":"normal\|strong\|wait"}`。`in_account` 为 `false` 的音箱，`presence` 固定为 `offline`、`mode` 固定为 `off`，原来的设置仍保存在服务端。`deletable` 为 `true` 时可以删除：已不在账号中，或最近一次同步时小米返回的列表是空的。同步没读到音箱时也回 200，结果看 `sync.outcome`：`ok`、`empty`、`relink_required`、`error` |
| `DELETE /api/devices/{id}` | 删除一台已不在账号中的音箱，连同它的设置、闹钟和立体声组合，仅管理员。删除前会重新向小米核对一次。成功返回 204；没有这台返回 404 `no_device`；还在账号里返回 409 `in_account`；小米账号没登录或已失效时没法核对，早已不在账号中的照样删除，其余返回 409 `not_checked`；没读到列表返回 502 `not_checked`。不成功时什么都不改 |
| `POST /api/devices/{id}/takeover-test` | 接管测试，会出声 |
| `GET·POST /api/devices/{id}/control` | 播放状态与音量；控制：`{"action":"play\|pause\|stop\|next\|previous\|wake"}`、`{"action":"volume","volume":35}`、`{"action":"seek","position":毫秒,"run_id":播放记录ID}` 或 `{"action":"mode","mode":"loop\|shuffle\|one"}`。`run_id` 可选，控制端应传当前记录 ID；换歌后该定位返回 409。成功返回 204；播放中的定位要等音箱回读，暂停中的定位留到恢复播放时生效 |
| `GET·POST /api/devices/{id}/queue` | 播放列表；点一首放、移出。`GET` 的 `songs` 是“接下来”的一段，最多 60 首，`from` 指定从第几首（0 起）开始，`left` 是这段之后还有多少首 |
| `POST /api/devices/{id}/play` | `source` 支持 `favorites`、`playlist`、`artist`、`album`、`folder`、`library`、`picks`、`track`、`online`、`songs`。`songs` 是一串在线歌按给的顺序放（搜索在线音源时按歌手、按专辑分出的一组）：`songs` 为 `[{key,title,artist}]`（最多 300 首），`list` 是列表名，`start` 是从第几首（0 起）开始，放完从头循环，不接随机。`id` 为歌单、专辑或线上歌曲，`name` 为歌手（专辑加 `order: "title"` 按歌名排，默认按曲目号），`track_ids` 为本次“随手翻到的”列表（最多 12 首）。`library` 是整个曲库，`order` 为 `added`（最近收录，默认）或 `name`。列表留在服务端，不限首数。列表可用 `track_id` 指定从哪首开始，`track` 用 `track_id` 指定单曲。单曲可用 `next: true` 排到下一首，曲库歌曲也可用 `last: true` 放到队尾。成功时若接替了另一台设备点的歌，返回里带 `took`（那台设备的名字）；队列里的 `by` 是点这首的设备名。 |
| `GET·PUT /api/playing` `{"single":true,"pool":"library","hours":3}` | 连续播放的设置：`single` 点的歌放完是否随机接上，`pool` 为 `library` 或 `favorites`，`hours` 为 0 不限；没写的不变 |
| `GET·PUT /api/listening` | 听歌识别：要不要读音箱的对话、多久读一次、没人说话时放慢、睡眠时段等，见[听歌识别](usage.md#听歌识别)；没写的不变 |
| `GET·POST /api/devices/{id}/handoff` · `POST /api/devices/{id}/handoff/pause` | 音箱和电视、本机之间接力：取这台音箱现在的列表和进度；把列表接到这台音箱；接过去后暂停原来那次播放。列表超过 20,000 首时不给整份，返回 `whole: false`：加 `relay=1`，`items`、`tracks` 里只有正在放的那首；不加时两者为空、`index` 为 -1，正在放的那首写在 `current`，只用来显示，不能当整份接走。接这种列表时，用 `from` 代替 `items`；接本设备自己的[播放会话](#播放会话)时给 `{"session":"编号"}`；接别的输出时给：`{"output":"音箱ID 或 tv:设备ID","run_id":播放记录ID}`，来源是投屏时改传 `revision` 和 `entry`，可用 `swap` 换掉正在放的那首；来源已经换歌返回 409 `moved` |
| `GET·PUT /api/voice-format` `{"mode":"mp3\|lossless\|custom","order":[…]}` | 点歌时同一录音先放哪种格式（管理员）。`custom` 时 `order` 必须正好是 `mp3`、`lossless`、`aac_ogg`、`hires` 四类；返回 `mp3_speakers` 是会转 MP3、不受这项影响的音箱 |
| `GET·PUT /api/intent/non-music` `{"words":["米小圈"]}` | 非音乐放行词：返回 `builtin`、`custom` 和上限 `max`（200 个，每个最多 32 字）。修改需要管理员 |
| `GET·POST /api/stereo` · `DELETE /api/stereo/{id}` | 立体声组合（管理员）：`lead_device_id` 主推、`peer_device_id` 配对、`play_api`（`url`、`music_type`、`music`）、`verified`。确认启用前必须选定 `play_api`；音箱已在别的组合里返回 `409 stereo_conflict` |
| `POST /api/stereo/test` `{"device_id":"","peer_device_id":"","play_api":"url","source":"stereo_tone\|library"}` | 用指定的推流方式试听，会出声 |
| `GET /api/takeover/runs?limit=&device_id=&keep_requests=1` | 最近 `limit` 条接管经过，新的在前。`song.auto` 为 `true` 的是音箱自己接着放的，插播的歌不算；升级前的记录没有这个字段。带 `keep_requests=1` 时，自己接着放的最多占一半，其他的不够时才多给，口令和手动点歌不会被挤出去。带 `device_id` 时只给这台音箱最近的，`keep_requests` 不起作用 |
| `GET /api/observer` | 监听状态 |
| `GET /api/live` | 实时事件（SSE）：`hello` 初始快照，`flow` 一条点歌的变化（从网页送来的带 `by`，点歌设备的名字；音箱自己接着放的带 `auto`），`pulse` 一次监听。与 `/api/client/v1/live` 一样，只有管理员收到口令和查找经过，普通成员从 `run.song` 和 `player` 读取歌曲和进度 |

### 传声

把一段录音播到一台或几台音箱上：正在放的歌先停下，播完从断点接着放。需要能控制音箱的账号。原生客户端用同名的 `/api/client/v1/announce`。

| 接口 | 说明 |
| --- | --- |
| `GET /api/announce` | 能播的音箱 `speakers`（`id`、`name`、`playing`、`stereo`）和最长秒数 `max_seconds`；`unavailable` 不为空时用不了，内容是原因 |
| `POST /api/announce?device=<id>&device=<id>&volume=0&chime=1` | 请求体是 WAV（`audio/wav`，16 位或浮点，单双声道，8–96 kHz，最长 60 秒、12 MB）。`volume` 为 0 时跟随音箱，其他值播完还原；`chime=1` 先响两声提示音。返回 202 和任务 |
| `GET /api/announce/{id}` · `DELETE /api/announce/{id}` | 看每台播到哪一步；停止 |

任务为 `{"id","done","length_ms","targets":[{"device_id","name","state","detail","resumed"}]}`。`state` 依次是 `waiting`、`playing`、`done`，或 `failed`（原因在 `detail`）、`cancelled`；`resumed` 表示已经接着放原来的歌。

### 音乐闹钟

成员都能读列表、停止和延后；新建、修改、删除和试听要求对这台音箱有授权。

| 接口 | 说明 |
| --- | --- |
| `GET /api/alarms` | 全部闹钟，每个带 `next`（接下来三次）、`can_edit`、`active`；`calendar` 是放假安排的状态 |
| `POST /api/alarms` · `PUT·DELETE /api/alarms/{id}` | 新建、修改、删除。`repeat_kind` 为 `once`、`weekdays`、`cn_workday`、`cn_restday`、`cn_holiday`，`weekdays_mask` 从低位起是周日到周六；`source_kind` 为 `track`、`online`、`list`、`favorites`、`chart`；`end_mode` 为 `once`、`repeat_count`、`duration`；`conflict_mode` 为 `interrupt` 或 `skip`；`volume` 为 0 时沿用当前音量 |
| `POST /api/alarms/preview` | 按时间和重复规则算接下来三次 |
| `POST /api/alarms/prepare` `{"source_kind":"","source_ref":""}` | 保存前核对音源能不能放；在线歌会存一份到本地 |
| `POST /api/alarms/{id}/test` · `/stop` · `/snooze` | 试听、停止、延后 5 分钟。没在响时延后返回 `409 not_ringing` |
| `POST /api/alarms/calendar/refresh` | 马上更新放假安排（管理员） |

## 在家和在外的地址

客户端连接地址由 `/api/network` 管理，音箱取歌地址由 `/api/public-url` 管理。保存取歌地址不会覆盖已配置的客户端地址。只有两个连接地址都为空时才从取歌地址推断，推断的公网地址只供音箱取歌。

| 接口 | 说明 |
| --- | --- |
| `GET /api/network` | 两个地址 `home_url`、`away_url`，在外地址能不能给客户端用 `away_client_ok`、给音箱取歌 `away_stream_ok`，验证过没有 `away_verified`，当前线路 `current_route`。管理员另有 `devices`（各设备拿到新地址没有）和 `ipv6_hint` |
| `POST /api/network/check` `{"url":""}` | 检测一个在外地址（管理员）：`status` 为 `both_ok`、`stream_only`、`client_only`、`other_service` 或 `unreachable` |
| `POST /api/network/verify/start` `{"url":""}` · `GET /api/network/verify-status/{id}` | 用手机流量验证（管理员）：返回要打开的 `verify_url`，再查结果。`GET /api/network/verify/{token}` 是手机打开的那一页，不用登录 |
| `PUT /api/network/home` `{"url":""}` | 保存在家地址（管理员）。取歌地址原先与在家地址相同时同步更新。`{"empty":true}` 清空在家地址 |
| `PUT·DELETE /api/network/away` | 保存、删除在外地址（管理员）。没验证过返回 `400 not_verified`，带 `force_unverified` 仍然保存；公网 HTTP 要带 `allow_http`，否则返回 `400 insecure_http` |

## 曲库与音源

目录树、目录详情和整份返回的大列表支持按请求头 `Accept-Encoding: gzip` 压缩，并返回 `Vary: Accept-Encoding`。大目录首批歌曲写完就刷新压缩流和 HTTP 响应。后续每写完一块数据，服务端重新计写入超时。默认期限为 30 秒。

音乐文件夹的 CUE 单曲使用普通曲目的接口和鉴权。原音质、时长、长度、Range 和 media_version 对应独立单曲。配置转码时只将这首的音频送入已有转码器。扫描报告在 skipped_by 和 skipped_some 说明未分轨的原因和示例。

飞牛 CUE 分轨和 DTS 歌曲沿用现有曲目编号、鉴权和取流地址。同步报告的可选字段 `cue_pending` 表示待核验首数，多来源时飞牛的明细在 `parts`。核验失败的原因和例子仍在 `skipped_by`、`skipped_some`。

`/api/tech` 和 `/api/versions` 的音质信息中，`cue: true` 表示飞牛分轨，`dts: true` 表示飞牛转码的 DTS 歌曲，`from` 描述原文件，`missing_tail_ms` 只在缺尾时给出。曲库同步的大小和时长按实际单曲计算。网页、电视、音箱和原生客户端的播放与下载都返回同一份 MP3 320k，忽略其他有效音质档位。原生曲目的 `media_version` 与文件的 ETag 对应，Range 相对单曲开头计算。取不到完整单曲时返回 502。

从残留 CUE 找回的单曲按完整文件播放。省流转码由本机 ffmpeg 完成。没有 ffmpeg 时，网页的 `/api/tech` 返回可选字段 `original_only: true`，表示只能播放原文件，无需轮询转码结果。

| 接口 | 说明 |
| --- | --- |
| `GET /api/library` · `POST /api/library/scan` | 状态，含自动同步间隔 `every_minutes`；同步 |
| `POST /api/library/forget-empty` | 音乐文件夹读出来是空的时（多半是挂载掉了），马上清掉它原来的歌，不等自动处理 |
| `PUT /api/library/every` `{"minutes":360}` | 自动同步间隔，分钟：0（关）、5、15、30、60、180、360、720、1440 |
| `PUT /api/library/sources` `{"server":{"kind":"navidrome","on":true}}` · `{"folder":true}` · `{"order":["jellyfin","files"]}` | 曲库来源开关，可以同时开几个；`kind` 为 `feiniu`、`navidrome`、`jellyfin`、`emby`。`order` 排先后（`files` 是音乐文件夹），必须正好是开着的那几个：同一首歌几处都有时显示排在前面的那份，它连不上就换下一份。`GET /api/library` 的 `use.order` 是现在的顺序；同步报告开着几个来源时 `source` 为 `many`，各家的明细在 `parts` |
| `GET /api/library/servers` | Navidrome、Jellyfin、Emby 的连接状态（不含令牌）和曲库来源 |
| `POST /api/library/servers/{kind}` `{"url":"","user":"","password":""}` | 连接并设为曲库；Jellyfin、Emby 可以给 `key`（API 密钥）代替 `password`，此时 `user` 可空。回 `report` 逐步说明 |
| `DELETE /api/library/servers/{kind}` | 断开，删除保存的令牌，这家的歌从曲库清掉 |
| `GET /api/library/shelf?seed=&from=` | 曲库页的新专辑、歌手和随手翻到的歌。带 `seed` 时 `picks` 是这一轮从第 `from` 首起的 12 首，`round` 是这一轮的总数，和播放会话的 `shelf` 来源同一个顺序；不带时每次随机抽 |
| `GET /api/here` · `GET /api/here/audio?track=\|online=` | 在浏览器里放：要放的列表（`source=random` 是随机的 30 首），超过 20,000 首返回 400 `large_queue`；音频，`index=1` 时 FLAC 装进带索引的 MP4，不重新编码，给跳不准 FLAC 的浏览器；`kbps=320\|192\|128` 时转小再放，加 `codec=aac` 转成 AAC（.m4a，要 ffmpeg，没有时仍是 MP3）。在线音源超时或连不上时返回 503 `source_unavailable`，网页提示原因并跳过这首，连续 5 首（列表不足 5 首时为全部）都放不了才停下 |
| `GET /api/library/search?q=` · `/shelf` · `/albums/{id}` · `/artist` | 搜索与浏览 |
| `GET /api/library/artists` · `/api/library/albums` | 完整目录，每页 24 项。`page` 从 1 开始，超出范围时返回末页。`sort=name` 按名称，`tracks` 按歌曲数（歌手默认），`added` 按收录时间（专辑默认）。返回 `items`、`page`、`pages`、`total`。`GET /api/library/albums/{id}` 是一张专辑和它的歌：曲库服务器给了曲目号时按碟号、曲目号排，否则按文件名；`order=title` 按歌名排 |
| `GET /api/library/favorites` · `/playlists` · `/playlists/{guid}` | 收藏、歌单、歌单详情。列表查询 `source` 可选 `local` 或具体曲库，`playlists?source=all` 读取全部。收藏条目的 `locations` 列出收藏位置，`unavailable` 列出未能读取的曲库 |
| `GET /api/library/online?q=` | 搜在线音源；半天内确认放不了的歌带 `dead`（原因），外文歌有中文译名时带 `also`（点歌记录里各来源的 `candidates` 同样） |
| `GET /api/library/online/albums?q=&page=` · `GET /api/library/online/artists?q=&page=` | 在线的专辑、歌手，一页 20 个：`items` 每个带 `kind`、`id`、`source`、`name`、`artist`、`cover`、`songs`、`albums`、`released_ms`；`total`、`more`、`page`。同时问自己加的 Subsonic 服务器（排最前）、酷我和网易云，同名同主唱的只留先到的一份 |
| `GET /api/library/online/artists/{source}/{id}/albums?page=` | 一位在线歌手的专辑，新的在前，一页 20 张 |
| `GET /api/online/lyrics?key=` | 在线歌优先返回已保存的歌词，其次查实际播放的版本、原平台、同名曲库歌曲和其他平台。歌词正文、候选和选定结果统一返回整理后的 LRC 或纯文本，见[歌词格式和选用顺序](usage.md#歌词格式和选用顺序) |
| `GET /api/tech?track=\|online=[&kbps=&codec=]` · `GET /api/versions?title=&artist=` | 一首歌的格式、码率、音质档位；同一首歌在曲库和各平台的版本，供“换个版本” |
| `GET /api/cover/find?title=&artist=&album=` | 没封面的歌按歌名找一张，回图片地址，找不到 404 |
| `GET /api/library/tracks?page=&size=&sort=name\|added` | 「全部歌曲」一页：`sort=name` 按歌名，否则按收录时间新的在前；`size` 默认 50，取值 10～100；回 `items/page/pages/total` |
| `GET·PUT /api/library/tracks/{id}/lyrics` | 管理员和家庭成员都可用 PUT `{"offset_ms":500}` 保存曲库歌曲的偏移，正数表示提前。纯听模式下，家庭成员在网页上的调整只存本机 |
| `GET /api/library/tracks/{id}/lyrics/candidates?q=` · `PUT /api/library/tracks/{id}/lyrics/choice` | 换歌词：列出曲库自带和各平台的候选，`q` 为自己写的搜索词；选定一份，`mode` 为 `auto`、`builtin` 或 `online` |
| `GET /api/online/lyrics/candidates?key=&q=` · `PUT /api/online/lyrics/choice` `{"key":"","source":"","lyrics":""}` | 在线歌的同样两步 |
| `GET /api/library/folders/tree` · `GET /api/library/folders/{id}?sort=&child_sort=&only=direct\|recursive` | 文件夹树；一个文件夹的子目录、歌曲、播放规则和续播位置。树带 `?summary=1` 只回开关和可用状态。大目录的歌曲按同一份曲库快照分批写入一个 JSON 响应。客户端可以先展示已读的行，读完整份响应后再把它用作播放列表。 |
| `PUT /api/library/folders/setting` `{"enabled":true}` · `PUT /api/library/folder/dir` `{"dir":"","move":false}` | 文件夹视图开关；换音乐文件夹的路径，`dir` 为空恢复默认，`move` 表示整体搬迁、保留原来的收藏和规则（都要管理员） |
| `POST /api/library/folder/extra` `{"dir":"/vol2/1000/Live"}` · `DELETE /api/library/folder/extra/{name}` | 在主文件夹之外再加一个音乐文件夹，或移出曲库（不动文件）。它在曲库里是一个叫 `name` 的顶层文件夹；移除后再加回来还用原名，除非主文件夹里已经有了同名的目录。收藏、歌单和规则认的是文件夹本身，不受名字影响。和已有的文件夹相同或互相包含时回 400（管理员） |
| `GET /api/library/folder/browse?dir=` | 选文件夹时列出 `dir` 里的子文件夹，只有名字，不列系统目录；不带 `dir` 时给出起点，飞牛另有 `authorized`（已授权的目录）（管理员） |
| `GET /api/library/missing` · `/api/library/missing.csv` | 缺歌清单，不含已补上和移除的；导出同一份 |
| `POST /api/library/missing/dismiss` `{"title":"","artist":"","back":false}` | 从缺歌清单移除；`back` 为撤销 |
| `POST /api/library/playlists/{guid}/tracks` | 把曲库的歌加入曲库服务器上的歌单（本地歌单用 `/api/lists/{id}/items`） |
| `GET /api/cache` · `PUT` `{"limit_mb": 4096}` 或 `{"on": false}` · `DELETE` | 线上歌曲缓存：是否在存 `on`、用量、真实目录 `folder`、是否挂了缓存盘 `mounted`、挂了却写不进去的原因 `fallback`、所在盘的剩余与总量、最近一次存或没存的结果 `last`。`PUT` 改的是所有缓存共用的总上限（512 到 102400 MB，`-1` 为不限）或线上歌存不存（关掉会清空已存的）；`DELETE` 清空 |
| `GET /api/storage` · `DELETE /api/storage/{kind}` | 数据目录里各类东西各占多少：线上歌（同上）、`mp3` 转码、`covers` 线上封面、`thumbs` 曲库小封面、`db` 数据库，带路径和文件数；数据目录所在盘的剩余与总量；共用的总上限 `limit_mb` 和缓存一共占了多少 `used_bytes`（不含数据库）。`DELETE` 清空一类（`songs` 或上面除 `db` 以外的），下次用到时再生成；`transcode` 说转码的文件放在哪（`place`：`data` 或 `cache`）、能不能选缓存盘（`can_cache`） |
| `PUT /api/storage/transcode` | `{place: "data"\|"cache"}`：转码的文件改放数据目录或挂载的缓存盘（没挂 `/cache` 时不能选 `cache`）；原来转好的删掉，用到时再转 |
| `GET·PUT /api/library/tracks/{id}/favorite` | 收藏。PUT `{"on":true}` 更新所有适用来源。可传 `targets` 限定目标，响应 `targets` 逐项报告结果。 |
| `GET·PUT /api/library/online/favorite` `{"key":"","on":true}` | 收藏在线歌到 TrackFerry |
| `PUT /api/library/fill` `{"on":true}` | 给曲库里没有封面、歌词的歌去线上补 |
| `GET /api/cover/{id}` | 封面 |
| `GET /api/about/funding` | 原生客户端的赞赏进度，格式同 `funding/progress.json`；`from` 是 self（作者的赞赏服务）、github、mirror、saved（上次读到的）或 builtin（版本自带的）。`partners` 是同路人名单，金额单位是分，读不到时保留上次的 |
| `GET /api/about/partners/avatar/{name}` | 名单里某人的头像，由服务器代取并存在本地；不在名单里的名字返回 404 |
| `PATCH /api/sources/{name}` `{"enabled":false}` | 音源开关，`name` 为 `kuwo`、`kugou`、`migu`、`netease`，或 Subsonic 服务器的 `subsonic-<id>` |
| `PUT /api/sources/quality` `{"quality":"standard\|high"}` | 线上歌的音质 |
| `PUT /api/library/cast` `{"mp3":true}` | 投屏时曲库里的无损歌转成 MP3 再投；没有 ffmpeg 也没连上曲库服务器（飞牛音乐、Navidrome、Jellyfin、Emby）时打开会回 409 |
| `GET /api/sources/subsonic` · `POST /api/sources/subsonic/try` · `POST /api/sources/subsonic` · `PUT·DELETE /api/sources/subsonic/{id}` | 找歌用的 Subsonic 服务器：列表与各自状态；按表单试连不保存；新加；改、删。表单 `{"name":"","url":"","user":"","password":""}`，改的时候密码留空表示不变 |
| `GET /api/sources/subsonic/{id}/search?q=` | 在一台服务器上试搜，返回 `songs` 和耗时 `ms` |
| `PUT /api/sources/subsonic/{id}/keep` `{"keep":true,"mp3":false,"cast_mp3":false}` | 这台服务器的音频选项，只改带上的字段：`keep` 听过的歌要不要存到本机，`mp3` 存成 MP3（否则存原文件），`cast_mp3` 投屏一律给 MP3（否则优先原文件） |
| `PUT /api/sources/subsonic/{id}/badge` `{"badge":"data:image/png;base64,…"}` | 换上这台服务器的自选角标（正方形小图），空字符串恢复成服务器软件的徽标 |
| `GET /api/acquire` · `PUT /api/acquire/settings` | 转存：能存的位置、已存多少、入库后扫描哪些曲库、任务列表；改设置（存到哪里、什么时候转存、音质、文件名排法、标签、封面、歌词等） |
| `POST /api/acquire/tasks` `{"songs":[{"key":"","title":"","artist":"","album":""}],"favorite":false,"playlists":[]}` | 把歌加进转存队列；带 `favorite` 或 `playlists` 时入库后再点亮收藏、写进那些歌单 |
| `POST /api/acquire/tasks/retry` `{"id":""}` · `POST /api/acquire/scan` · `POST /api/acquire/missing` `{"limit":0}` · `DELETE /api/acquire/tasks` | 重试一首（不带 `id` 重试全部没下成的）；通知曲库扫描；把缺歌清单排进转存队列；清掉已完成的 |
| `POST /api/online/prepared` `{"songs":[{"key":"","title":"","artist":""}]}` | 一批在线歌的预载情况，最多 40 首：`state` 为 `ready`、`asking` 或 `dead`，`as` 是实际要用的那一份（`source`、`origin`、`key`） |
| `GET /api/comments?title=&artist=\|online=&tab=&offset=` · `GET·PUT /api/comments/settings` `{"on":true,"covers":true}` | 一首歌的网易云热评，一页；热评开关，`covers` 为翻唱的歌找原唱的热评 |
| `GET / POST / DELETE /api/sources/netease/account` | 网易云登录状态 / 用浏览器的 MUSIC_U 登录（`cookie`）/ 退出。返回里的 `prefer_vip` 是「会员优先」开关 |
| `PUT /api/sources/netease/prefer` `{"prefer_vip":true}` | 会员优先，默认开启：网易云搜到可播版本时，最多多等 1 秒再用其他免费音源。返回同上 |
| `POST / GET / DELETE /api/sources/netease/qr` | 取二维码内容 / 查扫码进度（waiting、scanned、expired、done）/ 取消 |
| `GET·POST·DELETE /api/feiniu` · `GET /api/feiniu/discover` | 飞牛音乐登录与查找 |

## MV

音乐文件夹（用音乐服务器当曲库时也算）和「MV 文件夹」里的视频，按文件名配到歌上。歌曲数据里没有「有没有 MV」的字段：先取一次编号清单，界面只查编号在不在里面。清单带 ETag，没变时返回 304。

| 接口 | 说明 |
| --- | --- |
| `GET /api/mv` | 有 MV 的歌 `{"rev":"…","tracks":[12,98]}`，没有就是空数组 |
| `GET /api/mv/{track}` | 这首歌的视频 `{"items":[…]}`，第一个是默认的。字段见[契约](openapi-client-v1.yaml)里的 `MV`，不含目录 |
| `GET /api/mv/{track}/stream?v=视频编号` | 原文件，不转码，支持 Range、If-Range、HEAD 和 ETag；省略 `v` 给默认那个。没配给这首歌的返回 404 `no_mv` |
| `PUT /api/mv/{track}` `{"video":7}` | 指定这首歌的 MV，只剩这一个；`0` 是不要，`null` 恢复自动。指定的文件不在了先用自动配的，回来后照旧。返回同 `GET`（管理员） |
| `GET /api/mv/pool?q=` | 按文件名找扫到的视频，最多 50 个，`total` 是一共扫到多少（管理员） |
| `GET·PUT /api/mv/folders` `{"folders":["/vol1/MV"]}` | 「MV 文件夹」，只找视频不收歌。`PUT` 要写整份名单，保存后自动扫描。返回 `folders` 和 `auto`，每项是 `dir`、`videos` 和 `error`（`missing`、`denied`、`empty`，`covered` 是音乐文件夹本身、其子目录，或已包含在启动时指定的目录里）；启动时由 `TRACKFERRY_MV_DIR` 指定的目录在 `folders` 里带 `deploy: true`，保存时略过。此前手动添加的同路径记录仍保留，已被启动目录包含的手动子目录仍随整份名单保存或移除。后台正在扫描文件夹或读取视频信息时另带 `scanning: true`。`auto` 是不用添加、自动会找的音乐文件夹，没配置过时是空数组；Docker 没挂载时写 `missing`。`PUT` 的 `covered` 列出不单独保存的目录，包括音乐文件夹本身、其子目录、启动时指定的目录和其他 MV 文件夹已包含的目录。音乐文件夹的上级目录可以保存，扫描时跳过其中的音乐文件夹（管理员） |

- 三个读取接口在原生端是 `/api/client/v1/mv…`，在电视是 `/api/tv/v1/mv…`。纯听模式也能看。`GET /api/client/v1/ping` 的 `capabilities` 里有 `mv` 才有。
- 管理接口在原生端也有：`GET·PUT /api/client/v1/mv/folders`、`GET /api/client/v1/mv/pool`、`PUT /api/client/v1/mv/{track}`，字段、返回和说明同上，只给全功能管理员，普通成员返回 403 `forbidden`。电视没有管理接口。
- 每个分段请求都核对登录，传到一半退出或被踢下线，十几秒内断开。地址里不带令牌，不能直接交给投屏设备。
- `video`、`audio` 为空或 `duration_ms` 为 0 表示不知道：网盘上的文件不去读，AVI、TS 这类封装读不懂。
- 新扫到的视频要先在后台读过文件头才出现在清单里，第一次扫描后视频多时会分批出现。

## 播放会话

每台设备自己的播放列表，存在服务端，设备只取眼前一段。网页会话和原生端设备令牌都能用，纯听模式也能用；固定令牌不是一台设备，不能用。`GET /api/client/v1/ping` 的 `capabilities` 里有 `play_sessions` 才能用。字段见[契约](openapi-client-v1.yaml)。

| 接口（前缀 `/api/client/v1/play-sessions`） | 说明 |
| --- | --- |
| `POST` `{"key":"","source":{"type":"library"},"track_id":1,"mode":"loop","position_ms":0}` | 建一份，成为当前列表，原来的留作「上一张」。同一个 `key` 重发返回同一份，来源这时读不到也行；那份已经被挤掉或删掉了，返回 `410 stale_create`，不再新建。来源和其他字段见下 |
| `GET` | 这台设备留着的几张，最近用的在前，每张带当前这首 `current` |
| `DELETE` · `DELETE /{id}` | 清掉这台设备的全部；删一张。不存在也返回 204 |
| `POST /{id}/restore` | 放回一张，成为当前列表，停在原来的歌和进度。不会自动出声。另带 `source`、`follow`，会话以后没了时照它们能重建整份：没改过的是原来的来源；手选的和改过的是 `songs`，按现在的顺序给出全部歌，移出过的不在里面 |
| `GET /{id}/window?around=条目号&before=50&after=200` | 某一条前后的一段，省略 `around` 时以当前这首为准，一次最多 500 首 |
| `GET /{id}/window?from=第几首&limit=100` | 按位置取，从 0 数。会循环时超过总数的部分是下一轮 |
| `GET /{id}/find?q=` | 在整份里按歌名、歌手和专辑找，返回前 100 个和总数 |
| `GET /{id}/order` | 整份顺序，二进制，供设备断网后接着放 |
| `POST /{id}/ops` `{"rev":0,"check":"","ops":[…]}` | 按顺序做一批操作，最多 200 个。`rev`、`check` 是手里那份列表和窗口的，都是上次返回里的 |

来源 `source`，创建和插入都能用。展开的歌和顺序与 `/api/here`、音箱放同一来源时一样，不限首数；不认识的字段返回 400：

| `type` | 参数 |
| --- | --- |
| `songs` | `songs`：手选的歌，每首给 `id` 或 `online`。`dealt`：已经是打乱好的顺序，随机模式下这一轮照着放 |
| `library` | 全部歌曲。`sort`：省略、`added`、`name` |
| `album` · `artist` | `id`：专辑编号或歌手名。专辑可加 `sort=title` |
| `folder` | `id`；`recursive`：是否含子文件夹，省略时本层没有歌才含；`sort`：`source`、`title`、`added`，省略时看文件夹的设置 |
| `favorites` | 新收藏的在前。`source`：只看一处；`only=library`：只要曲库有的 |
| `playlist` · `chart` | `id`：本地或曲库的歌单、榜单 `chart:…`、在线歌手 `artist:…`、在线专辑 `album:…`；`only=library` |
| `search` | `q`：搜到的全部，不只是显示的 50 首。同名的只留第一首，点了哪首就留哪首 |
| `shelf` | `seed`：随手翻到的一整轮，同一个数是同一轮。不放设为不参与随机的 |
| `random` | 随机的一整轮，总是随机模式。`pool=favorites` 从收藏里挑，没有收藏就从曲库挑 |
| `output` | 接过另一台输出正在放的整份，从它放到的那首开始，字段同接力的 `from`（`output`、`run_id`、`revision`、`entry`、`swap`）。要有控制家庭设备的权限；来源已经换歌返回 `409 moved` |

创建时的其他字段：

- **从哪首开始**：`start`（来源里的第几首，从 0 数）、`track_id`、`ref`（歌单和文件夹里每首的 `ref`，和 `/api/here` 给的一样）、`online` 给一种就行。都不给、也没给 `position_ms` 时（给 0 也算给了），设了「接着上次放」的列表接上次，返回 `resumed`；其他列表由模式决定。文件夹带 `from_start` 就不接上次，按顺序从头放。
- **`mode`**：列表设了按顺序放的，以列表的为准。`shelf` 用随机模式时，这一轮仍沿着翻到的顺序往下，下一轮才打乱。
- **`follow`**：放完接一整轮随机的，接不接、从曲库还是收藏挑看设置。单点一首时用。这些歌的 `kind` 是 `auto`；中途设为不参与随机的，`playable` 变成 `false`。
- **`list`**：给手选的歌起的名字，不填就用来源的名字。返回里的 `list` 是列表名；有 `playlist_id` 就按它上报歌单进度。

操作：

| `op` | 参数 |
| --- | --- |
| `at` | `slot`、`round`、`position_ms`、`seq`、`paused`：设备放到了哪。`seq` 从 1 递增，不大于已收到的就丢掉；重开后从返回的 `seq` 接着数 |
| `insert` | `key`、`where`（`next` 下一首，`end` 队尾）、`source`（和创建时一样）。已在列表里的挪过来 |
| `remove` | `key`、`slot`。删正在放的那首时换到下一首，从头放；后面没有了就停。看返回的 `step` |
| `move` | `key`、`slot`、`after`（挪到哪条后面，-1 是最前） |
| `swap` | `key`、`slot`、`song`：换成同一首歌的另一个版本，位置和进度不变 |
| `mode` | `key`、`mode`：`order`、`loop`、`shuffle`、`one` |
| `clear_upcoming` | `key`：只留正在放的这首 |

- **窗口里的歌**：除来源给的资料外，专辑编号在 `album_id`，没有就省略。
- **条目号** `slot` 在一份会话里不变也不重用，操作都按它指认。不知道条目号时（刚插入的，或重建后不在窗口里的），用 `entry` 代替 `slot`、`after_entry` 代替 `after`，写 `{"id":1}` 或 `{"online":""}`，做到这一步时再找；找不到就在 `gone` 里记 -2，不做。`round` 是第几轮，窗口里比当前大 1 的是下一轮的歌。
- **重发**：除 `at` 外每个操作都要带 `key`（最长 64 字节），同一个 `key` 只做一次，服务重启后也认得，每份会话记最近 20,000 个。插入的歌、清空的列表都不会因为晚到的重发再来一次；重发插入时不再去读来源。创建用的 `key` 至少记 30 天。
- **`step`**：每次操作都返回，只说这一次请求该怎么出声。客户端收到后当场照做，不用存：
  - `keep`：不用动。除了删掉正在放的那首，其他请求一律是它，放回和重启之后也是。
  - `play`：正在放的那首被删了，换到 `at` 这首从头放；原来暂停着就仍然暂停。已经在放 `at` 这首时不用重来。
  - `stop`：后面没有了，停下，`at` 只是停在哪，列表空了是 -1。
  - 没收到答复就用原来的 `key` 重发，得到的 `step` 和第一次一样，服务重启后也是。一批里有几个操作时给的是合起来的结果。
- **`rev`**：歌或顺序每改一次就变大。对不上不拒绝：操作都指向固定条目，按收到的先后执行，后到的生效。手里的列表旧了、列表被改了或有条目不在了，返回里就带新的 `window`；没带就表示手里的还能用。
- **`check`**：返回里有 `window` 就有它，是「哪些歌能放」的版本号，全部会话共用，和取的是哪一段无关。客户端只存、只比较是否相同，不解析：
  - 每次操作（包括定时报位置）原样带上。对不上时，返回里就带当前这首前后的新 `window` 和新 `check`，换掉手里的。没带 `window` 就是没变，继续用原来的 `check`。
  - 手里拼了几段时，新来的 `check` 和原来的不同，别的段就可能旧了，丢掉，用到时再取。
  - 曲库内容或收藏、不参与随机的范围、线上放不了的歌变了，或者服务重启过，它才变，所以偶尔会多给一次窗口，歌却没有变化。不带就只按 `rev` 判断。
- **条目不在了**：返回 200，`gone` 列出条目号，同时带新窗口。`at` 报的不是这一轮或下一轮时也这样处理。只含正在放的那首的插入不会动，它的 `key` 在 `playing` 里。同一次登录开了两个标签页时，正在放的那首可能被另一页删掉：这边报位置得到 `gone`，`step` 是 `keep`，把这首放完，再从 `at` 接着放。
- **整批核对**：有一个操作写错就返回 400，一个都不做。
- **放不了的歌**：`playable` 为 `false`，`why` 是原因。建会话和插入时曲库里已经没有的会跳过，数量在 `skipped`。
- **曲库变过以后**：换了编号的歌都按原来的路径找回（同一路径、同一歌名，从曲库消失不超过 30 天），条目号、顺序和删除都不变；找不回的留在原位，`playable` 为 `false`。没手动改过的列表仍有一半以上不在时，按来源重新展开，正在放的接着放；来源读不到时先不动，等下次曲库再变。删过、挪过、插过、换过版本或清空过的列表不重新展开，手选的歌也不。换播放模式不算改过。列表变了 `rev` 就变大。
- **大小**：请求体最多 16 MB，不限歌曲数。一批操作里要插入几份整份来源时，合计最多 100 万首，接别的输出的（`output`）也算，同一份来源插几次就算几次，超出返回 `400 too_many_songs`，一个都不做；只插一份不受限。歌一次传完，不分批：要么整份建好，要么什么都没有。只传编号时 17 万首约 2.3 MB。
- **`saved`** 为 `false` 表示最近一次没写进数据库，会自动再试，不影响播放。
- **会话没了和请求过期**：`404 no_session` 是这份会话没有了，或不是这台设备的：丢掉手里的编号，要接着放就用**新的** `key` 重建。只认 `error` 里的 `no_session`，不要只看状态码：`POST /{id}/ops` 插入的来源找不到时也是 404（`no_list`、`no_folder`、`no_charts`、`empty`），会话还好好的，只是这一批没做，告诉用户就行。`410 stale_create` 只在创建时出现：这个 `key` 早就建过，那份后来被挤掉或删掉了，这是一次晚到的重发。把这个请求丢掉就好，不重试，不换 `key` 再建，也不动正在放的列表。
- **放完和切歌由设备自己决定**，再用 `at` 报上来，不等服务端：
  - 自己放完：`order` 到最后一首就停；`loop`、`shuffle` 接着放窗口里下一轮的歌，只有一首时停；`one` 重放这首。
  - 用户按下一首：`one` 也去下一首；`order` 在最后一首停下；只有一首时回到开头。
  - 用户按上一首：放过 4 秒先回到开头。`order` 在第一首时回到开头；其他模式去**这一轮**的最后一首，它常常不在手里的窗口里，用 `GET /{id}/window?from=<total-1>&limit=1` 取，报 `at` 时带当前的 `round`，不是 `round-1`。
  - `playable` 为 `false` 的跳过，整段都放不了时要停下，不要一直找。
- **接着取窗口**：切歌、进入下一轮时 `rev` 不变，答复里也不带窗口。手里后面剩得不多时，自己取 `GET /{id}/window?around=条目号`。进了下一轮要先报 `at`，再取那一轮的窗口。
- **刷新或重开后**：`GET` 列出留着的几张，或直接用记下的编号取 `GET /{id}/window`，按 `at`、`position_ms` 停在原处，不自动出声；`at` 的 `seq` 从返回的接着数。
- **错误**（`error` 字段）：

  | 接口 | 错误 |
  | --- | --- |
  | 全部 | `401 unauthorized`、`403 forbidden`（固定令牌没有自己的列表）、`503 no_sessions` |
  | 创建 | `400 bad_request`（少了 `key`，或进度无效）、`400 bad_mode`、`409 track_moved`（要开始的那首不在曲库或列表里了）、`410 stale_create`，以及来源的错误 |
  | 操作 | `400 bad_ops`、`400 bad_mode`、`400 too_many_songs`、`404 no_session`；插入时还有来源的错误 |
  | 来源 | `400 bad_list`、`400 unsupported_source`（不认识的来源）、`400 bad_order`、`400 bad_scope`、`400 bad_query`、`400 bad_seed`、`400 bad_pool`、`404 empty`（没有能放的歌）、`404 no_list`、`404 no_folder`、`404 no_charts`、`409 ambiguous_list`（几处有同一个编号的歌单）、`502 lists`（歌单、收藏或榜单没读到） |
  | 取窗口 | `400 bad_window`（参数不是数字，或 `from` 和 `around` 一起给）、`404 no_session` |
  | 查找 | `400 bad_query`、`404 no_session` |
  | 放回、整份顺序 | `404 no_session` |
  | 带请求体的 | `400 bad_json`、`413 too_large` |

`order` 是 `internal/playlist` 的存取格式，小端：`TFPL`、版本字节 `1`、内容、CRC32。内容依次为模式（0 顺序、1 列表循环、2 随机、3 单曲循环）、当前条目号加 1、轮次、下一轮的种子、`rev`、在线歌、条目表、来历、原顺序、打乱过没有（0 没有，后面就不带播放顺序；1 打乱过；2 照来源给的顺序放的这一轮）、播放顺序。数字是 uvarint；条目表和顺序是个数加 int32 数组，条目表里正数是曲库编号，负数 -n 是第 n 首在线歌，0 是已删除。在线歌依次是来源、来源分类、标识、歌名、歌手、专辑、封面（长度加 UTF-8）和时长。来历是「种类、个数」成对，直到条目表用完。

列表只有创建它的那次登录能看到，不出现在其他设备、其他成员和管理员页面，也不写进日志。能直接打开数据库文件或备份的人仍然看得到。

## 列表与榜单

列表的 id：本地歌单 `local:<n>`，网易云歌单的副本 `mirror:<n>`，榜单 `chart:<平台>:<榜>`，在线专辑 `album:<平台>:<id>`、在线歌手 `artist:<平台>:<id>`（平台是 `kuwo`、`netease` 或自己加的服务器 `subsonic-<id>`；歌手是最热的歌，最多 1000 首），收藏 `favorites`。按来源读取的服务器歌单 id 为 `kind~id`。网易云歌单、榜单和在线专辑、歌手只读，改它们会返回 409 `read_only`。

| 接口 | 说明 |
| --- | --- |
| `GET /api/lists` · `PUT /api/lists/home` `{"home":"local\|server"}` · `POST /api/lists/copy-feiniu` | 旧客户端的列表视图及迁移接口；一次性从曲库服务器复制到本地 |
| `POST /api/lists` `{"name":"","source":"local"}` · `PATCH /api/lists/{id}` `{"name":""}` · `DELETE /api/lists/{id}` | 按 `source` 新建，省略时建到本地。本地歌单可改名和删除，同步副本可停止同步 |
| `POST /api/lists/{id}/items` `{"songs":[{"track_id":1}\|{"key":"在线歌"}\|{"title":"","artist":""}]}` · `DELETE /api/lists/{id}/items` `{"ref":""}` | 加歌、删一首（也可以给 `title`、`artist`） |
| `GET /api/lists/{id}` | 一张列表现在的样子：`list`；`entries` 每首带 `state`（`library`、`online`、`missing`），按歌名找的带 `by_name`；半天内确认放不了的在线歌是 `missing` 并带 `why`（原因）；`tracks` 是曲库里有的；`summary` 是三种各几首 |
| `POST /api/lists/playlist-writes` `{"ids":["local:1","feiniu~abcd"],"song":{"track_id":1}}` | 按明确的歌单 ID 批量加入，返回各来源 `targets`，状态为 `changed`、`unchanged`、`skipped` 或 `failed` |
| `POST /api/lists/playlist-writes/batch` `{"ids":["local:1"],"songs":[{"track_id":1},{"key":"在线歌"}]}` | 把多首歌按给出的顺序写入多张歌单，每批最多 2,000 首。返回同上，部分失败写在 `message`。电视端用 `/api/tv/v1/lists/playlist-writes/batch` |
| `PUT /api/lists/{id}/random-exclusion` `{"exclude":true}` | 排除这个歌单里的曲目，只影响音乐自动随机；读回从歌单详情的 `random_excluded` |
| `PUT /api/lists/{id}/listening` `{"ordered":true,"remember":true,"by_title":true}` | 顺序播放一次、共享进度、按名称与数字排序；详情返回 `listening` 和可选的 `resume` |
| `PUT /api/lists/{id}/progress` | 已登录播放端上报 `track_id` 或 `online`、`position_ms`、`finished`、`session_ms` 和 `sampled_ms`。新会话优先，同一会话按采样时间更新，电视随播放心跳报告 |
| `GET /api/lists/{id}/missing.csv` | 这张列表里曲库没有的歌 |
| `POST /api/lists/import` `{"name":"","items":[{"title":"","artist":""}]}` | 一次建好一张本地歌单，最多 2000 首，多的截掉（返回里的 `cut`）。曲库里有的记成曲库的歌，没有的只记歌名，以后曲库补上了自动对上 |
| `POST /api/lists/import/preview` `{"content":"","format":"auto","filename":"","playlist_name":""}` | 导入第一步：解析 M3U8、TrackFerry JSON、CSV 或文本（最大 10 MB），返回每首对上了什么，不写入 |
| `POST /api/lists/import/commit` `{"conflict":"merge\|copy\|replace","include_fallback":true,"playlists":[…]}` | 导入第二步：写入确认过的内容。`include_fallback` 保留曲库没有的歌；预览后歌单变了返回 `409 target_changed` |
| `GET /api/lists/{id}/export?format=m3u8\|json` · `GET /api/lists/export.zip` | 导出一张歌单或 `favorites`；打包全部自建歌单和收藏。读不到的写在响应头 `X-TrackFerry-Export-Skipped` |
| `GET·PUT·DELETE /api/lists/{id}/cover` · `GET /api/lists/covers` | 自选封面，请求体是图片本身，最大 4 MB，没有时返回 204；有自选封面的歌单 id |
| `GET /api/lists/netease` | 同步过来的网易云歌单，和有没有连网易云账号 `linked` |
| `GET /api/lists/netease/mine` | 已连账号里的歌单；同步过的带 `followed`（这里的 id） |
| `POST /api/lists/netease` `{"link":"分享链接或 id"}` · `{"liked":true}` | 同步一张网易云歌单，或者账号的「我喜欢的音乐」。只从网易云往这边拉，每张最多 10,000 首，每天刷新一次；刷新失败时保留原来的，`sync_error` 写明原因 |
| `POST /api/lists/{id}/sync` | 马上刷新一张网易云歌单 |
| `GET /api/charts` | 有哪些榜单，按平台分；`plays` 为 `false` 的平台（QQ）放不了自己的歌，按歌名去别处找 |
| `GET /api/charts/{platform}` | 一个平台的全部榜单，每张带 `summary`；榜单读一次管半小时 |
| `POST /api/charts/{platform}/{key}/save` `{"name":""}` | 把榜单现在的样子存成一张本地歌单，名字可不填 |

## 事件推送

| 接口 | 说明 |
| --- | --- |
| `GET /api/hooks` | 推送目标、可选事件、最近 20 次投递结果（`results`）和每个启用目标最近的正式投递（`last`） |
| `POST /api/hooks` · `PUT /api/hooks/{id}` | 保存目标，字段为 `provider`、`name`、`url`、`events`、`on`，最多 10 个。钉钉和飞书可填写 `keyword`、`signing_secret`。编辑时留空地址保留原地址，留空签名密钥保留原值，设置 `clear_signing_secret` 可清除密钥 |
| `POST /api/hooks/preview` | 传 `event`、`template`，用示例数据渲染预览。通用 Webhook 传 `json: true`，机器人文本可传 `keyword` |
| `DELETE /api/hooks/{id}` · `POST /api/hooks/{id}/secret` · `POST /api/hooks/{id}/try` | 删除目标、换新通用 Webhook 的签名密钥、发一条测试。通用 Webhook 可用 `?event=song.started` 测试已订阅事件，发送示例数据并带 `X-TrackFerry-Test: true` |

`provider` 支持 `generic`、`dingtalk`、`feishu`、`wecom`、`telegram`、`slack`、`discord`。Telegram 使用 `bot_token`、`chat_id` 和可选的 `thread_id`。编辑时留空 Bot Token 会保留原值。机器人地址和密钥不会返回给浏览器。旧配置中符合平台地址格式的目标会自动识别，可在设置里显式选择通用 Webhook。

机器人目标可用 `templates` 为各事件保存自定义文本，例如 `{"song.started":"{{device}} 正在播放《{{title}}》"}`。允许的变量从 `GET /api/hooks` 的 `fields` 读取。模板留空使用默认文案。

通用 Webhook 默认请求体为 `{"event":"song.played","at":"RFC 3339 时间","data":{…}}`。也可以用 `templates` 为各事件保存 JSON 文本，支持任意合法 JSON 值。占位变量写在 JSON 字段值里，例如 `{"type":"{{event}}","name":"正在播放 {{title}}","payload":"{{data}}"}`。单独占一个值的变量保留原始类型，例如 `"{{data}}"` 渲染为对象，`"{{total}}"` 渲染为数字。缺少的字段作为独立值时渲染为 `null`，放入一段文字时渲染为空。可用变量见 `GET /api/hooks` 返回的 `json_fields`。`{{message}}` 是一段能直接读的通知文字，给只认文字字段的推送服务用。

请求头 `X-TrackFerry-Event` 是事件名。`X-TrackFerry-Signature` 是 `sha256=` 加上用这个地址的密钥对实际发送的请求体计算的 HMAC-SHA256 十六进制。

| 事件 | `data` |
| --- | --- |
| `song.started`、`song.finished`、`song.failed` | 音箱确认播放、播完整首或播放失败，带 `device`、`title`、`artist`、`album`、`source`、`from`、`list`。失败还带 `reason` |
| `song.played` | 兼容旧订阅，在发起音箱接管任务时触发。包含相同的曲目信息 |
| `song.missing` | `title`、`artist`；列表里遇到的带 `list`，点歌没找到的带 `said`、`device`、`reason` |
| `command` | `device`、`said`（听成什么）、`intent`（理解成什么）、`decision`、`reason`（怎么处理的）、`title`、`artist`、`source`、`list`、`note` |
| `list.synced` | `id`、`list`、`source`、`total`、`library`、`online`、`missing` |
| `list.sync_failed` | `id`、`list`、`source`、`reason` |

通用 Webhook 以 2xx 为成功。机器人按平台回执判断成功并显示拒绝原因。后台投递遇到临时错误会按 2 秒、10 秒、30 秒的间隔重试，并参考平台返回的 `Retry-After`。队列与最近记录保存在内存中。消息只包含订阅事件的内容，不带音频地址或登录信息。

## 推送音频

让别的程序把一个音频网址推到音箱上播，用法和 Home Assistant 示例见[使用说明](usage.md#推送音频)。默认关闭，关闭时下面带令牌的接口返回 404。令牌写在请求头 `Authorization: Bearer tfpush_…`，它打不开别的接口，登录后的会话也不能代替它。

| 接口 | 说明 |
| --- | --- |
| `GET /api/push/speakers` | 允许推到的音箱 |
| `POST /api/push` | 推一个网址，返回 202 |
| `GET /api/push/jobs/{id}` · `DELETE /api/push/jobs/{id}` | 看插播播到哪一步；停止 |
| `GET·PUT /api/push/settings` | 设置（管理员）：`enabled`、`speakers`（音箱 ID，空为全部）、`max_volume`（插播音量上限，0 不限）、`quiet_from`、`quiet_to`（如 `23:00`、`07:00`，都留空是没有免打扰）、`hosts`（允许的内网 `地址:端口`，最多 20 个） |
| `POST /api/push/settings/token` | 换新令牌（管理员），只返回这一次，旧的立即失效 |

`POST /api/push` 的请求体：

| 字段 | 说明 |
| --- | --- |
| `speakers` | 音箱的名字或 ID，一台或几台 |
| `url` | `http://` 或 `https://` 的音频地址 |
| `title` | 标题，可不填，最多 100 字 |
| `mode` | 必填。`interrupt` 插播，播完接着放原来的歌，最长 3 分钟、8 MB，支持 MP3 和 WAV（其他格式要用带 ffmpeg 的镜像）；`play` 像放歌一样从头播到尾，不限长度 |
| `volume` | 只用于 `interrupt`，1–100，播完还原；不填跟随音箱。超过音量上限时按上限播；不填而音箱当时比上限响，也降到上限 |

`interrupt` 返回的任务格式和[传声](#传声)相同。`play` 返回 `{"targets":[{"device_id","name","run_id","error","note"}],"duration_ms"}`，音箱可能放不了这个格式时写在 `note`。

| 状态码 | `error` | 原因 |
| --- | --- | --- |
| 400 | `bad_mode`、`bad_volume`、`bad_title`、`bad_url` | 字段不对，`message` 里写了怎么改 |
| 401 | `unauthorized` | 令牌不对 |
| 403 | `private_address` | 内网地址还没加进允许的内网地址 |
| 404 | `no_device` | 没有这台音箱，或没有允许推到它 |
| 409 | `quiet_hours` | 现在是免打扰时段 |
| 413 | `too_big`、`too_long` | 插播超过 8 MB 或 3 分钟 |
| 415 | `not_audio`、`format` | 给的不是音频，或格式放不了 |
| 429 | `too_many` | 每分钟最多 30 次 |
| 502 | `fetch` | 连不上音频地址，或对方没给音频 |

## AI 问答（实验性）

见[AI 问答](usage.md#ai-问答实验性)。密钥只写不读，返回里只有 `has_key`。

| 接口 | 说明 |
| --- | --- |
| `GET·PUT /api/ai-mode` | 现在的配置和状态；保存配置。`phrase` 是进入口令；`triggers` 是一句话提问的开头（字符串数组，最多 8 个，每个 2–10 字），空数组关闭，保存时不带则保留原来的 |
| `POST /api/ai-mode/models` · `/test` · `/preview` · `/music/preview` | 列出接口上的模型；问一句试试；试听声音；试一下“找歌与点歌” |
| `GET /api/ai-mode/history` · `/history/{id}` | 最近几轮的运行记录，只在内存里 |
| `DELETE /api/ai-mode/session/{id}` | 结束一台音箱上正在进行的问答 |

## 电视遥控与投放

| 接口 | 说明 |
| --- | --- |
| `GET /api/tv/devices` · `POST` · `PUT·DELETE /api/tv/devices/{id}` | 已配对和等待配对的电视；确认配对 `{"code":"电视上的六位码"}`；改名、撤销 |
| `GET /api/tv/outputs` · `/api/tv/outputs/{id}/snapshot` | 在线的电视和它们在放什么；一台电视现在的列表和进度。投屏的列表超过 20,000 首时返回 400 `large_queue`；加 `from=N` 取从第 N 首（0 起，按列表原位置）开始的 60 首，加 `relay=1` 只返回正在放的那首和 `whole: false` |
| `POST /api/tv/outputs/{id}/commands` · `GET·DELETE /api/tv/outputs/{id}/commands/{command}` | 给电视发一条播放或控制指令，返回 202 和指令编号；`load` 可带 `source`（同音箱的 `play`，含 `library`）或 `from`（同音箱接力）。投屏设备不限首数，配对的电视最多 20,000 首，从播放会话接过来的超长列表从当前这首起带这么多；查它的结果、取消 |
| `GET /api/cast` · `POST /api/cast/scan` · `PUT /api/cast/{id}` `{"on":true}` | 局域网里找到的 DLNA、Chromecast 设备；重新搜索；打开或关掉一台 |

## Android TV

电视服务启用后，网页端口也挂载 `/api/tv/v1/`，供 HTTPS 反代转发。探测响应中 `web` 为真时使用代理地址，媒体和控制请求仍须携带已配对电视的 Bearer 令牌。网页端口、非局域网或带转发标记的配对请求，须由全功能管理员向 `POST /api/tv/devices` 同时提交 `code` 和 `password`。未提供密码返回 `403 tv_password_required`，验证失败返回 `403 bad_password` 并计入限流。密码不会经过电视。局域网直连原有配对流程保留。

Android TV 使用独立的 HTTPS 端口（默认 `18562`）。`/api/tv/v1/info` 用于发现后的探测，`POST /api/tv/v1/pair`、`/pair/status` 和 `/pair/cancel` 用于配对。`/api/tv/v1/shelf`、`/search`、`/playlists`、`/queue`、`/cover/{id}`、`/cover/find?title=&artist=&album=`（没封面的歌按歌名找，直接回图片，找不到回 404）、`/sources`（在线平台和自己加的音乐服务器的名字）、`/brand` · `/brand/image` · `/brand/mark`（全端统一的界面形象预设与自定义 PNG）、`/lyrics/{id}`、`/audio?track=`，以及和网页同一份的 `/online`（搜在线音源）、`/online/albums`、`/online/artists`、`/online/artists/{source}/{id}/albums`（在线专辑和歌手，点开用 `/queue?source=playlist&id=album:kuwo:1287` 这样放）、`/online-lyrics`、`/tech`、`/versions`、`/comments`、`POST /online-prepared`（播放列表的预载情况，和网页的 `/api/online/prepared` 同样），只接受 TV 设备凭据。手机遥控电视时，电视用 `POST /api/tv/v1/sync` 定时报告播放状态并取回待办指令，`GET /pending?command=` 查一条指令是否还在等，`POST /resolve` 把队列里的条目换成歌曲信息。管理员从 Web 端的 `/api/tv/devices` 查看或确认配对，经 `/api/tv/devices/{id}` 撤销。

已配对设备可通过 `GET /api/tv/v1/tracks/{id}/favorite` 查收藏状态，通过同一路径的 `PUT` 设置 `{"on":true}` 或 `{"on":false}`，并用 `POST /api/tv/v1/playlists/{guid}/tracks` 把 `{"track_id":123}` 加入现有歌单。加入成功后返回 `changed`，歌曲已在歌单中时返回 `false`。

榜单和网页同一份：`GET /api/tv/v1/charts` 列出平台和榜单，`GET /api/tv/v1/charts/{platform}` 给每张榜的 `summary`（曲库有几首），`GET /api/tv/v1/charts/{platform}/{key}` 给整张榜。每首带 `state`（`library`、`online`、`missing`）：曲库的歌带 `track`（和 `/queue` 里的歌同样的字段，不带文件路径），在线能放的带 `key` 和 `source`，按歌名去找的带 `by_name`。`POST /api/tv/v1/charts/{platform}/{key}/save` 用 `{"name":""}` 把榜单存成歌单。

`GET /api/tv/v1/queue?source=random` 按[共享列表规则](../design/list-rules.json)返回最多 500 首随机歌曲，供电视在单曲后续播。关闭单曲续播时返回空列表。

`/lyrics/{id}` 带上这首歌的 `offset_ms`，`PUT /api/tv/v1/lyrics/{id}/offset` 用 `{"offset_ms":300}` 改它，范围是 ±60000，正数让歌词提前。这个值和网页共用。

`GET /api/tv/v1/app?abi=armeabi-v7a|arm64-v8a` 说明和服务器同版本的电视应用：`version`、`phase`（空、`download`、`ready`、`failed`）、进度 `done`/`total`、就绪后的 `size` 和 `sha256`，失败时的 `error`。`POST` 同一路径让服务器从 Release 取包并核对签名。就绪后 `GET /api/tv/v1/app/apk?abi=` 下载安装包，响应头 `X-TrackFerry-SHA256` 和 `X-TrackFerry-Version` 给出校验值和版本。

## 账号与系统

| 接口 | 说明 |
| --- | --- |
| `GET·DELETE /api/xiaomi` | 关联状态、解除 |
| `/api/xiaomi/qr`、`/qr.png` | 扫码登录 |
| `/api/xiaomi/password`、`/captcha`、`/captcha.png`、`/captcha/refresh`、`/verify` | 密码登录、图形验证码、身份验证 |
| `POST /api/password` · `PUT /api/me/password` | 改当前登录用户自己的密码（成员与管理员均可用），改完踢掉自己的其他网页会话与原生设备，保留当前设备 |
| `GET·PUT /api/me` `{"name":"客厅 iPad"}` | 这台设备的名字（1 到 20 个字，仅设备自己或管理员可改） |
| `PUT /api/brand` `{"preset":"ferry"}` · `PUT` / `DELETE /api/brand/image` | 仅管理员可切换界面形象（`koi`、`ferry`、`vinyl`、`glass_note`、`cassette`、`headphones`、`soundwave`、`kitten`、`custom`）。内置动画由客户端按名称加载。上传 PNG 最大 2 MB，服务端生成 512×512 主图与 160×160 小标。删除自定义图片只在当前使用它时回退到 `koi`。 |
| `GET /api/me/devices` · `DELETE /api/me/devices/{kind}/{devId}` | 查看或踢下线自己名下的网页会话与原生设备（`kind` 为 `web` 或 `client`） |
| `GET·POST /api/users` · `PATCH·DELETE /api/users/{id}` | 仅管理员：家庭成员列表（含设备数、可管歌单、可管闹钟音箱）、添加成员、改用户名/显示名、停用启用、删除成员。用户名不区分大小写，重复返回 `409 duplicate_username`，`admin` 只留给管理员 |
| `PUT /api/users/{id}/password` | 仅管理员：重置成员密码并立即踢掉其全部网页会话和原生设备 |
| `GET /api/users/{id}/devices` · `DELETE /api/users/{id}/devices/{kind}/{devId}` | 仅管理员：查看或踢掉指定成员名下的设备 |
| `GET·PUT /api/users/{id}/alarm-devices` | 仅管理员：读取或设置某成员可管理闹钟的音箱 ID 列表（`{"device_ids":[...]}`） |
| `PUT /api/lists/{id}/managers` | 仅管理员：指定某张歌单的管理者（`{"user_ids":[...]}`；空数组表示所有人可删改） |
| `GET /api/status` | 运行状态 |
| `GET /api/logs?level=&topic=&q=&limit=` · `GET /api/logs/stream` | 仅管理员：脱敏后的最近日志（默认 200 条，最多 1000）；新日志的实时推送（SSE） |
| `GET /api/diagnostics` | 仅管理员：下载脱敏的诊断包 |
| `GET /api/config/export?settings=1&devices=1&subsonic=1&alarms=1&credentials=0` | 仅管理员：导出配置备份，`credentials=1` 才带登录凭据 |
| `POST /api/config/import` | 仅管理员：导入备份，最大 4 MB。`?dry_run=1` 只预览不写入；导入的闹钟默认关闭 |
| `GET·PUT /api/public-url` · `POST /api/public-url/check` `{"url":""}` | 音箱取歌地址：现在的值和来自哪里（`page` 页面填的、`config` 部署时给的）；保存，`{"empty":true}` 回到部署时的值；“试一下”，按音箱的路径回连一次 |
| `GET·PUT /api/home` · `POST /api/home/token` | Home Assistant 接口的开关 `{"enabled": true}`；换新令牌，只返回这一次 |
| `/api/ha/…` | 给 Home Assistant 用，另有令牌，见[接入 Home Assistant](homeassistant.md) |
| `GET /api/update` · `POST /api/update` | 上次检查结果与安装进度；立即检查 |
| `POST /api/update/install` | 安装最新版本并重启 |
| `PUT /api/update/early` `{"on":true}` | 飞牛应用包的「抢先更新」开关，其他部署方式返回 `409 no_early` |
| `PUT /api/update/proxy` | 设置更新用的代理 `{"proxy": "http://192.168.1.2:7890"}`，空字符串为直接连接 |
