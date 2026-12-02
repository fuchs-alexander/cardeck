package io.github.shaonialife.cardeck.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ACL-Entprellung (kopfloser Betrieb): Nach erfolgreichem CarPlay-Aufbau beendet ein ACL-Disconnect
 * die Sitzung erst nach einer Karenzzeit – und nur, wenn das Zielgerät in der Zwischenzeit nicht
 * wieder verbunden hat (kurzes HFP-/ACL-Wackeln ≠ Aussteigen).
 */
class AutoStopDebounceTest {
    @Before
    fun setUp() {
        AutoStopPolicy.onConnectionStarted()
        AutoStopPolicy.onCarPlayEstablished()
    }

    @Test
    fun disconnectWithoutReconnect_stopsAfterGrace() {
        val token = AutoStopPolicy.beginStopGrace()
        assertTrue(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun reconnectWithinGrace_cancelsStop() {
        val token = AutoStopPolicy.beginStopGrace()
        AutoStopPolicy.onAclConnected()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun sessionAlreadyEnded_noStop() {
        val token = AutoStopPolicy.beginStopGrace()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = false))
    }

    @Test
    fun newConnectionRoundDuringGrace_noStop() {
        val token = AutoStopPolicy.beginStopGrace()
        AutoStopPolicy.onConnectionStarted()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true))
    }

    @Test
    fun graceIsSeveralSeconds() {
        assertTrue(AutoStopPolicy.STOP_GRACE_MS in 5_000L..30_000L)
    }
}

/**
 * 8T 2026-11-29 12:17–12:22 (logs/2026-11-29_8t-overnight/): Der BMW trennt BT-ACL während WLAN-CarPlay
 * regulär. Mit Auto-Verbinden beendete die 10-s-Karenz deshalb laufende Sitzungen (12:22:21.966
 * „宽限期内车机未重连——收起会话“ ohne vorheriges EOF). Läuft der Video-Stream, ist das kein Aussteigen.
 */
class AutoStopStreamingTest {
    @Before
    fun setUp() {
        AutoStopPolicy.onConnectionStarted()
        AutoStopPolicy.onCarPlayEstablished()
    }

    @Test
    fun aclDropWhileStreaming_isIgnored() {
        org.junit.Assert.assertEquals(
            AutoStopPolicy.Decision.IGNORE_STREAMING,
            AutoStopPolicy.decide(sessionRunning = true, establishedThisRound = true, streaming = true),
        )
    }

    @Test
    fun graceExpiryWhileStreaming_doesNotStop() {
        val token = AutoStopPolicy.beginStopGrace()
        assertFalse(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true, streaming = true))
    }

    @Test
    fun graceExpiryAfterStreamEnded_stops() {
        val token = AutoStopPolicy.beginStopGrace()
        assertTrue(AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true, streaming = false))
    }
}

/**
 * 8T 2026-12-02 10:16 (logs/2026-12-02_10-32-48_8t/main_debug.log:8835,10268,11329): Der BMW trennt
 * BT-ACL ca. 1 s vor Encoderstart → 10-s-Karenz läuft. Trennt die HU die Sitzung danach per EOF
 * (Watchdog ~10 s), ist CarDeck bereits im Retention-Zustand; die Karenz darf Sitzung und Dienst
 * dann nicht mehr beenden – das Retention-Ende (mit Auto-Verbinden-Logik) bleibt zuständig.
 */
class AutoStopRetentionTest {
    @Before
    fun setUp() {
        AutoStopPolicy.onConnectionStarted()
    }

    @Test
    fun graceExpiryWhileStreaming_isIgnored() {
        AutoStopPolicy.onCarPlayEstablished()
        val token = AutoStopPolicy.beginStopGrace()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.IGNORE_STREAMING,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = true, retentionActive = false),
        )
    }

    @Test
    fun graceExpiryDuringRetentionAfterEof_isIgnored() {
        AutoStopPolicy.onCarPlayEstablished()
        val token = AutoStopPolicy.beginStopGrace()
        // EOF → Retention, Video steht, Zielgerät nicht wieder verbunden
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.IGNORE_RETENTION,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = true),
        )
        assertFalse(
            AutoStopPolicy.shouldStopAfterGrace(token, sessionRunning = true, streaming = false, retentionActive = true),
        )
    }

    @Test
    fun aclDropDuringRetention_isIgnored() {
        AutoStopPolicy.onCarPlayEstablished()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.Decision.IGNORE_RETENTION,
            AutoStopPolicy.decide(sessionRunning = true, streaming = false, retentionActive = true),
        )
    }

    @Test
    fun graceExpiryAfterStreamEnded_withoutRetention_stopsAsBefore() {
        AutoStopPolicy.onCarPlayEstablished()
        val token = AutoStopPolicy.beginStopGrace()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.STOP_SESSION,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = false),
        )
    }

    @Test
    fun neverEstablished_unchanged() {
        // #38: vor dem ersten Aufbau bleibt es beim Ignorieren – auch ohne Retention
        org.junit.Assert.assertEquals(
            AutoStopPolicy.Decision.IGNORE_NOT_ESTABLISHED,
            AutoStopPolicy.decide(sessionRunning = true, streaming = false, retentionActive = false),
        )
        val token = AutoStopPolicy.beginStopGrace()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.NO_LONGER_STOP,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = false),
        )
    }

    @Test
    fun noSession_stillStopsIdleService_evenDuringRetention() {
        org.junit.Assert.assertEquals(
            AutoStopPolicy.Decision.STOP_IDLE_SERVICE,
            AutoStopPolicy.decide(sessionRunning = false, streaming = false, retentionActive = true),
        )
    }

    @Test
    fun aclReconnectWithinGrace_reportedSeparately() {
        AutoStopPolicy.onCarPlayEstablished()
        val token = AutoStopPolicy.beginStopGrace()
        AutoStopPolicy.onAclConnected()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.ACL_RECONNECTED,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = true),
        )
    }

    @Test
    fun retentionEnteredDuringSettle_isIgnoredOnRecheck() {
        // Erste Prüfung: Video gerade gestoppt, Retention noch nicht gesetzt → STOP (vorläufig)
        AutoStopPolicy.onCarPlayEstablished()
        val token = AutoStopPolicy.beginStopGrace()
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.STOP_SESSION,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = false),
        )
        // Nachprüfung nach STOP_SETTLE_MS: onEnded hat inzwischen die Retention betreten
        org.junit.Assert.assertEquals(
            AutoStopPolicy.GraceOutcome.IGNORE_RETENTION,
            AutoStopPolicy.afterGrace(token, sessionRunning = true, streaming = false, retentionActive = true),
        )
        assertTrue(AutoStopPolicy.STOP_SETTLE_MS in 500L..5_000L)
    }
}
