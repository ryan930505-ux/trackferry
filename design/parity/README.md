# 设计一致性：网页是基准，原生端照它复刻

“像不像”不靠眼睛判断，交给下面这些机器检查。网页（PWA）是唯一基准；原生端（`android-native`、`windows-native`）只照着这里生成和测出来的数据做。

| 检查 | 管什么 | 基准文件 | 何时自动跑 |
| --- | --- | --- | --- |
| `parity.mjs tokens` | 每套主题的颜色：浏览器按 `app.css` 实算，和 `design/tokens.json` 核对 | `design/tokens.json` | 提交时，改了 `app.css`、`theme.ts`、`tokens.json` |
| `check_generated.py` | 各端令牌代码确实由 `generate.py` 从 `tokens.json` 生成，没人手改 | 生成的 `DesignTokens.kt` 等 | 提交时，改了令牌或生成文件 |
| `parity.mjs spec` | 关键元素的位置、尺寸、圆角、字号、字重：浏览器在 412×915 手机视口里实测 | `spec.json` | 推送时，改了 `web/src`、`design/`、`cmd/demo` |
| `parity.mjs shots` | 整页截图逐像素比 | `reference/*.png` | 同上 |
| `literals.mjs` | 原生端写死的 `Color(0x…)`、`12.dp` 只许减不许增 | `literals-baseline.json` | 提交时，改了 `android-native` 的 `.kt` |
| `check_list_rules.py` | 播放列表规则各端一份：随机是真打乱列表、「接下来」怎么排、一次显示多少、单曲跟多少首随机歌、推送带多少首、全部歌曲一页多少首。生成代码没人手改，各端也没另写数字或自己拼列表 | `design/list-rules.json`（`generate_list_rules.py` 生成 Go、TS、Kotlin、C#） | 提交时，改了服务端、网页、手机、电视、Windows、原生核心代码；`scripts/verify.sh` 也跑 |

```sh
(cd web && npm ci)                         # 装 playwright（固定 1.60.0）
node design/parity/parity.mjs all          # 全部核对：先构建管理页，再在 18581 端口起虚构数据演示服
node design/parity/parity.mjs tokens --write   # 网页改了颜色：只改 tokens.json 里对不上的值
python3 design/generate.py                     # 再生成各端令牌代码
node design/parity/parity.mjs spec --write     # 网页改了布局：重写 spec.json
node design/parity/parity.mjs shots --write    # 重写基准截图
node design/parity/literals.mjs [--write]      # 写死数值核对；变少后 --write 锁住
```

已开着演示服时可加 `--base http://127.0.0.1:18561 --no-build`。

## 规则

- 数据全部来自 `go run ./cmd/demo preview` 的虚构内容，比对时演示服不联网（`TRACKFERRY_PREVIEW_OFFLINE=1`），也不放 MV（`TRACKFERRY_PREVIEW_NO_MV=1`，守住没有 MV 时界面不变），页面对外请求一律拦下。**不用真实实例截图**：真实曲库、音箱名、播放记录不能进仓库，数据一直变也没法做基准。真实实例只用来人工目测补漏，发现虚构数据缺的情况（超长标题、大歌单等）就补进 `cmd/demo`。
- 网页有意改了界面：运行 `scripts/verify.sh --accept-ui`，两套基准（全功能和纯听模式）一起更新，同一次提交带上。只会重写真正变了的图。原生端的比对测试随即失败，跟上之后才算完成。
- 网页改类名导致 `targets.json` 的选择器找不到元素，会直接报错，不会悄悄跳过。
- 榜单页会请求真实在线平台，按项目约定不进比对。
- 推荐歌手每次随机抽，截图里遮掉（`mask`），位置尺寸仍在 `spec.json` 里核。

## 安卓端怎么比

`android-native/app/src/test/java/com/trackferry/nativeapp/SpecParityTest.kt` 在电脑的 JVM 上用 Robolectric 渲染 Compose，不用真机，视口和网页一样是 412×915。它读 `spec.json`，逐个元素比位置、尺寸、圆角、字号和字重，允许的误差与 `parity.mjs` 的 `TOL` 一致。覆盖首页、更多、搜索和曲库，纯听模式的同几页读 `local-player/spec.json`。

- `spec.json` 里每个元素的 id（如 `dock.capsule`、`home.play`）就是原生端组件的 `testTag`，用 `android-native/app/src/main/java/com/trackferry/nativeapp/design/Spec.kt` 里的 `Modifier.spec(id, …)` 标上，圆角和字体也由它带出来。
- 失败信息是“`dock.capsule.radius`：网页 31，原生 26”这种，照着改即可。
- 安卓端没有逐像素比截图，`reference/*.png` 只用来核对网页自己。液态玻璃、水面这类两端实现不同的效果靠人看。

```sh
cd android-native && ./gradlew testDebugUnitTest
```

改界面的约定见 [android-native/AGENTS.md](../../android-native/AGENTS.md)。

## 纯听模式

`local-player/` 是纯听模式的同一套基准。`node design/parity/local-player/check.mjs` 核对截图、布局和交互，加 `shots` 或 `interactions` 只跑其中一半；两半都在 `scripts/verify.sh` 里。
