package io.github.shaonialife.cardeck.util

import android.content.Context
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局调试文件日志（files/main_debug.log）。
 *
 * 荣耀机型 logcat 被 HKS 加密，本文件是 adb 侧唯一调试通道（run-as 读取）。
 * MainActivity 与 CarPlayService（投影生命周期诊断）共用同一把锁，避免同文件并发写交叉。
 */
object DebugFileLog {
    private val lock = Any()

    /**
     * 行时间戳格式：**含日期**（2026-11-17 用户令——跨天测试时只有时分秒
     * 无法区分是哪一天，日志会「混乱」）。年-月-日 时:分:秒.毫秒。
     */
    private val timestamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    /**
     * 调试桥 tap：每条落盘的日志同步交给监听者（**远程调试变体**在 Application 里安装；
     * 日常/发布变体恒为 null，零开销）。seq 单调递增——断线重连按 seq 回补。
     * 监听者在写锁外被调用、异常被吞：绝不能让它拖慢或打断文件写入。
     */
    @Volatile
    var tap: ((seq: Long, line: String) -> Unit)? = null

    private val sequence =
        java.util.concurrent.atomic
            .AtomicLong(0)

    /** 最近一条已落盘日志的序号（0 = 本进程尚无日志）。 */
    val lastSeq: Long get() = sequence.get()

    /**
     * 「本次进程启动」标记行。日志文件跨进程保留（当前文件 + 一份轮转，见 [ROTATION_MARKER]），
     * 用户反馈问题时历史轮次的日志会把真正有用的部分淹没——导出默认只取最后一条标记之后的内容。
     * 标记本身写进文件而不是只记内存偏移：文件会轮转，偏移会失效。
     * **只在真正的进程启动时写**（[markSessionStart]），轮转不写它。
     */
    const val SESSION_MARKER = "===== CarDeck 进程启动（本次日志起点）====="

    /**
     * 轮转标记：当前文件超过 [MAX_BYTES] 时整份改名为 [ROTATED_FILE_NAME]（覆盖旧 .1），
     * 新文件以此行开头。2026-12-02 前超限是**直接删除**并重写 [SESSION_MARKER]——
     * 一次行车的诊断行（EOFEXP）因此丢失，且假标记看起来像进程重启。
     * 总占用 ≤ 约 2 × [MAX_BYTES]。
     */
    const val ROTATION_MARKER = "===== 日志轮转（续 main_debug.log.1）====="

    const val FILE_NAME = "main_debug.log"
    const val ROTATED_FILE_NAME = "main_debug.log.1"

    /** 单个文件的轮转阈值（字节）。 */
    const val MAX_BYTES = 2_000_000L

    /**
     * 写入本次启动标记。由 [io.github.shaonialife.cardeck.SenderApp.onCreate] 调用一次；
     * 重复调用会产生多条标记，导出仍取最后一条，行为安全。
     */
    fun markSessionStart(context: Context) {
        append(context, SESSION_MARKER)
    }

    /**
     * 读取日志正文：[ROTATED_FILE_NAME]（若有）+ 当前文件，按时间顺序拼接——
     * 本次启动若跨过一次轮转，前半段在 .1 里，也要导出。
     * [currentSessionOnly] = true 时只返回最后一条 [SESSION_MARKER]
     * 之后的内容（无标记时返回全文——首次安装/旧版本文件都属这种情形）。
     */
    fun read(
        context: Context,
        currentSessionOnly: Boolean,
    ): String? = readFrom(context.filesDir, currentSessionOnly)

    /** [read] 的目录版（单测直接用临时目录）。两份文件都不存在 → null。 */
    internal fun readFrom(
        dir: File,
        currentSessionOnly: Boolean,
    ): String? =
        runCatching {
            val rotated = File(dir, ROTATED_FILE_NAME)
            val current = File(dir, FILE_NAME)
            if (!rotated.isFile && !current.isFile) return null
            val text =
                buildString {
                    if (rotated.isFile) append(rotated.readText(Charsets.UTF_8))
                    if (current.isFile) append(current.readText(Charsets.UTF_8))
                }
            if (currentSessionOnly) currentSessionSlice(text) else text
        }.getOrNull()

    /**
     * 读文件尾部原始字节（远程调试桥 `log_file.req` 用，最大 [maxBytes]）。
     * 与写线程并发安全：只读不写；文件不存在返回 null。
     */
    fun readTail(
        context: Context,
        maxBytes: Int,
    ): ByteArray? =
        runCatching {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.isFile) return null
            val len = file.length()
            val start = if (len <= maxBytes) 0L else len - maxBytes
            file.inputStream().use { input ->
                input.channel.position(start)
                input.readBytes()
            }
        }.getOrNull()

    /**
     * 取最后一条启动标记之后的内容（纯函数，单测覆盖边界）。
     * 无标记 → 全文：旧版本写入的文件里没有标记，此时全量比空更好。
     */
    internal fun currentSessionSlice(text: String): String {
        val markerAt = text.lastIndexOf(SESSION_MARKER)
        return if (markerAt < 0) text else text.substring(markerAt + SESSION_MARKER.length)
    }

    fun append(
        context: Context,
        message: String,
    ): Unit = append(context, message, System.currentTimeMillis())

    /** 写入一行（[atMs] = 行的原始发生时刻——Rust 日志桥批次排空时按
     *  Rust 侧时刻渲染，避免整批行时间重复）。 */
    fun append(
        context: Context,
        message: String,
        atMs: Long,
    ) {
        try {
            appendTo(context.filesDir, message, atMs, MAX_BYTES)
            tap?.let { listener ->
                val line = "[" + timestamp.format(Date(atMs)) + "] " + message
                runCatching { listener(sequence.incrementAndGet(), line) }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * 写入一行到 [dir]/[FILE_NAME]，写前超过 [limitBytes] 先轮转（单测直接调用）。
     * 全程持 [lock]：多线程并发写不会交叉，也不会重复轮转。
     */
    internal fun appendTo(
        dir: File,
        message: String,
        atMs: Long,
        limitBytes: Long,
    ) {
        synchronized(lock) {
            val file = File(dir, FILE_NAME)
            if (file.length() > limitBytes) {
                rotate(file, File(dir, ROTATED_FILE_NAME))
                writeLine(file, ROTATION_MARKER, atMs)
            }
            writeLine(file, message, atMs)
        }
    }

    /** 当前文件改名为 .1（覆盖旧 .1）；改名失败时退回旧行为（删除），保证总量有界。 */
    private fun rotate(
        file: File,
        rotated: File,
    ) {
        if (file.renameTo(rotated)) return
        rotated.delete()
        if (!file.renameTo(rotated)) file.delete()
    }

    private fun writeLine(
        file: File,
        message: String,
        atMs: Long,
    ) {
        FileWriter(file, true).use { writer ->
            writer
                .append('[')
                .append(timestamp.format(Date(atMs)))
                .append("] ")
                .append(message)
                .append('\n')
        }
    }
}
