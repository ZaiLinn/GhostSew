package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.DO_NOTHING
import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

val GmailHideUpsells = patch(
    name = "Hide upsells",
    description = "Hides storage nags and Google One, Gemini and Workspace upgrade offers.",
) {
    // 1. Dismissible storage banner: temporarily null out the banner field on state during bind
    //    so Gmail executes its native "no banner -> GONE" path. The non-dismissible storage-full banner stays.
    val bannerBind = ::gmailDismissibleStorageBannerBind.method
    val bannerField = ::gmailDismissibleStorageBannerField.field.apply { isAccessible = true }
    bannerBind.hookMethod {
        before { param ->
            val state = param.args[0] ?: return@before
            val previous = bannerField.get(state)
            if (previous != null) {
                param.setObjectExtra("prevBanner", previous)
                bannerField.set(state, null)
            }
        }
        after { param ->
            val previous = param.getObjectExtra("prevBanner") ?: return@after
            val state = param.args[0] ?: return@after
            bannerField.set(state, previous)
        }
    }

    // 2. Account menu storage card ("x GB of 15 GB used", "Get storage"): return null model.
    ::gmailAccountMenuStorageCardBuilder.method.hookMethod(returnConstant(null))

    // 3. Google AI Pro (Gemini) upsell banner and card composable: do nothing.
    val upsellMethods = ::gmailGemnovaUpsellMethods.dexMethodList.map { it.toMethod() }
    for (method in upsellMethods) {
        method.hookMethod(DO_NOTHING)
    }

    // 4. Account menu Workspace offers ("Upgrade", "Get a business email"): return empty list result.
    val workspaceBuilder = ::gmailWorkspaceOffersBuilder.method
    val workspaceEmptyListCtor = ::gmailWorkspaceOffersEmptyListConstructor.constructor.apply {
        isAccessible = true
    }
    workspaceBuilder.hookMethod {
        before { param ->
            param.result = workspaceEmptyListCtor.newInstance(emptyList<Any>())
        }
    }

    XposedBridge.log("GhostSew Gmail: Hide upsells hooks installed")
}
