package io.github.shaonialife.cardeck.audio.voicemic

import io.github.shaonialife.cardeck.input.AssistantVoicePresence
import io.github.shaonialife.cardeck.input.AssistantVoiceTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMicSpeechTest {
    @Test fun noFreshTaskOwnershipOrInactiveSessionMeansNoProbeResources() {
        var active = true
        var owned = false
        var starts = 0
        val scope =
            VoiceMicSpeech({ active }, { owned }) { _, _ ->
                starts++
                AutoCloseable {}
            }
        val task = AssistantVoiceTask(123, "task", "activity", 10189)
        scope.voiceStarted(task)
        assertEquals(0, starts)
        owned = true
        active = false
        scope.voiceStarted(task)
        assertEquals(0, starts)
        active = true
        scope.voiceStarted(task)
        assertEquals(1, starts)
        scope.close()
    }

    @Test fun unknownForeignAndPrewarmDoNotStartButOwnVoiceNeedsNoMusicOwner() {
        var starts = 0
        var closes = 0
        var active = true
        val scope =
            VoiceMicSpeech({ active }) { _, _ ->
                starts++
                AutoCloseable { closes++ }
            }
        scope.voiceStarted(null)
        assertEquals(0, starts) // prewarm/failed/ambiguous relay
        val task = AssistantVoiceTask(123, "task", "activity", 10189)
        scope.voiceStarted(task)
        assertEquals(1, starts)
        scope.voiceStarted(task)
        assertEquals(1, starts)
        scope.close()
        scope.close()
        active = false
        scope.voiceStarted(task)
        assertEquals(1, starts)
        assertEquals(1, closes)
    }

    @Test fun confirmedAbsenceRequiresTwoFreshObservationsAndUnknownIsNotAbsence() {
        val end = VoiceMicSpeech.EndProof()
        assertFalse(end.observe(AssistantVoicePresence.ABSENT))
        assertFalse(end.observe(AssistantVoicePresence.UNKNOWN))
        assertFalse(end.observe(AssistantVoicePresence.ABSENT))
        assertFalse(end.observe(AssistantVoicePresence.PRESENT))
        assertFalse(end.observe(AssistantVoicePresence.ABSENT))
        assertTrue(end.observe(AssistantVoicePresence.ABSENT))
    }
}
