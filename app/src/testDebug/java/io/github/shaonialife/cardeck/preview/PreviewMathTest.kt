package io.github.shaonialife.cardeck.preview

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewMathTest {
    @Test
    fun outputSizeEvenAndMin() {
        assertEquals(800 to 480, PreviewMath.outputSize(800, 480))
        assertEquals(1440 to 540, PreviewMath.outputSize(1440, 540))
        assertEquals(800 to 480, PreviewMath.outputSize(801, 481))
        assertEquals(320 to 180, PreviewMath.outputSize(100, 50))
    }

    @Test
    fun dockDensityMatchesSessionFormula() {
        assertEquals(420, PreviewMath.dockDensity(1440, 540))
        assertEquals(373, PreviewMath.dockDensity(800, 480))
        assertEquals(420, PreviewMath.dockDensity(1160, 540))
    }

    @Test
    fun identityWhenViewEqualsOutput() {
        assertEquals(0, PreviewMath.toCar(0f, 1440, 1440))
        assertEquals(700, PreviewMath.toCar(700.4f, 1440, 1440))
        assertEquals(1439, PreviewMath.toCar(1440f, 1440, 1440))
    }

    @Test
    fun parsesCarPlayDisplayIds() {
        val dump =
            """
            DisplayDeviceInfo{"CarPlayDock": uniqueId="virtual:x", 111 x 480 ...}
            mDisplayInfos: "CarPlayDock", displayId 21, ...
            "CarPlayApp", displayId 22, ... "CarPlayApp", displayId 22
            "scrcpy", displayId 20
            "CarPlayMap", displayId 23
            """.trimIndent()
        assertEquals(listOf(21, 22, 23), PreviewMath.carPlayDisplayIds(dump))
        assertEquals(emptyList<Int>(), PreviewMath.carPlayDisplayIds("\"scrcpy\", displayId 8"))
    }

    @Test
    fun scaledView() {
        // View 1080 breit (Hauptdisplay), Ausgabe 1440 → Faktor 4/3
        assertEquals(1200, PreviewMath.toCar(900f, 1080, 1440))
        assertEquals(240, PreviewMath.toCar(80f, 180, 540))
        assertEquals(0, PreviewMath.toCar(-5f, 1080, 1440))
        assertEquals(0, PreviewMath.toCar(10f, 0, 1440))
    }
}
