package io.github.shaonialife.cardeck.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetainedDisplayReuseTest {
    @Test
    fun dockIsNeverReusedAppMapPinnedAre() {
        assertFalse(RetainedDisplayReuse.reuseSlot(RetainedDisplayReuse.SLOT_DOCK))
        assertTrue(RetainedDisplayReuse.reuseSlot(RetainedDisplayReuse.SLOT_APP))
        assertTrue(RetainedDisplayReuse.reuseSlot(RetainedDisplayReuse.SLOT_MAP))
        assertTrue(RetainedDisplayReuse.reuseSlot(RetainedDisplayReuse.SLOT_PINNED))
    }

    @Test
    fun slotIndicesMatchRetainedIdsOrder() {
        // VirtualLauncher.attach: retainedIds = [dock, app, map, pinned]
        assertEquals(0, RetainedDisplayReuse.SLOT_DOCK)
        assertEquals(1, RetainedDisplayReuse.SLOT_APP)
        assertEquals(2, RetainedDisplayReuse.SLOT_MAP)
        assertEquals(3, RetainedDisplayReuse.SLOT_PINNED)
    }

    @Test
    fun dockRebuildOnlyWhenReusingWithValidRetainedDock() {
        assertTrue(RetainedDisplayReuse.rebuildDock(reuse = true, retainedDockId = 88))
        assertFalse(RetainedDisplayReuse.rebuildDock(reuse = true, retainedDockId = -1))
        // Frische Anlage: unverändert
        assertFalse(RetainedDisplayReuse.rebuildDock(reuse = false, retainedDockId = 88))
        assertFalse(RetainedDisplayReuse.rebuildDock(reuse = false, retainedDockId = -1))
    }
}
