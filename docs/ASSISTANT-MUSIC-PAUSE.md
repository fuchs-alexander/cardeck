# 助手音乐暂停：令牌所有权与结束确认（03.12.，未安装）

## 要求与证据边界

语音启动前只允许暂停**唯一一个原本 PLAYING、明确 LOCAL、且不是 Claude**
的 MediaSession。原本 PAUSED、远端 Connect、多播放器、未知状态/权限或呼叫均不获取恢复权。
当前只有 Claude 有已验证的任务身份格式，因此其他默认助手不启用这套音乐暂停/恢复，
仍保持原来的打开→助手键路径；不为未知助手猜测结束条件。

03.12. 的日志证明 AppDisplay 启动命令成功（约 227/372 ms），随后在助手键前发生异常；
没有证明音频焦点/音乐重叠，也不能据此声称 Spotify 忽略焦点。
本修改不调用任何 AudioFocus API，不改捕获、音量、RTP 时钟/Lead、HFP/SCO、麦克风或既有自动续播。
不要求操作手机或按住通话键，不引入 PTT。

## 与 ICU 修复分开

`ClaudeAssistantTaskRelay.kt` 原有三个正则在 JVM 可编译，却因未转义的字面 `}`
在 macOS ICU 返回 66305（Android 同样用 ICU）。独立修复只转义字面括号，不放宽启动所有权检查。
`tools/check_assistant_regex_icu.py` 直接从生产文件提取正则，用
`/usr/lib/libicucore.A.dylib` 的 `uregex_open` 编译，不用 Python/Java 正则代替 ICU。
修复前 12 项中 3 项失败，修复后原 12 项全过；加入结束观察后当前 17 项全过。
JVM 额外直接读取本机原始完整 dump
`../logs/2026-12-02_20-43_8t-assistant-headless/assistant-car-move-before.txt`，
确认 Task348 的原始所有权仍成立；完整 dump 没有复制进仓库。
没有该本地文件时该专项用例跳过；本机最终全套运行没有跳过。

阶段诊断记录中文阶段与 Exception 类名，不记录异常 message、正则原文、媒体内容或私有 dump。
ICU 修复不是音乐暂停策略的证据，两部分可按概念分别审查；当前没有提交。

## RAM owner 状态机

- 每次助手请求有独立 owner，由当前 CarPlay scope 持有。新请求先撤销旧 owner，不继承恢复权。
  没有持久化、包名搜索恢复、全局 MEDIA_PLAY，也不使用 `MediaResume.play`、
  `ExitAudioGuard` 的布尔结果或 `MediaSessionsState.nowPlaying` 当作暂停确认。
- 在 Bg 派发线程中，Task 快照成功后、助手键前，直接枚举系统 MediaController。
  保存**那个具体 controller 与 sessionToken**；先注册 Callback，再定向 `transportControls.pause()`。
  必须在 400 ms 确认窗内收到同 token 的 PAUSED 回调，并读回 LOCAL/PAUSED，才授予一次恢复权。
  ACK 保存回调入口的单调时间，必须不晚于请求前发布的同一截止时间；
  阻塞读回返回后，在转入 READY 的锁内再次检查当前时间未超过截止时间。
  API 返回或单纯轮询到 PAUSED 均不够。没有确认时语音仍可继续，但没有自动恢复权。
- 暂停之后再次检查设置、CarPlay generation、当前默认助手、目标屏和特殊路由，再发键。
  暂停确认本身也有单调起止/耗时日志，不能把它算作物理按钮或麦克风起录延迟。
- 键前确实中止时，只有新鲜、成功、完整的 Task dump 确认**没有 Claude assist 任务**，
  且默认/目标仍有效，才允许尝试定向回滚，仍须通过所有最终恢复检查。
  仅“本次没有发键”不构成“没有语音”的证据；旧 STOPPED assist 任务也阻止这种回滚。
- 键已经尝试（即使 Shell 返回失败/抛异常），或键后没有明确新任务身份时，直接撤销恢复权；
  不拿“可能没启动”当作回滚依据。

## 自有语音任务的结束

Relay 返回真实 `id / Task token / Activity token / UID`，而不是 Unit 或成功布尔值。
移动失败但此前已严格确认身份时，仍可观察那个具体任务；不按包名认领其它任务。

观察只接受成功 dump 的完整任务首段（带 `ActivityTaskSupervisor state:` 结束边界），
结构头无缺失/重复，身份保持原有 UID/用户、root、affinity、component 和 Activity token。
**结束不使用 overlays 列表**：该列表只适合启动时的 visible/RESUMED 检查。
任务 STOPPED、不可见、无 topResumedActivity 但身份仍匹配时，视为仍存在，不是结束。

只有连续两次有效完整快照中原 ID 真正缺失、且没有替代 Claude assist 任务，才进入恢复检查。
失败/不完整快照为 UNKNOWN，清零缺失计数；身份改变或替代任务为 CHANGED，直接撤销恢复权。
不跨任务、跨 Activity 重建或跨 CarPlay 连接转移 owner。

暂停确认后立即启动 watchdog，即使助手键或任务发现尚未返回也有效。
任务轮询间隔 1 s；独立 5 分钟截止任务与 dump 轮询用不同调度线程，
避免阻塞的 dump 阻止撤销。超时只撤销，不盲目恢复；最终提交也复查截止时间。
owner 使用 elapsedRealtime，休眠时间计入期限；不额外唤醒手机。
现有 Binder/Shell 调用不提供可强制抢占的保证，撤销不等于立即杀掉阻塞中的 IPC；
返回后的旧任务不能再获取恢复权。

## 唯一的恢复提交

恢复前再次读回原 controller：相同 token、明确 LOCAL、PAUSED；
活动会话列表里仍有同一个 token，没有其它 PLAYING、呼叫或未知状态。
当前 AudioSender 必须仍是获取 owner 时那个运行中的实例，且 CarPlay/client generation 未变。
这里“同音频路由”指同一个存活的 CarPlay AudioSender/连接，不宣称测量了底层 HAL 或 BMW 播放器。

提交锁顺序为 CarPlay generation → 本进程用户命令版本 → owner。
在这些门禁内消费一次恢复权后，只对保存的 controller 同步调用一次 play，不把 play 另投 Handler。
retireSession、disconnect 和对应 generation 的 onEnded 都在路由清理前撤销 owner；
晚到的旧 generation 回调不能撤销新 owner。若定向 play 已先提交，retirement 等它返回；
若 retirement 先失效，旧提交不能再 play。调用成功不代表已经听到音乐，失败不重试。

HU `SessionController.dispatchMediaKey` 与仪表盘 `GridActivity.dispatchMediaKey`
在派发前递增共享用户命令版本；自己的 controller.pause 不经过这些入口。
任何已观察到的用户媒体操作、源 token/路由变化、销毁、重新播放等都会撤销恢复权。
**边界：** 外部应用在本来 PAUSED 的状态再发一次 pause，系统未必产生可区分回调；
不能声称捕获了所有系统/第三方用户意图。媒体 transportControls 也是异步请求，不保证物理音响状态。
这些限制不允许用全局 PLAY 或包名回退来掩盖。

## 本地验证与交付

TDD 的 RED→GREEN 涵盖 core、scope/watchdog、dispatcher 顺序、实际 MediaController 适配、
真实 SessionController retirement 门禁和 HU/仪表盘入口。场景包括：
原 PAUSED、REMOTE、多播放器、无 ACK、键失败/未发现任务、
STOPPED/未知 dump、连续两次消失、身份/用户指令/音频路由改变、
重复结束、disconnect/commit 竞态、语音仍存在时超时，
以及暂停过程中目标归属变化、阻塞 dump 时独立 watchdog 撤销。
Android 适配测试使用 Robolectric 的真实 token 与 transport/callback shadows；
没有用它声称真实 Binder 往返或设备 ACK 已验证。

Review 回归：读回阻塞到 401 ms，分别在阻塞期间交付晚到 ACK、或预先交付及时 ACK，
两种情况都不得授予恢复权/发送 play。`assistant-pause-ack-deadline-red.log` 实际断言失败，
修复后 `assistant-pause-ack-deadline-green.log` 全部通过。

本机 quick 全套 459 项通过（0 失败/错误/跳过）；Spotless、Lint、Debug Assemble、Remote Kotlin
需与最终交付日志一并核对。Native 协议重放未运行。
未访问设备、未安装、未提交。仍受 `STEERING-ASSISTANT.md` 的 JSON-Fix 联合交付门禁约束。
停车状态的产品验收仍需证明：键确实进入 Voice、原 controller 的 PAUSED ACK、
任务真实关闭后定向恢复、重复按键/暂停与离车不误恢复；BMW 麦克风/回声另行验证。
