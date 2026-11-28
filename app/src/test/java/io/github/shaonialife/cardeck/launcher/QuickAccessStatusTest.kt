package io.github.shaonialife.cardeck.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 设置页快捷入口状态行（德语资源）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "de")
class QuickAccessStatusTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun plan(
        applied: List<String> = emptyList(),
        missing: List<String> = emptyList(),
        setDefaultMap: String? = null,
        keptMap: String? = null,
    ) = QuickAccessPlan(emptySet(), setDefaultMap, applied, missing, keptMap)

    @Test
    fun appliedAndMissing() {
        assertEquals(
            "Übernommen: Google Maps, Spotify · Fehlt: SmartTube",
            QuickAccess.statusText(ctx, plan(listOf("Google Maps", "Spotify"), listOf("SmartTube"))),
        )
    }

    @Test
    fun defaultMapSetIsMentioned() {
        assertEquals(
            "Übernommen: Google Maps · Fehlt: Spotify, SmartTube · Standardkarte: Google Maps",
            QuickAccess.statusText(
                ctx,
                plan(listOf("Google Maps"), listOf("Spotify", "SmartTube"), setDefaultMap = QuickAccess.MAPS_PACKAGE),
            ),
        )
    }

    @Test
    fun keptMapUsesPackageWhenNoLabel() {
        assertEquals(
            "Übernommen: Google Maps · Standardkarte bleibt: com.autonavi.amapauto",
            QuickAccess.statusText(ctx, plan(listOf("Google Maps"), keptMap = "com.autonavi.amapauto")),
        )
    }

    @Test
    fun nothingInstalled() {
        assertEquals(
            "Fehlt: Google Maps, Spotify, SmartTube",
            QuickAccess.statusText(ctx, plan(missing = listOf("Google Maps", "Spotify", "SmartTube"))),
        )
    }
}
