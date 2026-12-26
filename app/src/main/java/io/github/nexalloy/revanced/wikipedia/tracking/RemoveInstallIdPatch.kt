// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/tracking/RemoveInstallIdPatch.kt
package io.github.nexalloy.revanced.wikipedia.tracking

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

/**
 * The build patch removes the builder.header("X-WMF-UUID", uuid) call inside the merged
 * CommonHeaderRequestInterceptor.intercept method (found by the header name, because R8
 * merged the interceptor into another class). At runtime the same call is skipped while
 * intercept runs. The hook skips the install ID header while allowing the other header writes.
 */
val RemoveInstallId = patch(
    name = "Don't send install ID",
    description = "Stops sending the app's permanent install ID (the X-WMF-UUID header) with every request " +
        "to Wikipedia, which lets all your reading and searching on this phone be linked together, " +
        "signed in or not. Block tracking doesn't cover it. Links to donate and to edit in the browser " +
        "still carry it, as they need it to come back to the app.",
) {
    val intercept = runCatching { CommonHeadersFingerprint.memberOrNull }.getOrNull()
    if (intercept == null) {
        Logger.printInfo { "GhostSew Wikipedia: $INSTALL_ID_HEADER interceptor not found, skipping Don't send install ID" }
        return@patch
    }

    val headerCalls = runCatching { ::wikipediaHeaderCalls.dexMethodList.map { it.toMethod() } }
        .onFailure { Logger.printInfo { "GhostSew Wikipedia: request header binding failed: $it" } }
        .getOrDefault(emptyList())
    if (headerCalls.isEmpty()) {
        Logger.printInfo { "GhostSew Wikipedia: request header writer not found, skipping Don't send install ID" }
        return@patch
    }

    for (header in headerCalls) {
        intercept.hookMethod(
            scopedHook(header) {
                before { param ->
                    if (param.args[0] == INSTALL_ID_HEADER) {
                        param.result = if (header.returnType == Void.TYPE) null else param.thisObject
                    }
                }
            }
        )
    }
}
