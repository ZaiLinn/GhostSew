package io.github.nexalloy.revanced.facebook.download

internal const val FACEBOOK_588 = "588.0.0.42.55"
internal const val FACEBOOK_591 = "591.1.0.61.56"
internal val facebookDownloadVersions = setOf(FACEBOOK_588, FACEBOOK_591)

internal data class FacebookMenuBindings(val icon: Int, val imageGetter: String, val sheetMenu: String)

internal fun facebookMenuBindings(version: String?): FacebookMenuBindings = when (version) {
    FACEBOOK_588 -> FacebookMenuBindings(0x7f1a02ef, "EOx", "X.0Rbr")
    FACEBOOK_591 -> FacebookMenuBindings(0x7f1a02fd, "Ehm", "X.0Rza")
    else -> error("Unsupported Facebook menu version $version")
}
