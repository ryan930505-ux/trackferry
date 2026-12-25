# TrackFerry 海报

在仓库根目录运行。脚本复用 `web/node_modules` 里的 Playwright 和本机已安装的 Chromium，用 Homebrew 的 `cwebp` 和 `img2webp` 压缩。字体取自 Windows 客户端的 Noto Sans SC，形象取自网页。渲染时浏览器离线，不用启动服务。

## 先处理截图

只用演示口令，去掉真实对话、点歌记录、账号、地址、设备标识和目录名。原图和中间文件都不要提交。静图和动图的每一帧按同一套规则处理。

- 封面和歌手照先加长虹玻璃效果，列表缩略图、倒影和播放条里的小图也要检查。
- 歌词只保留正在唱的一句，其他行模糊处理。
- 音乐平台图标换成同色的模糊玻璃块。小爱、飞牛和 Subsonic 图标保留原样。

## 换图和出图

把处理好的 PNG 和三段 WebP 动图放在同一目录。每张海报对应一个同名 HTML，模板的 `data-shot` 对应截图文件名，不含扩展名。装框图沿用截图名称，加上 `frame-` 前缀。客户端装框图由 `render.mjs` 的 `clientFrames` 选取。

| 画面 | 截图名（不含扩展名） | 截图尺寸和用途 |
| --- | --- | --- |
| 手机网页 | `m-*` | 780 × 1688，跳过 `m-tv` 和 `m-versions` |
| 电脑网页 | `d-*` | 3200 × 2000，跳过 `d-flow-online` |
| 安卓手机 | `a-now`、`a-library`、`a-charts` | 1440 × 2560，保留完整的 9∶16 画面和上下两栏 |
| Android TV | `t-play`、`t-home`、`t-charts` | 2560 × 1440，只遮住左上角和右上角的系统状态栏 |
| Windows | `w-stage`、`w-library`、`w-now` | 1962 × 1251，按窗口原比例装框，保留标题栏 |

主题墙按夜渡深青、玄墨纯黑、晨雾青、暖宣纸的顺序读取 `themes-1.png` 到 `themes-4.png`。动图只读 `flow.webp`、`lyrics.webp` 和 `library.webp`，宽高比为 16∶10。脚本在 Chromium 中逐帧解码，沿用每帧时长，套上平板框，输出 1200 × 780 的 `motion-*.webp`。

第一项参数是截图目录，第二项是可选的输出目录，后面可以指定要重出的文件名，不带扩展名。

```sh
# 先在临时目录检查整套
node design/posters/render.mjs "$SHOTS" "$OUT"

# 只看改过的几张
node design/posters/render.mjs "$SHOTS" "$OUT" poster-hero poster-android frame-a-now

# 重出三段装框动图
node design/posters/render.mjs "$SHOTS" "$OUT" motion-flow motion-lyrics motion-library

# 检查后写入 docs/images/
node design/posters/render.mjs "$SHOTS"
```

## 图集海报

`gallery-wide`、`gallery-phone` 是首页通往[界面图集](../../docs/gallery.md)的入口图，直接读取 `docs/images/` 里已有的 `frame-*.webp`，不用准备截图。换过界面截图后重出这两张。截图目录填一个空目录即可：

```sh
node design/posters/render.mjs "$(mktemp -d)" docs/images gallery-wide gallery-phone
```

图集有哪些截图写在 `readme/page.mjs` 的 `shots` 里。增减截图后，海报上的“共 32 张”也要改。

## 首页的按钮、功能图和清单

脚本在 `design/posters/readme/`，一条命令重出全部图，并写回首页、使用手册和图集：

```sh
node design/posters/readme/build.mjs
# 只改了文字、按钮或链接：界面局部和结构图沿用已有的 WebP
node design/posters/readme/build.mjs --svg
# 只看图：写到临时目录，不动文档
node design/posters/readme/build.mjs --out /tmp/readme-cards
```

外观照着产品来：中性灰底、圆角 6、细线图标，金色只给「快速开始」和结构图里的服务端。不加发光、渐变、纹理和动效，章节之间用留白分开。

| 要改什么 | 改哪个文件 |
| --- | --- |
| 文字、链接、顺序、截图裁切范围、文档入口、图集截图 | `page.mjs` |
| 没有截图的功能怎么排字，结构图 | `panels.mjs` |
| 配色、图标、按钮 | `kit.mjs` |
| 裁图、收色和压缩 | `shots.mjs` |

- 功能图只裁 `docs/images/` 里现成的脱敏截图。`crop` 是原图坐标，`at` 是显示位置，不到 1.5 倍像素会报错。没有合适截图就在 `panels.mjs` 里排字，不画假界面，不编数字。
- 每组有一两张 `full` 占整行，其余两张一行，所以两张 `full` 之间要放双数。旧锚点写在 `names` 里，不能删。
- 文字和控件是 SVG，中文由 `glyphs.mjs` 转成路径，不依赖字体。界面局部和结构图是 WebP。
- 文字类 SVG 有宽屏深色、宽屏浅色和手机三张，手机图自己跟随系统深浅。不要把宽度和 `prefers-color-scheme` 写进同一个 `media`，GitHub 固定主题时会让手机图出现在宽屏上。小按钮只有深浅两张。
- 半行的截图把说明画在图里；手机上换成只有画面的图，说明另放一张 `cap-*-m.svg`，宽屏上由 1 像素的 `blank.svg` 占位。
- 徽章来自 shieldcn，数字实时。它的字体没有中文，所以标签用英文。
- README 里 `<!-- readme:名字 -->` 标记之间的内容由脚本写入，不要手改。标记以外的文字照常改。
- 首页不用 `<details>`，内容多时放进文档，用图链过去。
- 脚本会跑 `xmllint`，SVG 单张超过 80 KB、WebP 超过 350 KB 或合计超过 3 MB 就报错。SVG 里不要用脚本、外部资源、内嵌图片和 `foreignObject`，GitHub 不会加载。
- 改完在深浅两色、1280、390 和 360 宽下看整页。

## 出图后复查

- 确认日志里没有缺图提示。脚本会跳过缺少的动图，也不会删除旧文件。逐一比对输出目录和 `docs/images/`，防止留下旧截图。
- `print.js` 按电脑网页 1600 × 1000、手机网页 390 × 844 的逻辑坐标遮盖连接地址和署名。放大核对这几处和客户端的状态栏、底栏，再查有没有漏掉的小图标和歌词。
- `poster-library.html` 按 1280 像素宽的预览取三行封面。换图后对齐每行第一张的中心，再检查首屏歌词是否完整、封面和水面是否相接、音箱名称是否可见、流转金线是否沿着曲库命中路径。
- 缩到 360 像素宽看标题，再打开原图看小字、边框和裁切。静图以 350 KB 为目标，最多 600 KB。每段动图最多 3 MB。本次出图合计超过 8 MB 会在写入前停止。
