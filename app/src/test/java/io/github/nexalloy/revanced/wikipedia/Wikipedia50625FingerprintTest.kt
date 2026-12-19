package io.github.nexalloy.revanced.wikipedia

import io.github.nexalloy.revanced.wikipedia.tracking.TestKitchenSubmitInteractionFingerprint
import io.github.nexalloy.revanced.wikipedia.tracking.wikipediaHeaderCalls
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class Wikipedia50625FingerprintTest {
    private val apk = File("binaries/org.wikipedia_$WIKIPEDIA_50625.apk")

    @Test fun hostBindings() {
        assumeTrue(apk.isFile, "Supply Wikipedia 50625 base APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            fun host(name: String) = requireNotNull(bridge.getClassData("org.wikipedia.$name")) { name }
            fun method(owner: String, name: String, signature: String) {
                val target = host(owner).methods.single { it.name == name }
                assertEquals("$name$signature", target.descriptor.substringAfter("->"))
            }
            method("dataclient.okhttp.OkHttpWebViewClient", "request", "(Landroid/webkit/WebResourceRequest;)Lokhttp3/Response;")
            val fetcher = requireNotNull(bridge.getClassData("coil3.network.NetworkFetcher"))
            fetcher.methods.single { it.descriptor.contains("-><init>(Ljava/lang/String;Lcoil3/request/Options;") }
            method("page.PageActivity", "onCreate", "(Landroid/os/Bundle;)V")
            method("navtab.MenuNavTabDialog", "onCreateView",
                "(Landroid/view/LayoutInflater;Landroid/view/ViewGroup;Landroid/os/Bundle;)Landroid/view/View;")
            method("dataclient.donate.CampaignCollection", "getActiveCampaigns",
                "(Lkotlin/coroutines/jvm/internal/ContinuationImpl;)Ljava/lang/Object;")
            for (gate in listOf("isEnabled", "isWrapUpEnabled")) {
                method("donate.donationreminder.DonationReminderHelper", gate, "()Z")
            }
            val snapshot = host("yearinreview.data.YearInReviewSnapshot")
            snapshot.methods.single { it.name == "<init>" }
            assertTrue(snapshot.fields.any { it.descriptor.endsWith("->isDonationEligible:Z") })
            method("analytics.ABTest", "getGroup", "()I")
            assertTrue(host("analytics.ABTest").fields.any { it.descriptor.endsWith("->testGroup:I") })
            method("games.WikiGames", "isLangSupported", "([Ljava/lang/String;)Z")
            method("activity.BaseActivity\$maybeShowAnnouncement\$2", "invokeSuspend",
                "(Ljava/lang/Object;)Ljava/lang/Object;")
            method("settings.Prefs", "isExploreFeedUpdatePromptShown", "()Z")
            method("analytics.eventplatform.EventPlatformClient", "submit", "(Lorg/wikipedia/analytics/eventplatform/Event;)V")
            val referrer = requireNotNull(bridge.getClassData("com.android.installreferrer.api.InstallReferrerClientImpl"))
            assertTrue(referrer.methods.single { it.name == "startConnection" }.descriptor.endsWith(")V"))
            assertTrue(with(bridge) { TestKitchenSubmitInteractionFingerprint.run() }.descriptor.endsWith(")V"))
            assertEquals("Lretrofit2/Retrofit;->header(Ljava/lang/String;Ljava/lang/String;)V",
                wikipediaHeaderCalls(bridge).single().descriptor)
        }
    }

    @Test fun menuAndPreferenceKeys() {
        assumeTrue(apk.isFile, "Supply Wikipedia 50625 base APK")
        val bytes = ZipFile(apk).use { it.getInputStream(it.getEntry("resources.arsc")).readBytes() }
        val resources = bytes.toString(Charsets.ISO_8859_1).replace("\u0000", "")
        for (key in listOf(
            "main_drawer_donate_container", "homeSwipeToExplorePromptShown", "searchWidgetInstallPromptShown",
            "readingChallengeInstallPromptShown", "exploreFeedUpdatePromptShown", "homeFeedSurveyShown",
            "readAloudLeadSectionSurveyShown",
        )) assertTrue(key in resources, key)
    }
}
