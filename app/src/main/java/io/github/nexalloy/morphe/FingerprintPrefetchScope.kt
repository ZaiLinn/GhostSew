package io.github.nexalloy.morphe

/** Prefetch is optional; queries outside this scope still resolve on demand. */
internal class FingerprintPrefetchScope private constructor(private val prefixes: List<String>) {
    fun includes(className: String): Boolean = prefixes.any(className::startsWith)

    companion object {
        private const val MORPHE = "io.github.nexalloy.morphe."
        private const val REVANCED = "io.github.nexalloy.revanced."

        fun forPackage(packageName: String): FingerprintPrefetchScope? = when (packageName) {
            "com.google.android.youtube" -> listOf("${MORPHE}youtube.", "${MORPHE}shared.")
            "com.google.android.apps.youtube.music" -> listOf("${MORPHE}music.", "${MORPHE}shared.")
            "com.reddit.frontpage" -> listOf("${MORPHE}reddit.", "${MORPHE}shared.misc.glide.")
            "com.twitter.android" -> listOf("${REVANCED}twitter.")
            "com.instagram.android" -> listOf("${REVANCED}instagram.", "${REVANCED}meta.")
            "com.instagram.barcelona" -> listOf("${REVANCED}threads.", "${REVANCED}meta.")
            "com.facebook.katana" -> listOf("${REVANCED}facebook.")
            "com.google.android.gm" -> listOf("${REVANCED}gmail.")
            "tv.twitch.android.app" -> listOf("${REVANCED}twitch.")
            "jp.pxv.android" -> listOf("${REVANCED}pixiv.")
            "com.medium.reader" -> listOf("${REVANCED}medium.")
            "com.tumblr" -> listOf("${REVANCED}tumblr.")
            "com.quora.android" -> listOf("${REVANCED}quora.")
            "easy.sudoku.puzzle.solver.free" -> listOf("${REVANCED}sudoku.")
            "org.wikipedia" -> listOf("${REVANCED}wikipedia.")
            else -> null
        }?.let(::FingerprintPrefetchScope)
    }
}
