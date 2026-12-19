// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/misc/consent/AdDataReminder.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/misc/AdDataReminder.java
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags

/**
 * Skip the ad data reminder (Instagram 457.0.0.55.73).
 *
 * Where Meta asks consent for ads, Instagram brings up a modal asking you to review whether it
 * can process your data for ads, as the app comes to the foreground and after some actions.
 * Three routes start it by themselves: a Quick Promotion's Bloks, the evergreen launcher, and
 * the trigger that asks the server for the flow by name. HushGram asked its extension first
 * thing in each and, on a yes, left as the route does when it has nothing to show.
 *
 * Runtime port, hooking the same three routes (all verified on 457):
 *  - the Quick Promotion callback showing the parsed Bloks: the unique instance `(Object)V`
 *    loading `consent_qp_controller_load_qp_bloks_parse_success` — returning early matches
 *    Instagram's own parse-failure path, so no impression goes out;
 *  - `com.instagram.consent.evergreenlaunch.AcvEvergreenConsentLauncher`'s launch: its unique
 *    instance `(Context, *, UserSession, *, *)V` — returning before the rate limit records
 *    anything;
 *  - `com.instagram.consent.ucf.IGUCFLauncher`'s trigger: its unique instance
 *    `(UserSession, String, String, continuation)Object` — answering null, which its callers
 *    already take as a response with no flow in it.
 *
 * Nothing is answered for you: the screen itself, its settings links and the paid opt-out stay
 * where they are. Each route installs independently; a missing route on another build skips
 * with a log line.
 */
val InstagramSkipAdDataReminder = patch(
    name = "Skip the ad data reminder",
    description = "Stops Instagram's reminder to review whether it can process your data for ads " +
        "from opening by itself. Your ad choice doesn't change and nothing is answered for you. " +
        "Starts off, like the original.",
    use = false,
) {
    var held = 0
    if (installedVersionName != INSTAGRAM_459) runCatching {
        ::dataReminderConsentQpCallback.hookMethod { before { it.result = null } }
        held++
        Logger.printInfo { "Skip the ad data reminder: quick promotion route held" }
    }.onFailure { t ->
        Logger.printException({ "Skip the ad data reminder: quick promotion route not found, skipping it" }, t)
    }
    runCatching {
        ::dataReminderEvergreenLaunch.hookMethod { before { it.result = null } }
        held++
        Logger.printInfo { "Skip the ad data reminder: evergreen route held" }
    }.onFailure { t ->
        Logger.printException({ "Skip the ad data reminder: evergreen route not found, skipping it" }, t)
    }
    runCatching {
        ::dataReminderTriggerFlow.hookMethod { before { it.result = null } }
        held++
        Logger.printInfo { "Skip the ad data reminder: trigger route held" }
    }.onFailure { t ->
        Logger.printException({ "Skip the ad data reminder: trigger route not found, skipping it" }, t)
    }
    if (held > 0) {
        Logger.printInfo { "Skip the ad data reminder installed ($held routes held)" }
    }
}

private const val CONSENT_QP_SHOWN = "consent_qp_controller_load_qp_bloks_parse_success"
private const val EVERGREEN_LAUNCHER = "com.instagram.consent.evergreenlaunch.AcvEvergreenConsentLauncher"
private const val UCF_LAUNCHER = "com.instagram.consent.ucf.IGUCFLauncher"
private const val CONTEXT = "Landroid/content/Context;"
private const val SESSION = "Lcom/instagram/common/session/UserSession;"
private const val STRING = "Ljava/lang/String;"

/** The Quick Promotion callback that shows the parsed consent Bloks. */
@get:io.github.nexalloy.RequireAppVersion(maxVersion = INSTAGRAM_457)
internal val dataReminderConsentQpCallback: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            parameters("Ljava/lang/Object;")
            returns("V")
            strings(CONSENT_QP_SHOWN)
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one instance (Object)V method showing the consent Quick Promotion")
}

/** The evergreen launcher's launch: its one instance `(Context, *, UserSession, *, *)V`. */
internal val dataReminderEvergreenLaunch: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            declaredClass { className(EVERGREEN_LAUNCHER) }
            returns("V")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes.map { it.descriptor }.let {
                it.size == 5 && it[0] == CONTEXT && it[2] == SESSION
            }
    }.singleOrNull()
        ?: error("expected one launch method in $EVERGREEN_LAUNCHER")
}

/** The trigger's suspend call: `(UserSession, String, String, continuation)Object`. */
internal val dataReminderTriggerFlow: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            declaredClass { className(UCF_LAUNCHER) }
            returns("Ljava/lang/Object;")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes.map { it.descriptor }.let {
                it.size == 4 && it[0] == SESSION && it[1] == STRING && it[2] == STRING
            }
    }.singleOrNull()
        ?: error("expected one trigger method in $UCF_LAUNCHER")
}
