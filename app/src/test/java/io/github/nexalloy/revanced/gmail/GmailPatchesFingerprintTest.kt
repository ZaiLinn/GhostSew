package io.github.nexalloy.revanced.gmail

import io.github.nexalloy.ApkContext
import io.github.nexalloy.HostFixture
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.getResourceId
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GmailPatchesFingerprintTest {
    private fun extractGmailBaseApk(): File? = HostFixture.baseApk(
        env = "GMAIL_TEST_APK",
        packageName = "com.google.android.gm",
        versionName = "2026.11.09.1019722178.Release",
        legacyBundle = "Gmail_2026.11.09.1019722178.Release.apks",
        tempPrefix = "gmail-patches-",
    )

    @Test
    fun `all Gmail patches are registered and toggleable`() {
        val expected = listOf(
            GmailFixTelemetryBatching,
            GmailHideAds,
            GmailBlockRemoteImages,
            GmailHideAi,
            GmailHideUpsells,
            GmailMarkAsReadNotification,
            GmailRemoveTelemetry,
            GmailStripLinkTrackers,
            GmailTurnOffSmartCompose,
        )
        for (patch in expected) {
            assertTrue(GmailPatches.contains(patch), "Missing patch: ${patch.name}")
            assertTrue(patch.isToggleable, "Patch must be toggleable: ${patch.name}")
        }
    }

    @Test
    fun `all Gmail feature fingerprints resolve uniquely on target APK`() {
        val apk = extractGmailBaseApk()
        assumeTrue(apk?.isFile == true, "Supply Gmail base APK via GMAIL_TEST_APK or app/binaries/")

        ApkContext(apk!!.absolutePath).use { ctx ->
            ctx.setupCurrentThread()
            val bridge = ctx.dexkit

            // Hide ads (AdItemsCoordinatorImpl)
            assertEquals(
                "Lbdpf;->d(Ljava/lang/String;)Lcom/google/common/util/concurrent/ListenableFuture;",
                gmailAdItemsCoordinatorFetch(bridge).descriptor,
            )

            // Block remote images
            assertEquals(
                "Lcom/android/mail/providers/Settings;->n:I",
                gmailSettingsShowImagesField(bridge).descriptor,
            )
            val showImagesCtors = gmailSettingsShowImagesConstructors(bridge)
            assertEquals(5, showImagesCtors.size, "Expected 5 Settings constructors writing show_images")

            // Hide AI
            assertEquals(
                "Lbeaq;-><init>(Lbydq;Lbeam;Lbean;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;Lbear;)V",
                gmailGenAiEligibilityInfoConstructor(bridge).descriptor,
            )
            assertEquals("Lbear;->a:Lbear;", gmailGenAiIneligibleField(bridge).descriptor)
            assertEquals(
                "Lxbz;->e(Lcom/google/android/apps/gmail/libraries/accounts/android/GmailAndroidAccount;)Lcom/google/common/util/concurrent/ListenableFuture;",
                gmailSidekickEligibilityFuture(bridge).descriptor,
            )
            assertEquals(
                "Loid;->o(Lcom/google/android/apps/gmail/libraries/accounts/android/GmailAndroidAccount;Z)Z",
                gmailSidekickIsGoogleAccount(bridge).descriptor,
            )
            assertEquals("Lbddl;->d(Lbdcr;Z)Z", gmailSearchBarGeminiTest(bridge).descriptor)
            assertEquals("Lobs;->dm(Z)Z", gmailConversationToolbarGeminiTest(bridge).descriptor)
            assertEquals("Lobv;->f(Z)V", gmailActionBarGeminiSwitch(bridge).descriptor)
            assertEquals("Lbkyg;->K(ZZ)V", gmailMeetAskGeminiBind(bridge).descriptor)

            // Hide upsells
            assertEquals(
                "Lcom/google/android/apps/gmail/libraries/storagealerts/impl/StorageAlertsDismissibleBannerImpl;->c(Labos;Lvmj;)V",
                gmailDismissibleStorageBannerBind(bridge).descriptor,
            )
            assertEquals("Labos;->b:Labph;", gmailDismissibleStorageBannerField(bridge).descriptor)
            assertEquals("Laxno;->a()Laxns;", gmailAccountMenuStorageCardBuilder(bridge).descriptor)
            assertEquals(
                listOf(
                    "Lwao;->c(Landroid/view/ViewStub;Lcom/google/android/apps/gmail/libraries/accounts/android/GmailAndroidAccount;)V",
                    "Lwao;->d(Lcom/google/android/apps/gmail/libraries/accounts/android/GmailAndroidAccount;Lchdr;Lehy;Ldvo;I)V",
                ),
                gmailGemnovaUpsellMethods(bridge).map { it.descriptor },
            )
            assertEquals(
                "Lcgtu;->a(Landroid/accounts/Account;Lcuwn;)Ljava/lang/Object;",
                gmailWorkspaceOffersBuilder(bridge).descriptor,
            )
            assertEquals(
                "Lcnpk;-><init>(Ljava/util/List;)V",
                gmailWorkspaceOffersEmptyListConstructor(bridge).descriptor,
            )

            // Mark as read in notifications
            assertEquals(
                "Lcom/android/mail/providers/Conversation;->d:Landroid/net/Uri;",
                gmailConversationUriField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/android/mail/utils/NonGoogleAccountNotificationActionUtils\$NotificationAction;-><init>(Loip;Lcom/google/android/apps/gmail/libraries/accounts/legacy/Account;Lcom/android/mail/providers/Conversation;Lcom/android/mail/providers/Message;Lcom/android/mail/providers/Folder;JII)V",
                gmailNotificationActionConstructor(bridge).descriptor,
            )
            assertEquals(
                "Loix;->w(Landroid/content/Context;ILandroid/app/Notification;)V",
                gmailNonGoogleNotificationPost(bridge).descriptor,
            )
            assertNotEquals(0, resolveMarkReadIconResId())
            assertNotEquals(0, getResourceId(ResourceType.STRING, "bt_action_mark_as_read"))

            val markReadHandlers = bridge.findMethod {
                matcher { usingStrings("com.android.mail.action.MARK_READ_RESEND_NOTIFICATIONS") }
            }.map { it.className }.toSet()
            val serviceChain = generateSequence("com.google.android.apps.gmail.libraries.intent.GmailIntentService") { name ->
                bridge.getClassData(name)?.superClass?.name
            }.toList()
            assertTrue(
                serviceChain.any { it in markReadHandlers },
                "GmailIntentService chain $serviceChain no longer handles MARK_READ_RESEND_NOTIFICATIONS ($markReadHandlers)",
            )

            // Remove telemetry
            assertEquals("Lblcn;->aD(Ljava/lang/String;)V", gmailLinkClickLogging(bridge).descriptor)
            assertEquals("Lbaui;->a()Ljava/lang/String;", gmailSurveyHostGetter(bridge).descriptor)
            assertEquals(
                "Laavu;->d(Lbgkp;Lbglj;Lcom/google/android/apps/gmail/libraries/accounts/android/GmailAndroidAccount;Ljava/util/Locale;ILjava/lang/String;)V",
                gmailPromoConfigMethod(bridge).descriptor,
            )
            assertEquals("Lbglj;->u:Ljava/lang/String;", gmailPromoConfigHostField(bridge).descriptor)
            assertEquals("Lbqbf;", gmailChatPromoEnvClass(bridge).descriptor)
            assertEquals(
                "Lauzg;->a()Lcom/google/common/util/concurrent/ListenableFuture;",
                gmailGrowthKitStart(bridge).descriptor,
            )

            // Strip link trackers
            assertEquals(
                "Lnit;->shouldOverrideUrlLoading(Landroid/webkit/WebView;Ljava/lang/String;)Z",
                gmailConversationWebViewShouldOverrideUrl(bridge).descriptor,
            )

            // Turn off Smart Compose
            assertEquals("Lxjq;->ab()Z", gmailSmartComposeEnabled(bridge).descriptor)
            assertEquals("Lxjq;->X()Z", gmailSmartReplyEnabled(bridge).descriptor)
        }
    }
}
