package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

val GmailHideAds = patch(
    name = "Hide ads",
    description = "Removes sponsored mail from the inbox, Promotions and Social.",
) {
    val getAllAds = ::gmailGetAllAds.method
    val immediateFuture = ::gmailImmediateFutureConstructor.constructor
    val statusMethods = ::gmailAdsStatusMethods.dexMethodList.map { it.toMethod() }
    val coordinatorFetch = ::gmailAdItemsCoordinatorFetch.method

    for (statusMethod in statusMethods) {
        val disabledState = statusMethod.returnType.enumConstants?.firstOrNull {
            (it as? Enum<*>)?.name == "ADS_DISABLED_BY_SERVER"
        } ?: statusMethod.returnType.enumConstants?.firstOrNull()
            ?: error("Missing ad status enum constant on ${statusMethod.returnType.name}")

        statusMethod.hookMethod(returnConstant(disabledState))
    }

    getAllAds.hookMethod {
        before { param ->
            param.result = immediateFuture.newInstance(emptyList<Any>())
        }
    }

    coordinatorFetch.hookMethod {
        before { param ->
            param.result = immediateFuture.newInstance(emptyList<Any>())
        }
    }

    XposedBridge.log("GhostSew Gmail: Ad hooks installed (${statusMethods.size} status + AdItemsCoordinatorImpl)")
}
