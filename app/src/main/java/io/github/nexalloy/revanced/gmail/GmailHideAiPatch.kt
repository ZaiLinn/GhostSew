package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

val GmailHideAi = patch(
    name = "Hide AI",
    description = "Hides Gemini, Help me write, Polish, summaries, the AI inbox and Gemini replies.",
) {
    // 1. GenAiEligibilityInfo constructor: force all Gemini feature eligibilities to "not eligible".
    val eligibilityCtor = ::gmailGenAiEligibilityInfoConstructor.constructor
    val ineligibleField = ::gmailGenAiIneligibleField.field.apply { isAccessible = true }
    val ineligibleValue = ineligibleField.get(null)
        ?: error("GenAI ineligible static value is null on ${ineligibleField.declaringClass.name}")
    eligibilityCtor.hookMethod {
        before { param ->
            for (index in GEN_AI_BLOCKED_FEATURE_INDICES) {
                param.args[index] = ineligibleValue
            }
        }
    }

    // 2. SidekickEligibilityCheckerImpl: make its Google-account check return false within the per-account future.
    val sidekickFuture = ::gmailSidekickEligibilityFuture.method
    val sidekickIsGoogle = ::gmailSidekickIsGoogleAccount.method
    sidekickFuture.hookMethod(
        scopedHook(sidekickIsGoogle) {
            before { param ->
                param.result = false
            }
        }
    )

    // 3. Search bar Gemini button test: always return false.
    ::gmailSearchBarGeminiTest.method.hookMethod(returnConstant(false))

    // 4. Open conversation toolbar Gemini button + action bar switch.
    ::gmailConversationToolbarGeminiTest.method.hookMethod(returnConstant(false))
    ::gmailActionBarGeminiSwitch.method.hookMethod {
        before { param ->
            param.args[0] = false
        }
    }

    // 5. Meet call Ask Gemini button: force enabled and offered to false.
    ::gmailMeetAskGeminiBind.method.hookMethod {
        before { param ->
            param.args[0] = false
            param.args[1] = false
        }
    }

    XposedBridge.log("GhostSew Gmail: Hide AI hooks installed")
}
