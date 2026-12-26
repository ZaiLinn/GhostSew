package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

val GmailFixTelemetryBatching = patch(
    name = "Avoid oversized telemetry batches",
    description = "Uses Gmail's native individual Clearcut telemetry requests instead of oversized batched Binder transactions.",
) {
    // Gmail 66177385: this exact flag has one static caller, the Clearcut event
    // sender. False takes its native per-event request/callback path, retaining
    // status completion and error handling. Do not intercept BinderProxy, suppress
    // TransactionTooLargeException, or discard events/mail operations.
    ::gmailTelemetryBatchingEnabled.method.hookMethod(returnConstant(false))
    XposedBridge.log("GhostSew Gmail: native individual telemetry transport selected")
}
