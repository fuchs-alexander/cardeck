package io.github.shaonialife.cardeck.shizuku

/** Process termination precedes asynchronous Binder-policy-death handling. Never overlap it. */
internal fun awaitAudioRouteQuiescence(
    noMixes: () -> Boolean,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    val deadline = now() + 1000
    while (!noMixes()) {
        check(now() < deadline) { "Native policy routes remain; refusing backend overlap" }
        sleep(minOf(20L, deadline - now()))
    }
}
