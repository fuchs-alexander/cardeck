package io.github.shaonialife.cardeck.shizuku

internal class HelperStartGate {
    private val permit = java.util.concurrent.CountDownLatch(1)

    @Volatile private var cancelled = false

    fun permit() = permit.countDown()

    fun cancel() {
        cancelled = true
        permit.countDown()
    }

    fun awaitPermission() {
        permit.await()
        ensureActive()
    }

    fun ensureActive() {
        check(!cancelled) { "Parent cancelled before helper registration" }
    }
}
