package io.github.shaonialife.cardeck.airplay

internal data class AirPlaySetupIdentity(
    val osBuildVersion: String,
    val osVersion: String,
    val model: String,
    val name: String,
) {
    fun forDebugSetup(property: (String) -> String?): AirPlaySetupIdentity {
        fun field(
            key: String,
            default: String,
            platform: String,
        ): String =
            when (val value = property("debug.cardeck.setup_$key")?.trim()) {
                null, "" -> default
                "platform" -> platform
                else -> value
            }

        return AirPlaySetupIdentity(
            osBuildVersion = field("os_build", "21F90", osBuildVersion),
            osVersion = field("os_version", "17.5.1", osVersion),
            model = field("model", "iPhone14,2", model),
            name = field("name", "iPhone", name),
        )
    }
}
