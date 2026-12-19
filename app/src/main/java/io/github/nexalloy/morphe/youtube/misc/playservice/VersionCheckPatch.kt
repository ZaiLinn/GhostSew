@file:Suppress("ktlint:standard:property-naming")

package io.github.nexalloy.morphe.youtube.misc.playservice

import io.github.nexalloy.morphe.shared.YouTubeVersion
import io.github.nexalloy.patch
import kotlin.properties.Delegates

// Use notNull delegate so an exception is thrown if these fields are accessed before they are set.

var is_20_22_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_26_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_28_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_29_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_30_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_31_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_34_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_35_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_37_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_38_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_39_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_40_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_41_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_43_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_45_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_46_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_47_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_49_or_greater : Boolean by Delegates.notNull()
    private set
var is_20_51_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_02_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_03_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_04_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_05_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_06_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_07_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_08_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_10_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_11_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_12_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_13_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_14_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_15_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_16_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_17_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_18_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_19_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_20_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_21_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_23_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_24_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_25_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_26_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_28_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_29_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_30_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_31_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_32_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_33_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_35_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_36_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_38_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_39_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_40_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_41_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_42_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_43_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_44_or_greater : Boolean by Delegates.notNull()
    private set
var is_21_45_or_greater : Boolean by Delegates.notNull()
    private set

var is_21_46_or_greater: Boolean by Delegates.notNull()
var is_21_49_or_greater: Boolean by Delegates.notNull()
    private set

val VersionCheck = patch {
    val version = YouTubeVersion(checkNotNull(installedVersionName))

    is_20_22_or_greater = version.atLeast(20, 22)
    is_20_26_or_greater = version.atLeast(20, 26)
    is_20_28_or_greater = version.atLeast(20, 28)
    is_20_29_or_greater = version.atLeast(20, 29)
    is_20_30_or_greater = version.atLeast(20, 30)
    is_20_31_or_greater = version.atLeast(20, 31)
    is_20_34_or_greater = version.atLeast(20, 34)
    is_20_35_or_greater = version.atLeast(20, 35)
    is_20_37_or_greater = version.atLeast(20, 37)
    is_20_38_or_greater = version.atLeast(20, 38)
    is_20_39_or_greater = version.atLeast(20, 39)
    is_20_40_or_greater = version.atLeast(20, 40)
    is_20_41_or_greater = version.atLeast(20, 41)
    is_20_43_or_greater = version.atLeast(20, 43)
    is_20_45_or_greater = version.atLeast(20, 45)
    is_20_46_or_greater = version.atLeast(20, 46)
    is_20_47_or_greater = version.atLeast(20, 47)
    is_20_49_or_greater = version.atLeast(20, 49)
    is_20_51_or_greater = version.atLeast(20, 51)
    is_21_02_or_greater = version.atLeast(21, 2)
    is_21_03_or_greater = version.atLeast(21, 3)
    is_21_04_or_greater = version.atLeast(21, 4)
    is_21_05_or_greater = version.atLeast(21, 5)
    is_21_06_or_greater = version.atLeast(21, 6)
    is_21_07_or_greater = version.atLeast(21, 7)
    is_21_08_or_greater = version.atLeast(21, 8)
    is_21_10_or_greater = version.atLeast(21, 10)
    is_21_11_or_greater = version.atLeast(21, 11)
    is_21_12_or_greater = version.atLeast(21, 12)
    is_21_13_or_greater = version.atLeast(21, 13)
    is_21_14_or_greater = version.atLeast(21, 14)
    is_21_15_or_greater = version.atLeast(21, 15)
    is_21_16_or_greater = version.atLeast(21, 16)
    is_21_17_or_greater = version.atLeast(21, 17)
    is_21_18_or_greater = version.atLeast(21, 18)
    is_21_19_or_greater = version.atLeast(21, 19)
    is_21_20_or_greater = version.atLeast(21, 20)
    is_21_21_or_greater = version.atLeast(21, 21)
    is_21_23_or_greater = version.atLeast(21, 23)
    is_21_24_or_greater = version.atLeast(21, 24)
    is_21_25_or_greater = version.atLeast(21, 25)
    is_21_26_or_greater = version.atLeast(21, 26)
    is_21_28_or_greater = version.atLeast(21, 28)
    is_21_29_or_greater = version.atLeast(21, 29)
    is_21_30_or_greater = version.atLeast(21, 30)
    is_21_31_or_greater = version.atLeast(21, 31)
    is_21_32_or_greater = version.atLeast(21, 32)
    is_21_33_or_greater = version.atLeast(21, 33)
    is_21_35_or_greater = version.atLeast(21, 35)
    is_21_36_or_greater = version.atLeast(21, 36)
    is_21_38_or_greater = version.atLeast(21, 38)
    is_21_39_or_greater = version.atLeast(21, 39)
    is_21_40_or_greater = version.atLeast(21, 40)
    is_21_41_or_greater = version.atLeast(21, 41)
    is_21_42_or_greater = version.atLeast(21, 42)
    is_21_43_or_greater = version.atLeast(21, 43)
    is_21_44_or_greater = version.atLeast(21, 44)
    is_21_45_or_greater = version.atLeast(21, 45)
    is_21_46_or_greater = version.atLeast(21, 46)
    is_21_49_or_greater = version.atLeast(21, 49)
}
