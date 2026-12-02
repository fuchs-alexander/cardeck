package io.github.shaonialife.cardeck.airplay

import android.annotation.SuppressLint
import io.github.shaonialife.cardeck.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal object AudioSetupLatency {
    data class Prepared(
        val plan: String,
        val original: Int? = null,
        val requested: Int? = null,
        val diagnostic: String = "",
        val profile: Map<String, Any> = emptyMap(),
        val streamTypes: List<Long> = emptyList(),
    )

    // Deliberate debug-only system-property hook; inaccessible APIs leave the plan unchanged.
    @SuppressLint("PrivateApi")
    fun readProperty(): String? {
        if (!BuildConfig.DEBUG) return null
        return runCatching {
            Class
                .forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, "debug.cardeck.audio_setup_latency_ms") as? String
        }.getOrNull()
    }

    fun prepare(
        plan: String,
        debug: Boolean,
        property: String?,
    ): Prepared {
        if (!debug || property.isNullOrBlank()) return Prepared(plan, diagnostic = "unchanged (disabled)")
        val value =
            validProperty(property)
                ?: return Prepared(plan, diagnostic = "unapplied (invalid property; expected integer 32..2000)")
        return runCatching {
            require(plan.length <= 65536)
            StrictJson(plan).check()
            val entries = JSONArray(plan)
            val objects = (0 until entries.length()).map { entries.get(it) as JSONObject }
            require(objects.all { it.opt("streamType") is Int })
            require(objects.map { it.getInt("streamType") }.distinct().size == objects.size)
            val audio =
                objects.filter {
                    it.getInt("streamType") in 100..103 || it.has("audioType") || it.has("audioFormat") || it.has("audioLatencyMs")
                }
            if (audio.isEmpty()) {
                return Prepared(
                    plan,
                    diagnostic = "unapplied (no audio; tracking plan order only)",
                    streamTypes = objects.map { it.getInt("streamType").toLong() },
                )
            }
            require(audio.size == 1)
            val selected = audio.single()
            require(selected.get("streamType") == 102 && selected.get("audioType") == "media")
            val original = selected.get("audioLatencyMs")
            require(original is Int && original in 32..2000)
            selected.put("audioLatencyMs", value)
            Prepared(
                if (original == value) plan else entries.toString(),
                original,
                value,
                "type=102 audioType=media original=$original requested=$value wire=unverified",
                buildMap {
                    for (key in listOf(
                        "audioFormat",
                        "controlPort",
                        "spf",
                        "input",
                        "supportsHighAccuracyTimestamps",
                        "latencyMin",
                        "latencyMax",
                        "streamConnectionID",
                    )) {
                        if (selected.has(key)) {
                            val field = selected.get(key)
                            require(field !is Number || field is Int || field is Long)
                            put(key, if (field is Number) field.toLong() else field)
                        }
                    }
                    // This experiment's known native AAC-LC profile: do not infer other codecs.
                    if (get("audioFormat") == 4194304L) {
                        if (!containsKey("spf")) put("spf", 1024L)
                        if (!containsKey("supportsHighAccuracyTimestamps")) put("supportsHighAccuracyTimestamps", true)
                    }
                    if (!containsKey("input")) put("input", false)
                },
                objects.map { it.getInt("streamType").toLong() },
            )
        }.getOrElse { Prepared(plan, diagnostic = "unapplied (malformed, unmatched or ambiguous plan)") }
    }

    fun validProperty(property: String?): Int? =
        property?.takeIf { it.matches(Regex("[1-9][0-9]*")) }?.toIntOrNull()?.takeIf { it in 32..2000 }

    /** Android's JSONObject accepts duplicate keys, trailing commas and coercions. Do not edit those plans. */
    private class StrictJson(
        private val text: String,
    ) {
        private var position = 0

        fun check() {
            value(0)
            whitespace()
            require(position == text.length)
        }

        private fun whitespace() {
            while (position < text.length && text[position] in " \r\n\t") position++
        }

        private fun take(c: Char): Boolean {
            whitespace()
            return (position < text.length && text[position] == c).also { if (it) position++ }
        }

        private fun string(): String {
            whitespace()
            val start = position
            require(text[position++] == '"')
            while (position < text.length) {
                val c = text[position++]
                require(c >= ' ')
                if (c == '"') return JSONTokener(text.substring(start, position)).nextValue() as String
                if (c == '\\') {
                    val escape = text[position++]
                    require(escape in "\"\\/bfnrtu")
                    if (escape == 'u') {
                        repeat(4) { require(text[position++].digitToIntOrNull(16) != null) }
                    }
                }
            }
            error("unterminated string")
        }

        private fun value(depth: Int) {
            require(depth < 32)
            whitespace()
            when (text[position]) {
                '{' -> {
                    position++
                    val keys = HashSet<String>()
                    if (take('}')) return
                    do {
                        require(keys.add(string()))
                        require(take(':'))
                        value(depth + 1)
                    } while (take(','))
                    require(take('}'))
                }
                '[' -> {
                    position++
                    if (take(']')) return
                    do {
                        value(depth + 1)
                    } while (take(','))
                    require(take(']'))
                }
                '"' -> string()
                else -> {
                    val start = position
                    while (position < text.length && text[position] !in ",]} \r\n\t") position++
                    require(
                        text.substring(start, position).matches(Regex("true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")),
                    )
                }
            }
        }
    }
}
