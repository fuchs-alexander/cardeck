package io.github.shaonialife.cardeck.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class AirPlaySetupIdentityTest {
    private val platform = AirPlaySetupIdentity("CP2A.260605.016", "17", "iPhone", "iPhone")

    @Test
    fun debugDefaultsUseCoherentIphoneIdentity() {
        val identity = platform.forDebugSetup { null }
        assertEquals(AirPlaySetupIdentity("21F90", "17.5.1", "iPhone14,2", "iPhone"), identity)
    }

    @Test
    fun everyFieldCanBeOverriddenIndependently() {
        val properties =
            mapOf(
                "debug.cardeck.setup_os_build" to "21G93",
                "debug.cardeck.setup_os_version" to "17.6.1",
                "debug.cardeck.setup_model" to "iPhone14,5",
                "debug.cardeck.setup_name" to "Test iPhone",
            )
        for ((key, expected) in properties) {
            val identity = platform.forDebugSetup { if (it == key) expected else null }
            val defaults = AirPlaySetupIdentity("21F90", "17.5.1", "iPhone14,2", "iPhone")
            val expectedIdentity =
                when (key) {
                    "debug.cardeck.setup_os_build" -> defaults.copy(osBuildVersion = expected)
                    "debug.cardeck.setup_os_version" -> defaults.copy(osVersion = expected)
                    "debug.cardeck.setup_model" -> defaults.copy(model = expected)
                    else -> defaults.copy(name = expected)
                }
            assertEquals(key, expectedIdentity, identity)
        }
    }

    @Test
    fun originalIdentityCanBeRestoredWithoutChangingSystemProperties() {
        assertEquals(platform, platform.forDebugSetup { "platform" })
    }

    @Test
    fun emptyPropertiesRestoreDefaults() {
        assertEquals(platform.forDebugSetup { null }, platform.forDebugSetup { "" })
    }
}
