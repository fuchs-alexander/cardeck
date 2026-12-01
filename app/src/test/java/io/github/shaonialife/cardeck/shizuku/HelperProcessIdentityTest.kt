package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HelperProcessIdentityTest {
    @Test
    fun usesKernelPidStartTicksAndRealEffectiveUidNotProcessNameOrLauncherPid() {
        val stat = "73 (helper (app_process)) S " + (4..21).joinToString(" ") { "0" } + " 901 0"
        assertEquals(HelperProcessIdentity(73, 901, 2000), parseHelperProcessIdentity(73, stat, "Uid:\t2000\t2000\t2000\t2000\n"))
        assertThrows(IllegalStateException::class.java) {
            parseHelperProcessIdentity(74, stat, "Uid:\t2000\t2000\t2000\t2000\n")
        }
        assertThrows(IllegalStateException::class.java) {
            parseHelperProcessIdentity(73, stat, "Uid:\t0\t0\t0\t0\n")
        }
    }

    @Test
    fun unreadableOrMalformedProcDataIsUnknownNotProofOfDeath() {
        assertThrows(IllegalStateException::class.java) { parseHelperProcessIdentity(73, "", "") }
    }
}
