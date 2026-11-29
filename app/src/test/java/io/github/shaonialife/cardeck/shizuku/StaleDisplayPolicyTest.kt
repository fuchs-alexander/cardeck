package io.github.shaonialife.cardeck.shizuku

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 8T 2026-11-29: Nach dem nativen App-Absturz 21:48 räumte die App beim Neuaufbau nur CarPlayApp/Map ab –
 * CarPlayDock ist FLAG_PRIVATE und für die App per DisplayManager unsichtbar. Dock #55 blieb mit seinem
 * SCREEN_BRIGHT-Wakelock (Displaygruppe 0) 2 h stehen → Handy-Display ging nie aus. Der Dienst (Eigentümer)
 * räumt deshalb beim Anlegen gleichnamige alte Displays selbst ab.
 */
class StaleDisplayPolicyTest {
    @Test
    fun releasesOwnedDisplaysWithSameName() {
        val owned = linkedMapOf(55 to "CarPlayDock", 59 to "CarPlayApp", 61 to "CarPlayDock")
        assertEquals(listOf(55, 61), StaleDisplayPolicy.sameNameIds(owned, "CarPlayDock"))
        assertEquals(listOf(59), StaleDisplayPolicy.sameNameIds(owned, "CarPlayApp"))
        assertEquals(emptyList<Int>(), StaleDisplayPolicy.sameNameIds(owned, "CarPlayMap"))
    }

    @Test
    fun ignoresUnknownNames() {
        assertEquals(emptyList<Int>(), StaleDisplayPolicy.sameNameIds(mapOf(1 to null), "CarPlayDock"))
    }
}
