package io.github.shaonialife.cardeck.input

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.shaonialife.cardeck.launcher.DefaultMapPrefs
import io.github.shaonialife.cardeck.launcher.VirtualLauncher
import io.github.shaonialife.cardeck.shizuku.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SteeringAssistantLauncherTest {
    private lateinit var context: Context
    private val launched = mutableListOf<ComponentName>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", null)
        Settings.Secure.putString(context.contentResolver, "assistant", null)
    }

    private fun installLauncher(pkg: String): ComponentName {
        val component = ComponentName(pkg, "$pkg.Home")
        val info =
            ResolveInfo().apply {
                activityInfo =
                    ActivityInfo().apply {
                        packageName = pkg
                        name = component.className
                        exported = true
                        enabled = true
                        applicationInfo =
                            ApplicationInfo().apply {
                                packageName = pkg
                                enabled = true
                            }
                    }
            }
        shadowOf(context.packageManager).addOrUpdateActivity(info.activityInfo)
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
            info,
        )
        return component
    }

    private fun launch(): Boolean =
        SteeringAssistantLauncher.launchDefault(context, {}, {
            launched.add(it)
            true
        })

    @Test
    fun voiceServiceSelectsCurrentDefaultPackageNotHardcodedClaude() {
        val selected = installLauncher("example.other.assistant")
        installLauncher("example.fallback")
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "example.other.assistant/.VoiceService")
        Settings.Secure.putString(context.contentResolver, "assistant", "example.fallback/.AssistActivity")
        assertTrue(launch())
        assertEquals(listOf(selected), launched)
    }

    @Test
    fun emptyVoiceServiceFallsBackToAssistantComponentPackage() {
        val selected = installLauncher("example.fallback")
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "")
        Settings.Secure.putString(context.contentResolver, "assistant", "example.fallback/.AssistActivity")
        assertTrue(launch())
        assertEquals(listOf(selected), launched)
    }

    @Test
    fun absentMalformedOrNonlaunchableDefaultFailsClosed() {
        assertFalse(launch())
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "not-a-component")
        assertFalse(launch())
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "example.missing/.VoiceService")
        assertFalse(launch())
        assertTrue(launched.isEmpty())
    }

    @Test
    fun productionWiringUsesVirtualLauncherAndFailsWithoutCarAppDisplay() {
        installLauncher("example.assistant")
        Settings.Secure.putString(context.contentResolver, "assistant", "example.assistant/.Service")
        val logs = mutableListOf<String>()
        assertFalse(SteeringAssistantLauncher.launchDefault(context, logs::add))
        assertTrue(logs.any { it.contains("车机启动失败") })
        // 真正的 VirtualLauncher.launchApp 在无 appDisplayId 时拒绝；不能绕过到手机。
    }

    @Test
    fun fullProductionFlowResolvesLaunchesThenKeysOtherDefaultsWithoutTaskInspection() {
        val selected = installLauncher("example.other.assistant")
        Settings.Secure.putString(context.contentResolver, "assistant", "example.other.assistant/.Service")
        val calls = mutableListOf<String>()
        val dispatcher =
            SteeringAssistantCarFlow.create(
                context,
                enabled = { true },
                active = { true },
                enqueue = { it() },
                log = {},
                exec = { cmd, _ ->
                    calls.add(cmd)
                    Shell.Result(0, "")
                },
                launchApp = {
                    assertEquals(selected, it)
                    calls.add("launch")
                    true
                },
                display = { 95 },
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(listOf("launch", "input keyevent KEYCODE_ASSIST"), calls)
    }

    @Test
    fun productionFlowCannotSendVoiceKeyWhenRealVirtualLauncherRejectsWithoutCarDisplay() {
        installLauncher("example.assistant")
        Settings.Secure.putString(context.contentResolver, "assistant", "example.assistant/.Service")
        var commands = 0
        val dispatcher =
            SteeringAssistantCarFlow.create(
                context,
                enabled = { true },
                active = { true },
                enqueue = { it() },
                log = {},
                exec = { _, _ ->
                    commands++
                    Shell.Result(0, "")
                },
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(0, commands)
    }

    @Test
    fun productionClaudeFlowSnapshotsBeforeKeyAndMovesOnlyFreshOverlayToCurrentAppDisplay() {
        val selected = installLauncher("com.anthropic.claude")
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = "com.anthropic.claude"
                activities = arrayOf(context.packageManager.getActivityInfo(selected, 0))
                applicationInfo =
                    ApplicationInfo().apply {
                        packageName = "com.anthropic.claude"
                        uid = 10189
                        enabled = true
                    }
            },
        )
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "com.anthropic.claude/.VoiceService")
        val fixture = javaClass.getResource("/assistant/claude-overlay.txt")!!.readText()
        var state = "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\nDisplay #0 (activities from top to bottom):\n"
        val calls = mutableListOf<String>()
        var playback = AssistantMusicPlayback.PLAYING
        var onState: ((AssistantMusicState?) -> Unit)? = null
        val player =
            object : AssistantMusicController {
                override val token: Any = "exact-music-token"
                override val packageName = "example.music"

                override fun state() = AssistantMusicState(token, true, playback)

                override fun observe(listener: (AssistantMusicState?) -> Unit): AutoCloseable {
                    onState = listener
                    return AutoCloseable { onState = null }
                }

                override fun pause() {
                    calls.add("pause")
                    playback = AssistantMusicPlayback.PAUSED
                    onState?.invoke(state())
                }

                override fun play() {
                    error("must not resume before own task ends")
                }
            }
        var poll: (() -> Boolean)? = null
        var owned: AssistantVoiceTask? = null
        val music =
            AssistantMusicPauseScope(
                ownerFactory = {
                    AssistantMusicPauseOwner(
                        sessions = { listOf(player) },
                        active = { true },
                        route = { "route" },
                        inCall = { false },
                        userVersion = { 0L },
                        commit = { _, _, action ->
                            action()
                            true
                        },
                        now = { 0L },
                        sleep = {},
                        log = {},
                    )
                },
                presence = {
                    owned = it
                    AssistantVoicePresence.PRESENT
                },
                schedule = { work, _ ->
                    poll = work
                    AutoCloseable {}
                },
            )
        val dispatcher =
            SteeringAssistantCarFlow.create(
                context,
                enabled = { true },
                active = { true },
                enqueue = { it() },
                log = {},
                exec = { cmd, _ ->
                    calls.add(cmd)
                    when (cmd) {
                        "input keyevent KEYCODE_ASSIST" -> state = fixture
                        "am display move-stack 348 95" ->
                            state =
                                fixture
                                    .replace(
                                        "Display #0 (activities from top to bottom):",
                                        "Display #0 (activities from top to bottom):\nDisplay #95 (activities from top to bottom):",
                                    ).substringBeforeLast("Display #95")
                    }
                    Shell.Result(0, if (cmd.startsWith("dumpsys")) state else "")
                },
                launchApp = {
                    assertEquals(selected, it)
                    calls.add("launch")
                    true
                },
                display = { 95 },
                music = music,
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(
            listOf(
                "launch",
                "dumpsys activity activities",
                "pause",
                "input keyevent KEYCODE_ASSIST",
                "dumpsys activity activities",
                "dumpsys activity activities",
                "am display move-stack 348 95",
                "dumpsys activity activities",
            ),
            calls,
        )
        try {
            assertTrue(poll!!.invoke())
            assertEquals(348, owned?.id)
            assertEquals(10189, owned?.uid)
        } finally {
            music.invalidate()
        }
    }

    @Test
    fun unexportedDisabledOrUnresolvableLauncherNeverLaunchesOrKeys() {
        for (case in 0..2) {
            val component = installLauncher("example.unsafe$case")
            Settings.Secure.putString(context.contentResolver, "assistant", "${component.packageName}/.Service")
            val metadata = ActivityInfo(context.packageManager.getActivityInfo(component, 0))
            when (case) {
                0 -> {
                    metadata.exported = false
                    metadata.targetActivity = "${component.packageName}.ExportedTarget"
                }
                1 -> metadata.enabled = false
                2 -> shadowOf(context.packageManager).getInternalMutablePackageInfo(component.packageName).applicationInfo.enabled = false
            }
            shadowOf(context.packageManager).addOrUpdateActivity(metadata)
            // Intent 查询仍返回原来的可启动结果，不能拿它替代实际 alias/activity 元数据。
            if (case != 2) {
                assertEquals(component, context.packageManager.getLaunchIntentForPackage(component.packageName)?.component)
            }
            var launches = 0
            var keys = 0
            val dispatcher =
                SteeringAssistantCarFlow.create(
                    context,
                    enabled = { true },
                    active = { true },
                    enqueue = { it() },
                    log = {},
                    launchApp = {
                        launches++
                        true
                    },
                    exec = { _, _ ->
                        keys++
                        Shell.Result(0, "")
                    },
                    display = { 95 },
                )
            dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
            assertEquals("unsafe metadata case $case", 0, launches)
            assertEquals(0, keys)
        }
    }

    @Test
    fun activityDisappearingAfterIntentResolutionNeverLaunchesOrKeys() {
        val component = installLauncher("example.disappearing")
        Settings.Secure.putString(context.contentResolver, "assistant", "${component.packageName}/.Service")
        val pm = context.packageManager
        val racingContext =
            object : ContextWrapper(context) {
                var reads = 0

                override fun getPackageManager(): PackageManager {
                    if (++reads == 2) {
                        shadowOf(pm).removeActivity(component)
                        shadowOf(pm).removeResolveInfosForIntent(
                            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(component.packageName),
                            component.packageName,
                        )
                    }
                    return pm
                }
            }
        var launches = 0
        var keys = 0
        val dispatcher =
            SteeringAssistantCarFlow.create(
                racingContext,
                enabled = { true },
                active = { true },
                enqueue = { it() },
                log = {},
                launchApp = {
                    launches++
                    true
                },
                exec = { _, _ ->
                    keys++
                    Shell.Result(0, "")
                },
                display = { 95 },
            )
        dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
        assertEquals(0, launches)
        assertEquals(0, keys)
    }

    @Test
    fun exportedEnabledAliasIsCheckedAsAliasNotAsItsPrivateTarget() {
        val alias = installLauncher("example.alias")
        val metadata =
            ActivityInfo(context.packageManager.getActivityInfo(alias, 0)).apply {
                targetActivity = "example.alias.PrivateTarget"
            }
        shadowOf(context.packageManager).addOrUpdateActivity(metadata)
        Settings.Secure.putString(context.contentResolver, "assistant", "example.alias/.Service")
        assertTrue(launch())
        assertEquals(listOf(alias), launched)
    }

    @Test
    fun pinnedOrCustomMapAssistantIsRejectedBeforeExistingLauncherOrVoiceKey() {
        val component = installLauncher("com.anthropic.claude")
        Settings.Secure.putString(context.contentResolver, "assistant", "${component.packageName}/.Service")
        val pinnedField = VirtualLauncher.javaClass.getDeclaredField("pinnedComponent").apply { isAccessible = true }
        val activeField = VirtualLauncher.javaClass.getDeclaredField("pinnedCardActive").apply { isAccessible = true }
        val oldPinned = pinnedField.get(VirtualLauncher)
        val oldActive = activeField.getBoolean(VirtualLauncher)
        val oldMap = DefaultMapPrefs.manualPackage(context)
        try {
            for (pinned in listOf(true, false)) {
                pinnedField.set(VirtualLauncher, if (pinned) component else null)
                activeField.setBoolean(VirtualLauncher, pinned)
                DefaultMapPrefs.set(context, if (pinned) null else component.packageName)
                var launches = 0
                var keys = 0
                val dispatcher =
                    SteeringAssistantCarFlow.create(
                        context,
                        enabled = { true },
                        active = { true },
                        enqueue = { it() },
                        log = {},
                        launchApp = {
                            launches++
                            true
                        },
                        exec = { _, _ ->
                            keys++
                            Shell.Result(0, "")
                        },
                        display = { 95 },
                    )
                dispatcher.onCommand(mapOf("type" to "requestSiri", "params" to mapOf("siriAction" to 2)))
                assertEquals("special route pinned=$pinned", 0, launches)
                assertEquals(0, keys)
            }
        } finally {
            pinnedField.set(VirtualLauncher, oldPinned)
            activeField.setBoolean(VirtualLauncher, oldActive)
            DefaultMapPrefs.set(context, oldMap)
        }
    }
}
