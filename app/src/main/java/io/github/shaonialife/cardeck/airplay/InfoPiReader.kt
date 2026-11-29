package io.github.shaonialife.cardeck.airplay

/**
 * Liest die HU-Pairing-Identität (`pi`) aus der `/info`-Antwort derselben Verbindung, in der pair-verify läuft.
 * Zuverlässiger als die mDNS-TXT (kann zu spät oder veraltet sein – Review 29.11.).
 *
 * Minimaler Binary-Plist-Leser (bplist00): nur Top-Level-Dict, String-Werte (ASCII/UTF-16). Bei allem
 * Unerwarteten → null (die Reparatur fällt dann auf die mDNS-pi zurück).
 */
internal object InfoPiReader {
    fun topLevelString(
        plist: ByteArray,
        key: String,
    ): String? = runCatching { parse(plist, key) }.getOrNull()

    private fun parse(
        b: ByteArray,
        key: String,
    ): String? {
        if (b.size < 40 || String(b, 0, 8, Charsets.US_ASCII) != "bplist00") return null
        val t = b.size - 32
        val offsetSize = b[t + 6].toInt() and 0xFF
        val refSize = b[t + 7].toInt() and 0xFF
        val numObjects = readUInt(b, t + 8, 8).toInt()
        val topObject = readUInt(b, t + 16, 8).toInt()
        val tableOffsetL = readUInt(b, t + 24, 8)
        // Grenzen gegen kaputte/bösartige Plists（Review B1）
        if (offsetSize !in 1..8 || refSize !in 1..8) return null
        if (numObjects <= 0 || numObjects > b.size) return null
        if (tableOffsetL < 8 || tableOffsetL + numObjects.toLong() * offsetSize > t) return null
        val tableOffset = tableOffsetL.toInt()

        fun objOffset(i: Int): Int {
            require(i in 0 until numObjects)
            return readUInt(b, tableOffset + i * offsetSize, offsetSize).toInt()
        }

        fun lengthAndStart(off: Int): Pair<Int, Int> {
            val low = b[off].toInt() and 0x0F
            if (low != 0x0F) return low to off + 1
            val intMarker = b[off + 1].toInt() and 0xFF
            require(intMarker shr 4 == 0x1)
            val n = 1 shl (intMarker and 0x0F)
            return readUInt(b, off + 2, n).toInt() to off + 2 + n
        }

        fun stringAt(i: Int): String? {
            val off = objOffset(i)
            val type = (b[off].toInt() and 0xFF) shr 4
            val (len, start) = lengthAndStart(off)
            return when (type) {
                0x5 -> String(b, start, len, Charsets.US_ASCII)
                0x6 -> String(b, start, len * 2, Charsets.UTF_16BE)
                else -> null
            }
        }

        val top = objOffset(topObject)
        if ((b[top].toInt() and 0xFF) shr 4 != 0xD) return null
        val (count, start) = lengthAndStart(top)
        if (count < 0 || count > numObjects || start.toLong() + 2L * count * refSize > tableOffset) return null
        for (i in 0 until count) {
            val keyRef = readUInt(b, start + i * refSize, refSize).toInt()
            if (stringAt(keyRef) == key) {
                val valRef = readUInt(b, start + (count + i) * refSize, refSize).toInt()
                return stringAt(valRef)?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun readUInt(
        b: ByteArray,
        off: Int,
        n: Int,
    ): Long {
        var v = 0L
        for (k in 0 until n) v = (v shl 8) or (b[off + k].toLong() and 0xFF)
        return v
    }

    /** Sammelt die erste RTSP-Antwort (Header + Content-Length-Body) und liest daraus `pi`. */
    class ResponseAccumulator(
        private val maxBytes: Int = 64 * 1024,
    ) {
        private val buf = java.io.ByteArrayOutputStream()
        private var done = false
        private var pi: String? = null

        fun accept(
            chunk: ByteArray,
            len: Int = chunk.size,
        ) {
            if (done) return
            buf.write(chunk, 0, len)
            val all = buf.toByteArray()
            val headerEnd = indexOf(all, "\r\n\r\n".toByteArray())
            if (headerEnd < 0) {
                if (all.size > maxBytes) done = true
                return
            }
            val header = String(all, 0, headerEnd, Charsets.ISO_8859_1)
            val length =
                Regex("(?im)^content-length:\\s*(\\d+)")
                    .find(header)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull()
            if (length == null) {
                done = true
                return
            }
            val bodyStart = headerEnd + 4
            if (bodyStart + length > maxBytes) {
                done = true
                return
            }
            if (all.size < bodyStart + length) return
            pi = topLevelString(all.copyOfRange(bodyStart, bodyStart + length), "pi")
            done = true
        }

        fun pi(): String? = pi

        private fun indexOf(
            a: ByteArray,
            p: ByteArray,
        ): Int {
            outer@ for (i in 0..a.size - p.size) {
                for (j in p.indices) if (a[i + j] != p[j]) continue@outer
                return i
            }
            return -1
        }
    }
}
