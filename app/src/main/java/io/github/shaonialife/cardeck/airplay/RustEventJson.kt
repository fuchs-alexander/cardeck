package io.github.shaonialife.cardeck.airplay

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * Rust 事件 JSON 的容错解析（2026-12-02 真车 event-reader FATAL 定谳）。
 *
 * 预编译 Rust 在 plist 值缺失时会序列化出**空值**：
 * `"speechMode":}`（语音键 speechActive=true 时 changeModes 的 appStates 实录，
 * 30.11. 09:08:44 与 02.12. 20:44:28 两次）。org.json 抛 JSONException →
 * event-reader 线程死亡 → 此后再无车机事件（方向盘媒体键、requestSiri 全失），
 * 视频/RTSP 照跑，用户只看到「按键失灵」。
 *
 * 策略：**先原样解析**（合法 JSON 行为与开销零变化），失败才走 [repair]
 * 再解析一次；仍失败由调用方按单批跳过，绝不让读取线程退出。
 */
object RustEventJson {
    private const val RAW_CLIP = 200
    private const val MSG_CLIP = 120

    private enum class Pending { NONE, AFTER_COLON, AFTER_ARRAY_OPEN, AFTER_ARRAY_COMMA }

    /**
     * 字符串字面量之外：`:` 后紧跟（可隔空白）`}` `]` `,` → 补 `null`；
     * 数组内 `[,` / `,,` / `,]` 的空元素同样补 `null`。`[]`/`{}` 与字符串内容
     * （含 `\"`、`\\` 转义）原样保留。纯函数。
     */
    fun repair(s: String): String {
        val out = StringBuilder(s.length + 16)
        val stack = ArrayDeque<Char>()
        var inString = false
        var escaped = false
        var pending = Pending.NONE
        for (c in s) {
            if (inString) {
                out.append(c)
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                out.append(c)
                continue
            }
            if (c == '}' || c == ']' || c == ',') {
                val fill =
                    when (pending) {
                        Pending.AFTER_COLON -> true
                        Pending.AFTER_ARRAY_COMMA -> c != '}'
                        Pending.AFTER_ARRAY_OPEN -> c == ','
                        Pending.NONE -> false
                    }
                if (fill) out.append("null")
            }
            out.append(c)
            pending =
                when (c) {
                    '{' -> {
                        stack.addLast('{')
                        Pending.NONE
                    }
                    '[' -> {
                        stack.addLast('[')
                        Pending.AFTER_ARRAY_OPEN
                    }
                    '}', ']' -> {
                        stack.removeLastOrNull()
                        Pending.NONE
                    }
                    ',' -> if (stack.lastOrNull() == '[') Pending.AFTER_ARRAY_COMMA else Pending.NONE
                    ':' -> Pending.AFTER_COLON
                    '"' -> {
                        inString = true
                        Pending.NONE
                    }
                    else -> Pending.NONE
                }
        }
        return out.toString()
    }

    /** 原样解析，失败则修复后再解析（[onRepaired] 仅在走了修复且成功时调用）。 */
    fun parseArray(
        s: String,
        onRepaired: () -> Unit = {},
    ): JSONArray =
        try {
            JSONArray(s)
        } catch (first: JSONException) {
            val fixed = repair(s)
            if (fixed == s) throw first
            JSONArray(fixed).also { onRepaired() }
        }

    fun parseObject(
        s: String,
        onRepaired: () -> Unit = {},
    ): JSONObject =
        try {
            JSONObject(s)
        } catch (first: JSONException) {
            val fixed = repair(s)
            if (fixed == s) throw first
            JSONObject(fixed).also { onRepaired() }
        }

    /**
     * 事件通道一批 JSON → 事件对象列表。修复成功记一行；彻底解析不了记
     * `EVENT: 事件解析失败——已跳过（…）` 并返回空表（该批丢弃，线程继续）。
     */
    fun decodeBatch(
        raw: String,
        log: (String) -> Unit,
    ): List<JSONObject> {
        val arr =
            try {
                parseArray(raw) { log("EVENT: 事件 JSON 含空值——已补 null（Rust 序列化缺陷）：${clip(raw)}") }
            } catch (error: JSONException) {
                log(skipLine(error, raw))
                return emptyList()
            }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /**
     * 单个事件的处理护栏：业务异常记录后跳过。**IOException 必须上抛**
     * （"error" 事件/EOF 依赖它走拆链路径），InterruptedException 上抛，
     * Error（OOM 等）不吞。[describe] 仅在失败时求值（热路径如 hidSendReport 零开销）。
     */
    inline fun guarded(
        describe: () -> String,
        log: (String) -> Unit,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (io: IOException) {
            throw io
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (error: Exception) {
            log(skipLine(error, describe()))
        }
    }

    fun skipLine(
        error: Throwable,
        raw: String,
    ): String = "EVENT: 事件解析失败——已跳过（${error.javaClass.simpleName}: ${clipTo(error.message.orEmpty(), MSG_CLIP)}；${clip(raw)}）"

    fun clip(raw: String): String = clipTo(raw, RAW_CLIP)

    private fun clipTo(
        raw: String,
        max: Int,
    ): String = if (raw.length <= max) raw else raw.take(max) + "…(${raw.length} 字符)"
}
