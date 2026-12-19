package io.github.nexalloy.morphe.reddit.misc.version

import io.github.nexalloy.patch
import kotlin.properties.Delegates

var is_2025_48_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_04_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_11_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_15_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_16_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_18_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_24_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_25_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_30_0_or_greater: Boolean by Delegates.notNull()
    private set
var is_2026_33_0_or_greater: Boolean by Delegates.notNull()
    private set

var is_2026_40_0_or_greater: Boolean by Delegates.notNull()
    private set

var is_2026_42_0_or_greater: Boolean by Delegates.notNull()
    private set

var is_2026_46_0_or_greater: Boolean by Delegates.notNull()
    private set

val VersionCheck = patch {
    val versionName = installedVersionName!!

    fun isEqualsOrGreaterThan(version: String): Boolean {
        return versionName >= version
    }

    is_2025_48_0_or_greater = isEqualsOrGreaterThan("2025.48.0")
    is_2026_04_0_or_greater = isEqualsOrGreaterThan("2026.04.0")
    is_2026_11_0_or_greater = isEqualsOrGreaterThan("2026.11.0")
    is_2026_15_0_or_greater = isEqualsOrGreaterThan("2026.15.0")
    is_2026_16_0_or_greater = isEqualsOrGreaterThan("2026.16.0")
    is_2026_18_0_or_greater = isEqualsOrGreaterThan("2026.18.0")
    is_2026_24_0_or_greater = isEqualsOrGreaterThan("2026.24.0")
    is_2026_25_0_or_greater = isEqualsOrGreaterThan("2026.25.0")
    is_2026_30_0_or_greater = isEqualsOrGreaterThan("2026.30.0")
    is_2026_33_0_or_greater = isEqualsOrGreaterThan("2026.33.0")
    is_2026_40_0_or_greater = isEqualsOrGreaterThan("2026.40.0")
    is_2026_42_0_or_greater = isEqualsOrGreaterThan("2026.42.0")
    is_2026_46_0_or_greater = isEqualsOrGreaterThan("2026.46.0")

}
