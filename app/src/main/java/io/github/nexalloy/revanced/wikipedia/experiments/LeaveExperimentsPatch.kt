// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/experiments/LeaveExperimentsPatch.kt
package io.github.nexalloy.revanced.wikipedia.experiments

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.wikipedia.shared.findField

/**
 * Every A/B test reads its group through ABTest.getGroup, which picks a random group the
 * first time. Group 0 (GROUP_1) is "control" in every test. The build patch writes 0 into
 * the testGroup field and returns it at the start of getGroup; the hook does the same
 * before the original body runs, so the stored field never keeps a random value either.
 */
val LeaveExperiments = patch(
    name = "Leave experiments",
    description = "Puts you in the control group of every A/B test, so you get the app as it is for " +
        "everyone and not features Wikimedia is trying out on some users (for example extra " +
        "notifications about trending articles, semantic search or donation reminders). Off by " +
        "default, because you also miss new features while they are tested.",
    use = false,
) {
    runCatching {
        val abTest = classLoader.loadClass("org.wikipedia.analytics.ABTest")
        val testGroup = findField(abTest, "testGroup")
        check(testGroup.type == Int::class.javaPrimitiveType)
        val getGroup = abTest.getDeclaredMethod("getGroup")
        check(getGroup.returnType == Int::class.javaPrimitiveType)
        testGroup to getGroup
    }.onSuccess { (testGroup, getGroup) ->
        getGroup.hookMethod {
            before { param ->
                testGroup.setInt(param.thisObject, 0)
                param.result = 0
            }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: ABTest not found, skipping Leave experiments: $it" }
    }
}
