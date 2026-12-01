package io.github.shaonialife.cardeck.shizuku

import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Paths

internal data class HelperProcessIdentity(
    val pid: Int,
    val startTicks: Long,
    val uid: Int,
)

internal fun readHelperProcessIdentity(pid: Int): HelperProcessIdentity? {
    require(pid > 0)

    fun read(name: String) = Files.readAllBytes(Paths.get("/proc/$pid/$name")).toString(Charsets.UTF_8)
    return try {
        val first = read("stat")
        val status = read("status")
        val identity = parseHelperProcessIdentity(pid, first, status)
        check(identity == parseHelperProcessIdentity(pid, read("stat"), status)) { "Helper identity changed while reading /proc" }
        identity
    } catch (_: NoSuchFileException) {
        null // Only kernel ENOENT is death evidence. EACCES/malformed data must propagate.
    }
}

internal fun parseHelperProcessIdentity(
    pid: Int,
    stat: String,
    status: String,
): HelperProcessIdentity {
    check(stat.substringBefore(' ').toIntOrNull() == pid) { "Unexpected helper PID in /proc" }
    val endName = stat.lastIndexOf(')')
    check(endName > 0) { "Malformed helper stat" }
    val fields = stat.substring(endName + 1).trim().split(Regex("\\s+"))
    val start = fields.getOrNull(19)?.toLongOrNull()
    check(start != null && start > 0) { "Missing helper starttime" }
    val uid =
        status
            .lineSequence()
            .firstOrNull { it.startsWith("Uid:") }
            ?.substringAfter(':')
            ?.trim()
            ?.split(Regex("\\s+"))
    check(uid != null && uid.size >= 2 && uid[0] == "2000" && uid[1] == "2000") { "Helper is not real/effective UID 2000" }
    return HelperProcessIdentity(pid, start, 2000)
}
