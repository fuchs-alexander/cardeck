# 音频通道

> 2026-11-18 从宿主 `AGENTS.md` 拆出（原 1397 行 / 136KB）。
> 共 2 条，37 行。
>
> 车机侧声音的采集源、编码、RTP 推流与路由抢占处理。

---

- **车机音频采集：REMOTE_SUBMIX 直采（0.1.28.59，首选）→ 投影播放捕获（回退）**：
  旧路径 `AudioPlaybackCapture` 依赖投屏授权链且会话中强制手机媒体音量=0（断开恢复，
  音量条被劫持）。现首选走 **shell UserService 内 `AudioRecord(audioSource=8
  /*REMOTE_SUBMIX*/)` + `ParcelFileDescriptor.createPipe()`**：PCM16LE 立体声经管道
  AIDL 回传（`startSubmixAudio(sampleRate)`/`stopSubmixAudio()`），应用侧从管道读满
  帧喂既有 RTP 管线。**静音原理 = submix 输入激活时 AudioPolicy 把媒体策略整体路由
  走——手机本地自然静音、音量条不动**（与「音量置零」有本质区别：置零只压播放端，
  路由换整条策略）。要点：① shell uid 持 CAPTURE_AUDIO_OUTPUT，root 亦有系统采集权限，无需 MediaProjection
  （视频镜像的投影授权照旧）；② `AudioRecord.Builder.setContext` 是 hidden API，
  反射带音频专用 `AudioAttributionContext`（实际 UID、显式 PID，root/root 或 shell/com.android.shell，
  deviceId=0），不再与 VDM 共用；失败必须报错，由 `startSubmixAudio` 清理并返回 null，
  应用侧沿用现有 PlaybackCapture 回退；
  ③ 泵线程写管道失败（应用断开/崩溃）即自愈关闭采集——媒体路由随之恢复，不留孤儿
  （否则 submix 挂着手机媒体全程静音）；④ 采样率随 SETUP 协商值（48k/44.1k）；
  ⑤ 通话（STRATEGY_PHONE）不受路由影响，导航播报随媒体一并路由；⑥ 收口两端：
  `AudioSender.onStopped` → `stopSubmixAudio`（幂等）+ 泵线程自愈。验证手段：日志
  「AUDIO: 已启动（REMOTE_SUBMIX…）」且**无**「已静音手机媒体输出」行；推流中手机
  媒体音量键调音量条可动；断开后手机本地音频立即恢复。
- **音频通道（车机侧声音）三条硬约束**（2026-10-17 奥迪联网实测打通，此前从无声音）：
  ① **会话建立顺序必须是 屏幕SETUP → 连数据端口 → RECORD → 视频起流 → 音频SETUP →
  补发RECORD**：车机对「屏幕流 SETUP 后约 2s 内未激活」有看门狗，而音频 SETUP 本身
  要 2.0~2.7s（车机侧音频通路初始化），排在 RECORD 前必然把激活拖过看门狗——日志特征
  是 `音频 SETUP 往返 20xxms` 与 `EVENT 读取结束 - Connection reset` 同一毫秒、5 次
  实测全复现。音频流在 RECORD 之后加入时必须**补发一次 RECORD**才纳入会话。
  ② **audioType 必须用 `media`**（媒体音频专用通路）：车机 /info 的 audioFormats 里
  type=100 分档声明（奥迪有 compatibility/alert/default/media/telephony/speechRecognition
  六档，**每档位图不同**）；往 compatibility 推媒体流时车机接受 SETUP、给 dataPort、
  照收 UDP 包，**但不接入播放通路**（表现：手机静音成功、采集非零、包持续发送、无声）。
  必须**全量解析 audioFormats 逐档选**，不能只看前两档（旧日志 take(200) 截断曾导致
  误判「只有 compatibility」）。具体选择交给 `AirPlayClient.negotiateAudio()`：优先
  media 档 + PCM48k 立体声（bit15），退 44.1k（bit11），延迟取该档 audioLatencies 的
  outputLatencyMicros，无 /info 时回退协议基线（media/48k/250ms）。
  ③ **RTP 参数按 catplay 真车值**：SSRC=**0**（随机 SSRC 会被当未知流）、每包 **352**
  样本帧（AirPlay 标准 SPF）、timestamp 按帧递增、PT=100、大端 s16、AAD=头 4..12、
  尾 8B 小端 nonce。改这些值等于改线上格式，必须对照 catplay `rtp_recorder.rs` /
  `rtp_cipher_chacha.rs`。
  诊断三件套（无声时按序看）：`AUDIO: 采集样本 非零X% 峰值=N`（0%=没采到：应用禁止
  捕获或音频走了蓝牙）、`音频协商 → audioType=?`（选错通路）、车机 `/feedback` 里该
  connId 的 sampleTime 是否推进。
- **timing 应答纪元必须恒定（2026-11-28 BMW G11 NBT EVO 定谳）**：`TimingServer` 曾每次
  应答传 `System.currentTimeMillis()/1000` 作 epoch，而 Rust 按「秒 = upTicks/tps + epoch」
  再加 uptime → 应答时钟 = 2×Unix − 开机时刻，**以 2 倍速流逝**。BMW /feedback 证据：
  `timestamp` 391s 墙钟内走 782s、`sr≈22050`（应为 44100）。修复 = epoch 取会话锚
  `ntpEpochAnchorSecs − NTP_EPOCH_OFFSET`（与 0xD4 同步包同基，`TimingEpoch`）；
  调试版 `debug.cardeck.timing_epoch=legacy` 可回旧行为做 A/B。同轮另见：BMW 的
  feedback sampleTime 按实时流逝，我方暂停限流（1/10 速）使 ts 落后其相位数百秒
  （日志「车机缓冲≈-462289ms」）；调试开关 `audio_pause_throttle=0`、
  `audio_ts_base=phase`、`audio_phase_lead_ms`（`DebugAudioSettings`）。

- **Spotify / Root-SUBMIX: Audio-Attribution (2026-11-28)**:
  - Spotify erlaubt Aufnahme im Manifest, setzt aber effektiv native Track-Flags
    `0x600` = `DEEP_BUFFER 0x200 | NO_MEDIA_PROJECTION 0x400`.
    YouTube: `0xa00` = `DEEP_BUFFER | MUTE_HAPTIC 0x800`, ohne Capture-Sperre.
    `NO_SYSTEM_CAPTURE 0x1000` ist bei Spotify nicht gesetzt. Der Spotify-Track
    läuft als PCM_FLOAT/44100 über deep_buffer (nicht MMAP/offload), ohne DAP
    Secondary Output; YouTube hat den Capture-Secondary-Output.
    Beleg im übergeordneten CarPlay-Projekt:
    `logs/2026-11-28_8t-airplay-identity-backup/spotify-audio-policy.txt:1387–1406`.
  - AOSP/LineageOS-24-Quellen:
    [audio.h:110–113](https://github.com/LineageOS/android_system_media/blob/lineage-24.0/audio/include/system/audio.h#L110-L113)
    definiert die Bits;
    [AudioPolicyMix.cpp:433–451](https://github.com/LineageOS/android_frameworks_av/blob/lineage-24.0/services/audiopolicy/common/managerdefinitions/src/AudioPolicyMix.cpp#L433-L451)
    lehnt NO_MEDIA_PROJECTION für gewöhnlichen MediaProjection-Loopback ab;
    [AAudioUtilities.cpp:330–337](https://github.com/LineageOS/android_frameworks_av/blob/lineage-24.0/media/libaaudio/src/utility/AAudioUtilities.cpp#L330-L337)
    setzt dieses Bit für ALLOW_CAPTURE_BY_SYSTEM. Manifest-Freigabe allein
    überschreibt keine restriktivere effektive Capture-Policy.
  - Alter Root-Service: AudioRecord-Erzeugung scheiterte mit nativem
    `-1/PERMISSION_DENIED`, source REMOTE_SUBMIX, PCM16/44100
    (`audio-media-metrics.txt:2276` im selben Logordner). Daraus folgt nicht,
    dass Root grundsätzlich Systemaudio nicht aufnehmen darf.
  - Isolierte Standalone-Probe: alle sechs Läufe erfolgreich (Root→Root,
    Root→Shell mit expliziter eigener PID, echte Shell→Shell; jeweils
    48000/44100 Hz). Root/root bei 44100: state=1, 174962 Samples,
    159488 nichtnull, Peak 586, RELEASED. Gerätedateien:
    `logs/2026-11-28_8t-submix-probe/{root-root,root-shell,shell-shell}-{48000,44100}.txt`.
    Root lief in `u:r:magisk:s0`. MediaProjection blieb erhalten; keine
    Display-/VDM-/Shizuku-Prozesse wurden verändert. Dies belegt privilegierte
    Aufnahme ohne eingehenden Binder-Aufruf, nicht die Aufnahme im Root-Service.
  - Direkter System-SUBMIX braucht hier effektive Medienlautstärke >0:
    Shell-scrcpy nahm Spotify bei Volume 1 auf (Peak −35,9 dB), bei Volume 0 nur
    Stille. `cmd media_session volume --set 4` blieb wirkungslos (Readback 0);
    eine echte Lautstärketaste setzte 1. Submix darf **nicht** `mutePhoneMedia()`
    aufrufen; Lautsprecher-Stummschaltung erfolgt durch Routing. Den bestehenden
    PlaybackCapture-Pfad samt Volume-Restore unverändert lassen.
  - Minimaler Produktfix: ausschließlich AudioRecord-Context durch den getesteten
    Audio-Context mit tatsächlicher UID, konsistentem Paket, expliziter PID und
    Device-ID 0 ersetzen. Fehler beim Context-Setzen nicht verschlucken.
    Shared `AttributionContext`, VDM und Displaycode bleiben unverändert.
    Die Probe isoliert nicht, welches einzelne Context-Feld den alten Fehler
    verursachte. Der Fix im laufenden `car_input`, Spotify/YouTube, Routing und
    Fallback müssen nach freigegebener Installation am Gerät geprüft werden.
    A/V-Latenz und RTP-Drift sind dadurch nicht behoben oder getestet.

- **Nachtest: Root-Service braucht separaten Capture-Prozess (2026-11-29)**:
  - Kombi `f8f8823` mit Audio-Context-Fix `4c9764b` scheiterte weiterhin:
    `logs/2026-11-28_23-58_8t-combo-f8f8823/carinput_svc-submixfail.log:1002–1003`,
    native Ablehnung erneut in
    `logs/2026-11-28_8t-submix-service-followup/metrics.txt:2341`.
    Das Logging entpackt die tiefste Ursache (`describeCause`), deshalb erscheint
    UnsupportedOperationException statt der umschließenden IOException.
  - Stärkste Erklärung, noch nicht durch Clear-Identity-A/B am Gerät isoliert:
    [AudioRecord.cpp:254–281](https://github.com/LineageOS/android_frameworks_av/blob/lineage-24.0/media/libaudioclient/AudioRecord.cpp#L254-L281)
    überschreibt explizite Aufnahme-UID/PID mit IPCThreadState-Caller-UID/PID,
    wenn der eingehende Binder-Caller eine andere PID hat. `startSubmixAudio`
    läuft direkt im AIDL-Aufruf der App, ohne clearCallingIdentity; die
    Standalone-Probe hat diese eingehende App-Identität nicht.
  - Lead-Geräteprobe: Magisk 31 `su 2000 -c ... app_process ... shell-shell 44100 2`
    aus Root heraus erfolgreich: echte UID/GID 2000, SELinux magisk,
    state=1, 174962 Samples, RELEASED. Bei Volume 0 erwartungsgemäß stille Samples.
  - Umsetzung: **nur Root-Shizuku** startet `SubmixCaptureMain` via Argumentliste
    `su`, `2000`, `-c`, mit gequotetem APK-CLASSPATH und `exec app_process`.
    Shell-Shizuku behält den bisherigen direkten Weg. Keine Rust-/App-Nativbibliothek
    im Helper nötig: nur Framework-AudioRecord und der Audio-Context.
  - Helper prüft echte UID 2000 und Rate 44100/48000; Source ausschließlich
    REMOTE_SUBMIX=8, PCM16LE/Stereo, kein Resampling. stdout ausschließlich PCM,
    stderr Diagnose und exakte UID-/Rate-Bereitschaftsmeldung. Erst nach
    Bereitschaft plus vollständigem ersten PCM-Frame wird die PFD-Pipe angeboten.
    Starttimeout 5 s; stdin-EOF beendet den Helper und gibt AudioRecord frei;
    eigener Watchdog begrenzt hängende Initialisierung (8 s) bzw. Cleanup nach
    Parent-EOF (1,5 s). Der Root-Prozess schließt stdin und eskaliert bei Bedarf
    destroy/destroyForcibly. Pipe-EOF/-Fehler schließt den Capture-Besitzer;
    ein Poll-Monitor erkennt das geschlossene App-Leseende auch bei pausierter
    Audioquelle, ohne erst auf neue PCM-Daten warten zu müssen.
    Initialisierungsfehler gehen unverändert als null an den PlaybackFallback.
  - Noch am Gerät prüfen: Shell-Lesbarkeit der installierten Base-APK,
    Prozessstart aus dem echten Shizuku-Umfeld, Spotify **und** YouTube bei
    Medienlautstärke >0, kein Handy-Lautsprecher durch Submix-Routing, Stop/EOF
    ohne Helper-Reste, Routing-Restore und PlaybackFallback.
    Keine Lautstärke-, Display-/VDM- oder Latenzpipeline-Änderung.

- **Kontinuierlicher Audiotakt bei Ersatzstille (2026-11-29)**:
  - `captureFedFrames` zählt eingereihte Encoderoutputs, nicht gelesene PCM-Frames.
    Bei anhaltender Stille überspringt Capture das Encoding. Eine Kalibrierung
    anhand dieser ausgedünnten Outputs verlängerte den Tick bis 103 % und behielt
    ihn bei Fenstern ohne Outputs bei, auch mit `audio_pause_throttle=0`.
    AAC/44100: nominal 43,066 Pakete/s, am langsamen Limit 41,812.
  - BMW-Beleg im übergeordneten Projekt:
    `logs/2026-11-29_12-26-36_8t-submix-audio-test/main_debug-after-spotify.log`:
    vor Spotify Queue 0 und Phasenabstand -6918 ms (Z. 948);
    Inhalt ab 12:27:04.547, erster Queue-Overflow 12,331 s später (Z. 950/955),
    danach Capture 99 % nichtnull, Peaks 578/609, insgesamt 5 Drops (Z. 958–960).
    Negativer RTP-Phasenabstand und volle lokale Queue sind vereinbar:
    der RTP-Zähler hinkt nach Stille, neue Inhaltsframes kommen schneller als
    der zunächst verlangsamte Pacer sie sendet. Das ist kein Hörlatenznachweis.
  - `AudioPacerCalibration` verwendet weiterhin dieselbe Inhaltskalibrierung,
    Queue-Korrektur und ±3-%-Grenze. Nur im kontinuierlichen Modus
    (`audio_pause_throttle=0`) invalidieren Encoding-Skips, aufeinanderfolgende
    Ersatzpakete und
    Wiederaufnahme das Messfenster. Der Pacer konsumiert das Signal vor dem
    nächsten Warten/Senden, taktet wieder nominal und beginnt ein frisches
    Fenster. Ein Capture-Signal bleibt über einen atomaren Merker erhalten.
    Explizite Pausendrossel und deren bisherige Kalibrierung bleiben unverändert.
  - Ein einzelner Queue-Unterlauf invalidiert das Fenster **nicht**: Auch eine
    gültige, z. B. 1 % langsamere Capture-Uhr erzeugt vereinzelt leere Polls.
    Würde jeder davon zurücksetzen, käme nie ein Zehn-Sekunden-Fenster zustande.
    Das Produktionsmodell erhält deshalb jedes Dequeue-Ereignis (auch Drain):
    ein Inhaltsqueue-Paket unterbricht die Folge, erst zwei aufeinanderfolgende
    Ersatzpakete signalisieren Starvation. So fällt auch ein dauerhaft
    ausbleibender Encoderoutput ohne Capture-Skip-Signal auf; er wird nicht als
    Inhaltsrate kalibriert. Explizite Capture-Skips und Wiederaufnahme setzen
    weiterhin ohne diese Wartebedingung zurück.
  - Nicht einfach alle Null-Reads als Capture-Uhr zählen: SUBMIX kann stille
    Blöcke schnell liefern. Keine Phase-Catchup-, Sync-, Codec-, Lautstärke-,
    Helper- oder Displayänderung. Ein bereits entstandener RTP-Rückstand wird
    nicht aufgeholt; den Gerätevergleich mit frischer Audiositzung beginnen.
  - Fake-Uhr-Tests prüfen fünf Minuten Stille plus fünf Minuten Inhalt,
    schnelle Null-Reads/vereinzelte Klicks, sofortigen Reset eines langsamen
    Ticks auch ohne neue Frames, frische Wiederaufnahmefenster und unveränderte
    Inhalts-/Pausenkalibrierung. Fünfminütige Läufe mit ±1 % nichtnuller Capture
    bilden dieselben Dequeue-Signale wie der Sender ab und prüfen gelernte
    Tickrichtung, Queue, Drops und Ersatzpakete. Offen bleibt der Gerätetest mit Spotify und
    YouTube, längerer Stille/Wiederaufnahme sowie extern gemessenem A/V-Versatz
     über mindestens fünf Minuten; <150 ms ist hiermit nicht belegt.

- **Capture-/Codec-Stop-Race beim HU-EOF (2026-11-29)**:
  - Beleg im übergeordneten Projekt: `logs/2026-11-29_21-55_8t-crash/main.log:5300–5306`
    zeigt HU-EOF 21:48:21.735 und `AUDIO: 已停止` um .807. Der Tombstone
    (`tombstone.txt:7–41`) zeigt um .947 einen SIGSEGV beim Schreiben in
    `memcpy ← DirectByteBuffer.put ← AacLcEncoder.encode ← AudioSender.runCaptureLoop`;
    `exit-info.txt:6–7` bestätigt Native-Crash/status 11. Die konkrete Speicherfreigabe
    wurde nicht mit einem Allocator-Trace aufgezeichnet.
  - Codeursache: `encode` war synchronisiert, `stop` nicht. `AudioSender.stop`
    gab Codec und AudioRecord frei, ohne Capture/Pacer zu joinen. Beide Worker
    benutzen denselben Encoder, auch dessen Outputbuffer müssen bis zum Ende des
    jeweiligen Encode-Aufrufs gültig bleiben. Ein Java-catch fängt SIGSEGV nicht.
  - `AudioWorkerLifecycle` publiziert Ressourcen/Worker vor Cleanup, sperrt weitere
    Arbeit sofort und entblockt Capture via Stream-close bzw. AudioRecord.stop.
    Source-close, Lautstärke-Restore des bestehenden Playback-Pfads und `onStopped`
    bleiben synchron; ein später Hostcallback darf nicht den nächsten SUBMIX-Helper
    stoppen. Der eigene Cleanup-Thread joint Capture, Pacer und Sync, erst danach
    folgen AudioRecord.release und Codec.stop/release. Kein Join im EOF-/Pacer-/
    Binder-Aufrufer und kein Selbst-Join. Sender sind danach nicht wiederverwendbar;
    SessionController erzeugt je Sitzung einen neuen.
  - **Review-Korrektur:** Synchroner Hostcallback nur für den Stop-CAS-Gewinner
    reicht nicht: Ein unterlegener externer Stop könnte schon eine neue Sitzung
    starten, bevor der alte Worker `stopSubmixAudio()` aufruft. Eine separate
    Hostphasen-Barriere hält externe Stop-Aufrufer und `start(false)` bei parallelem
    Stop bis nach Source-close/Hostcallback zurück. Worker und rekursive Aufrufe
    des Stop-Besitzers warten nicht darauf; sie würden sonst den eigenen Abschluss
    blockieren. Auf diese Barriere wird nie unter dem Startup-Publikationslock
    gewartet. Interrupts überspringen sie nicht; der Interruptstatus wird danach
    wiederhergestellt. Worker-Joins bleiben ausschließlich im Cleanup-Thread.
    Hängt die Hostphase dauerhaft, bleibt auch ein externer Stop blockiert:
    ein Timeout dürfte sonst wieder den neuen Helper dem alten Callback aussetzen.
  - Ein Join-Timeout (1 s) ist nur eine wiederholte Warnung, **keine** Freigabeerlaubnis.
    Hängt ein Plattform-/Native-Aufruf dauerhaft, bleiben Thread und Ressourcen bis
    zu dessen Ende bzw. Prozessende erhalten. Das ist kein bewiesener begrenzter
    Cleanup: Wiederholte dauerhaft hängende Sitzungen können Ressourcen ansammeln;
    eine Prozess-Neustart-/Eskalationsstrategie ist hier nicht implementiert.
  - Zweite Absicherung: `AacLcEncoder.start/encode/stop` teilen denselben Monitor.
    Auch ein teilweise fehlgeschlagener Codec-Start gibt den bereits erzeugten
    Codec frei. Latch-Tests prüfen echte Sender-/Worker-Lifecycle, Input- und
    Outputbuffer-Schutz, regulären Stop, Capture-EOF, parallelen/repetitiven Stop,
    Startfehler, späten Worker-Start und Timeout ohne vorzeitige Freigabe.
    MediaCodec wird im JVM-Test durch einen blockierenden Plattform-Shadow ersetzt;
    ein ARM64-Native-Crash wird dabei nicht ausgeführt. Gerätetest bleibt nötig;
    Host-Rust-/Replaytests sind ohne die Host-dylibs nicht belegt.
- **断开时先暂停媒体，保留期内重连自动续播**（2026-11-29 8T）：SUBMIX/播放捕获一停，媒体立刻回落手机扬声器
  （21:48 Spotify 30/30 外放 2 分钟）。`ExitAudioGuard`：停采集前 MEDIA_PAUSE + 抢/放永久音频焦点；仅当
  CarDeck 自己暂停且保留期内重连成功时 MEDIA_PLAY 续播。另：21:48 同时有原生崩溃（audio-capture 线程
  AacLcEncoder→DirectByteBuffer.put SIGSEGV，停采集竞态），归 Ton-Session。
- **调试：BMW 话筒经 SCO（无通话）**：`setprop debug.cardeck.keep_hfp 1` 后
  `su -c 'am start-foreground-service -n io.github.shaonialife.cardeck/.service.CarPlayService -a io.github.shaonialife.cardeck.action.DEBUG_SCO_ON'`
  （`…DEBUG_SCO_OFF` 撤销）；日志 `CALL hfp=… sco=… route=… action=… mode=… inputs=[…]`。待测：SCO 开启时
  SUBMIX 媒体流是否被车机降级/暂停（看 AUDIO 推流 pps/非零率与车机侧听感）。
- **上车自动续播**（2026-12-01，用户要求，iPhone 同款；杂项设置，默认开）：停采集钩子在暂停前记下
  「是否在播 + 包名 + 时间」（`MediaResume`，持久化），新会话音频起来 1.5s 后按 `AutoplayPolicy` 决定续播：
  18h 窗口（覆盖「傍晚停车-次晨出发」12–16h，不覆盖多日停放）；手动暂停过（结束时不在播）、通话/响铃、
  保留期重连（由保留期续播负责，防双播）、已在播时不触发；优先 MediaController.play()，否则 MEDIA_PLAY 键；
  一次性（触发后清记录）。日志 `AUDIO: 上车续播——…` / `上车续播跳过（原因）`。

- **Policy-LOOPBACK (2026-12-01, noch kein Produkt-Gerätenachweis)**:
  Root-Shizuku bevorzugt im UID-2000-Helper bei 44100 Hz einen registrierten MEDIA/GAME-Mix
  (LOOP_BACK ohne RENDER), manuellen Source-8-Recorder mit Nicht-0-Adresse und ohne Java
  fixedVolume/privileged-playback opt-in. Nur dieses Backend hat den nativen Unity-Gain-Vertrag;
  Legacy-SUBMIX bleibt lautstärkeabhängig, PlaybackCapture erfasst Spotify-Opt-out nicht.
  Ressourcen-/Pause-Handshake, fail-closed Backendwechsel, Binder-Death-/Speakerfenster-Grenzen
  und ausstehende Geräteprüfungen: [POLICY-LOOPBACK-CAPTURE.md](../POLICY-LOOPBACK-CAPTURE.md).
  Reviewkorrekturen: Magisks Java-`su`-Clientende beweist kein Helper-Ende. Produkthelper braucht
  verifizierte PID/Kernel-Startzeit plus private START-Freigabe; unbekannte Ownership blockiert
  Replacement. Auch vor internem Legacy-Fallback native Mix-Leere nachweisen:
  LOS24 kann `removeMixes`-Fehler trotz normaler unregister-Rückkehr verwerfen.

- **Navigation im Policy-Mix (2026-12-01, Produkt-Geräteabnahme offen)**:
  Exakte Usage-Whitelist jetzt MEDIA 1 / GAME 14 / NAVIGATION_GUIDANCE 12 (OR, ohne UID-Filter).
  VOICE_COMMUNICATION 2, ALARM 4, NOTIFICATION 5, SONIFICATION 13 und ASSISTANT 16 bleiben draußen.
  Keine eigene FocusPolicy, kein Alternate-Audio-Stream, keine Gain-/Timing-/Lead-Änderung.
  Standalone-8T-Beleg im Elternprojekt `logs/2026-12-01_22-18-34_8t-navigation-probe/RESULT.md`:
  kontrollierter Track-Shaper senkt MEDIA auf ca. 0,199948 bei NAV ca. 1,000011 und restauriert
  MEDIA danach. Native Ausgangs-Unity-Gain erhält also Client-TrackGain/VolumeShaper; dies beweist
  weder automatisches Fokus-Ducking noch reale Maps-/Spotify-Zusammenarbeit. LOS24 `duckPlayers`
  deckt AAudio nicht ab; Spotify muss ggf. selbst auf Fokusverlust reagieren. Keine garantierten
  −14 dB, iPhone-Ansagepegel oder BMW-FM-Absenkung. PlaybackCapture unverändert und dadurch nicht
  als NAV-fähig validiert; Legacy-Navigation ungetestet. Lip-Sync-Priorität bleibt YouTube/Video,
  Musiklatenz ist kein Anlass für Timingänderungen. Cleanup-Vertrag unverändert.

- **Debug-Audio-SETUP-Latenzexperiment (2026-12-02, kein Gerätebeleg)**:
  `debug.cardeck.audio_setup_latency_ms` (32..2000, leer/invalid/Release unverändert)
  ersetzt nur `audioLatencyMs` des eindeutig ausgewählten102/media-Plans zentral
  vor `nativeAirplaySetupPlan`, auch bei nativen /info- und dynamischen Plänen.
  Sessionfester Snapshot vor dem ersten verschlüsselten Frame: Propertyänderungen
  erst nächste Session; leer/invalid/Release baut keinen Observer.
  Keine Typ-/Codec-/Capture-/Pacer-/Lead-/Zeitstempeländerung.
  `PLAN ... unverified` ist kein Wirebeweis: `AUDIOSETUPEXP WIRE` liest tatsächliche
  Rust-Ausgangsbytes (verschlüsselt: passive entschlüsselte Kopie) und gibt nur
  erlaubte Skalarfelder aus. `confirmed` bestätigt den ausgehenden Request, nicht
  HU-Annahme/Playout;250 trotz requested150 bedeutet `unchanged`. Bestätigung nur
  bei passendem Format/spf/Port/Profil und aktiver verbindungseigener FIFO-Planrunde
  mit steigender CSeq/frischer intern gehaltener Stream-ID. Fehlende Erwartungen,
  Replay/Mehrdeutigkeit oder unvollständige Runde bleiben unbestätigt.
  Details, Grenzen und späterer Standtest mit3–5 Stoppuhrmessungen pro Bedingung:
  [AUDIO-SETUP-LATENCY-EXPERIMENT.md](../AUDIO-SETUP-LATENCY-EXPERIMENT.md).
