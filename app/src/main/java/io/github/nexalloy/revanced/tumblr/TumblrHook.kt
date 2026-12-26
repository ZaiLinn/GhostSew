package io.github.nexalloy.revanced.tumblr

import android.app.Activity
import android.view.View
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicInteger

val TumblrHideAds = patch(
    name = "Hide ads",
    description = "Hide sponsored and Blaze posts, native ad placements, sponsored banners, timeline interstitials, ad-free/Premium bottom prompts and store/Premium toolbar icons.",
) {
    val wrapper = classLoader.loadClass("com.tumblr.rumblr.model.TimelineObject")
    val timelineable = classLoader.loadClass("com.tumblr.rumblr.model.Timelineable")
    val filter = TumblrAdFilter(wrapper, wrapper.getDeclaredMethod("getData"),
        timelineable.getDeclaredMethod("getTimelineObjectType"), wrapper.getDeclaredMethod("isShowSponsoredLabel"))
    val batches = ::tumblrTimelineBatches.dexMethodList.map { it.toMethod() }
    val slots = ::tumblrInterstitialSlots.dexMethodList.map { it.toMethod() }
    val prompts = ::tumblrPremiumPrompts.dexMethodList.map { it.toMethod() }
    val promptCount = AtomicInteger()
    val toolbarHost = ::tumblrToolbarHost.method
    val toolbarIds = listOf("tumblrmart_button_top_bar", "premium_button_top_bar")
        .map { appContext.resources.getIdentifier(it, "id", "com.tumblr") }
        .filter { it != 0 }.toSet()
    if (toolbarIds.isNotEmpty()) toolbarHost.hookMethod {
        after { param ->
            val root = (param.thisObject as? Activity)?.window?.decorView ?: return@after
            val logged = AtomicBoolean()
            val icons = mutableMapOf<Int, WeakReference<View>>()
            fun hideToolbar() {
                var hidden = 0
                for (id in toolbarIds) {
                    val icon = icons[id]?.get()?.takeIf {
                        it.id == id && it.isAttachedToWindow && it.rootView === root
                    } ?: root.findViewById<View>(id)?.also {
                        icons[id] = WeakReference(it)
                    } ?: continue
                    if (icon.visibility != View.GONE) icon.visibility = View.GONE
                    hidden++
                }
                if (hidden == toolbarIds.size && hidden > 0 && logged.compareAndSet(false, true)) {
                    XposedBridge.log("GhostSew Tumblr: toolbar icons hidden=$hidden")
                }
            }
            // Main activity initialization can precede asynchronous fragment creation.
            // Enforce on its own view tree when the toolbar arrives or is rebound.
            root.viewTreeObserver.addOnGlobalLayoutListener { hideToolbar() }
            root.post { hideToolbar() }
        }
    }
    val changes = AtomicInteger()
    val seen = AtomicInteger()
    for (method in batches) method.hookMethod {
        after { param ->
            val original = param.result as? List<*> ?: return@after
            if (seen.incrementAndGet() == 1) XposedBridge.log("GhostSew Tumblr: timeline reached (${original.size} items)")
            val kept = filterTumblrAds(original, filter::isAd)
            if (kept !== original) {
                param.result = kept
                if (changes.incrementAndGet() <= 5) {
                    XposedBridge.log("GhostSew Tumblr: removed ${original.size - kept.size} ad items")
                }
            }
        }
    }
    for (method in slots) method.hookMethod { before { it.result = null } }
    for (method in prompts) method.hookMethod {
        before { param ->
            (param.thisObject as? View)?.visibility = View.GONE
            param.result = null
            if (promptCount.incrementAndGet() <= 3) XposedBridge.log("GhostSew Tumblr: suppressed ad-free/Premium bottom prompt")
        }
    }
    XposedBridge.log("GhostSew Tumblr: hide ads installed (${batches.size} timeline models, ${slots.size} interstitial slots, ${prompts.size} premium prompts, ${toolbarIds.size} toolbar icons)")
}

val TumblrPatches = arrayOf(
    TumblrHideAds,
    TumblrDisableTvTab,
    TumblrDisableAdFreeBanner,
    TumblrDisableBlogReminder,
    TumblrDisableGiftPopup,
    TumblrDisableInAppUpdate,
    TumblrDisableScreenshotShare,
    TumblrEnablePremiumUi,
)
