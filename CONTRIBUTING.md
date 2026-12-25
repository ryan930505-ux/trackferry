# 参与贡献

欢迎提交 Issue 和 Pull Request。报告问题前请先看[问题排查](docs/troubleshooting.md)，并去掉日志里的家庭地址、设备标识和对话内容。较大的改动建议先开 Issue 讨论。

## 目录

```
cmd/trackferry     程序入口
cmd/demo           虚构数据的演示服，本地预览和界面比对用
internal/          后端，各包职责见 docs/architecture.md
web/               管理页（React + TypeScript + Vite），构建后嵌入程序
android-tv/        电视应用（Compose for TV + Media3），见 docs/android-tv.md
android-native/    安卓手机应用（原生 Compose），见 android-native/README.md
windows-native/    Windows 应用（WinUI 3），见 windows-native/README.md
native-core/       安卓和 Windows 共用的 Rust 核心，见 native-core/README.md
design/            设计令牌、列表规则和一致性检查，见 design/parity/README.md
fnos-app/          飞牛应用包，见 fnos-app/README.md
custom_components/ Home Assistant 集成和自带卡片（www/），见 docs/homeassistant.md
tests/             Home Assistant 集成与卡片测试
funding/           赞赏进度的兜底数据，见 funding/README.md
build/             发版镜像
scripts/           验证、部署与发版
scripts/hooks/     Git 钩子
docs/              文档与截图
```

## 本地运行

需要 Go（版本见 `go.mod`）和 Node 22。

```sh
(cd web && npm ci && npm run build)
```

```sh
go run ./cmd/trackferry
```

默认数据目录是 `/data`，本地用 `TRACKFERRY_CONFIG` 指向自己的配置文件来更改。改前端时另开 `cd web && npm run dev`，接口会转到 18561。

## 测试

```sh
scripts/verify.sh
```

开发中只跑相关项，如 `scripts/verify.sh go web`。合并、推送或发版前跑上面的完整命令。同一仓库的各工作目录共用通过记录，按内容和工具链复用，每项保留最近 32 份，日志各自保存。入口需要 Python 3.9 以上。

| 检查 | 内容 | 另外需要 |
| --- | --- | --- |
| `go` | gofmt、`go vet`、`go test -race` | Go，缺少 `internal/webui/dist` 时还需 Node 构建网页 |
| `web` | 网页单元测试、类型检查、构建 | Node |
| `page` | 浏览器里实测：设计基准、纯听模式、流转连线、文件夹 | Playwright 的 Chromium |
| `design` | 令牌和列表规则由脚本生成、原生端没有新增写死的颜色和尺寸 | Python 3.9 |
| `native` | 跨端契约，见下一节 | Rust、.NET 8 或更新、JDK 17、Android SDK 36 |
| `android`、`tv`、`windows` | 各端单元测试 | 同上 |
| `ha` | Home Assistant 集成，第一次会下载 Home Assistant 到临时目录 | Python 3.14、uv |

`--list` 只看状态，`--force` 强制重跑指定项（不写名字就全部重跑）。仓库没有开持续集成，缺工具链跑不了的，在 Pull Request 里写明，由维护者补跑。

改 Home Assistant 卡片时运行 `node tests/homeassistant/card/serve.mjs`，打开 `http://127.0.0.1:18602/tests/homeassistant/card/preview.html`，里面是虚构的音箱和曲库；地址参数 `dark=1`、`w=900`、`tab=library`、`idle=1` 切换深色、宽屏、标签和空闲。

测试只用本地假服务，不得连真实的小米、飞牛、Navidrome、Jellyfin、Emby、Subsonic、在线平台或音箱。测试写行为，不写文案、实现细节和演示数据的数量。

## 跨端契约检查

安卓和 Windows 共用 Rust 核心，`scripts/check-native.sh` 保证几边对得上：

- Rust 导出与 C 头文件、C#、Kotlin 的声明一致，契约版本相同。
- 每条策略和队列命令两端都调用了，并且有成功和失败的用例。
- 同一组用例经 JNI 和 P/Invoke 真正跑一遍，结果相同；网页和电视参加歌词、播放模式的共享用例。

新增共享规则时，先在 `native-core/testdata/` 补正常和失败场景，再改 Rust、两端桥接和实际调用。`policy_cases.json` 覆盖策略，`queue.json` 和 `mirror.json` 是按顺序执行的状态变化，`lyrics.tsv` 是公共时间轴，`playback.tsv` 是公共下一首行为。变更跨语言调用约定或必需字段时，同步提升 `contract` 和两端启动检查版本。

发版打包时还会检查 APK 的两种 ABI、JNI 符号和原生库哈希，Windows 构建机用实际打包的 DLL 再跑一遍契约。实际音频设备、系统安装和服务端升级仍需人工验收。

## 提交与推送规则

克隆后执行一次，启用检查：

```sh
scripts/setup-hooks.sh
```

提交说明写成：

```
修复：金鱼在速度变化时抖动

游动相位原来由时间乘以当前速度得到，速度一变相位就跳。
改为逐帧累加，并给速度和幅度加了缓动。

在流转页连续回放十条记录，没有再出现跳变。
```

| 规则 | 要求 |
| --- | --- |
| 语言 | 标题和正文都用中文 |
| 标题 | `类型：内容`，32 个汉字以内，末尾不加标点 |
| 类型 | 新增、修复、优化、重构、文档、测试、构建、维护、发布 |
| 正文 | 必须有。写清改了什么、为什么、怎么验证 |
| 换行 | 标题后空一行；每行 40 个汉字以内；用真正的换行，不能出现字面的 `\n` |
| 署名 | 不带工具自动生成的协作署名 |

多行说明建议写进文件再提交：

```sh
git commit -F 说明.txt
```

本地钩子会检查：

| 时机 | 检查 |
| --- | --- |
| 提交前 `pre-commit` | 私有数据、密钥、安装包和日志、大文件、行尾空格、Go 格式、版本一致；改到时再查令牌、列表规则和原生接口。几秒内完成 |
| 写说明 `commit-msg` | 上表全部规则，以及私有信息 |
| 推送前 `pre-push` | 每条待推送的说明、`scripts/verify.sh`。`main` 不能强推或删除。版本标签须与 `VERSION` 一致，不能移动或删除 |

Pull Request 的标题和说明遵循同样的语言、换行与署名规则。

## 文档截图

文档截图可以用真实页面。发布前必须脱敏，不得出现域名、内网地址、账号、设备标识、真实对话和点歌记录、目录名。封面、歌手照和音乐平台图标要做模糊处理。测试样例和设计基准仍用虚构数据。出图方法见 [design/posters/README.md](design/posters/README.md)。

## 不进仓库的东西

凭据、真实对话、家庭地址、设备标识、音频地址，以及开发方案、审查报告、交接记录这类过程文件，都放 `.private/`；运行数据在 `data/`。两者都被忽略。`docs/` 只写现状。完整的划分见 [AGENTS.md](AGENTS.md#四什么能进仓库)。

想让钩子拦住自己家的域名、地址或机器名，把它们一行一个写进 `.private/denylist.txt`。`scripts/check-private.sh` 可以随时查整个仓库。

## 部署到 NAS 调试

在 `.private/deploy.env` 里写上：

```sh
TRACKFERRY_SSH_HOST=<ssh 别名>
TRACKFERRY_SSH_NAME=<主机名，可选，连到别的机器时停下>
TRACKFERRY_DEPLOY_DIR=<NAS 上的目录>
```

```sh
scripts/deploy.sh --check   # 只看连接、目录和现在运行的版本
scripts/deploy.sh
```

在 NAS 上构建 `trackferry:local` 并重启。不覆盖 NAS 上的 `compose.yaml`、`.env` 和 `data/`，会留下旧镜像 `rollback.tar.gz` 和旧数据库 `data/trackferry.db.before`。

## Windows 安装包

需要一台能用 SSH 登录的 Windows，装好 .NET 8 SDK、Rust（MSVC）和 Inno Setup 6，在 `.private/windows-build.env` 里写明，变量见 `scripts/build-windows-client.sh` 开头。

```sh
scripts/build-windows-client.sh --check          # 构建机连得上、工具齐全
scripts/build-windows-client.sh --trial <目录>    # 试编当前工作区，不碰 dist/
```

构建目录成功后自动删除，失败时留着排查。

## 发版

1. `scripts/release.sh x.y.z`：写好各处版本号、给更新记录写上日期、跑完验证，不提交。
2. 看过 `git diff` 后提交，推送 `main`。
3. `scripts/publish.sh`：先确认 Docker、GitHub 登录和 Windows 构建机可用，再构建各端安装包和镜像、打标签、创建 Release。中断后可以直接重跑，已发布的不会动。四个安装包同时构建，日志在 `dist/.logs`。
4. 飞牛应用中心：在[开发者中心](https://developer.fnnas.com/console)提交 `dist/` 里的两个 `.fpk`，审核通过后再点“发布上线”，见 [fnos-app/README.md](fnos-app/README.md#上架)。

## 版本

采用[语义化版本](https://semver.org/lang/zh-CN/)。升级时需要手动处理的改动进大版本，新功能进小版本，修复进修订版。面向用户的改动请写进 `CHANGELOG.md` 的“未发布”。
