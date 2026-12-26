// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/tracking/BlockTrackingPatch.kt
package io.github.nexalloy.revanced.wikipedia.tracking

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/**
 * Stops the usage analytics the app sends to Wikimedia (Event Platform and Test Kitchen
 * events about what you tap, read and search, and how long you use the app) and the Google
 * Play install referrer. Reading, editing, sync and notifications keep working. The build
 * patch makes these methods return early; the hooks skip their bodies the same way.
 */
val BlockTracking = patch(
    name = "Block tracking",
    description = "Stops the usage analytics the app sends to Wikimedia (Event Platform and Test Kitchen " +
        "events about what you tap, read and search, and how long you use the app) and the Google " +
        "Play install referrer. The app has no setting for this. Reading, editing, sync and " +
        "notifications keep working.",
) {
    // Every Event Platform event goes through EventPlatformClient.submit into the queue that is
    // sent to intake-analytics.wikimedia.org. Nothing queued means nothing sent.
    runCatching {
        classLoader.loadClass("org.wikipedia.analytics.eventplatform.EventPlatformClient")
            .getDeclaredMethods().single { it.name == "submit" }
    }.onSuccess { submit ->
        submit.hookMethod {
            before { param -> param.result = null }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: EventPlatformClient not found: $it" }
    }

    // Test Kitchen events go to the same intake through their own queue.
    val submitInteraction = runCatching {
        TestKitchenSubmitInteractionFingerprint.memberOrNull
    }.getOrNull()
    if (submitInteraction != null) {
        submitInteraction.hookMethod {
            before { param -> param.result = null }
        }
    } else {
        Logger.printInfo { "GhostSew Wikipedia: Test Kitchen submit not found" }
    }

    // At its first starts the app asks Google Play where it was installed from and reports it
    // as an event.
    runCatching {
        classLoader.loadClass("com.android.installreferrer.api.InstallReferrerClientImpl")
            .getDeclaredMethods().single { it.name == "startConnection" }
    }.onSuccess { startConnection ->
        startConnection.hookMethod {
            before { param -> param.result = null }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: InstallReferrerClientImpl not found: $it" }
    }
}
