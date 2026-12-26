package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

val GmailTurnOffSmartCompose = patch(
    name = "Turn off Smart Compose",
    description = "Turns off Smart Compose and Smart Reply, so what you type isn't sent to Google for suggestions.",
) {
    ::gmailSmartComposeEnabled.method.hookMethod(returnConstant(false))
    ::gmailSmartReplyEnabled.method.hookMethod(returnConstant(false))

    XposedBridge.log("GhostSew Gmail: Turn off Smart Compose hooks installed")
}
