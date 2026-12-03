package io.github.shaonialife.cardeck.audio.voicemic

/** Fixed diagnostics only; never classify or log arbitrary exception messages. */
internal class VoiceMicFailure(
    val code: Code,
) : UnsupportedOperationException() {
    enum class Code {
        UNSUPPORTED_SSRC,
        UNSUPPORTED_SPF_FRAMING,
        UNSUPPORTED_NONCE_WINDOW,
        UNSUPPORTED_FRAMING,
        ELD_DECODER_UNAVAILABLE,
        PCM_FORMAT_NOT_CONFIRMED,
        PCM_FORMAT_UNSUPPORTED,
        DECODER_INPUT_STALLED,
        EOS_INPUT_STALLED,
        EOS_TIMEOUT,
    }

    enum class Phase { OPEN, SETUP, RECEIVE_DECODE, FINALIZE, UNBLOCK }

    companion object {
        fun diagnostic(
            error: Exception,
            phase: Phase,
        ): String {
            val code = (error as? VoiceMicFailure)?.code?.name ?: "UNKNOWN"
            return "phase=$phase code=$code exception=${error.javaClass.simpleName.take(80)}"
        }
    }
}
