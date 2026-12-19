package app.morphe.extension.youtube.patches.components

import app.morphe.extension.shared.patches.ElementHostsPatch
import app.morphe.extension.shared.patches.components.ContextInterface
import kotlin.test.*

class LayoutElementMatcherTest {
    private val id = "lockup_css.eml-fe"
    private val litho = object : ContextInterface {
        override fun patch_getIdentifier() = id
        override fun patch_getPathBuilder() = StringBuilder(id)
        override fun patch_getHeightConstraint(): Int? = null
        override fun patch_getHorizontalCollectionSwipeProtector(): Any? = null
    }

    @Test
    fun rootOnlyRenderNextMatchesBothItemKinds() {
        val context = assertNotNull(ElementHostsPatch.getElementContext("$id|123".toByteArray()))
        for (member in listOf(false, true)) {
            assertTrue(LayoutElementMatcher.accepts(context, id, context.patch_getPathBuilder(), member))
            assertFalse(LayoutElementMatcher.accepts(context, id, "$id|CellType|", member))
            assertFalse(LayoutElementMatcher.accepts(litho, id, "$id|", member))
        }
        assertFalse(ElementHostsPatch.isUnknownValueRead(context))
    }

    @Test
    fun lithoRetainsRootAndFirstContainerConstraints() {
        val root = "$id|CellType|"
        val container = root + "ContainerType|"
        assertTrue(LayoutElementMatcher.accepts(litho, id, root, false))
        assertFalse(LayoutElementMatcher.accepts(litho, id, root, true))
        assertTrue(LayoutElementMatcher.accepts(litho, id, container, true))
        assertFalse(LayoutElementMatcher.accepts(litho, id, container, false))
        assertFalse(LayoutElementMatcher.accepts(litho, id, container + "ContainerType|", true))
    }

    private fun field(number: Int, bytes: ByteArray): ByteArray =
        byteArrayOf((number * 8 + 2).toByte(), bytes.size.toByte()) + bytes

    @Test
    fun badgeIconRequiresFieldSevenAndValidProtobuf() {
        for (name in listOf("yt_fill_experimental_star_circle_24", "yt_fill_memberships_black")) {
            val icon = name.toByteArray()
            val badge = field(1, field(7, icon))
            assertTrue(LayoutElementMatcher.hasMembersOnlyBadge(badge))
            assertFalse(LayoutElementMatcher.hasMembersOnlyBadge(field(1, field(6, icon))))
            assertFalse(LayoutElementMatcher.hasMembersOnlyBadge(badge.copyOf(badge.size - 1)))
        }
        assertFalse(LayoutElementMatcher.hasMembersOnlyBadge(field(7, "yt_fill_other".toByteArray())))
    }

    @Test fun classicSearchMixExcludesProfilesAndDescriptions() {
        val card = "video_lockup_with_attachment.eml-fe"
        for (query in listOf("?list=RDabc", "&list=RDabc")) {
            assertTrue(LayoutElementMatcher.isClassicMix(card + query))
            assertFalse(LayoutElementMatcher.isClassicMix("channel_profile" + card + query))
            assertFalse(LayoutElementMatcher.isClassicMix(card + query + "cell_description_body"))
            assertFalse(LayoutElementMatcher.isClassicMix("horizontal_shelf.e" + query))
        }
        assertFalse(LayoutElementMatcher.isClassicMix(card + "?list=PLabc"))
    }

    @Test fun postChildrenRequireRenderNextOutsideThePostPage() {
        // RenderNext names an element by its template, such as text_post_root.eml-fe, which the
        // communityPosts group matches as text_post_root.e. A Litho identifier is not an element.
        assertNull(ElementHostsPatch.getElementContext("text_post_root.e|123".toByteArray()))
        val root = assertNotNull(ElementHostsPatch.getElementContext("text_post_root.eml-fe|123".toByteArray()))
        assertEquals("text_post_root.eml-fe", root.patch_getIdentifier())
        assertTrue(LayoutElementMatcher.needsPostChildren(root, false, true, false))
        assertTrue(LayoutElementMatcher.needsPostChildren(root, false, false, true))
        assertFalse(LayoutElementMatcher.needsPostChildren(root, false, false, false))
        assertFalse(LayoutElementMatcher.needsPostChildren(root, true, true, true))
        assertFalse(LayoutElementMatcher.needsPostChildren(litho, false, true, true))
    }
}
