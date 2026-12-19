package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.R
import io.github.nexalloy.activity.PatchToggle
import io.github.nexalloy.activity.buildSettingsSections
import io.github.nexalloy.activity.defaultSettingsState
import io.github.nexalloy.activity.forHostVersion
import io.github.nexalloy.appPatchConfigurations
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class InstagramCompatibilityTest {
    private class Media {
        fun A3C(): String = "legacy"
        fun Bu7(key: Int): Any? = if (key == "image_versions2".hashCode()) "modern" else null
    }

    @Test fun imageReaderAcceptsBothSignaturesAndPassesThePandoKey() {
        val media = Media()
        val legacy = media.javaClass.imageInfoGetter(String::class.java, modern = false)
        val modern = media.javaClass.imageInfoGetter(String::class.java, modern = true)
        assertEquals("legacy", legacy.readIgField(media, "image_versions2"))
        assertEquals("modern", modern.readIgField(media, "image_versions2"))
        assertFailsWith<NoSuchMethodException> {
            media.javaClass.imageInfoGetter(List::class.java, modern = false)
        }
    }

    @Test fun bothReleasesExposeAllSettings() {
        val info = appPatchConfigurations.single { it.appName == "Instagram" }
        for (version in listOf("457.0.0.55.73", "459.1.0.56.68")) {
            assertEquals(defaultSettingsState(info), defaultSettingsState(info.forHostVersion(version)))
            assertTrue(InstagramPlaybackQuality.supportsVersion(version))
        }
    }

    @Test fun sectionsPreserveEveryAvailableToggleExactlyOnce() {
        val info = appPatchConfigurations.single { it.appName == "Instagram" }
        for (version in listOf(INSTAGRAM_457, INSTAGRAM_459, null)) {
            val available = info.forHostVersion(version)
            val sections = buildSettingsSections(available)
            assertTrue(sections.none { it.items.isEmpty() || it.titleRes == R.string.settings_section_patches })
            assertEquals(sections.size, sections.distinctBy { it.titleRes }.size)
            val toggles = sections.flatMap { it.items }.filterIsInstance<PatchToggle>()
            val expected = defaultSettingsState(available).booleans
            assertEquals(expected.size, toggles.size)
            assertEquals(expected, toggles.associate { it.key to it.defaultValue })
            if (version != null) {
                assertEquals(7, sections.size)
                assertEquals(InstagramPlaybackQuality.name, toggles.first().key)
            }
        }
    }

    @Test fun playerAndMediaBindingsOn459() {
        val apk = File("binaries/com.instagram.android_459.1.0.56.68.apk")
        assumeTrue(apk.isFile, "Missing Instagram 459.1.0.56.68 base APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val localRecord = seenReelsWatchedRecord(bridge)
            assertEquals(listOf("java.lang.String", "java.lang.String"), localRecord.paramTypeNames)
            assertTrue(watchHistoryRecordMethods(bridge).any { it.descriptor == localRecord.descriptor })
            assertTrue(bridge.isInstagram459)
            assertEquals("X.02n5", heroVideoSourceValidation(bridge).declaredClassName)
            assertEquals("LX/05MQ;->A03(LX/0Yfm;Lcom/instagram/common/session/UserSession;LX/02xD;)LX/05t5;",
                reelsItemConverter(bridge).descriptor)
            assertEquals("LX/05MQ;->A04(LX/0UyO;)LX/05t5;", reelsFriendsTabPageMaker(bridge).descriptor)
            assertTrue(explorePageParser(bridge).instructions.any { it.classRef?.name == "X.09D1" })
            fun method(owner: String, signature: String) {
                assertTrue(bridge.getClassData(owner)!!.methods.any { it.descriptor.endsWith("->$signature") },
                    "$owner.$signature")
            }
            for (type in listOf(MEDIA_459, "X.02gr")) method(type, "Bu7(I)Ljava/lang/Object;")
            method(MEDIA_459, "CNx()Ljava/lang/String;")
            method("X.09dk", "A0Q(Landroid/content/Context;LX/06ym;)Lcom/instagram/model/mediasize/ExtendedImageUrl;")
            method("com.instagram.api.schemas.AudioInfoIntf", "B65()Ljava/lang/String;")
            method("com.instagram.model.mediasize.ImageInfo", "BHi()Ljava/util/List;")
            method("com.instagram.api.schemas.VideoVersionIntf", "Dvd()Ljava/lang/Integer;")
            method("com.instagram.api.schemas.VideoVersionIntf", "C5x()Ljava/lang/Integer;")
            method("X.0lFz", "<init>(LX/0lGo;)V")
            method("X.0Bm4", "A01(Landroid/view/View;)V")
            method("X.0eXQ", "A08()Z")
            method("X.0bUM", "A00(Lcom/instagram/common/session/UserSession;)Z")
            method("X.0KEb", "A00(LX/0KIB;IIZZZ)Ljava/util/HashSet;")
        }
    }
}
