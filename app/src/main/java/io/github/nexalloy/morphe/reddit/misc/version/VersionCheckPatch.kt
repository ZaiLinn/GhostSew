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
    val versionName = installedVersionName ?: ""

    fun isEqualsOrGreaterThan(version: String): Boolean = isVersionAtLeast(versionName, version)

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

internal fun isVersionAtLeast(actual: String?, target: String): Boolean {
    val actualParts = parseVersionSegments(actual) ?: return false
    val targetParts = parseVersionSegments(target) ?: return false
    val maxLength = maxOf(actualParts.size, targetParts.size)
    for (i in 0 until maxLength) {
        val actualSegment = actualParts.getOrElse(i) { 0L }
        val targetSegment = targetParts.getOrElse(i) { 0L }
        if (actualSegment != targetSegment) {
            return actualSegment > targetSegment
        }
    }
    return true
}

private fun parseVersionSegments(version: String?): LongArray? {
    if (version.isNullOrBlank()) return null
    val rawParts = version.trim().split('.')
    val parsed = LongArray(rawParts.size)
    for (i in rawParts.indices) {
        val digits = rawParts[i].takeWhile { it.isDigit() }
        val value = digits.toLongOrNull()
        if (i == 0 && value == null) return null
        parsed[i] = value ?: 0L
    }
    return parsed
}
