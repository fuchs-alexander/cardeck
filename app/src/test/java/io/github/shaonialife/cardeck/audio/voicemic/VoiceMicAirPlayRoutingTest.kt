package io.github.shaonialife.cardeck.audio.voicemic

import io.github.shaonialife.cardeck.airplay.AirPlayLink
import io.github.shaonialife.cardeck.iap2.Iap2SenderSession
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class VoiceMicAirPlayRoutingTest {
    private fun link(): AirPlayLink =
        AirPlayLink(
            Iap2SenderSession.CarPlayEndpoint("", "", 0, 0, 7000, null, null, null, listOf("127.0.0.1")),
            {},
        )

    private fun set(
        link: AirPlayLink,
        name: String,
        value: Any,
    ) {
        AirPlayLink::class.java
            .getDeclaredField(name)
            .apply { isAccessible = true }
            .set(link, value)
    }

    private fun route(
        link: AirPlayLink,
        event: String,
    ) {
        AirPlayLink::class.java
            .getDeclaredMethod("routePlanEvent", JSONObject::class.java)
            .apply { isAccessible = true }
            .invoke(link, JSONObject(event))
    }

    @Suppress("UNCHECKED_CAST")
    private fun queue(link: AirPlayLink): LinkedBlockingQueue<JSONObject> =
        AirPlayLink::class.java
            .getDeclaredField("controlEventQueue")
            .apply { isAccessible = true }
            .get(link) as LinkedBlockingQueue<JSONObject>

    @Test fun armedExperimentDoesNotStealAnExistingNormalMain100Plan() {
        val link = link()
        set(link, "voiceMicEnabled", true)
        route(link, """{"type":"streamSetup","streamType":100,"streamConnectionID":"7"}""")
        assertEquals(100, queue(link).poll()?.optInt("streamType"))
        assertNull(link.reserveVoiceMicId()) // Existing Main100 is not eligible for the probe.
    }

    @Test fun actualRouterKeepsMedia102AndRejectsLateProbeRepliesAfterClose() {
        val link = link()
        set(link, "voiceMicEnabled", true)
        val tx = VoiceMicTransaction(123, 1234)
        set(link, "voiceMicTransaction", tx)
        route(link, """{"type":"streamSetup","streamType":102,"streamConnectionID":"8"}""")
        assertEquals(102, queue(link).poll()?.optInt("streamType"))
        route(link, """{"type":"streamSetup","streamType":100,"streamConnectionID":"123"}""")
        assertTrue(tx.accepted)
        assertTrue(queue(link).isEmpty())
        tx.close()
        route(link, """{"type":"recorded"}""")
        assertFalse(tx.recorded)
        assertTrue(queue(link).isEmpty())
    }

    @Test fun defaultOffRetainsTheOriginalEventQueueAndMakesNoProbeId() {
        val link = link()
        route(link, """{"type":"streamSetup","streamType":100,"streamConnectionID":"7"}""")
        assertEquals(100, queue(link).poll()?.optInt("streamType"))
        route(link, """{"type":"recorded"}""")
        assertEquals("recorded", queue(link).poll()?.optString("type"))
        assertNull(link.reserveVoiceMicId())
    }
}
