package io.github.shaonialife.cardeck.airplay

internal object AudioSetupWire {
    fun start(
        debug: Boolean,
        property: () -> String?,
        encrypted: Boolean,
        open: (ByteArray, ByteArray, ByteArray) -> ByteArray?,
        log: (String) -> Unit,
    ): Session? {
        if (!debug) return null
        val snapshot = property()
        if (AudioSetupLatency.validProperty(snapshot) == null) return null
        return Session(snapshot, encrypted, open, log)
    }

    class Session(
        private val property: String?,
        encrypted: Boolean,
        open: (ByteArray, ByteArray, ByteArray) -> ByteArray?,
        log: (String) -> Unit,
    ) {
        private data class Round(
            val prepared: AudioSetupLatency.Prepared,
            val number: Int,
            val remaining: ArrayDeque<Long>,
        )

        private var round: Round? = null
        private var generation = 0
        private var lastCseq: Int? = null
        private var tainted = false
        private val connectionIds = HashSet<Long>()
        private val trace =
            AirPlaySetupTrace("AUDIOSETUPEXP WIRE (unverified if observer stops)", encrypted, open, log) { headers, body ->
                runCatching {
                    if (headers.first().startsWith("RTSP/")) return@runCatching
                    require(headers.first().endsWith(" RTSP/1.0"))
                    val cseq = cseq(headers)
                    val previous = lastCseq
                    if (previous != null && cseq <= previous) tainted = true
                    lastCseq = maxOf(previous ?: -1, cseq)
                    if (!headers.first().startsWith("SETUP ")) return@runCatching
                    val root = Plist(body).read() as Map<*, *>
                    val streams = root["streams"] as? List<*> ?: return@runCatching
                    val stream = streams.single() as Map<*, *>
                    val type = stream["type"] as Long
                    val current = round
                    val expected = current?.prepared ?: AudioSetupLatency.Prepared("")
                    val ordered = current != null && current.remaining.firstOrNull() == type
                    if (ordered) current!!.remaining.removeFirst() else tainted = true
                    if (type == 102L && stream["audioType"] == "media") {
                        val id = stream["streamConnectionID"] as? Long
                        val fresh = id != null && id > 0 && connectionIds.size < 32 && connectionIds.add(id)
                        val bound = ordered && previous != null && !tainted && fresh && matchesProfile(stream, expected)
                        if (!bound) tainted = true
                        describe(headers, stream, expected, bound, current?.number)?.let(log)
                    }
                }.onFailure { tainted = true }
            }

        @Synchronized
        fun prepare(plan: String): AudioSetupLatency.Prepared {
            if (round != null || lastCseq == null || ++generation > 32) tainted = true
            val prepared = AudioSetupLatency.prepare(plan, true, property)
            round = Round(prepared, generation, ArrayDeque(prepared.streamTypes))
            return prepared
        }

        /** No unresolved SETUP may silently become the next plan's proof. Ownership is object identity. */
        @Synchronized
        fun finish(prepared: AudioSetupLatency.Prepared) {
            val current = round
            if (current?.prepared !== prepared || current.remaining.isNotEmpty()) tainted = true
            round = null
        }

        @Synchronized
        fun accept(bytes: ByteArray) = trace.accept(bytes)
    }

    private fun cseq(headers: List<String>): Int {
        val value =
            headers
                .filter { it.substringBefore(':').equals("CSeq", true) }
                .single()
                .substringAfter(':')
                .trim()
        require(value.matches(Regex("[0-9]+")))
        return value.toInt()
    }

    private fun matchesProfile(
        stream: Map<*, *>,
        expected: AudioSetupLatency.Prepared,
    ): Boolean {
        val profile = expected.profile
        if (expected.requested == null || profile["audioFormat"] !is Long || profile["spf"] !is Long) return false
        val port = profile["controlPort"] as? Long ?: return false
        if (port !in 1..65535) return false
        return profile.all { (key, value) -> stream[key] == value }
    }

    /** Only allowlisted scalar fields; never log raw SETUPs, identities, stream IDs or encryption keys. */
    private fun describe(
        headers: List<String>,
        stream: Map<*, *>,
        expected: AudioSetupLatency.Prepared,
        bound: Boolean,
        round: Int?,
    ): String {
        val cseq = cseq(headers)
        val latency = stream["audioLatencyMs"] as? Long
        val status =
            when {
                !bound || expected.requested == null || latency == null -> "unverified"
                latency == expected.original?.toLong() -> "unchanged"
                latency == expected.requested.toLong() -> "confirmed"
                else -> "mismatch"
            }
        val fields =
            listOf(
                "type",
                "audioType",
                "audioLatencyMs",
                "audioFormat",
                "controlPort",
                "spf",
                "input",
                "supportsHighAccuracyTimestamps",
                "latencyMin",
                "latencyMax",
            ).mapNotNull { key ->
                val value = stream[key]
                if (value is Long || value is Boolean || key == "audioType" && value == "media") "$key=$value" else null
            }.joinToString(" ")
        return "AUDIOSETUPEXP WIRE plan=${round ?: "-"} CSeq=$cseq bodyKind=bplist00 original=${expected.original ?: "-"} " +
            "requested=${expected.requested ?: "-"} $fields status=$status (outbound-observed; not HU playout)"
    }

    /** Bounded bplist reader for passive scalar summaries. No native decoder or new dependency. */
    private class Plist(
        private val bytes: ByteArray,
    ) {
        private val trailer = bytes.size - 32
        private var offsets = 0
        private var refs = 0
        private var count = 0
        private var table = 0
        private var visited = 0

        fun read(): Any? {
            require(bytes.size in 40..65536 && String(bytes, 0, 8, Charsets.US_ASCII) == "bplist00")
            offsets = bytes[trailer + 6].toInt() and 255
            refs = bytes[trailer + 7].toInt() and 255
            require(offsets in 1..8 && refs in 1..8)
            count = bounded(uint(trailer + 8, 8), 1, 4096)
            table = bounded(uint(trailer + 24, 8), 8, trailer)
            require(table.toLong() + count.toLong() * offsets <= trailer)
            return obj(bounded(uint(trailer + 16, 8), 0, count - 1), 0)
        }

        private fun bounded(
            value: Long,
            min: Int,
            max: Int,
        ): Int {
            require(value in min.toLong()..max.toLong())
            return value.toInt()
        }

        private fun uint(
            start: Int,
            size: Int,
        ): Long {
            require(size in 1..8 && start >= 0 && start.toLong() + size <= bytes.size)
            var value = 0L
            repeat(size) { value = (value shl 8) or (bytes[start + it].toLong() and 255) }
            return value
        }

        private fun obj(
            reference: Int,
            depth: Int,
        ): Any? {
            require(reference in 0 until count && depth < 16 && ++visited <= 4096)
            val offset = bounded(uint(table + reference * offsets, offsets), 8, table - 1)
            val marker = bytes[offset].toInt() and 255
            val kind = marker shr 4
            val low = marker and 15
            if (kind == 0) {
                return when (low) {
                    8 -> false
                    9 -> true
                    else -> null
                }
            }
            if (kind == 1) {
                require(low <= 3 && offset + 1 + (1 shl low) <= table)
                return uint(offset + 1, 1 shl low)
            }
            var start = offset + 1
            val length =
                if (low < 15) {
                    low
                } else {
                    require(start < table)
                    val sizeMarker = bytes[start++].toInt() and 255
                    require(sizeMarker shr 4 == 1 && (sizeMarker and 15) <= 3)
                    val size = 1 shl (sizeMarker and 15)
                    require(start + size <= table)
                    bounded(uint(start, size), 0, 65536).also { start += size }
                }
            val width =
                when (kind) {
                    4, 5 -> 1
                    6 -> 2
                    10 -> refs
                    13 -> refs * 2
                    else -> error("unsupported plist type")
                }
            require(start.toLong() + length.toLong() * width <= table)
            return when (kind) {
                4 -> null // Opaque data is deliberately not retained or logged.
                5 -> String(bytes, start, length, Charsets.US_ASCII)
                6 -> String(bytes, start, length * 2, Charsets.UTF_16BE)
                10 -> (0 until length).map { obj(bounded(uint(start + it * refs, refs), 0, count - 1), depth + 1) }
                13 -> {
                    val result = LinkedHashMap<String, Any?>()
                    repeat(length) {
                        val key = obj(bounded(uint(start + it * refs, refs), 0, count - 1), depth + 1) as String
                        require(!result.containsKey(key))
                        result[key] = obj(bounded(uint(start + (length + it) * refs, refs), 0, count - 1), depth + 1)
                    }
                    result
                }
                else -> null
            }
        }
    }
}
