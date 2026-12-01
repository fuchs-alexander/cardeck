package io.github.shaonialife.cardeck.shizuku;

// Synchronous acknowledgement: producer pause hook completes BEFORE policy/recorder release.
interface IAudioRouteRelease {
    void beforeRelease();
    // A replacement backend is active. Rearm pause ownership before publishing its PCM.
    void captureReady(String backend);
}
