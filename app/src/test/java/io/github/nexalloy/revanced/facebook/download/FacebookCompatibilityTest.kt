package io.github.nexalloy.revanced.facebook.download

import io.github.nexalloy.activity.defaultSettingsState
import io.github.nexalloy.activity.forHostVersion
import io.github.nexalloy.appPatchConfigurations
import io.github.nexalloy.revanced.facebook.reels.FEED_CATEGORY
import io.github.nexalloy.revanced.facebook.reels.WATCH_TAB
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class FacebookCompatibilityTest {
    @Test fun bothVersionsKeepAllPatchKeys() {
        val info = appPatchConfigurations.single { it.appName == "Facebook" }
        assertEquals(19, defaultSettingsState(info).booleans.size)
        assertEquals(true, defaultSettingsState(info).booleans["Hide People You May Know"])
        for (version in listOf(FACEBOOK_588, FACEBOOK_591)) {
            assertEquals(defaultSettingsState(info), defaultSettingsState(info.forHostVersion(version)))
        }
    }

    @Test fun menus588() = verify(FACEBOOK_588, 21)
    @Test fun menus591() = verify(FACEBOOK_591, 20)

    private fun verify(version: String, postMenus: Int) {
        val apk = File("binaries/com.facebook.katana_$version.apk")
        assumeTrue(apk.isFile, "Missing Facebook $version APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            fun type(name: String) = assertNotNull(bridge.getClassData(name), name)
            fun method(owner: String, signature: String) {
                assertTrue(type(owner).methods.any { it.descriptor.substringAfter("->").startsWith(signature) },
                    "$owner.$signature")
            }
            type(WATCH_TAB)
            type(FEED_CATEGORY)
            val bindings = facebookMenuBindings(version)
            type(bindings.sheetMenu)
            val save = photoSaveActions(bridge).single()
            val viewer = photoViewerMenus(bridge).single()
            val args = viewer.paramTypeNames
            method(args[4], "${bindings.imageGetter}()")
            method(args[4], "getTypeName()Ljava/lang/String;")
            method(save.declaredClassName, "<init>(Lcom/facebook/auth/usersession/FbUserSession;${viewer.declaredClass!!.descriptor})V")
            val addItemSignature = "(Landroid/view/Menu;Landroid/view/MenuItem\$OnMenuItemClickListener;Ljava/lang/CharSequence;II)V"
            assertEquals(
                "A01$addItemSignature",
                type(save.declaredClassName).methods
                    .single { it.descriptor.substringAfter("->").endsWith(addItemSignature) }
                    .descriptor.substringAfter("->"),
            )
            assertEquals(
                "A05",
                viewer.declaredClass!!.fields.single { it.typeName == "android.content.Context" }.name,
            )
            val fields = type(save.declaredClassName).fields.associate { it.name to it.typeName }
            listOf(0, 2, 3, 4, 5, 7, 8, 6).forEachIndexed { index, arg ->
                assertEquals(args[arg], fields["A0$index"])
            }
            assertEquals(postMenus, postPhotoMenus(bridge).size)
            val props = feedVideoMenus(bridge).single().paramTypeNames[2]
            assertTrue(type(props).fields.any { it.name == "A01" && it.typeName == "java.lang.Object" })
            method(GRAPHQL_STORY, "A03()Lcom/facebook/graphql/model/GraphQLStory;")
            method(GRAPHQL_STORY, "A0n()Lcom/google/common/collect/ImmutableList;")
            method("com.facebook.graphql.model.GraphQLStoryAttachment", "A01()Lcom/facebook/graphql/model/GraphQLMedia;")
            method("com.facebook.graphql.model.GraphQLStoryAttachment", "A09()Lcom/google/common/collect/ImmutableList;")
            method("com.facebook.graphservice.tree.TreeJNI", "getTreeList(I)")
            method("com.facebook.stories.model.StoryCard", "getMedia()")
            assertTrue(type(STORY_MENU_CLASS).fields.any { it.typeName == "com.facebook.stories.model.StoryCard" })
            assertEquals(IMMUTABLE_BUILDER, storyMenuRowBuilders(bridge).single().paramTypeNames[3])
            val argsReel = reelMoreSheetRows(bridge).single().paramTypeNames
            assertEquals("java.util.List", argsReel.last())
            val getter = if (version == FACEBOOK_591) "A0F" else "A0E"
            val structuralGetters = type(argsReel[6]).methods.filter { candidate ->
                candidate.paramCount == 0 && bridge.getClassData(candidate.returnTypeName)?.methods?.count {
                    it.paramCount == 0 && it.returnTypeName == VIDEO_PLAYER_PARAMS
                } == 1
            }
            assertEquals(listOf(getter), structuralGetters.map { it.name })
            val player = structuralGetters.single()
            assertEquals(1, type(player.returnTypeName).methods.count {
                it.paramCount == 0 && it.returnTypeName == VIDEO_PLAYER_PARAMS
            })
            assertEquals(1, type(VIDEO_PLAYER_PARAMS).fields.count {
                it.typeName == "com.facebook.video.engine.api.VideoDataSource"
            })
            val resources = ZipFile(apk).use { zip ->
                zip.getInputStream(zip.getEntry("resources.arsc")).readBytes()
                    .toString(Charsets.ISO_8859_1).replace("\u0000", "")
            }
            assertTrue(DOWNLOAD_ICON_NAME in resources, "$DOWNLOAD_ICON_NAME missing in Facebook $version")
        }
    }
}
