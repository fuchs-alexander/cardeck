package io.github.shaonialife.cardeck.shizuku

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Process

/** Audio-only context; never used for virtual devices or displays. */
internal class AudioAttributionContext(
    base: Context,
) : ContextWrapper(base) {
    private val audioPackage =
        when (val uid = Process.myUid()) {
            0 -> "root"
            2000 -> "com.android.shell"
            else -> error("Submix requires root or shell, got uid=$uid")
        }

    private val audioAttribution =
        AttributionSource
            .Builder(Process.myUid())
            .setPackageName(audioPackage)
            .also { builder ->
                // Match the explicit PID used by the successful Android 17 capture probe.
                // Never silently fall back to a base context with another UID/package.
                AttributionSource.Builder::class.java
                    .getMethod("setPid", Int::class.javaPrimitiveType)
                    .invoke(builder, Process.myPid())
            }.build()

    override fun getAttributionSource(): AttributionSource = audioAttribution

    override fun getPackageName(): String = audioPackage

    override fun getOpPackageName(): String = audioPackage

    override fun getApplicationContext(): Context = this

    override fun getDeviceId(): Int = 0
}
