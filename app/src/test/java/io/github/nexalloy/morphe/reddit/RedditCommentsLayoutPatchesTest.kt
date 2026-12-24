package io.github.nexalloy.morphe.reddit

import app.morphe.extension.reddit.patches.KeywordFiltersPatch
import io.github.nexalloy.ApkContext
import io.github.nexalloy.morphe.reddit.layout.collapseall.ActionBarActionConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.ActionBarCommentButtonFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.ActionBarCommentButtonGroupFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.ActionBarCommentRowFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.CollapseAllPlan
import io.github.nexalloy.morphe.reddit.layout.collapseall.CollapseCommentOperationToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.CommentSnapshot
import io.github.nexalloy.morphe.reddit.layout.collapseall.CommentTreeApplyOperationFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.CommentTreeGetCommentFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.CommentTreeIndexOfFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.ExpandCommentOperationToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.IconConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.ModifierCompanionFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.PostActionBarFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarActionOnClickField
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarEndGroupMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarSpacerMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarStartGroupMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarWeightedSpacerMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.actionBarWidthModifierMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.commentTreeGetLoadedStateMethod
import io.github.nexalloy.morphe.reddit.layout.collapseall.commentTreeStateField
import io.github.nexalloy.morphe.reddit.layout.collapseall.commentTreeVisibleIdsField
import io.github.nexalloy.morphe.reddit.layout.collapseall.createCollapseAllClickProxy
import io.github.nexalloy.morphe.reddit.layout.collapseall.drawCommentButtonCallees
import io.github.nexalloy.morphe.reddit.layout.collapseall.drawCommentButtonCallers
import io.github.nexalloy.morphe.reddit.layout.collapseall.emptyModifierField
import io.github.nexalloy.morphe.reddit.layout.collapseall.iconFlagField
import io.github.nexalloy.morphe.reddit.layout.collapseall.iconSizeField
import io.github.nexalloy.morphe.reddit.layout.collapseall.planCollapseAllUpdate
import io.github.nexalloy.morphe.reddit.layout.feed.ClassicPostElementSubredditNameFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.CommunityFilters
import io.github.nexalloy.morphe.reddit.layout.feed.MetadataHeaderElementConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.classicPostSubredditNameField
import io.github.nexalloy.morphe.reddit.layout.feed.metadataHeaderNameFields
import io.github.nexalloy.morphe.reddit.layout.hidepost.PostMenuHideCheckLegacyFingerprint
import io.github.nexalloy.morphe.reddit.layout.hidepost.postMenuHideLegacyCheckMethods
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RedditCommentsLayoutPatchesTest {
    private enum class FakeFeedType {
        HOME,
        POPULAR,
        SUBREDDIT,
        ENTITY_DETAIL,
        SAVED_POSTS,
    }

    private fun redditApk(): File = File("binaries/com.reddit.frontpage_2026.39.1.apk")

    @Test
    fun `ported comments and layout patches are registered in RedditPatches`() {
        val names = RedditPatches.map { it.name }.toSet()
        assertTrue("Keyword filters" in names)
        assertTrue("Collapse all comments" in names)
        assertTrue("Always show Hide" in names)
        assertTrue("Hide Videos for you shelf" in names)
    }

    @Test
    fun `modern Reddit version includes ported comments and layout patches`() {
        val names = redditPatchesForVersion("2026.39.1").map { it.name }.toSet()
        assertTrue("Keyword filters" in names)
        assertTrue("Collapse all comments" in names)
        assertTrue("Always show Hide" in names)
        assertTrue("Hide Videos for you shelf" in names)
    }

    @Test
    fun `CommunityFilters extracts subreddit names and skips user profiles and unfiltered feeds`() {
        assertEquals("android", CommunityFilters.subredditNameOf("r/android • Recommended"))
        assertEquals("android", CommunityFilters.subredditNameOf("/r/android"))
        assertNull(CommunityFilters.subredditNameOf("u/someuser • 2h"))
        assertNull(CommunityFilters.subredditNameOf("u_someuser"))

        assertEquals("kotlin", CommunityFilters.headerSubredditName("u/author", "r/kotlin • 3h"))
        assertEquals("kotlin", CommunityFilters.headerSubredditName("r/kotlin", "u/author"))
        assertNull(CommunityFilters.headerSubredditName("u/author", "u/author • 3h"))

        val patterns = listOf(KeywordFiltersPatch.compile("^r/android$"))
        assertTrue(CommunityFilters.matches(patterns, "Android"))
        assertFalse(CommunityFilters.matches(patterns, "androiddev"))

        assertTrue(CommunityFilters.isFilteredFeed(FakeFeedType.HOME))
        assertTrue(CommunityFilters.isFilteredFeed(FakeFeedType.POPULAR))
        assertFalse(CommunityFilters.isFilteredFeed(FakeFeedType.SUBREDDIT))
        assertFalse(CommunityFilters.isFilteredFeed(FakeFeedType.ENTITY_DETAIL))
        assertFalse(CommunityFilters.isFilteredFeed(FakeFeedType.SAVED_POSTS))
    }

    @Test
    fun `planCollapseAllUpdate collapses open comments at scope depth or expands when all collapsed`() {
        assertNull(planCollapseAllUpdate(emptyList(), 0))

        val comments = listOf(
            CommentSnapshot("t1_1", depth = 0, collapsed = false),
            CommentSnapshot("t1_2", depth = 1, collapsed = false),
            CommentSnapshot("t1_3", depth = 2, collapsed = false),
            CommentSnapshot("t1_4", depth = 0, collapsed = true),
        )

        assertEquals(
            CollapseAllPlan(collapse = true, ids = listOf("t1_1")),
            planCollapseAllUpdate(comments, scopeDepth = 0),
        )
        assertEquals(
            CollapseAllPlan(collapse = true, ids = listOf("t1_2")),
            planCollapseAllUpdate(comments, scopeDepth = 1),
        )
        assertEquals(
            CollapseAllPlan(collapse = true, ids = listOf("t1_3")),
            planCollapseAllUpdate(comments, scopeDepth = 2),
        )

        val allTopCollapsed = listOf(
            CommentSnapshot("t1_1", depth = 0, collapsed = true),
            CommentSnapshot("t1_4", depth = 0, collapsed = true),
        )
        assertEquals(
            CollapseAllPlan(collapse = false, ids = listOf("t1_1", "t1_4")),
            planCollapseAllUpdate(allTopCollapsed, scopeDepth = 0),
        )
    }

    @Test
    fun `collapseAllClickProxy handles Object equality and hashCode for Compose recomposition`() {
        var clicks = 0
        val unitSentinel = Any()
        val proxy = createCollapseAllClickProxy(
            classLoader = Function0::class.java.classLoader!!,
            function0Class = Function0::class.java,
            unitValue = unitSentinel,
            onClick = { clicks++ },
        )
        val otherProxy = createCollapseAllClickProxy(
            classLoader = Function0::class.java.classLoader!!,
            function0Class = Function0::class.java,
            unitValue = unitSentinel,
            onClick = {},
        )

        // Compose checks ActionBarAction.equals -> Intrinsics.areEqual(onClick, onClick)
        // on every post action bar recomposition (e.g. tapping Upvote).
        assertTrue(proxy == proxy)
        assertTrue(kotlin.jvm.internal.Intrinsics.areEqual(proxy, proxy))
        assertFalse(proxy == otherProxy)
        assertFalse(proxy.equals(null))
        assertEquals(System.identityHashCode(proxy), proxy.hashCode())
        assertEquals("NexAlloyCollapseAllCommentsClick", proxy.toString())

        @Suppress("UNCHECKED_CAST")
        val result = (proxy as Function0<Any?>).invoke()
        assertEquals(1, clicks)
        assertTrue(result === unitSentinel)
    }

    @Test
    fun `community filters and always show hide fingerprints resolve on Reddit 2026_39_1`() {
        val apk = redditApk()
        assumeTrue(apk.isFile, "Reddit 2026.39.1 APK not present at ${apk.path}")

        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()

            with(ctx.dexkit) {
                assertNotNull(MetadataHeaderElementConstructorFingerprint.run())
                assertEquals(2, metadataHeaderNameFields().size)
                assertNotNull(ClassicPostElementSubredditNameFingerprint.run())
                assertNotNull(classicPostSubredditNameField())

                assertNotNull(PostMenuHideCheckLegacyFingerprint.run())
                assertEquals(2, postMenuHideLegacyCheckMethods().size)
            }
        }
    }

    @Test
    fun `collapse all comments fingerprints resolve on Reddit 2026_39_1`() {
        val apk = redditApk()
        assumeTrue(apk.isFile, "Reddit 2026.39.1 APK not present at ${apk.path}")

        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()

            with(ctx.dexkit) {
                assertNotNull(PostActionBarFingerprint.run())
                assertNotNull(ActionBarCommentButtonFingerprint.run())

                val callers = drawCommentButtonCallers()
                val callees = drawCommentButtonCallees()
                assertTrue(callers.isNotEmpty(), "Expected at least one DrawCommentButton caller")
                assertEquals(callers.size, callees.size)
                val pairs = callers.zip(callees).map { (caller, callee) ->
                    caller.name to callee.name
                }
                assertTrue(pairs.contains("d" to "c"), "Expected d -> c in $pairs")
                assertTrue(pairs.contains("f" to "c"), "Expected f -> c in $pairs")
                assertTrue(pairs.contains("p" to "b"), "Expected p -> b in $pairs")

                assertNotNull(ActionBarCommentRowFingerprint.run())
                assertNotNull(actionBarWidthModifierMethod())
                assertNotNull(actionBarSpacerMethod())

                assertNotNull(ActionBarCommentButtonGroupFingerprint.run())
                assertNotNull(actionBarStartGroupMethod())
                assertNotNull(actionBarWeightedSpacerMethod())
                assertNotNull(actionBarEndGroupMethod())

                assertNotNull(ModifierCompanionFingerprint.run())
                assertNotNull(emptyModifierField())

                assertNotNull(ActionBarActionConstructorFingerprint.run())
                assertNotNull(actionBarActionOnClickField())

                assertNotNull(IconConstructorFingerprint.run())
                assertNotNull(iconFlagField())
                assertNotNull(iconSizeField())

                assertNotNull(CommentTreeIndexOfFingerprint.run())
                assertNotNull(commentTreeStateField())
                assertNotNull(commentTreeGetLoadedStateMethod())
                assertNotNull(commentTreeVisibleIdsField())
                assertNotNull(CommentTreeGetCommentFingerprint.run())
                assertNotNull(CommentTreeApplyOperationFingerprint.run())
                assertNotNull(CollapseCommentOperationToStringFingerprint.run())
                assertNotNull(ExpandCommentOperationToStringFingerprint.run())
            }
        }
    }
}
