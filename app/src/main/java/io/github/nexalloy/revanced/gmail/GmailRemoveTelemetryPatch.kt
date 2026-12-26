package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.DO_NOTHING
import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val SURVEY_HOST_INVALID = "scone-pa.invalid"
private const val PROMO_HOST_HTTPS = "https://appsgrowthpromo-pa.googleapis.com"
private const val PROMO_HOST_HTTPS_INVALID = "https://appsgrowthpromo-pa.invalid"
private const val PROMO_HOST_PLAIN = "appsgrowthpromo-pa.googleapis.com"
private const val PROMO_HOST_PLAIN_INVALID = "appsgrowthpromo-pa.invalid"

val GmailRemoveTelemetry = patch(
    name = "Remove telemetry",
    description = "Stops link-click tracking, surveys, promo fetches and GrowthKit start-up.",
) {
    // 1. Link taps in a message: the link still opens; only the interaction logging is skipped.
    ::gmailLinkClickLogging.method.hookMethod(DO_NOTHING)

    // 2. Surveys (HaTS): point the survey host getter at an RFC 2606 .invalid host.
    ::gmailSurveyHostGetter.method.hookMethod(returnConstant(SURVEY_HOST_INVALID))

    // 3a. Gmail Chat config promotion server URL.
    val promoConfigMethod = ::gmailPromoConfigMethod.method
    val promoConfigHostField = ::gmailPromoConfigHostField.field.apply { isAccessible = true }
    promoConfigMethod.hookMethod {
        after { param ->
            val target = param.args.firstOrNull { arg ->
                arg != null && promoConfigHostField.declaringClass.isInstance(arg)
            } ?: return@after
            if (promoConfigHostField.get(target) == PROMO_HOST_HTTPS) {
                promoConfigHostField.set(target, PROMO_HOST_HTTPS_INVALID)
            }
        }
    }

    // 3b. Chat environment table promotion host (handle both future construction and already-initialized enum constants).
    val chatPromoEnvClass = ::gmailChatPromoEnvClass.clazz
    for (ctor in chatPromoEnvClass.declaredConstructors) {
        ctor.hookMethod {
            before { param ->
                for (i in param.args.indices) {
                    if (param.args[i] == PROMO_HOST_PLAIN) {
                        param.args[i] = PROMO_HOST_PLAIN_INVALID
                    }
                }
            }
        }
    }
    chatPromoEnvClass.enumConstants?.let { constants ->
        val stringFields = chatPromoEnvClass.declaredFields.filter { it.type == String::class.java }
            .onEach { it.isAccessible = true }
        for (constant in constants) {
            for (field in stringFields) {
                if (field.get(constant) == PROMO_HOST_PLAIN) {
                    field.set(constant, PROMO_HOST_PLAIN_INVALID)
                }
            }
        }
    }

    // 4. GrowthKit start-up: immediately return a completed null ListenableFuture without starting.
    val immediateFuture = ::gmailImmediateFutureConstructor.constructor
    ::gmailGrowthKitStart.method.hookMethod {
        before { param ->
            param.result = immediateFuture.newInstance(null)
        }
    }

    XposedBridge.log("GhostSew Gmail: Remove telemetry hooks installed")
}
