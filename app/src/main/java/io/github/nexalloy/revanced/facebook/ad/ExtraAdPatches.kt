package io.github.nexalloy.revanced.facebook.ad

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodListFunc
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KProperty0

/** Mirrors HideAdsPatch.kt's guard: one bad hook must not take down the host. */
private val errors = AtomicInteger()
private fun guard(block: () -> Unit) {
    runCatching(block).onFailure {
        if (errors.incrementAndGet() <= 5) {
            Logger.printException({ "Facebook extra ad patch: keeping original data" }, it)
        }
    }
}

private fun PatchExecutor.install(finder: KProperty0<FindMethodListFunc>, hook: (Method) -> Unit): Int {
    var installed = 0
    for (dex in finder.dexMethodList) {
        guard {
            hook(dex.toMethod())
            installed++
        }
    }
    return installed
}

/** GraphQL models tag a type by the first four bytes of its name's MD5. */
internal fun typeTag(name: String): Int {
    val digest = MessageDigest.getInstance("MD5").digest(name.toByteArray(Charsets.UTF_8))
    return ((digest[0].toInt() and 0xff) shl 24) or ((digest[1].toInt() and 0xff) shl 16) or
        ((digest[2].toInt() and 0xff) shl 8) or (digest[3].toInt() and 0xff)
}

/**
 * Derived from Hushfacebook's HideSponsoredSearchResultsPatch/SearchResultAnchors
 * (GPL-3.0). Its module list converter is where Facebook itself drops some search
 * modules; filtering that result removes the ad modules without touching the page
 * layout, its tabs or any organic result.
 */
val HideSponsoredSearchResults = patch(
    name = "Hide sponsored search results",
    description = "Remove sponsored modules from Facebook search results.",
) {
    val enumData = ::searchRoleEnums.dexMethodList.singleOrNull()
        ?: error("No Facebook search result role enum matched")
    val enumType = classLoader.loadClass(enumData.declaredClassName)
    check(enumType.declaredFields.count { it.isEnumConstant } >= SEARCH_AD_ROLES.size) {
        "Facebook search role enum does not declare every ad role"
    }
    val copy = classLoader.loadClass(IMMUTABLE_LIST).getMethod("copyOf", Iterable::class.java)
    var count = 0
    for (dex in ::searchModuleConverters.dexMethodList) {
        guard {
            val module = classLoader.loadClass(dex.declaredClassName)
            val roleGetter = module.declaredMethods.firstOrNull {
                !Modifier.isStatic(it.modifiers) && it.parameterCount == 0 && it.returnType == enumType
            } ?: error("No search module role accessor on ${module.name}")
            roleGetter.isAccessible = true
            dex.toMethod().hookMethod {
                after { param ->
                    guard {
                        val original = param.result as? List<*> ?: return@guard
                        val kept = original.filterNot { item ->
                            if (!module.isInstance(item)) return@filterNot false
                            val roleName = runCatching { roleGetter.invoke(item) as? Enum<*> }.getOrNull()?.name
                                ?: return@filterNot false
                            roleName in SEARCH_AD_ROLES
                        }
                        if (kept.size != original.size) param.result = copy.invoke(null, kept)
                    }
                }
            }
            count++
        }
    }
    check(count > 0) { "No Facebook sponsored search hooks matched" }
    Logger.printInfo { "Facebook sponsored search: $count converter hooks" }
}

/**
 * Derived from Hushfacebook's HideAffiliateLinksPatch (GPL-3.0): the feed video
 * plugin's footer check asks one static String lookup for an attachment's footer
 * id. A null id makes the builder use the plain, empty footer. The comment-sheet
 * card and Shops CTA checks need bytecode injection into a switch, so they are
 * deliberately not attempted by a runtime hook here.
 */
val HideAffiliateProductLinks = patch(
    name = "Hide affiliate product links",
    description = "Drop product-link footers attached to Facebook feed posts.",
) {
    val count = install(::affiliateFooterIdLookups) { method ->
        method.hookMethod { before { it.result = null } }
    }
    check(count > 0) { "No Facebook affiliate product-link hooks matched" }
    Logger.printInfo { "Facebook affiliate links: $count footer id hooks" }
}

/**
 * Derived from Hushfacebook's HidePostPromptsPatch (GPL-3.0): NTFeedStoryBumperComponent
 * has one static (props) -> Z predicate that the bumper plugin and every row making
 * room for it ask. A false answer leaves the post without the strip and without a gap.
 */
val HidePostPrompts = patch(
    name = "Hide post prompts",
    description = "Remove the follow and 'Are you interested?' prompt strip from feed posts.",
) {
    val count = install(::bumperChecks) { method ->
        method.hookMethod { before { it.result = false } }
    }
    check(count > 0) { "No Facebook post prompt hooks matched" }
    Logger.printInfo { "Facebook post prompts: $count bumper checks" }
}

/**
 * Derived from Hushfacebook's HideAiDetectedPostsPatch/Fingerprints (GPL-3.0).
 * Read was_detected_as_ai_generated on the detected-info model and drop
 * the edge at the feed funnel only when the flag is true.
 */
val HideAiDetectedPosts = patch(
    name = "Hide AI-detected posts",
    description = "Hide feed posts Facebook detected as AI-generated.",
) {
    val storyType = classLoader.loadClass(GRAPHQL_STORY)
    val edgeType = classLoader.loadClass(EDGE)
    val treeModel = classLoader.loadClass(BASE_MODEL_WITH_TREE)
    val readFlag = treeModel.getMethod("getCachedBoolean", Int::class.javaPrimitiveType)
    val typeTagField = classLoader.loadClass(TREE_JNI).getDeclaredField("mTypeTag")
    typeTagField.isAccessible = true
    val detectedTag = typeTag(DETECTED_AI_TYPE)
    val accessors = ::aiStoryAccessors.dexMethodList.mapNotNull { dex ->
        runCatching { dex.toMethod().apply { isAccessible = true } }.getOrNull()
    }
    check(accessors.isNotEmpty()) { "No GraphQLStory AI-info accessors matched" }

    fun isAiDetected(story: Any): Boolean {
        for (accessor in accessors) {
            val model = runCatching { accessor.invoke(story) }.getOrNull() ?: continue
            if (!treeModel.isInstance(model)) continue
            if (runCatching { typeTagField.getInt(model) }.getOrNull() != detectedTag) continue
            if (runCatching { readFlag.invoke(model, DETECTED_AI_FLAG_HASH) as? Boolean }.getOrNull() == true) {
                return true
            }
        }
        return false
    }

    val nodes = FeedNodeReader(edgeType)
    val storyGetters = ConcurrentHashMap<Class<*>, List<Method>>()
    fun storyOf(edge: Any): Any? {
        val node = nodes.read(edge)
        if (node != null) return node.takeIf(storyType::isInstance)
        // Older hosts expose a concrete GraphQLStory getter.
        val candidates = storyGetters.getOrPut(edge.javaClass) {
            runCatching {
                edge.javaClass.methods.filter {
                    it.parameterCount == 0 && storyType.isAssignableFrom(it.returnType)
                }.onEach { it.isAccessible = true }
            }.getOrDefault(emptyList())
        }
        return candidates.firstOrNull()?.let { runCatching { it.invoke(edge) }.getOrNull() }
    }

    var count = 0
    for (dex in ::feedEdgeFunnels.dexMethodList) {
        guard {
            dex.toMethod().hookMethod {
                before { param ->
                    guard {
                        val edge = param.args.firstOrNull { edgeType.isInstance(it) } ?: return@guard
                        val story = storyOf(edge) ?: return@guard
                        if (isAiDetected(story)) param.result = false
                    }
                }
            }
            count++
        }
    }
    check(count > 0) { "No Facebook feed edge funnel hooks matched" }
    Logger.printInfo { "Facebook AI-detected posts: $count funnel hooks" }
}

/**
 * Derived from Hushfacebook's BlockAdTelemetryPatch (GPL-3.0): neuter the void
 * methods of the classes whose real names the host keeps, plus the void methods
 * that send an advertising ID. Constructors stay untouched so models still
 * initialise, and abstract methods are never hooked.
 */
val BlockAdTelemetry = patch(
    name = "Block ad telemetry",
    description = "Stop screenshot detection, ad-install attribution and advertising-ID reporting jobs.",
) {
    val targets = listOf(
        "com.facebook.ads.screenshot.AdsScreenshotController",
        "com.facebook.feed.platformads.AppInstallTrackerScheduler",
        "com.facebook.feed.platformads.AppInstallService",
        "com.facebook.attribution.LatStatusJob",
        "com.facebook.privacysandbox.PrivacySandboxCapabilitiesChecker",
        "com.facebook.privacysandbox.protectedaudience.TestPACustomAudienceAppJob",
    )
    var count = 0
    for (name in targets) {
        guard {
            val type = classLoader.loadClass(name)
            for (method in type.declaredMethods) {
                guard {
                    if (Modifier.isAbstract(method.modifiers) || method.returnType != Void.TYPE) return@guard
                    method.isAccessible = true
                    method.hookMethod { before { it.result = null } }
                    count++
                }
            }
        }
    }
    count += install(::adIdSenders) { method -> method.hookMethod { before { it.result = null } } }

    // AttributionIdProvider$Impl.query answers other apps asking for the ad id;
    // Hushfacebook replaces it with a one-row cursor of nulls.
    guard {
        val provider = classLoader.loadClass("com.facebook.katana.provider.AttributionIdProvider\$Impl")
        // Redex renames query() to A0S in 588; Hushfacebook selects it by the
        // five-argument ContentProvider.query shape, so do the same.
        val query = provider.declaredMethods.firstOrNull {
            it.returnType.name == "android.database.Cursor" &&
                it.parameterTypes.map { parameter -> parameter.name } == listOf(
                    "android.net.Uri", "java.lang.String[]", "java.lang.String",
                    "java.lang.String[]", "java.lang.String")
        } ?: return@guard
        query.isAccessible = true
        val cursorType = classLoader.loadClass("android.database.MatrixCursor")
        val constructor = cursorType.getConstructor(Array<String>::class.java)
        val addRow = cursorType.getMethod("addRow", Array<Any?>::class.java)
        query.hookMethod {
            before { param ->
                guard {
                    val cursor = constructor.newInstance(arrayOf("aid", "androidid", "limit_tracking"))
                    addRow.invoke(cursor, arrayOfNulls<Any>(3))
                    param.result = cursor
                }
            }
        }
        count++
    }
    check(count > 0) { "No Facebook ad telemetry hooks matched" }
    Logger.printInfo { "Facebook ad telemetry: $count void hooks" }
}
