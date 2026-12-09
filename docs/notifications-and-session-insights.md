# 后台通知与远程会话

手机通过现有加密 Relay 连接接收当前电脑的任务事件。会话统计、目标管理和三方额度需要电脑端支持对应远程命令；旧电脑端会显示兼容性提示。

## 功能

- “我的 → 本机设置 → 后台通知”可开启持续接收，分别控制输入、审批、计划请求和任务完成提醒，并选择当前电脑的全部会话或编程、办公各自选中的会话。
- 事件通知仅包含固定状态文字，如“任务已完成”“需要你的回答”，不包含会话名、问题、目标正文或代码。标准通知正文和无障碍事件文字保持一致。点击通知进入对应会话，不自动批准请求或提交输入。
- 编程、办公共用原生文字发送按钮，可按文字查找并执行无障碍点击。文字及无障碍名称为“发送”，提交期间为“发送中”且禁用。按钮高度至少 56dp，宽度随文字适应。
- “回车发送”默认开启并持久保存，两个模式共用。开启时回车发送、Shift+回车换行；关闭时回车换行。发送按钮继续可用。
- 每条会话的读屏操作菜单和长按菜单提供“统计”“目标”。统计包含模型、推理强度、上下文窗口、累计与最近一轮 Token，以及目标状态、预算、已用 Token 和耗时。缺失值显示“暂无数据”，真实零值显示零。
- 目标支持查看、设置、替换和清除。目标为 6 至 4000 字符；预算以万 Token 为单位，可留空，支持小数且最多 1000 万。替换和清除需要确认。设置成功立即启动指定会话并打开聊天，停止沿用会话停止功能。电脑正在执行或压缩时拒绝修改。
- 目标的后台通知仅在完成、预算用尽、阻塞或最终失败时发出，中间轮次不发送系统完成通知；审批和提问仍按原规则提醒。
- “我的 → 用户中心”展示官方账号用量和当前三方提供商的名称、套餐、额度、单位、查询时间及状态。提供商未返回的数值不冒充零。手机只请求已在电脑认证中心配置并启用的查询，不接收密钥或查询脚本。

## 模块结构

| 模块 | 职责 |
| --- | --- |
| [BackgroundNotificationModels](../app/src/main/java/com/mycodex/mobile/notifications/BackgroundNotificationModels.kt) | 通知设置、事件过滤、固定状态文字和跳转目标 |
| [BackgroundNotifications](../app/src/main/java/com/mycodex/mobile/notifications/BackgroundNotifications.kt) | 通知类别、显示与撤销、按电脑保存跟踪及去重状态 |
| [BackgroundNotificationSettingsContent](../app/src/main/java/com/mycodex/mobile/notifications/BackgroundNotificationSettingsContent.kt) | 本地测试通知、接收设置、系统通知与电池设置入口 |
| [RemoteTaskForegroundService](../app/src/main/java/com/mycodex/mobile/relay/RemoteTaskForegroundService.kt) | 前台服务、Relay 事件接收及重连后的任务和目标快照 |
| [RemoteConnectionMonitor](../app/src/main/java/com/mycodex/mobile/relay/RemoteConnectionMonitor.kt) | 连接状态观察和失败退避重试 |
| [MainActivity](../app/src/main/java/com/mycodex/mobile/MainActivity.kt) / [MyCodexApp](../app/src/main/java/com/mycodex/mobile/MyCodexApp.kt) | 通知入口、会话导航和应用生命周期 |
| [ComposerPreferences](../app/src/main/java/com/mycodex/mobile/coding/ComposerPreferences.kt) / [CodingComposer](../app/src/main/java/com/mycodex/mobile/coding/CodingComposer.kt) | 回车发送偏好和共享输入区 |
| [AccessibleNativeControls](../app/src/main/java/com/mycodex/mobile/AccessibleNativeControls.kt) | 原生发送按钮、输入法动作和返回会话条目的焦点恢复 |
| [SessionInsights](../app/src/main/java/com/mycodex/mobile/coding/SessionInsights.kt) / [SessionInsightsDialog](../app/src/main/java/com/mycodex/mobile/coding/SessionInsightsDialog.kt) | 有界协议解析、预算转换、统计展示和目标操作 |
| [CodingScreens](../app/src/main/java/com/mycodex/mobile/coding/CodingScreens.kt) | 编程、办公会话菜单与返回焦点 |
| [GoalNotificationModels](../app/src/main/java/com/mycodex/mobile/notifications/GoalNotificationModels.kt) | 目标终态文字和中间轮次过滤 |
| [ProviderUsage](../app/src/main/java/com/mycodex/mobile/account/ProviderUsage.kt) / [UserCenter](../app/src/main/java/com/mycodex/mobile/account/UserCenter.kt) | 三方额度有界解析、十进制精度、展示和刷新 |

后台聊天页暂停历史读取，保留在途发送和发送确认，回到前台再补读。健康连接不额外轮询重连；连接失败后按 5、10、20、40、60 秒退避，保留既有 WebSocket 心跳。

统计和目标通过加密的编程、办公远程命令访问指定会话，关闭页面恢复原条目焦点。额度在打开用户中心或明确刷新时查询。选择、焦点变化和读屏浏览均不触发额外查询。

目标保存和启动分别确认。结果不确定时，“核实上次操作”复用同一操作 ID；已知目标版本冲突时要求刷新。操作 ID 去重仅在电脑进程内有效，电脑重启后应先刷新并检查会话状态。

## 启用与系统设置

1. 配对并连接电脑，保持电脑在线且手机网络可访问 Relay。
2. 进入“我的 → 本机设置 → 后台通知”，点击“发送本地测试通知”并允许通知。点击该通知应返回本机设置。
3. 开启“持续接收后台通知”，检查连接状态，再选择提醒类别和会话范围。
4. 使用“输入请求提醒方式”“任务完成提醒方式”检查系统类别设置。新类别默认高重要性并启用振动；已有类别遵循用户的系统设置，应用不能自行提高其重要性。
5. 按手机系统需要允许后台运行、后台联网及自启动，检查电池优化设置。覆盖安装后重新检查通知权限。

常驻服务通知打开应用；事件通知打开对应会话。系统禁止后台运行、强行停止或终止服务后，需要重新打开应用。本地测试通知只验证显示和点击，不代表电脑连接或长期息屏接收已经通过验证。

## 验证

在仓库根目录运行：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

使用独立测试设备或模拟器执行设备测试。调试包沿用应用包名，应使用独立测试数据：

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

JVM 测试覆盖通知模型、连接退避、共享请求取消、后台历史刷新、三方额度、会话统计和目标协议。设备测试覆盖通知正文及无障碍事件、去重和撤销、发送文字与禁用状态、输入法动作、会话操作菜单和焦点恢复。

| 验收场景 | 预期 |
| --- | --- |
| 后台完成、输入、审批、计划请求 | 固定通知文字；点击进入原会话；已处理请求撤销通知 |
| 前台和范围控制 | 前台沿用页面及音效；关闭类别或排除会话后不额外提醒 |
| 断网和重连 | 恢复后核对待处理请求、已跟踪任务及目标快照，同一事件不重复提醒 |
| 编程、办公的非当前会话 | 菜单可查看统计、设置和清除目标；启动后进入指定会话，关闭页面恢复原条目 |
| 多轮目标 | 中间轮次不发完成通知，终态发出固定提醒；请求提醒保持可用 |
| 三方额度 | 正常、未配置、未启用、超时、失败及切换提供商均显示对应状态，不泄露凭据 |
| 键盘、输入法和读屏 | 可查找并点击发送；回车设置持久生效；焦点移动不触发联网 |
| 息屏与网络切换 | 分别检查 15/60 分钟息屏、系统深度休眠、移动数据及 Wi-Fi 切换下的延迟和电量 |

真实手机与电脑配对、运行时长目标、长期息屏接收和实际读屏朗读仍需端到端验收；编译或单元测试通过不能替代这些检查。

## 边界

- 后台接收只针对当前连接的电脑。切换电脑或解除连接会撤销旧电脑的提醒。
- 关闭“持续接收后台通知”只关闭新增的后台通知；聊天任务原有的消息监测与振动继续生效。
- 重连可恢复待处理请求及已观察到的任务；不保证补齐应用从未在线观察到、又在断线期间结束的所有历史任务。
- 目标完成、预算用尽和阻塞可从持久目标状态恢复；普通执行失败快照仅在本次电脑进程内有效。
- 不在开机后自动启动，不绕过系统强行停止；后台连接会增加电量消耗，厂商冻结策略需真机验证。
- 电脑端复用本机、WSL 和 SSH 的认证路径，额度查询期间切换提供商会丢弃旧结果。手机不提供编辑查询脚本或凭据的入口。
