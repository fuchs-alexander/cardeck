package io.github.shaonialife.cardeck.audio.voicemic

import org.json.JSONObject

internal class VoiceMicTransaction(
    val connectionId: Long,
    val localPort: Int,
) : AutoCloseable {
    init {
        require(connectionId > 0 && localPort in 1..65535)
    }

    @Volatile var accepted = false
        private set

    @Volatile var recorded = false
        private set

    @Volatile var failure: String? = null
        private set
    private var closed = false

    fun request(): String =
        """{"streamType":100,"audioType":"speechRecognition","audioFormat":134217728,"streamConnectionID":$connectionId,"dataPort":$localPort,"sampleRate":24000,"channels":1,"spf":512,"framesPerPacket":512}"""

    /** A Main100 response is never offered to the media plan's event queue.
     * The connection ID is required, not inferred from an unauthenticated UDP header.
     */
    @Synchronized fun offer(event: JSONObject): Boolean {
        if (closed) return false
        if (event.optString("type") == "recorded") {
            if (!accepted) return false
            recorded = true
            return true
        }
        if (event.optString("type") != "streamSetup" ||
            event.optInt("streamType") != 100 ||
            event.optString("streamConnectionID").toLongOrNull() != connectionId
        ) {
            return false
        }
        val valid =
            listOf(
                "spf" to 512L,
                "framesPerPacket" to 512L,
                "audioFormat" to 134217728L,
                "sampleRate" to 24000L,
                "channels" to 1L,
            ).all { (key, value) ->
                !event.has(key) || event.optLong(key, -1) == value
            } &&
                (!event.has("audioType") || event.optString("audioType") == "speechRecognition")
        if (!valid) failure = "unsupported Main100 response format/SPF" else accepted = true
        return true
    }

    @Synchronized override fun close() {
        closed = true
    }
}
