# trackferry 接手须知

小爱音箱的点歌服务：听到点歌后先查自己的曲库，再查线上，然后接管音箱播放。一个 Go 服务端带网页，外加安卓手机、电视、Windows 三个纯原生客户端和 Home Assistant 集成。

这个仓库常有几个 Agent 同时在改。没有上下文时，读完本页就能动手；用到时再看链接的文档，不必通读。

## 一、接手

1. `git status` 和 `git log -5`。不认识的改动是别人正在做的：不回退、不覆盖、不混进自己的提交。
2. 本机有 `.private/HANDOFF.md` 就先读：当前进度、待办、测试机和部署方法都在里面。
3. `scripts/verify.sh --list` 看现在的代码哪些验证过、哪些没有。
4. 按下表找到要改的地方，再读 `docs/architecture.md` 里对应模块的职责。

| 目录 | 内容 | 延伸 |
| --- | --- | --- |
| `cmd/trackferry`、`internal/` | 服务端 | `docs/architecture.md`、`docs/api.md` |
| `web/` | 网页，React + Vite，**各端界面和交互的基准** | |
| `android-native/` | 安卓手机，Compose | 其中的 `AGENTS.md`、`README.md` |
| `android-tv/` | 电视，Compose for TV，只用遥控器操作 | `docs/android-tv.md` |
| `windows-native/` | Windows，WinUI 3 + .NET 8 | 其中的 `README.md` |
| `native-core/` | 安卓和 Windows 共用的 Rust 核心 | 其中的 `README.md` |
| `design/` | 设计令牌、列表规则、一致性检查 | `design/parity/README.md` |
| `custom_components/`、`tests/homeassistant/` | Home Assistant 集成、卡片与测试 | `docs/homeassistant.md` |
| `fnos-app/` | 飞牛应用包 | 其中的 `README.md` |
| `cmd/demo` | 虚构数据的演示服，用于本地预览和设计基准 | |
| `scripts/`、`build/` | 验证、部署、发版 | `CONTRIBUTING.md` |

## 二、多端同步（硬要求）

用户看得见的改动，要对网页、安卓手机、电视、Windows 逐端给结论：**已做**、**不适用（写原因）**或**没做（写进交接的待办）**。只改一端、不提其他端，算没做完。

| 改了什么 | 必须一起改 |
| --- | --- |
| 客户端接口 `/api/client/v1/*` | `docs/openapi-client-v1.yaml`、`docs/api.md`、`native-core`、安卓 `network/ClientApiService.kt`、Windows `Data/HttpTrackFerryApiClient.cs` |
| 电视接口 | `docs/api.md`、`android-tv` 的 `TvClient.kt` |
| 播放列表规则（随机、接下来、每页多少首） | 只改 `design/list-rules.json`，再运行 `python3 design/generate_list_rules.py` |
| 颜色、尺寸、字号 | 只改 `design/tokens.json`，再运行 `python3 design/generate.py` |
| 音源的名字、图标、归类 | 网页 `web/src/route.ts`、安卓 `core/SourceCatalog.kt`、电视 `TvSources.kt`、Windows `Models/SourceNames.cs` |
| 选路、音质、权限、队列、歌词时间轴 | 先在 `native-core/testdata/` 加用例，再改 Rust 和各端调用 |
| 网页布局或外观 | `scripts/verify.sh --accept-ui` 一次更新全部界面基准，逐张看过；安卓跟到 `SpecParityTest` 通过 |

- 生成的文件（首行写着“自动生成”或“不要手改”）不手改。
- 客户端都是纯原生，不用网页套壳。
- 新接口要兼容旧客户端，旧服务端缺字段时客户端不能崩。

**有意的改动当批改彻底。** 改了行为、文案、入口或布局，就在同一批里把用到旧样子的测试、基准、文档和其他端一起改掉，`scripts/verify.sh` 全绿才算完。不留一句“这是预期差异”给下一个人重新查。检查失败时也一样：先判断是界面坏了还是基准过时，当场修完。

## 三、标准流程

1. **说一句要做什么**，然后动手。改之前先读文件，只改必要处，不顺手重构。
2. **改代码**，同时给修好的问题或新行为补测试。测试写行为，不写实现细节、文案和演示数据的数量。
3. **验证**：开发中只跑相关项，如 `scripts/verify.sh go web`。合并或推送前跑完整的 `scripts/verify.sh`。同一仓库的各工作目录共用通过记录，输入相同就跳过。
4. **写更新记录**：用户能感觉到的改动写进 `CHANGELOG.md` 的“未发布”，用户看得懂的话。
5. **改文档**：`docs/` 和 `README.md` 里讲到的行为变了，同批改掉。
6. **汇报**：做了什么、各端结论、`verify.sh` 的真实结果。没验证的写“未验证”和原因，尤其是真机、遥控器、听感这类测试测不到的。
7. **交接**：更新 `.private/HANDOFF.md` 的进度和待办，做完的删掉。

**下面几件事要用户明确说了才做**，上一次同意不算这一次：提交、推送、部署到 NAS、发版、在 Issue 里发言、操作真实音箱。

| 要做的事 | 命令 |
| --- | --- |
| 本地预览 | `go run ./cmd/demo preview`（18561，虚构数据），另开 `cd web && npm run dev` |
| 验证 | `scripts/verify.sh` |
| Windows 试编安装包 | `scripts/build-windows-client.sh --trial <目录>` |
| 部署到 NAS | `scripts/deploy.sh --check` 看连接和现状，确认后 `scripts/deploy.sh` |
| 发版 | `scripts/release.sh x.y.z` → 提交推送 → `scripts/publish.sh`，见 `CONTRIBUTING.md` |

## 四、什么能进仓库

文档截图可以用真实页面。发布前必须脱敏，不得出现域名、内网地址、账号、设备标识、真实对话和点歌记录、目录名。封面、歌手照和音乐平台图标要做模糊处理。测试样例和设计基准仍用虚构数据。出图方法见 [design/posters/README.md](design/posters/README.md)。

拿不准就放 `.private/`，它不会被提交。

| 进仓库 | 不进仓库，放 `.private/` | 哪里都不留 |
| --- | --- | --- |
| 源码、测试、生成脚本和它生成的代码 | 密钥、证书、令牌、账号 | 构建产物和安装包：在 `dist/`，由脚本生成 |
| 给用户和贡献者看的现状说明 | 开发方案、审查报告、交接记录、进度 | 临时文件、试编目录：用完就删 |
| 脱敏的文档截图、虚构的测试样例 | 家里的地址、域名、机器名、部署目录 | |
| 设计基准、共享用例 | 真实对话、日志、诊断包、设备标识、音频地址 | |

- 仓库里要写机器或地址时，用 `<别名>`、`192.168.1.10`、`music.example.com` 这类占位。
- 提交钩子会拦密钥、安装包、日志、超过 3 MB 的文件，以及 `.private/denylist.txt` 里列的词。被拦了就把内容移走，不要绕过钩子；发现新的私有词就加进清单。
- `VERSION` 和 `dist/` 不手改，由发版脚本维护。

## 五、测试的边界

- 自动测试**只连本地假服务**，不访问真实的小米、飞牛、Navidrome、Jellyfin、Emby、Subsonic、在线平台或音箱。
- 不用跳过测试、空用例或放宽断言换通过。测试本身不对就改测试，并说明为什么。

## 六、提交

- 中文 `类型：内容`，32 个汉字以内；类型只有新增、修复、优化、重构、文档、测试、构建、维护、发布。
- 空一行后写正文：改了什么、为什么、怎么验证，每行 40 个汉字以内。先写进文件再 `git commit -F`。
- 不带任何工具的协作署名。
- 只提交自己的改动，按功能分批。`main` 不重写、不强推。
