package io.github.nexalloy.revanced.facebook.ad

import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodListDirect
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Modifier

/*
 * Anchors and structural searches derived from Hushfacebook (GPL-3.0), especially:
 *   ads/sponsoredsearch/SearchResultAnchors.kt + HideSponsoredSearchResultsPatch.kt
 *   ads/affiliate/HideAffiliateLinksPatch.kt
 *   ads/telemetry/BlockAdTelemetryPatch.kt
 *   feed/aidetected/Fingerprints.kt + HideAiDetectedPostsPatch.kt
 *   feed/postprompts/HidePostPromptsPatch.kt
 * and its extensions/facebook/.../ads/SearchAdFilter.java. All names below are
 * string/structural anchors verified against the 588.0.0.42.55 host dex; no
 * obfuscated LX/...; name from those comments is used.
 */

/** Kept string in the GraphQLGraphSearchResultRole enum's initializer. */
internal const val SEARCH_ROLE_ANCHOR = "DEPENDENT_SEARCH_ADS"

/**
 * The nine roles SearchAdFilter.AD_ROLES hides. The enum's `<clinit>` names all of
 * them in 588 (verified in classes7.dex on LX/0Fyk;).
 */
internal val SEARCH_AD_ROLES = setOf(
    "SEARCH_ADS",
    "DEPENDENT_SEARCH_ADS",
    "LATE_DEPENDENT_SEARCH_ADS",
    "TOP_POSITION_SEARCH_ADS",
    "TOP_POSITION_SHOPPABLE_ADS",
    "MARKETPLACE_SEARCH_ADS",
    "MARKETPLACE_BOOSTED_LISTING_SEARCH_ADS",
    "SEARCH_ADS_DISCOVERY_HEADER",
    "SEARCH_ADS_FLOATING_SEE_MORE",
)

/** Legacy fallback for hosts whose story accessor does not embed the model tag. */
internal const val GEN_AI_TRANSPARENCY_PLUGIN =
    "com.facebook.feed.plugins.header.subtitle.impl.genaitransparency.GenAiTransparencyPlugin"

internal const val GRAPHQL_STORY = "com.facebook.graphql.model.GraphQLStory"
internal const val BASE_MODEL_WITH_TREE = "com.facebook.graphql.modelutil.BaseModelWithTree"
internal const val TREE_JNI = "com.facebook.graphservice.tree.TreeJNI"
internal val DETECTED_AI_FLAG_HASH = "was_detected_as_ai_generated".hashCode()
internal const val DETECTED_AI_TYPE = "XFBAIGeneratedDetectedInfo"

/** Kept string from the bumper component's constructor. */
internal const val BUMPER_COMPONENT = "NTFeedStoryBumperComponent"

/** Kept method-name prefix of the feed video plugin's footer check. */
internal const val FOOTER_HIDDEN_PREFIX = "isFooterHidden$"

/**
 * Void methods that send an advertising ID or register an app install. Per
 * BlockAdTelemetryPatch.kt, "fb4a_launch_custom_data" is a string-table entry in
 * 588, so it is deliberately not used here.
 */
internal val AD_ID_SENDER_ANCHORS = listOf(
    "ReportAdvertiserIDMutation",
    "https://www.facebook.com/privacy_sandbox/mobile/register/source?tracking_data=",
    "app_new_install",
)

/** The search result role enum: the only enum whose initializer names every ad role. */
internal val searchRoleEnums = findMethodListDirect {
    findMethod { matcher { usingStrings(SEARCH_ROLE_ANCHOR) } }
        .filter { it.isStaticInitializer }
        .filter { it.declaredClass?.superClass?.name == "java.lang.Enum" }
}

/**
 * Non-static fields of the role enum: one is the search module's role. Hushfacebook
 * finds the module class the same way before checking its `result_role` constructor
 * and ImmutableList converter; checking the converter below is enough for a hook.
 */
internal val searchRoleFields = findFieldListDirect {
    val role = searchRoleEnums().singleOrNull()?.declaredClassName ?: return@findFieldListDirect emptyList()
    findField { matcher { type(role) } }
        .filter { !Modifier.isStatic(it.modifiers) && it.declaredClassName != role }
}

/**
 * The module list converter: Hushfacebook proves the page builders hand what this
 * static (ImmutableList)ImmutableList returns to the page constructor as its module
 * list. Filtering this method's result therefore filters every search page.
 */
internal val searchModuleConverters = findMethodListDirect {
    val modules = searchRoleFields().map { it.declaredClassName }.toSet()
    if (modules.isEmpty()) return@findMethodListDirect emptyList()
    findMethod {
        matcher {
            returnType(IMMUTABLE_LIST)
            paramTypes(IMMUTABLE_LIST)
        }
    }.filter { it.declaredClassName in modules && Modifier.isStatic(it.modifiers) && !it.isConstructor }
        .distinctBy { it.descriptor }
}

/** The bumper component's static (props) -> Z predicate. */
internal val bumperChecks = findMethodListDirect {
    val components = findMethod { matcher { usingStrings(BUMPER_COMPONENT) } }
        .filter { it.isConstructor && it.paramCount == 0 && BUMPER_COMPONENT in it.usingStrings }
        .map { it.declaredClassName }.toSet()
    findMethod { matcher { returnType("boolean"); paramCount(1) } }
        .filter { it.declaredClassName in components && Modifier.isStatic(it.modifiers) }
        .distinctBy { it.descriptor }
}

/** The single static String lookup the footer check asks for an attachment's footer id. */
internal val affiliateFooterIdLookups = findMethodListDirect {
    findMethod { matcher { name(FOOTER_HIDDEN_PREFIX, StringMatchType.StartsWith) } }
        .flatMap { it.invokes }
        .filter { Modifier.isStatic(it.modifiers) && it.returnTypeName == "java.lang.String" }
        .distinctBy { it.descriptor }
}

// The 591 label plugin no longer calls the detected-info getter. Both versions
// pass the same GraphQL field and type identifiers to getCachedModel.
internal val aiStoryAccessors = findMethodListDirect {
    val detected = findMethod {
        matcher {
            declaredClass(GRAPHQL_STORY)
            paramCount(0)
            usingNumbers(typeTag(DETECTED_AI_TYPE), -1258690940)
        }
    }.filter { method ->
        !Modifier.isStatic(method.modifiers) && method.invokes.any { it.name == "getCachedModel" }
    }
    if (detected.isNotEmpty()) return@findMethodListDirect detected
    findMethod { matcher { declaredClass(GEN_AI_TRANSPARENCY_PLUGIN) } }
        .flatMap { it.invokes }
        .filter {
            // DexKit's returnTypeName is dotted (e.g. "X.04I3"), not a descriptor,
            // so test returnType.descriptor for object types.
            it.declaredClassName == GRAPHQL_STORY && it.paramCount == 0 &&
                it.returnType?.descriptor?.startsWith("L") == true &&
                !it.returnTypeName.startsWith("java.") && !it.isConstructor
        }.distinctBy { it.descriptor }
}

/** Hushfacebook's feed funnel; returning false here drops that edge. */
internal val feedEdgeFunnels = findMethodListDirect {
    findMethod { matcher { name("addNewEdgeToCollection"); returnType("boolean") } }
        .distinctBy { it.descriptor }
}

internal val adIdSenders = findMethodListDirect {
    AD_ID_SENDER_ANCHORS.flatMap { anchor ->
        findMethod { matcher { usingStrings(anchor); returnType("void") } }
            .filter { anchor in it.usingStrings }
    }.filter { !it.isConstructor && !it.isStaticInitializer }.distinctBy { it.descriptor }
}
