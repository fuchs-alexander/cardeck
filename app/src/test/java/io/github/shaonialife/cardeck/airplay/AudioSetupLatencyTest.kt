package io.github.shaonialife.cardeck.airplay

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class AudioSetupLatencyTest {
    private val plan =
        """[{"streamType":130,"unknown":"keep"},{"streamType":110,"uuid":"screen"},{"streamType":102,"audioType":"media","audioFormat":4194304,"audioLatencyMs":250,"controlPort":44132,"spf":1024,"latencyMin":11025,"latencyMax":11025,"unknown":{"value":true}}]"""

    @Test
    fun overrideChangesOnlySelectedLatencyBeforeDispatch() {
        val result = AudioSetupLatency.prepare(plan, true, "150")
        val expected = JSONArray(plan).apply { getJSONObject(2).put("audioLatencyMs", 150) }
        assertEquals(expected.toString(), JSONArray(result.plan).toString())
        assertEquals(250, result.original)
        assertEquals(150, result.requested)
        assertTrue(result.diagnostic.contains("unverified"))
    }

    @Test
    fun disabledInvalidAndReleasePreserveOriginalBytes() {
        for (value in listOf(null, "", " ", "31", "2001", "-1", "1.5", "+150", "0150", "999999999999", "abc")) {
            assertEquals(plan, AudioSetupLatency.prepare(plan, true, value).plan)
        }
        assertEquals(plan, AudioSetupLatency.prepare(plan, false, "150").plan)
    }

    @Test
    fun validBoundsAndAudioOnlyDynamicPlan() {
        val dynamic = """[{"streamType":102,"audioType":"media","audioFormat":4194304,"audioLatencyMs":250}]"""
        for (value in listOf(32, 150, 250, 2000)) {
            val result = AudioSetupLatency.prepare(dynamic, true, "$value")
            assertEquals(value, JSONArray(result.plan).getJSONObject(0).getInt("audioLatencyMs"))
        }
    }

    @Test
    fun ambiguousMalformedAndOtherProfilesFailClosed() {
        val target = """{"streamType":102,"audioType":"media","audioLatencyMs":250}"""
        for (input in listOf(
            "[$target,$target]",
            """[$target,{"streamType":100,"audioType":"media"}]""",
            """[$target,{"streamType":104,"audioType":"unknown"}]""",
            """[$target,{"streamType":110},{"streamType":110}]""",
            """[$target,{"streamType":"100"}]""",
            """[{"streamType":101,"audioType":"media","audioLatencyMs":250}]""",
            """[{"streamType":102,"audioType":"telephony","audioLatencyMs":250}]""",
            """[{"streamType":102,"streamType":102,"audioType":"media","audioLatencyMs":250}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":250,"audioLatencyMs":300}]""",
            """[{"streamType":102,"audioType":"media"}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":"250"}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":250.5}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":250,"audioFormat":4194304.5}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":250,"unknown":"bad\q"}]""",
            """[{"streamType":102,"audioType":"media","audioLatencyMs":250,"unknown":{"x":1,"x":2}}]""",
            "[null,$target]",
            "[$target,]",
            "[$target] trailing",
            "{",
        )) {
            val result = AudioSetupLatency.prepare(input, true, "150")
            assertEquals(input, result.plan)
            assertNull(result.requested)
            assertTrue(result.diagnostic.contains("unapplied"))
        }
    }
}
