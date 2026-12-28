# MyCodex Android 统一 UI、深浅色与无障碍改造规格

## 1. 文档目的

本规格用于指导 MyCodex Android 客户端的统一视觉改造。改造必须同时解决浅色/深色主题、Compose 与原生 Android View 的视觉一致性、不同页面的层级差异，以及屏幕阅读器、键盘、焦点恢复和大字体等无障碍要求。

各阶段必须能够独立构建、测试和真机验收。不得以视觉改造为由重写已经稳定的业务、导航、远程协议或原生无障碍交互。

## 2. 产品目标

改造完成后必须满足：

1. 应用默认跟随标准 Android 浅色/深色模式。
2. 用户可以在“本机设置”中显式选择“跟随系统 / 浅色 / 深色”。
3. Activity、Compose、原生 View 和系统栏使用同一主题结果；跟随系统的启动窗口一致，显式覆盖接受第 4.1 节记录的首帧边界。
4. 主要页面使用统一的颜色、排版、圆角、间距和状态层级。
5. 选中、错误、禁用和连接状态不只依赖颜色表达。
6. 所有核心流程继续支持 TalkBack、键盘、系统返回和焦点恢复。
7. 2.0 倍字体下不裁切关键内容，所有操作仍可到达。
8. 保持此前的产品决定：不显示持久的成功操作反馈。
9. 每一阶段都可独立构建、安装和回归，不做一次性大改。

## 3. 视觉方向

视觉语言命名为“Quiet Console / 安静的远程工作台”。

核心原则：

- 使用冷灰中性色建立页面层级。
- Azure 蓝只用于主操作、选中项和焦点。
- 青绿用于连接、可用和成功类状态。
- 红色只用于错误和破坏性操作。
- 通过 Surface 层级、圆角和留白组织内容，减少连续分隔线。
- 阴影只在 Dialog、Sheet 或确实需要浮层感的组件中使用。
- 不把每一项都做成厚重卡片。
- 长技术内容优先保证阅读宽度和自然换行。
- 可见文字、无障碍名称和业务状态保持一致。

## 4. 主题规格

### 4.1 主题模式

| 模式 | 行为 |
| --- | --- |
| 跟随系统 | 默认值；使用标准 Android `uiMode` 决定浅色或深色 |
| 浅色 | 忽略当前系统模式，固定使用浅色 Compose 与原生主题 |
| 深色 | 忽略当前系统模式，固定使用深色 Compose 与原生主题 |

主题偏好使用项目已经依赖的 `SharedPreferences` 保存，不新增 DataStore 或主题状态框架。

应用启动时必须先解析最终主题，再创建页面内容。Activity 原生主题和 Compose `MaterialTheme` 必须使用同一个结果。

启动窗口与 Activity 分开处理：

- 跟随系统模式：所有支持版本都使用 `values` / `values-night` 资源，使启动窗口与系统模式一致。
- 显式浅色/深色覆盖：所有支持版本都在 Activity 创建前选择固定 Light/Dark style，使 Activity、Compose、原生 View 和系统栏一致。
- 显式覆盖与系统模式相反时，starting window 允许短暂沿用系统模式。应用不调用包级 `setApplicationNightMode()`，避免目标 HyperOS 留下压住系统配置的应用夜间模式覆盖。

若未来需要在显式覆盖下严格保证零闪屏，再单独评估 AppCompat、SplashScreen 或启动架构；当前不为该边界增加依赖或双 Launcher。

### 4.2 原生主题资源

至少需要：

- 更新 `app/src/main/res/values/themes.xml`
- 新增 `app/src/main/res/values-night/themes.xml`
- 提供可被显式选择的浅色和深色原生主题
- 保持 Manifest 中的默认主题可按资源限定符跟随系统

两个原生主题都必须定义：

- 窗口背景
- `colorAccent`
- 状态栏和导航栏颜色/透明策略
- 状态栏和导航栏图标明暗
- 原生 Button、EditText、Ripple 和禁用态所需的基础属性

项目继续使用现有 edge-to-edge 方案。浅色和深色下都必须验证系统栏图标对比度。

### 4.3 浅色配色

| Material 角色 | 色值 |
| --- | --- |
| `primary` | `#245EA8` |
| `onPrimary` | `#FFFFFF` |
| `primaryContainer` | `#D7E3FF` |
| `onPrimaryContainer` | `#001B3F` |
| `secondary` | `#38656F` |
| `onSecondary` | `#FFFFFF` |
| `secondaryContainer` | `#BCEBF5` |
| `onSecondaryContainer` | `#0A2025` |
| `tertiary` | `#376B4F` |
| `onTertiary` | `#FFFFFF` |
| `tertiaryContainer` | `#B9F1CD` |
| `onTertiaryContainer` | `#082114` |
| `background` | `#F7F8FA` |
| `onBackground` | `#171A1F` |
| `surface` | `#FFFFFF` |
| `onSurface` | `#171A1F` |
| `surfaceContainerLowest` | `#FFFFFF` |
| `surfaceContainerLow` | `#F5F6F8` |
| `surfaceContainer` | `#F0F2F5` |
| `surfaceContainerHigh` | `#E9ECF2` |
| `surfaceContainerHighest` | `#E1E5EC` |
| `surfaceVariant` | `#E9ECF2` |
| `onSurfaceVariant` | `#5E6573` |
| `outline` | `#767D8A` |
| `outlineVariant` | `#D8DCE4` |
| `error` | `#BA1A1A` |
| `onError` | `#FFFFFF` |
| `errorContainer` | `#FFDAD6` |
| `onErrorContainer` | `#410002` |
| `inverseSurface` | `#2C3036` |
| `inverseOnSurface` | `#F0F1F5` |
| `inversePrimary` | `#A8C8FF` |
| `scrim` | `#000000` |

### 4.4 深色配色

| Material 角色 | 色值 |
| --- | --- |
| `primary` | `#A8C8FF` |
| `onPrimary` | `#003061` |
| `primaryContainer` | `#0D477F` |
| `onPrimaryContainer` | `#D7E3FF` |
| `secondary` | `#A4CBD5` |
| `onSecondary` | `#06363E` |
| `secondaryContainer` | `#28505A` |
| `onSecondaryContainer` | `#C0E9F3` |
| `tertiary` | `#A5D0B6` |
| `onTertiary` | `#113825` |
| `tertiaryContainer` | `#27513A` |
| `onTertiaryContainer` | `#C0ECD0` |
| `background` | `#101114` |
| `onBackground` | `#E7E8EE` |
| `surface` | `#14161A` |
| `onSurface` | `#E7E8EE` |
| `surfaceContainerLowest` | `#0B0D10` |
| `surfaceContainerLow` | `#181A1F` |
| `surfaceContainer` | `#1C1E24` |
| `surfaceContainerHigh` | `#252832` |
| `surfaceContainerHighest` | `#30343F` |
| `surfaceVariant` | `#353945` |
| `onSurfaceVariant` | `#B8BECA` |
| `outline` | `#8D93A0` |
| `outlineVariant` | `#353945` |
| `error` | `#FFB4AB` |
| `onError` | `#690005` |
| `errorContainer` | `#93000A` |
| `onErrorContainer` | `#FFDAD6` |
| `inverseSurface` | `#E7E8EE` |
| `inverseOnSurface` | `#2D3036` |
| `inversePrimary` | `#245EA8` |
| `scrim` | `#000000` |

所有实际使用的文字/背景组合必须通过自动对比度测试，不能只根据表中颜色或目测判断。

### 4.5 排版

继续使用系统 Sans，不新增字体文件。

| 角色 | 字号 | 行高 | 字重 |
| --- | --- | --- | --- |
| `titleLarge` | 20sp | 28sp | SemiBold |
| `titleMedium` | 16sp | 24sp | SemiBold |
| `titleSmall` | 14sp | 20sp | SemiBold |
| `bodyLarge` | 16sp | 24sp | Normal |
| `bodyMedium` | 14sp | 20sp | Normal |
| `bodySmall` | 12sp | 16sp | Normal |
| `labelLarge` | 14sp | 20sp | Medium |
| `labelMedium` | 12sp | 16sp | Medium |

关键内容不得放入固定高度的文字容器。动态长标题、路径、消息和状态说明必须允许换行或滚动到达。

### 4.6 Shape 与间距

Shape：

- `extraSmall`: 8dp
- `small`: 12dp
- `medium`: 16dp
- `large`: 20dp
- `extraLarge`: 28dp

间距：

- 页面水平边距：20dp
- 页面垂直边距：12dp
- 嵌入式控件水平边距：12dp
- Bottom Sheet 内容边距：16dp
- 列表项间距：8dp
- 区块间距：20–24dp
- 基础间距：4 / 8 / 12 / 16 / 20 / 24dp

仅在散落数值已经造成实际不一致时抽取少量常量，不建立通用尺寸框架。

## 5. 组件规格

### 5.1 顶栏

- 根页面可继续使用居中标题。
- 设备详情和设置等动态标题页面必须为长文本保留空间；聊天标题只显示一行，放不下时省略。
- 顶栏使用 `surface` 或 `surfaceContainerLowest`。
- 与内容区之间使用轻量 `outlineVariant` 边线；若表面层级已足够，可省略边线。
- 菜单、返回、会话操作和目标下拉使用图标，“新建”等其他操作保留文字。图标按钮的无障碍名称沿用原来的可见文字。
- 每个操作命中区至少为 48×48dp。
- 页面标题保留 heading 语义。
- 聊天以外的动态长标题优先在两行内完整显示。
- 无障碍名称始终包含完整标题。

### 5.2 底部导航

- 保留当前自定义三项底栏，不迁移到新的导航框架。
- 固定 `92.dp` 改为内容驱动，并保证内容区最小约 72dp。
- 选中项使用 `primaryContainer` 胶囊、`primary` 图标和半粗体标签。
- 未选中项使用 `onSurfaceVariant`。
- 选中状态必须同时由形状、文字样式和语义表达，不能只变颜色。
- 每个 Tab 只有一个可操作无障碍节点。
- 子图标和文字不得形成重复焦点。
- 焦点移动不得自动切页；只有显式激活才切换。

### 5.3 列表与行

列表分为两种：

1. 导航/设置、项目和会话列表：使用分组 Surface，内部使用轻量缩进分隔线；会话按日期分组。
2. 消息：使用有 8dp 间距的轻量内容块。

不得在 `NativeAccessibleActionRow` 外层增加第二个可点击或可聚焦节点。视觉容器只负责背景、圆角、边框和间距。

原生行：

- 标题 16sp。
- 正文 14sp。
- Footer 12sp。
- 内容驱动高度，最小不得低于可用的 48dp 触控目标；常规双行内容目标约为 64–76dp。
- 主标题使用 `onSurface`。
- 正文使用 `onSurfaceVariant`。
- Footer 或可操作提示使用 `primary`。
- 深浅色 Ripple 与当前表面保持可见但克制。
- 单选行左侧画单选图标，节点报告为单选按钮并带选中状态；不再用“已选中/未选中”文字表示。
- 开关行整行一个焦点，读作标题、说明、开关和开/关状态；不再用“已开启/已关闭”文字表示。

### 5.4 状态组件

状态不得全部使用同一中性卡片语义。

| 状态 | 视觉 | 无障碍 |
| --- | --- | --- |
| 普通说明 | `surfaceContainer` | 无强制 live region |
| 加载 | Spinner + 可见加载文字 | polite；Spinner 隐藏重复语义 |
| 空状态 | 中性表面或普通文字 | 可在内容变化时 polite |
| 错误 | `errorContainer` | 默认 polite；只有立即阻断流程且需用户立刻处理的错误使用 assertive |
| 禁用 | 降低表面和文字强调 | 同时移除不可用操作 |
| 成功 | 通过列表、值或页面最终状态体现 | 不增加持久反馈行 |

可以增加一个只负责视觉外壳的 `AppInfoCard` 和一个明确的 `AppErrorMessage`。不得创建承载所有状态和业务动作的万能组件。

### 5.5 表单与按钮

- 每个输入框保留可见标签。
- 错误信息靠近对应字段。
- 主保存按钮统一使用现有原生可访问按钮。
- 原生按钮关闭全大写，最小高度 48dp。
- 主按钮使用 `primary/onPrimary`，同一处只有一个主按钮；次级按钮使用 `primaryContainer/onPrimaryContainer`。
- 禁用按钮使用 `surfaceContainerHighest/onSurfaceVariant`，并移除点击。
- 输入获得焦点不得触发保存、联网、配对或命令执行。
- 页面内容加载必须提供可见加载状态；业务提交期间只禁用重复操作并在触发节点提供必要的非持久 busy 状态，不新增“正在保存/删除”等结果行。
- 业务错误仍需可见；相同错误不得因轮询或重组重复播报。

### 5.6 Dialog 与破坏性操作

- Dialog 内容允许滚动。
- “取消”和明确的破坏性动作始终可到达。
- 删除等不可逆操作继续使用现有确认流程，触发按钮和确认按钮都使用错误色，文字本身说明后果。
- 审批：“允许一次”是主按钮，“允许本会话”和未知选项是次级按钮，“拒绝”是错误色描边按钮，“稍后处理”是文字按钮；朗读顺序固定为稍后处理、拒绝、各种允许。
- 审批详情使用等宽字体；摘要已经是详情中完整的一行时，不再单独显示一遍。
- “同时删除本地历史记录”等复选框整行为一个焦点，子 Checkbox/Text 不形成重复节点。
- TalkBack 自定义删除动作和可见菜单必须进入同一个确认流程。
- 关闭后恢复到原触发项；原项已删除时恢复到下一项、上一项或页面主操作。

## 6. 分页面规格

### 6.1 工作区列表

- 有上次会话时，顶部显示一张 `primaryContainer` 的“继续上次会话”卡片；没有时不显示。
- 项目列表在“项目”标题下，使用一个分组。
- 工作区标题为主信息，路径为次要信息。
- 保留打开、长按菜单、自定义操作、稳定 ID 和焦点恢复。
- 加载、错误、空状态分别呈现。
- 不为每个工作区增加没有业务含义的图标。

### 6.2 会话列表

- 工作区名使用紧凑页面上下文，不使用只有一行标题的高卡片。
- 会话标题为主信息。
- 更新时间、分支和子代理数量为次要元数据；主线不标注，只标注“分叉”和“审核”。
- 按更新时间的本地日期分为“今天”“昨天”“最近 7 天”“更早”，组内保持主机给的顺序，空组不显示。
- 标题搜索只在已加载的会话中进行，不联网；没有结果时显示“没有匹配的会话”。
- 会话有待处理的审批、计划确认或工具输入时，行内显示“待处理”，朗读时紧跟标题。
- 长标题自然换行；不能依赖固定行高。
- 归档、删除、重命名、子代理等继续作为同一行的自定义操作。
- 删除后不显示持久成功提示，焦点落到可预测的相邻项。

### 6.3 聊天

- 使用全宽消息卡，不使用狭窄左右气泡。
- 用户消息使用 `primaryContainer`。
- 助手消息使用 `surface` 和 `onSurface`，正文 16sp，是页面中最清楚的文字。
- 系统/工具消息使用 `surfaceContainer` 和 `onSurfaceVariant`，正文 14sp。
- 错误消息使用 `errorContainer`。
- 每条消息保留可见角色标签；颜色不是唯一角色信号。
- 消息的复制、折叠和其他现有操作继续挂在同一消息节点。
- 用户和助手消息超过 600 个 UTF-16 单位或至少 16 个换行才折叠，折叠时显示 12 行；其他消息仍为 120 个单位或 6 个换行，显示 6 行。
- 最新一条助手回复默认展开，出现更新的回复后也不自动缩回；读者自己的展开/收起优先。
- 停在末尾时，内容变长或键盘弹出后仍停在真正的末尾；正在看历史时位置不动。
- 离开聊天再返回时，恢复阅读位置和每条消息的展开状态，期间来了新消息也一样。
- 消息视觉折叠或截断时，TalkBack 仍必须获得 `message.accessibilityText()` 的完整内容。
- 跳到底部操作至少 48×48dp，并提供简短无障碍名称。

### 6.4 Composer

- 添加、输入框和发送放在同一个 24dp 圆角的 `surfaceContainer` 容器里，容器带边线，输入框自身没有下划线；聚焦时容器边线变为 2dp 主色。
- 正常宽度可保持输入框、附件和发送同行。
- 紧凑宽度、分屏或大字体时，输入框独占第一行，附件和发送位于第二行。
- 附件使用“＋”图标，发送使用主色圆底的向上箭头；两者的无障碍名称不变，命中区至少 48×48dp。
- 任务运行时，容器上方显示整行的“正在运行 · 停止”，带停止图标，使用中性底色。
- 保留原生 `EditText`、IME 发送、输入焦点和辅助功能焦点恢复链。
- 不在本阶段迁移到 Compose `TextField`。

### 6.5 附件 Bottom Sheet

- 图片、文件、插件和技能入口使用有明确边界的 tonal tile。
- 每个 tile 只有一个点击和无障碍节点。
- 顶层提供显式关闭操作。
- 子页保留“返回”。
- 搜索过滤结果为空时显示“没有匹配结果”。
- 加载、错误、空状态遵循统一状态规格。

### 6.6 Profile、设备与 Windows 设置

- 当前设备信息使用紧凑的 `primaryContainer` 卡片。
- 真实入口放入统一分组 Surface。
- “本机设置”用于主题模式和真实的本机偏好。
- 尚未实现的“诊断”先隐藏，不保留无行为的可点击占位行。
- Coding 与 Windows 设置使用同一 Section Heading 外观和 heading 语义。
- 两套设置页的主保存动作统一为原生可访问按钮。
- 选择项标题只显示选项名称，选中状态由单选图标和节点的选中语义表达。
- 电脑、账号、会员和本机设置页使用分组卡片；解除配对、解绑、注销等操作使用错误色，并保持原来的确认流程。
- 所有 `enabled` 状态必须透传到原生行，禁用时节点不得继续报告可点击。

## 7. 无障碍硬性门槛

任何阶段若违反以下条目，不得进入下一阶段。

### 7.1 名称与结构

- 每个可聚焦或可操作控件有一个简短、明确的名称。
- 不在名称中重复“按钮”“标签页”等系统已播报的控件类型。
- 父节点已经描述整项时，子图标和文字不重复暴露。
- 页面和设置区标题使用 heading 语义。
- 状态不能只通过颜色、位置、图标或动画表达。

### 7.2 显式操作

- 焦点、选中、悬停和屏幕阅读器浏览不得触发联网、保存、命令、页面切换或删除。
- 真实工作只能由点击、双击、Enter、Space、IME Action 或明确菜单命令触发。
- 删除等破坏性动作必须进入确认流程。

### 7.3 焦点与返回

- 系统返回与可见返回执行同一层级导航。
- 返回前保存来源项的稳定 ID 和列表位置。
- 返回时先滚动到目标，再恢复普通焦点和辅助功能焦点。
- 焦点只恢复一次，不触发任何业务操作。
- 原项不存在时使用稳定的相邻项或页面主操作作为回退。
- Dialog 和 Bottom Sheet 不得形成无法退出的焦点陷阱。

### 7.4 尺寸、字体和对比度

- 所有独立操作目标至少 48×48dp。
- 普通正文对比度至少 4.5:1。
- 大号文字、图标、焦点轮廓和必要控件边界至少 3:1。
- 1.0、1.3 和 2.0 倍字体下无文字重叠或不可达操作。
- 高字体缩放时允许布局换行和页面滚动，不以裁切维持固定高度。

### 7.5 动态状态

- 加载和错误可见且可被辅助技术感知。
- 错误默认使用 polite；只有立即阻断流程且需用户立刻处理的错误使用 assertive。
- 相同状态不得因轮询或重组重复播报。
- 成功不创建持久反馈行；可见内容本身应反映最终结果。
- 业务操作期间禁用触发控件并防止重复请求；必要的 busy 语义附着在触发节点，完成后立即移除。
- 成功后不得遗留空 live-region 节点。
