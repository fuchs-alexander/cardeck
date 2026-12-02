# 车机语音键 → Android 默认助手（实验）

## 范围与依据

- 默认 **关**；杂项设置可选 Android 默认助手，只写 CarDeck 自己的偏好。
- 仅转发事件通道 `requestSiri.params.siriAction` 的整数 `2`。
  `1` 是预热，`3` 是松开，二者均不启动助手；`0`、未知或格式错误只记日志。
- 数值语义来自公开镜像中的定义（只引用协议事实，未复制源码）：
  [AirPlayCommon.h，固定版本，1363–1369](https://github.com/45clouds/WirelessCarPlay/blob/51145ef55f8dd9f1cbadd58353cacb5e0ca215e9/source/Sources/AirPlayCommon.h#L1363-L1369)；
  同文件 668 / 1127 行定义命令名和参数名。
- BMW 本地历史日志曾出现 `1 → 2 → 3`，间隔约 743 / 2437 ms
  （`../logs/2026-12-02_10-32-48_8t/main_debug.log:11607–11609`）。
  日志没有标注实际用户动作，不能由此宣称短按/长按行为已验证。
- `requestUI`、`speechActive` 和无描述符 HID 不作为语音键启发式。

## 行为与限制

每条事件连接有独立策略和派发器。按下只启动一次，直到收到松开；
额外设置 1000 ms 启动间隔（本地防抖策略，不是协议要求）。
缺失松开时宁可忽略后续按下，下一条事件连接重置。
最多一个待发/执行任务，不排积助手请求；执行前重查开关和会话。
助手专用代数令牌在 `retireSession()` 的第一步失效，早于可能阻塞的
视频/音频收尾；不依赖较晚才清空的 `currentClient`，不改协议取消状态。
在后台经已有 Shizuku `Shell.exec` 发送固定
`input keyevent KEYCODE_ASSIST`，不指定显示器，不阻塞事件读取线程。
松开只重置本地按键状态，不关闭 Android 助手；不实现助手停止控制。
Shell 失败不重试、不回退到文本或应用启动。
日志“已发送”只说明命令返回成功，不证明助手界面或语音已经开始。

不修改系统助手角色、HFP/SCO、音频路由、时钟或视频。
必须由用户在**手机系统设置**选择默认数字助理。
当前设置面板也运行在车机虚拟屏，没有已有的安全系统设置跳转流程；
因此此补丁只给出手机设置说明，不从车机盲目启动系统设置页。

[Hey Claude for Android（次级资料）](https://github.com/serifdrms/hey-claude-android#why-shizuku)
报告：Claude 的 ASSIST/VOICE_ASSIST Intent 仅打开文本界面，
`ACTION_VOICE_COMMAND` 不支持，而助手键在 Samsung Galaxy A17 5G 上进入语音。
这不是 8T / LineageOS 24 的验证，也不是 Claude 官方接口保证。
此补丁没有 Claude 专属深链；不把文本框出现当作语音成功。
车辆麦克风和 HFP/SCO 由独立工作处理。

Lead 提供的 2026-12-02 设备状态（本任务未访问设备）：
Claude 已被另一会话设为默认助手，
服务 `com.anthropic.claude/.bell.assist.ClaudeVoiceInteractionService`。
稳定 CarPlay 中的两次 HFP 连接请求均以 `PAGE_TIMEOUT (0x04)` 结束，
CarPlay 未断开；`keep_hfp` 已恢复为空，SCO 未开启，未做 Claude 验收。
依据 `../logs/2026-12-02_20-24_8t-hfp-coexist/`。
不能把 HFP 当作已经可用的并行语音路径。

## 验证

TDD 已先运行占位行为：7 个策略/派发/偏好测试全部失败（断言缺失行为），
再实现并通过；设置面板测试先因缺少按钮 ID 断言失败，再补布局及监听器。
覆盖预热/按下/松开、未知/错误类型、默认关、按住重复和快速重按、
异步固定命令、开关/会话变更取消、忙碌去重、执行异常恢复及设置重建。

退休竞态回归：排入助手任务，调用真实 `retireSession()`，
以 Context 的广播注销阻塞早期 cleanup，再运行排队任务。
RED 确认错误地执行 1 次 Shell；入口失效令牌后 GREEN 确认 0 次，
旧令牌在收尾后仍失效，新会话可取得新令牌。
日志：`assistant-retirement-red.log` / `assistant-retirement-green.log`。

本地检查：409 个 quick JVM 测试通过（0 失败/跳过），Spotless、
`lintStandardDebug`（0 错误、124 警告）、`assembleStandardDebug`、
`compileRemoteDebugKotlin` 通过。Native replay 未运行（本补丁不改 Native 协议）。
TDD 的 RED/GREEN 日志位于本机临时目录 `opencode/assistant-*.log`。

未访问设备、未安装。实车验收需在停车状态分别记录：
实际语音键动作与请求值、一次按住只派发一次、
助手是否真正进入收音、当前使用的麦克风和回复路径、
CarPlay 是否继续正常，以及无默认助手/Shizuku 不可用时的行为。
不能仅凭 Shell 退出码通过语音验收。
