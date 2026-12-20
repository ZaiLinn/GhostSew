package io.github.nexalloy.revanced.twitter.custom

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.*

private const val TEXT = "Ljava/lang/String;"

internal object XLandingBadges : Fingerprint(
    definingClass = "Lcom/x/main/api/landing/", name = "toString",
    strings = listOf("LandingBadgesState(accountBadgeCounts=", ", tabData="),
)

internal object XLandingConstructor : Fingerprint(
    classFingerprint = XLandingBadges, name = "<init>",
    parameters = listOf("Ljava/util/Map;", "I", "Z", "Ljava/util/LinkedHashMap;"),
)

internal val xDrawerRows = findMethodListDirect {
    findMethod { searchPackages("com.x.main.drawer") }
        .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" }.filter {
            val types = it.paramTypeNames
            types.size in 7..11 && types.count { type -> type == "java.lang.String" } == 1 &&
                "androidx.compose.runtime.Composer" in types &&
                (types.any { type -> type.startsWith("com.x.icons.") } ||
                    (types.size == 9 && types[1] == "java.lang.String"))
        }.also { check(it.size == 4) }
}

internal object XImageUrl : Fingerprint(
    definingClass = "Lcom/x/media/imageloader/", isStatic = true, returnType = TEXT,
    parameters = listOf(TEXT, TEXT), strings = listOf("format", "name"),
)

// Media3's ideal track selector takes elapsed time and an already calculated bitrate budget.
internal object XAdaptiveTrack : Fingerprint(
    definingClass = "Landroidx/media3/exoplayer/trackselection/", isStatic = false,
    parameters = listOf("J", "J"), returnType = "I",
    filters = listOf(methodCall(parameters = listOf("I", "J"), returnType = "Z")),
)

internal object XBlurTierEnum : Fingerprint(
    definingClass = "Lcom/x/device/clustering/", name = "<clinit>",
    strings = listOf("NONE", "PROGRESSIVE_ALPHA", "PROGRESSIVE_BLUR"),
)

internal val xBlurTierMethods = findMethodListDirect {
    val blurTier = XBlurTierEnum.run().declaredClassName
    val clustering = findMethod {
        searchPackages("com.x.device.clustering")
        matcher { usingStrings("mediaPerformanceClass", "socModel") }
    }.single().declaredClass!!
    clustering.methods.filter {
        !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
            it.paramTypeNames.isEmpty() && it.returnTypeName == blurTier
    }.also { check(it.isNotEmpty()) }
}

@RequireAppVersion(minVersion = "12.52.0")
internal object XHazeBlurConfig : Fingerprint(
    definingClass = "Lcom/x/android/haze/", name = "toString",
    strings = listOf("ConfiguredHazeBlurEnabled(delegate=", ", skipsHazeWhenBlurDisabled="),
)

@RequireAppVersion(minVersion = "12.52.0")
internal object XHazeBlurConfigConstructor : Fingerprint(
    classFingerprint = XHazeBlurConfig, name = "<init>",
    parameters = listOf("Lcom/x/compose/core/", "Z", "Z", "Z", "Z", "Z", "Z", "Z"),
)
