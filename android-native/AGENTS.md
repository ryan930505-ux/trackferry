# android-native 复刻约定

> 先读仓库根目录的 `AGENTS.md`。设计一致性的完整说明见 `design/parity/README.md`。

## 硬约束

- **不得手写颜色、尺寸、字号**：一律引用 `DesignTokens.kt`；缺的先加进 `design/tokens.json` 再运行 `python3 design/generate.py`。`DesignTokens.kt` **不得手改**。
- **逐源码复刻底层组件**：页面背后引用的每一个 `web/src/components/*.tsx` 都必须逐文件读完再复刻，严禁脑补字段、自造文案或删减交互。
- **元素打标记**：做一个界面就给对应元素打 `Modifier.spec(id, radius, font, padLeft, padRight)`，并让 `SpecParityTest` 覆盖这一页。

## 验证

在仓库根目录运行 `scripts/verify.sh design android`，布局差异由 `SpecParityTest` 报出来。没通过不说“已完成”或“基本一致”。
