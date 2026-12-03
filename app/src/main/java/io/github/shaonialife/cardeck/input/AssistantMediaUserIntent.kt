package io.github.shaonialife.cardeck.input

/** 仅本进程已观察到的 HU/仪表盘用户媒体命令；自己的定向 pause 不经过这里。 */
object AssistantMediaUserIntent {
    private val lock = Any()
    private var version = 0L

    fun record() {
        synchronized(lock) { version++ }
    }

    fun version(): Long = synchronized(lock) { version }

    fun ifUnchanged(
        expected: Long,
        action: () -> Unit,
    ): Boolean =
        synchronized(lock) {
            if (version != expected) {
                false
            } else {
                action()
                true
            }
        }
}
