package io.github.shaonialife.cardeck.shizuku

internal fun submixUsesShellProcess(uid: Int): Boolean = uid == 0

internal fun submixHelperRate(
    uid: Int,
    args: Array<String>,
): Int {
    require(uid == 2000) { "Capture helper requires actual shell UID 2000, got $uid" }
    require(args.size == 1) { "Expected one sample-rate argument" }
    val rate = args[0].toIntOrNull()
    require(rate == 44100 || rate == 48000) { "Unsupported submix sample rate" }
    return rate
}
