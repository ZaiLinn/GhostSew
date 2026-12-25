package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.ScopedHook
import io.github.nexalloy.ScopedInnerDispatcher
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.luckypray.dexkit.DexKitBridge

/**
 * Regression tests for Batch A release-blocking fixes on the Instagram patches:
 *
 *  1. LockMessages: off by default, and the banner suppression is gated on DM banner type keys
 *     (direct_v2 etc.), not close_friends / fan_club / bff_story / login / quota banners.
 *  2. LinkSanitize withoutClickId: strips fbclid on non-Instagram hosts (keyOf key, not raw pair).
 *  3. SimplifiedChineseFilter: class loading does not resolve java.lang.StackWalker at top level
 *     (API 27-33 safety), and fromHomeRepository short-circuits when SDK_INT < 34.
 *  4. ScopedHook scoping semantics used by AdsSuggestedStories, AdsProfileSuggestions, and
 *     LockMessages: inner hooks only fire inside their outer method, never on unrelated callers,
 *     and restore outer state cleanly on exit (including reentrant outer calls).
 *  5. Fingerprint/DEX verification on the real 457 and 459 host APKs (no silent skips): the new
 *     profile row builder, follow-list onCreate gates, tray parser virtual chain, banner type
 *     field, and the second GMS ad-id chain all resolve to the intended methods/fields.
 */
class InstagramBatchAFixesTest {

    // ------------------------------------------------------------------
    // 1. LockMessages
    // ------------------------------------------------------------------

    @Test
    fun lockMessagesIsOffByDefault() {
        assertFalse(InstagramLockMessages.use, "Lock messages must be opt-in (default false)")
    }

    @Test
    fun lockMessagesOnlySuppressesDirectBannerTypes() {
        assertTrue(isDirectBannerTypeKey("direct_v2"))
        assertTrue(isDirectBannerTypeKey("direct_inbox_suggested_item"))
        assertTrue(isDirectBannerTypeKey("direct_v2_message_request"))
        assertTrue(isDirectBannerTypeKey("DIRECT_V2"))
        assertTrue(isDirectBannerTypeKey(" message "))

        assertFalse(isDirectBannerTypeKey("bff_story"))
        assertFalse(isDirectBannerTypeKey("close_friends"))
        assertFalse(isDirectBannerTypeKey("fan_club"))
        assertFalse(isDirectBannerTypeKey("suspicious_login"))
        assertFalse(isDirectBannerTypeKey("live_notification"))
        assertFalse(isDirectBannerTypeKey("daily_limit_near_reminder_notification_type"))
        assertFalse(isDirectBannerTypeKey(""))
        assertFalse(isDirectBannerTypeKey(null))
    }

    // ------------------------------------------------------------------
    // 2. LinkSanitize fbclid
    // ------------------------------------------------------------------

    @Test
    fun withoutClickIdStripsFbclidOnAnyHost() {
        val cleaner = LinkSanitizeLinkCleaner
        assertEquals(
            "https://example.com/watch?v=abc",
            cleaner.withoutClickId("https://example.com/watch?v=abc&fbclid=IwAR123"),
        )
        assertEquals(
            "https://sub.other-site.net/p",
            cleaner.withoutClickId("https://sub.other-site.net/p?fbclid=xyz"),
        )
        assertEquals(
            "https://example.com/?next=1",
            cleaner.withoutClickId("https://example.com/?next=1&FBCLID=XYZ"),
        )
        assertNull(cleaner.withoutClickId(null))
        assertEquals("https://example.com/path", cleaner.withoutClickId("https://example.com/path"))
    }

    @Test
    fun cleanStripsInstagramTrackingAlongsideFbclid() {
        val cleaned = LinkSanitizeLinkCleaner.clean(
            "https://www.instagram.com/p/Dxyz/?utm_source=ig_web_copy_link&igsh=abc&fbclid=123",
        )
        assertNotNull(cleaned)
        assertFalse(cleaned.contains("fbclid"), "fbclid survived: $cleaned")
        assertFalse(cleaned.contains("igsh="), "igsh survived: $cleaned")
        assertFalse(cleaned.contains("utm_source"), "utm_source survived: $cleaned")
    }

    // ------------------------------------------------------------------
    // 3. SimplifiedChineseFilter StackWalker API 34 safety
    // ------------------------------------------------------------------

    @Test
    fun simplifiedChineseFilterClassLoadsWithoutStackWalkerField() {
        val cls = Class.forName(
            "io.github.nexalloy.revanced.meta.filter.SimplifiedChineseFilterPatchKt",
        )
        assertTrue(
            cls.declaredFields.none { it.type.name == "java.lang.StackWalker" },
            "Top-level StackWalker field would resolve java.lang.StackWalker in <clinit> on API 27-33",
        )
        val fromHome = cls.declaredMethods.single { it.name == "fromHomeRepository" }
        fromHome.isAccessible = true
        // On the JVM unit test Build.VERSION.SDK_INT defaults to 0 (< API 34), which must take
        // the short-circuit branch and return false without touching StackWalkerHolder.
        assertEquals(false, fromHome.invoke(null))
        assertEquals(false, fromHome.invoke(null))
    }

    // ------------------------------------------------------------------
    // 4. ScopedHook scoping semantics (shared by Batch A ad/profile fixes)
    // ------------------------------------------------------------------

    private data class FakeCall(
        val thisObj: Any?,
        val args: List<Any?>,
        var result: Any? = null,
    )

    private class SampleHost

    @Test
    fun scopedHookOnlyInterceptsMatchingInnerCallsInsideOuterMethod() {
        // Pure-Kotlin scope state + dispatcher (same enter/exit/dispatch pairing ScopedHook uses),
        // avoiding Xposed's stub-only XC_MethodHook constructor in JVM unit tests.
        val innerState = io.github.nexalloy.ScopedScopeState<FakeCall>()
        val innerDispatcher = ScopedInnerDispatcher<FakeCall>()

        // Scope tracks the outer MethodHookParam-like state (outer args[0] = collector).
        val targetViewType = 42
        innerDispatcher.register(
            io.github.nexalloy.ScopedInnerEntry(
                innerState,
                before = { outer, _, inner ->
                    if (inner.thisObj === outer.args.getOrNull(0) && inner.args.getOrNull(0) == targetViewType) {
                        inner.result = "SUPPRESSED"
                    }
                },
                after = null,
            ),
        )

        val host = SampleHost()
        val collectorA = Any()
        val collectorB = Any()

        // Before outer enters: global callers of the same collector method must not be touched.
        val outsideBefore = FakeCall(collectorA, listOf(targetViewType))
        innerDispatcher.dispatchBefore(outsideBefore)
        assertNull(outsideBefore.result)

        // Enter outer method scope with (collectorA) as args[0].
        innerState.enter(FakeCall(host, listOf(collectorA)))
        try {
            // Inside scope: other viewType on the same collector (e.g. ad row type 100) is kept.
            val adRow = FakeCall(collectorA, listOf(100))
            innerDispatcher.dispatchBefore(adRow)
            innerDispatcher.dispatchAfter(adRow)
            assertNull(adRow.result, "Non-target view types inside the outer method must be kept")

            // Another collector instance's target viewType is kept (thisObj !== outer.args[0]).
            val otherCollector = FakeCall(collectorB, listOf(targetViewType))
            innerDispatcher.dispatchBefore(otherCollector)
            innerDispatcher.dispatchAfter(otherCollector)
            assertNull(otherCollector.result)

            // The matching collector + target viewType inside the outer method is suppressed.
            val target = FakeCall(collectorA, listOf(targetViewType))
            innerDispatcher.dispatchBefore(target)
            innerDispatcher.dispatchAfter(target)
            assertEquals("SUPPRESSED", target.result)

            // Reentrant outer scope temporarily overrides outerParam and restores it on exit.
            val innerState2 = innerState
            innerState2.enter(FakeCall(host, listOf(collectorB)))
            try {
                val reentrantCall = FakeCall(collectorB, listOf(targetViewType))
                innerDispatcher.dispatchBefore(reentrantCall)
                assertEquals("SUPPRESSED", reentrantCall.result)
            } finally {
                innerState2.exit()
            }
            // After reentrant inner scope exits, outer (collectorA) is restored.
            val restoredOuter = FakeCall(collectorA, listOf(targetViewType))
            innerDispatcher.dispatchBefore(restoredOuter)
            assertEquals("SUPPRESSED", restoredOuter.result)
        } finally {
            innerState.exit()
        }

        // After outer exits: same collector + same viewType is untouched again.
        val outsideAfter = FakeCall(collectorA, listOf(targetViewType))
        innerDispatcher.dispatchBefore(outsideAfter)
        innerDispatcher.dispatchAfter(outsideAfter)
        assertNull(outsideAfter.result)
        assertEquals(null, innerState.outerParam.get())
        assertEquals(0, io.github.nexalloy.ScopedHook.activeScopeCount.get())
    }

    // ------------------------------------------------------------------
    // 5. Real APK fingerprint & DEX structure checks (457 and 459)
    // ------------------------------------------------------------------

    private fun withBridge(apkPath: String, block: (DexKitBridge) -> Unit) {
        val apk = File(apkPath)
        assertTrue(apk.isFile, "Expected host APK at ${apk.absolutePath} (unit tests run with cwd=app/)")
        runCatching { System.loadLibrary("dexkit") }
        DexKitBridge.create(apk.absolutePath).use(block)
    }

    @Test
    fun profileSuggestionFingerprintsResolveScopedTargetsOn457And459() {
        val apk457 = System.getenv("INSTAGRAM_457_TEST_APK")
            ?: "binaries/com.instagram.android_457.0.0.55.73.apk"
        val apk459 = System.getenv("INSTAGRAM_459_TEST_APK")
            ?: "binaries/com.instagram.android_459.1.0.56.68.apk"

        for ((label, path, collectorMethodName) in listOf(
            Triple("457", apk457, "AMP"),
            Triple("459", apk459, "A9q"),
        )) {
            withBridge(path) { bridge ->
                // Header row builder: buildRowViewTypes, 3 params, void return, reads the enum field.
                val builder = profileHeaderRowTypeBuilder(bridge)
                assertEquals("buildRowViewTypes", builder.name, "[$label] profile row builder name")
                assertEquals("void", builder.returnTypeName, "[$label] builder return type")
                assertEquals(3, builder.paramTypeNames.size)
                assertFalse(Modifier.isAbstract(builder.accessFlags))
                assertTrue(builder.instructions.isNotEmpty(), "[$label] builder should have instructions")
                assertEquals(if (label == "459") "X.0Jmo" else "X.09ot", builder.paramTypeNames.first())
                assertTrue(
                    builder.instructions.any { it.methodRef?.name == collectorMethodName },
                    "[$label] builder must invoke collector $collectorMethodName",
                )

                // Follow list onCreate with ShouldFetchSuggestedUsers string key.
                val fetchCreate = profileFollowListFetchOnCreate(bridge)
                assertEquals("onCreate", fetchCreate.name)
                assertEquals(listOf("android.os.Bundle"), fetchCreate.paramTypeNames)
                assertTrue(fetchCreate.usingStrings.contains("FollowListFragment.ShouldFetchSuggestedUsers"))

                // UnifiedFollowFragment onCreate (non-obfuscated class name).
                val unifiedCreate = profileUnifiedFollowOnCreate(bridge)
                assertEquals(
                    "com.instagram.user.userlist.fragment.UnifiedFollowFragment",
                    unifiedCreate.className,
                )
                assertEquals("onCreate", unifiedCreate.name)
                assertEquals(listOf("android.os.Bundle"), unifiedCreate.paramTypeNames)
            }
        }
    }

    @Test
    fun traySuggestedStoriesScopeChainResolvesOn457And459() {
        val paths = listOf(
            "457" to "binaries/com.instagram.android_457.0.0.55.73.apk",
            "459" to "binaries/com.instagram.android_459.1.0.56.68.apk",
        )
        for ((label, path) in paths) {
            withBridge(path) { bridge ->
                val itemParse = trayItemParser(bridge)
                val trayParse = trayResponseParser(bridge)
                assertEquals("unsafeParseFromJson", itemParse.name)
                assertEquals("unsafeParseFromJson", trayParse.name)
                assertEquals(listOf(itemParse.returnTypeName), listOf("java.lang.Object"))
                assertFalse(Modifier.isAbstract(itemParse.accessFlags), "[$label] itemParse must not be abstract")

                // trayParse reads the "tray" key and calls parseFromJsonParser on the item singleton.
                val instructions = trayParse.instructions
                val trayKeyIdx = instructions.indexOfFirst { it.string == "tray" }
                assertTrue(trayKeyIdx >= 0, "[$label] tray parser must contain 'tray' string key")
                val itemCalls = instructions.drop(trayKeyIdx + 1)
                    .takeWhile { it.string == null }
                    .filter { it.methodRef?.name == "parseFromJsonParser" }
                assertEquals(1, itemCalls.size, "[$label] expected one item parseFromJsonParser call under 'tray'")

                // That parseFromJsonParser method (on the base JSON parser class) must invoke
                // unsafeParseFromJson with the exact signature of our itemParse, so virtual dispatch
                // reaches the hooked subclass method.
                val parseFromJsonOwner = itemCalls.single().methodRef!!.className
                val baseParseMethods = bridge.findMethod {
                    matcher {
                        declaredClass(parseFromJsonOwner)
                        name("parseFromJsonParser")
                        paramCount(1)
                    }
                }
                assertTrue(baseParseMethods.isNotEmpty())
                val invokesItemSignature = baseParseMethods.any { m ->
                    m.instructions.any { ins ->
                        val ref = ins.methodRef
                        ref != null && ref.name == "unsafeParseFromJson" &&
                            ref.paramTypeNames == itemParse.paramTypeNames &&
                            ref.returnTypeName == itemParse.returnTypeName
                    }
                }
                assertTrue(
                    invokesItemSignature,
                    "[$label] parseFromJsonParser must virtually dispatch to unsafeParseFromJson signature of itemParse",
                )
            }
        }
    }

    @Test
    fun messageLockBannerTypeFieldResolvesStringFieldReadBeforeBffStory() {
        for ((label, path) in listOf(
            "457" to "binaries/com.instagram.android_457.0.0.55.73.apk",
            "459" to "binaries/com.instagram.android_459.1.0.56.68.apk",
        )) {
            withBridge(path) { bridge ->
                val fields = messageLockBannerTypeField(bridge)
                assertEquals(1, fields.size, "[$label] expected exactly one banner type field")
                assertEquals("java.lang.String", fields[0].typeName)
                val banner = messageLockInAppBanner(bridge)
                assertTrue(
                    fields[0].className == banner.paramTypeNames.getOrNull(1),
                    "[$label] banner type field owner (${fields[0].className}) must be banner arg[1] model class (${banner.paramTypeNames.getOrNull(1)})",
                )
            }
        }
    }

    @Test
    fun removeAdIdGmsChainResolvesGmsGetterAndExternalCallersOn457And459() {
        for ((label, path) in listOf(
            "457" to "binaries/com.instagram.android_457.0.0.55.73.apk",
            "459" to "binaries/com.instagram.android_459.1.0.56.68.apk",
        )) {
            withBridge(path) { bridge ->
                val methods = removeAdIdGmsMethods(bridge)
                assertTrue(methods.size >= 2, "[$label] expected GMS getter plus external caller(s), got ${methods.size}")
                assertTrue(
                    methods.any { it.className == "com.google.android.gms.ads.identifier.AdvertisingIdClient" },
                    "[$label] must include GMS AdvertisingIdClient getter",
                )
                val external = methods.filter { it.className != "com.google.android.gms.ads.identifier.AdvertisingIdClient" }
                assertTrue(external.isNotEmpty(), "[$label] must include external caller methods")
                assertTrue(external.all { it.returnTypeName == "com.google.android.gms.ads.identifier.AdvertisingIdClient\$Info" })
            }
        }
    }
}
