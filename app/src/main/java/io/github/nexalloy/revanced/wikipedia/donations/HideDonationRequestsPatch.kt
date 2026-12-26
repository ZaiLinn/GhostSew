// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/donations/HideDonationRequestsPatch.kt
package io.github.nexalloy.revanced.wikipedia.donations

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.wikipedia.shared.findField

/**
 * Hides the fundraising banners that pop up over articles, the donation reminder and the
 * "You matter" donation slide in Year in Review. The Donate entry in the menu stays, so you
 * can still donate.
 */
val HideDonationRequests = patch(
    name = "Hide donation requests",
    description = "Hides the fundraising banners that pop up over articles, the donation reminder " +
        "(its setting, the banner on top of articles and its survey) and the \"You matter\" donation " +
        "slide in Year in Review. The Donate entry in the menu stays, so you can still donate.",
) {
    // The fundraising campaigns (the dialog over an article) come from the donor config that
    // getActiveCampaigns fetches. An empty list means there is nothing to show.
    runCatching {
        classLoader.loadClass("org.wikipedia.dataclient.donate.CampaignCollection")
            .getDeclaredMethods().single { it.name == "getActiveCampaigns" }
    }.onSuccess { getActiveCampaigns ->
        getActiveCampaigns.hookMethod {
            before { param -> param.result = ArrayList<Any>() }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: getActiveCampaigns not found: $it" }
    }

    // Donation reminders: every entry point (the settings row, the banner on top of an article,
    // the offer inside the campaign dialog, its feedback survey) checks isEnabled first, and
    // the "wrap up" banner checks isWrapUpEnabled.
    runCatching {
        val helper = classLoader.loadClass("org.wikipedia.donate.donationreminder.DonationReminderHelper")
        helper.getDeclaredMethod("isEnabled") to helper.getDeclaredMethod("isWrapUpEnabled")
    }.onSuccess { (isEnabled, isWrapUpEnabled) ->
        isEnabled.hookMethod { before { param -> param.result = false } }
        isWrapUpEnabled.hookMethod { before { param -> param.result = false } }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: DonationReminderHelper not found: $it" }
    }

    // Year in Review adds its "You matter" donation slide and Donate buttons only when the
    // snapshot says the user may be asked. The build patch clears the constructor parameter
    // just before it is stored into isDonationEligible; at runtime the field is written back
    // to false after the constructor stores it.
    runCatching {
        val snapshot = classLoader.loadClass("org.wikipedia.yearinreview.data.YearInReviewSnapshot")
        val field = findField(snapshot, "isDonationEligible")
        check(field.type == Boolean::class.javaPrimitiveType)
        val constructor = snapshot.getDeclaredConstructors().single()
        field to constructor
    }.onSuccess { (field, constructor) ->
        constructor.hookMethod {
            after { param -> field.setBoolean(param.thisObject, false) }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: YearInReviewSnapshot not found: $it" }
    }
}
