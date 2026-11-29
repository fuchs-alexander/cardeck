package io.github.shaonialife.cardeck.shizuku

/** Eigene Displays mit gleichem Namen wie das neu anzulegende (Altlast aus abgestürzter App-Sitzung). */
internal object StaleDisplayPolicy {
    fun sameNameIds(
        owned: Map<Int, String?>,
        newName: String,
    ): List<Int> = owned.filter { it.value == newName }.keys.toList()
}
