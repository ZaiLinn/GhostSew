package io.github.nexalloy.morphe.music.misc.playservice

import io.github.nexalloy.morphe.shared.YouTubeVersion
import io.github.nexalloy.patch
import kotlin.properties.Delegates

// Use notNull delegate so an exception is thrown if these fields are accessed before they are set.

var is_9_19_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_20_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_24_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_26_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_28_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_30_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_32_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_33_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_35_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_37_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_38_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_39_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_41_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_43_or_greater: Boolean by Delegates.notNull()
    private set
var is_9_45_or_greater: Boolean by Delegates.notNull()
    private set

val versionCheckPatch = patch {
    val version = YouTubeVersion(checkNotNull(installedVersionName))

    is_9_19_or_greater = version.atLeast(9, 19)
    is_9_20_or_greater = version.atLeast(9, 20)
    is_9_24_or_greater = version.atLeast(9, 24)
    is_9_26_or_greater = version.atLeast(9, 26)
    is_9_28_or_greater = version.atLeast(9, 28)
    is_9_30_or_greater = version.atLeast(9, 30)
    is_9_32_or_greater = version.atLeast(9, 32)
    is_9_33_or_greater = version.atLeast(9, 33)
    is_9_35_or_greater = version.atLeast(9, 35)
    is_9_37_or_greater = version.atLeast(9, 37)
    is_9_38_or_greater = version.atLeast(9, 38)
    is_9_39_or_greater = version.atLeast(9, 39)
    is_9_41_or_greater = version.atLeast(9, 41)
    is_9_43_or_greater = version.atLeast(9, 43)
    is_9_45_or_greater = version.atLeast(9, 45)
}
