package io.github.shaonialife.cardeck.shizuku

/** Boundary shared by the PCM pump and app-reader monitor, not by synchronous Binder close. */
internal fun submixPipeWorker(
    name: String,
    closed: () -> Boolean,
    log: (String) -> Unit,
    close: () -> Unit,
    action: () -> Unit,
): Thread =
    Thread({
        try {
            action()
        } catch (error: Exception) {
            if (!closed()) log("SUBMIX: $name ended: ${error.message}")
        } finally {
            runCatching(close).onFailure { error ->
                log(
                    "AUDIO FATAL: $name cleanup failed; owner retained, replacement blocked: " +
                        "${error.javaClass.simpleName}: ${error.message}",
                )
            }
        }
    }, name).apply { isDaemon = true }
