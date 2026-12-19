package io.github.nexalloy.morphe.shared

/** YouTube and Music gates are release thresholds. Parse the installed version once per process. */
internal class YouTubeVersion(versionName: String) {
    private val major: Int
    private val minor: Int
    private val patch: Int

    init {
        val parts = versionName.substringBefore('-').split('.')
        require(parts.size in 2..3 && parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }) {
            "Unrecognized YouTube host version"
        }
        major = parts[0].toInt()
        minor = parts[1].toInt()
        patch = parts.getOrNull(2)?.toInt() ?: 0
    }

    fun atLeast(major: Int, minor: Int, patch: Int = 0): Boolean = when {
        this.major != major -> this.major > major
        this.minor != minor -> this.minor > minor
        else -> this.patch >= patch
    }
}
