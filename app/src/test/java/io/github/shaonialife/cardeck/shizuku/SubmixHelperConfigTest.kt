package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SubmixHelperConfigTest {
    @Test
    fun onlyRootServiceUsesSubprocessAndShellServiceKeepsDirectCapture() {
        assertTrue(submixUsesShellProcess(0))
        assertFalse(submixUsesShellProcess(2000))
    }

    @Test
    fun onlyActualShellUidAndSupportedStereoPcmRatesAreAccepted() {
        assertEquals(44100, submixHelperRate(2000, arrayOf("44100")))
        assertEquals(48000, submixHelperRate(2000, arrayOf("48000")))
        for (uid in listOf(0, 10178)) {
            assertThrows(IllegalArgumentException::class.java) {
                submixHelperRate(uid, arrayOf("44100"))
            }
        }
        for (args in listOf(emptyArray(), arrayOf("16000"), arrayOf("44100", "mic"), arrayOf("44100;id"))) {
            assertThrows(IllegalArgumentException::class.java) {
                submixHelperRate(2000, args)
            }
        }
    }
}
