# 车机语音键 → Android 默认助手（实验）

## 03.12. 增量（未安装）

ICU 字面 `}` 转义修复与令牌式音乐暂停/恢复分开说明：
[ASSISTANT-MUSIC-PAUSE.md](ASSISTANT-MUSIC-PAUSE.md)。
前者由 macOS ICU 直接 RED→GREEN 复现；后者是独立 RAM owner，不复用包名/全局续播。
异常诊断现含阶段/Exception 类名，不含私有 payload。两项均待独立 review 和设备验收。

## 安装/发布硬门禁

**不得单独交付或安装此补丁。必须与 `fix-event-reader-bad-json` 一起集成并验证后交付。**
该修复由另一会话在 `cardeck-eventjson/`、基础 `69592c0` 实现，
当前交付提交为 `8481392`（`origin/fix-event-reader-bad-json`）；
本分支不包含、不重复实现 JSON 修复。
原因：语音请求会触发 Rust 输出非法 `modesChanged` JSON（如 `"speechMode":}`），
旧 event-reader 会因此死亡，视频仍可继续，但后续语音/媒体键失效。
Theme 集成/安装前必须确认该依赖已经包含；不能因为本分支 JVM 检查通过就跳过门禁。

## 范围与依据

- 默认 **开（Android 默认助手）**，用户仍可选择关；只改未保存时的默认值。
  已经显式保存的关继续有效，不迁移/重写偏好，不修改系统角色。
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
在已有 Bg 任务中，先读取当前 `voice_interaction_service`；
为空时回退 `assistant`，以 ComponentName 取包名，再用
PackageManager `getLaunchIntentForPackage` 取桌面入口。
必须经 **`VirtualLauncher.launchApp`**（布局/RunningApps 完整路径）在车机打开，
成功后才经已有 Shizuku `Shell.exec` 发送固定
`input keyevent KEYCODE_ASSIST`，不指定显示器，不阻塞事件读取线程。
默认缺失、组件无效、无桌面入口、读取异常、没有车机应用屏或启动失败均关闭本次请求，
绝不因为系统默认不是 Claude 而偷偷打开 Claude。
launcher intent 并不保证可外部启动：在特权调用前另读该精确组件/alias 的
ActivityInfo，检查 exported、enabled、applicationInfo.enabled 和包/类一致。
读取失败/组件消失也拒绝；判断 alias 自身的导出属性，不冒用其 targetActivity 的属性。
用户已配置的 Pinned 或 Map 特殊路由在助手入口被拒绝（包括自定义默认地图包）；
这些场景不调用 launchApp、不发助手键；普通桌面 launchApp 行为保持原样。
启动前和后续 ownership 检查都复核特殊路由未变化，不把 AppDisplay ID 可用当作实际路由成功。
阻塞启动前后及助手键前均重查开关/会话，屏 ID 改变也中止。
当前默认包在启动前、助手键前及迁移过程中复核。

AOSP [Settings.java](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/provider/Settings.java)
中两个 Secure 键均标记 `@Readable`；这里只读取，不需写 Secure Settings/设置角色。
若 ROM 拒绝读取则取消。现有 Manifest 已有 MAIN/LAUNCHER 的 package-visibility query，
不新增 QUERY_ALL_PACKAGES 或系统权限。
松开只重置本地按键状态，不关闭 Android 助手；不实现助手停止控制。
Shell 失败不重试、不回退到文本或应用启动。
日志“已发送”只说明命令返回成功，不证明助手界面或语音已经开始。

## Claude 新任务迁移（实验）

只对**当前系统默认确为 `com.anthropic.claude`** 启用；
其他默认助手仅走打开→助手键，不检查/迁移其任务。
助手键前快照记录全部已有任务 ID；快照不可用则不发助手键。
键返回后最多轮询 1500 ms / 16 轮，每轮间隔 100 ms，
单次 dump/move 使用现有 Shell 的 750 ms timeout 参数。
预算包含键后的 dump/迁移，不包含此前 App 启动和键前快照；
这是轮询预算，不宣称底层 Binder/Shell 调用绝对不会超时阻塞。

仅接受一个新 ID，且必须满足本机已观察到的格式：
Display 首段中的顶层标准 Task，UID 等于 PM 返回的 Claude UID，
用户 ID 一致，affinity 精确为 `<UID>:com.anthropic.claude.assist`，
仅一个 Activity，topResumedActivity 与 Hist 完全相同，组件为
AppOnlyAssistantOverlay，`rootOfTask=true` 的 Task ID/标识/affinity 一致，
`mActivityComponent` 为 AssistantOverlayActivity，状态 RESUMED/非 finishing。
嵌套/共享 root、旧 ID、多个候选、缺失/矛盾元数据都不迁移。
首段中全部结构性 `* Task{... #ID ...}` 头（含外包/无效/嵌套 Task）必须 ID 唯一，
重复则整个快照无效；`rootOfTask` 中的引用不计为第二个结构头。
该解析器不使用桌面原有只匹配包名/任务 ID 的 helper；后者没有足够 ownership 信息。

源屏必须为 0；已经位于目标车机应用屏时不迁移。
发现后再取一次完整快照，复核新任务 ID、Task 标识和 Activity 标识未变化，
每次 dump 前后及 move 前都重查生命周期、偏好、默认包、UID 和目标屏。
只发送一次 `am display move-stack <taskId> <currentAppDisplay>`，
失败/超时不重试、不移动旧任务，不直接启动任何未导出的 Claude Activity。
成功返回后读回确认位置；这仍不证明收音、听音或 BMW 麦克风。
dump 格式变化会 fail closed。已有 task 被系统复用时本补丁故意不迁移。

不修改系统助手角色、HFP/SCO、音频路由、时钟或视频。
必须由用户在**手机系统设置**选择默认数字助理。
当前设置面板也运行在车机虚拟屏，没有已有的安全系统设置跳转流程；
因此此补丁只给出手机设置说明，不从车机盲目启动系统设置页。

[Hey Claude for Android（次级资料）](https://github.com/serifdrms/hey-claude-android#why-shizuku)
报告：Claude 的 ASSIST/VOICE_ASSIST Intent 仅打开文本界面，
`ACTION_VOICE_COMMAND` 不支持，而助手键在 Samsung Galaxy A17 5G 上进入语音。
该资料不是 8T / LineageOS 24 的验证，也不是 Claude 官方接口保证。
此补丁没有 Claude 专属深链；不把文本框出现当作语音成功。
车辆麦克风和 HFP/SCO 由独立工作处理。

Lead 提供的 2026-12-02 设备状态（本任务未访问设备）：
Claude 已被另一会话设为默认助手，
服务 `com.anthropic.claude/.bell.assist.ClaudeVoiceInteractionService`。
稳定 CarPlay 中的两次 HFP 连接请求均以 `PAGE_TIMEOUT (0x04)` 结束，
CarPlay 未断开；`keep_hfp` 已恢复为空，SCO 未开启，未做 Claude 验收。
依据 `../logs/2026-12-02_20-24_8t-hfp-coexist/`。
不能把 HFP 当作已经可用的并行语音路径。

Lead 的 **20:46 手动探针**（`../logs/2026-12-02_20-43_8t-assistant-headless/`）：
Awake、PanelOff、Keyguard showing=false，MainActivity 在 AppDisplay95 可见；
助手键启动 VOICE_RECOGNITION，但新 AppOnlyAssistantOverlay 先落在 Display0/焦点0。
手动移动新 Task348 到95后 Overlay RESUMED95、焦点95，录音持续，
用户确认车机显示语音模式。说明迁移候选技术可行，**不是此产品补丁的装机验证**，
也未证明 BMW 麦克风或无回声。App启动本身不能解决 Overlay0。

## 延迟测量与 Prewarm

中文日志用同一单调 uptime 时钟记录接收、排队、派发（含排队耗时）、
App启动开始/结束（含默认解析）、助手键开始/结束、
发现新 Overlay、键结束→发现/迁移、迁移开始/结束。
这些只测软件步骤，不测物理按钮按下、实际界面可见或麦克风起录。
743 ms 是历史 `1→2` 间隔，不能当作实测物理按钮延迟；
用户说明短按属于 BMW、长按属于 Siri。不能直接归罪于 App 启动。

不实现 `1` 的可见预启动：它可能在最后只有短按/`3` 无 `2` 时抢走当前 App。
安全回退需要 UI 状态所有者、完整前台/布局快照和不覆盖用户后续操作的撤销策略；
本补丁未获授权做这种复杂回退，因此保持 `1` 只记录，不做可见启动或元数据预热。

## 验证

TDD 已先运行占位行为：7 个策略/派发/偏好测试全部失败（断言缺失行为），
再实现并通过；设置面板测试先因缺少按钮 ID 断言失败，再补布局及监听器。
覆盖预热/按下/松开、未知/错误类型、原始默认关、按住重复和快速重按、
异步固定命令、开关/会话变更取消、忙碌去重、执行异常恢复及设置重建。

退休竞态回归：排入助手任务，调用真实 `retireSession()`，
以 Context 的广播注销阻塞早期 cleanup，再运行排队任务。
RED 确认错误地执行 1 次 Shell；入口失效令牌后 GREEN 确认 0 次，
旧令牌在收尾后仍失效，新会话可取得新令牌。
日志：`assistant-retirement-red.log` / `assistant-retirement-green.log`。

追加 TDD：Launch/计时测试 RED 8 个中 6 个断言失败；
TaskRelay RED 9 个全失败；Snapshot→Key→Relay 接线 RED 6 个中 2 个失败，
随后 GREEN。对应临时日志 `assistant-launch-red.log`、
`assistant-taskrelay-red.log`、`assistant-relay-sequence-red.log` 和
`assistant-carflow-green.log`。真实 VirtualLauncher 无车机屏拒绝启动的产品接线、
实际 dumpsys 字段的精简 fixture、旧/新 ID、错误 UID/root/共享任务、
重查时任务变化、超时/失败/取消/屏切换及非Claude默认均有测试。

Review 2：特权 launcher 元数据、Pinned/Map 特殊路由、无效/外包同 ID 结构头
各先出现预期断言失败（`assistant-review2-red.log`，11 项中 3 项失败），
修复后 GREEN（`assistant-review2-green.log`）。应用被停用和解析后入口消失、
alias 自身的 exported 属性也覆盖；测试夹具使用真实 PM ActivityInfo 元数据，
不以 intent 查询结果冒充其导出属性。
用户后续要求默认开：`defaultsOnAndExplicitOffPersists` 先 RED（原 false），
再改读取默认值为 true，仍验证显式保存 false 后为关；
日志 `assistant-default-on-red.log`。

03.12. 本地检查：459 个 quick JVM 测试通过（0 失败/跳过），Spotless、
`lintStandardDebug`（0 错误、124 警告）、`assembleStandardDebug`、
`compileRemoteDebugKotlin` 通过。Native replay 未运行（本补丁不改 Native 协议）。
TDD 的 RED/GREEN 日志位于本机临时目录 `opencode/assistant-*.log`。

未访问设备、未安装。实车验收需在停车状态分别记录：
实际语音键动作与请求值、一次按住只派发一次、
助手是否真正进入收音、当前使用的麦克风和回复路径、
CarPlay 是否继续正常，以及无默认助手/Shizuku 不可用时的行为。
不能仅凭 Shell 退出码通过语音验收。
