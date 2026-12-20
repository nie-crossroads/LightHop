# 轻跃 · LightHop

**Android 专用 · 完全离线 · 仅跳过开屏广告 · 固定深色**

[GitHub 仓库](https://github.com/nie-crossroads/LightHop) · 本项目计划公开发行，目前处于 **P0 工程准备**、**P1 只识别、不执行** 与 **P2 受控执行和防误触** 阶段。工程包含主应用和独立包名的受控测试应用。P2 已在一加 Ace 5 上通过受控真机自测：仅对受控测试应用，在复核通过后最多请求一次节点点击，并区分请求提交、未确认与确认成功。V1 主流程（P3 及之后）尚未开始，百度 App、哔哩哔哩、百度贴吧等真实应用尚未适配。贡献或使用代码助手前请先阅读 [AGENTS.md](AGENTS.md)。

## Android 工程（P0 / P1 / P2）

- 技术栈：Kotlin 2.0.20、AGP 8.5.2、Gradle Wrapper 8.7、minSdk 26 / target 34、Compose BOM 2024.09.02、Material 3、Hilt、Room、DataStore。首测设备为一加 Ace 5（PKR110，Android 16）。
- 固定深色 `#101116`，仅首页（授权状态、用途说明入口）与无障碍用途说明页；调试构建额外显示只含计数与原因枚举的调试观测面板。
- 仅 Debug 注册无障碍服务，识别同一调试签名的受控测试应用（versionCode 1）。Debug 点击器只作用于受控测试应用。它复核包名、窗口、锁屏状态、边界和规则期限，并在扫描预算内检查唯一的开屏标记和跳过按钮。只检查控件 ID、类型、位置与可点击状态四项，每次启动最多调用一次 `ACTION_CLICK`。Release 没有已验证目标，不注册服务、不引导授权，也不含点击实现。

常用命令（Windows，已配置 JDK 17+ 与 Android SDK）：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :testapp:lintDebug :testapp:assembleDebug
# 下列命令仅用于已授权的专用测试设备，插桩会切换轻跃的无障碍服务
.\gradlew.bat :app:installDebug :testapp:installDebug
.\gradlew.bat :app:connectedDebugAndroidTest   # 需要已连接并授权的真机
```

P2 修订版在一加 Ace 5（Android 16）上通过 26/26 项真机插桩测试，含受控服务 21 项、首页 4 项、图标 1 项。连续 30 次独立冷启动均只点击一次并确认成功。负例零点击，未确认的请求不计成功。本地单测 109/109 通过。主应用和测试应用的 Debug Lint 均为零错误，仍有警告。详见本地验收记录（`docs/05-roadmap.md`）和图标对比（`docs/icon-comparison.png`）。

## 本地原型与资料

仓库包含主应用和受控测试应用。`prototype/`、`docs/` 和 `examples/` 仅在本地保留，下列路径供已有这些文件的开发者使用。

双击 `prototype/index.html` 进入首次使用。无需网络、服务器或第三方库。页面使用虚构包名和内存数据，不连接手机。进入其他演示可以在地址末尾加下表的片段后刷新。

| 入口 | 可以体验 |
|---|---|
| 首次使用（`prototype/index.html#start`） · `#start` | 默认未授权、未选应用，跳过记录和统计关闭。进入规则页即可新建自定义规则 |
| 回访用户（`prototype/index.html#demo`） · `#demo` | 展示用户选择开启统计后的趋势、排行和应用管理，预计节省时间只用于演示 |
| 混合识别（`prototype/index.html#hybrid`） · `#hybrid` | 选没有预设的应用 → 仅预览 → 取消或逐应用确认。不会给其他应用授权 |
| 规则编辑（`prototype/index.html#rules,editor,permission`） · `#rules,editor,permission` | 编辑控件 ID、类型、位置与检测时间。新增、修改、离线导入后默认关闭 |
| 位置测试（`prototype/index.html#positions`） · `#positions` | 同一 ID 在左侧靠下、右上、左上间切换。出现两个候选时放弃 |
| 原型自检（`prototype/check.html`） | 在本地浏览器运行交互与宽度检查。不能代替 Android 实测 |

轻跃首次使用 · `prototype/start.png`

混合识别预览 · `prototype/hybrid.png`

## V1 范围

- 仅 Android。首测一加 Ace 5，目标为百度 App、哔哩哔哩（B站）、百度贴吧。三款应用均待实机验证。
- 内置优先、自定义补充、未覆盖应用仅在用户明确同意后进入通用预览。须逐个确认，不默认为所有应用开启。
- 仅在已授权启动页检查控件 ID、位置、类型和可点击状态。不读取按钮文字、页面正文、描述或用户私人内容。不截屏，不做 OCR，不用固定坐标。无稳定 ID 时可能无法跳过。
- 应用不联网、不上报、不订阅远程规则。配置和可选统计只存应用内部，禁用备份、迁移与外部导出。正常完整卸载由系统清除私有数据。仅支持主动输入 JSON 示例（`examples/rules.v1.json`），不会主动访问剪贴板或文件。

## 文档

| 文档 | 用途 |
|---|---|
| 01 产品与功能（`docs/01-product.md`） | 用户路径、范围、状态、统计口径 |
| 02 技术与环境（`docs/02-technology.md`） | Kotlin、Compose、工程依赖与构建 |
| 03 架构与规则协议（`docs/03-architecture.md`） | 字段限制、通用预览、状态机、数据与 JSON |
| 04 页面与视觉设计（`docs/04-design.md`） | 交互、深色主题和原型预览 |
| 05 实施与验收（`docs/05-roadmap.md`） | P0–P5 工作和 Android 回归矩阵 |
| 06 产品决策与实机验证（`docs/06-review.md`） | 已确定的需求、首批设备和目标应用 |
| 07 隐私与公开发行验收（`docs/07-privacy-release.md`） | 无障碍访问范围、零联网、私有存储、卸载与迁移 |
