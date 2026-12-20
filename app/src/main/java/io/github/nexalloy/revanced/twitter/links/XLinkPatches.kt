package io.github.nexalloy.revanced.twitter.links

import android.util.LruCache
import io.github.nexalloy.Patch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.revanced.twitter.settings.xOption
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

val XCleanShares: Patch = patch(
    name = "Remove share tracking parameters",
    description = "Removes a, s and t tracking parameters from shared X post links.",
) { dependsOn(RewriteShares) }

val XCustomShareDomain: Patch = patch(
    name = "Custom sharing domain",
    description = "Uses the sharing domain set in X’s Morphe settings for shared post links. Blank keeps the original domain.",
    use = false,
) { dependsOn(RewriteShares) }

private val RewriteShares: Patch = patch {
    val domain = if (isPatchEnabled(XCustomShareDomain)) xOption(X_SHARE_DOMAIN) else ""
    val links = ShareLinks(isPatchEnabled(XCleanShares), domain)
    val sheetUrl = ::xSheetUrl.field
    val factory = ::xIntentFactory.method
    val share = XShareIntent.method
    val sheet = XShareSheet.constructor
    val producers = ::xPostUrls.dexMethodList.map { it.toMethod() } + XShareSource.method
    for (producer in producers) {
        producer.hookMethod {
            after { param ->
                val original = param.result as? String ?: return@after
                param.result = links.rewrite(original)
            }
        }
    }
    sheet.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val original = sheetUrl.get(param.thisObject) as? String ?: return@after
            val rewritten = links.rewrite(original)
            if (rewritten != original) sheetUrl.set(param.thisObject, rewritten)
        }
    }
    // R8 shares the Intent factory with unrelated callers. Only rewrite inside X sharing.
    share.hookMethod(scopedHook(factory) {
        before { param ->
            val original = param.args[0] as? String ?: return@before
            param.args[0] = links.rewrite(original)
        }
    })
}

val XOpenExpandedLinks = patch(
    name = "Skip t.co redirects",
    description = "Opens the web address supplied by X for text and cards. This can skip t.co warnings.",
    use = false,
) {
    val expanded = LruCache<String, String>(512)
    val constructors = ::xUrlConstructors.dexMethodList.map { it.toConstructor() }
    val navigation = ::xCardNavigation.method
    val open = XOpenCard.method
    for (constructor in constructors) {
        // The integer offsets move between constructors. The string order stays the same.
        val (display, full, short) = constructor.parameterTypes.indices.filter {
            constructor.parameterTypes[it] == String::class.java
        }
        constructor.hookMethod {
            before { param ->
                val key = param.args[short] as? String ?: return@before
                val target = expandedTarget(key, param.args[full] as? String ?: return@before) ?: return@before
                expanded.put(key, target)
                param.args[display] = target
                param.args[short] = target
            }
        }
    }
    open.hookMethod(scopedHook(navigation) {
        before { param ->
            val url = param.args[0] as? String ?: return@before
            expanded.get(url)?.let { param.args[0] = it }
        }
    })
}
