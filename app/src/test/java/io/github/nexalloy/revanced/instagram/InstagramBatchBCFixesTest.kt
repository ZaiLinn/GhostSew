package io.github.nexalloy.revanced.instagram

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.revanced.meta.ads.adInjectorFingerprint
import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.DexKitBridge

/**
 * Batch B / C regression checks for Instagram (459 baseline).
 */
class InstagramBatchBCFixesTest {
    private val apk459 = "binaries/com.instagram.android_459.1.0.56.68.apk"

    @Test
    fun callRecordCrashMarksAreIsolatedPerProcess() {
        val mainMark = CallRecordEngine.crashMarkFileName("com.instagram.android")
        assertEquals(CallRecordEngine.STARTING_MARK, mainMark)
        val webMark = CallRecordEngine.crashMarkFileName("com.instagram.android:web")
        val directMark = CallRecordEngine.crashMarkFileName("com.instagram.android:direct")
        assertNotEquals(mainMark, webMark)
        assertNotEquals(mainMark, directMark)
        assertNotEquals(webMark, directMark)
        val messy = CallRecordEngine.crashMarkFileName("com.instagram.android:foo/bar\\baz")
        assertTrue(messy.startsWith(CallRecordEngine.STARTING_MARK + "."))
        assertTrue(messy.none { it == '/' || it == '\\' }, "mark file name must not contain path separators: $messy")
        assertEquals(CallRecordEngine.STARTING_MARK, CallRecordEngine.crashMarkFileName("com.instagram.android:"))
    }

    @Test
    fun videoHdrWantedStackSurvivesReentrantSearches() {
        val holder = ThreadLocal<ArrayList<Boolean>>()
        assertEquals(null, holder.get())
        pushVideoHdrWanted(holder, true)
        assertEquals(listOf(true), holder.get())
        // Re-entrant nested search on the same thread asking false, then popping.
        pushVideoHdrWanted(holder, false)
        assertEquals(false, holder.get()?.lastOrNull())
        popVideoHdrWanted(holder)
        assertEquals(true, holder.get()?.lastOrNull(), "outer HLG=true must survive inner pop")
        popVideoHdrWanted(holder)
        assertEquals(null, holder.get(), "empty stack removes the ThreadLocal entry")
        // Extra pop is a safe no-op.
        popVideoHdrWanted(holder)
        assertEquals(null, holder.get())
    }

    private fun open459(block: (DexKitBridge) -> Unit) {
        assertTrue(File(apk459).isFile, "459 APK must exist")
        runCatching { System.loadLibrary("dexkit") }
        DexKitBridge.create(File(apk459).absolutePath).use { bridge -> block(bridge) }
    }

    @Test
    fun adInjectorFingerprintStrictlyMatchesThreeArgBooleanOn459() = open459 { bridge ->
        val method = bridge.adInjectorFingerprint()
        assertEquals(3, method.paramTypeNames.size)
        assertEquals("boolean", method.returnTypeName)
        val loose = bridge.findMethod { matcher { strings("Is ad pod") } }
        assertEquals(1, loose.size)
        assertEquals(loose.single().descriptor, method.descriptor)
    }

    @Test
    fun exploreStaticBuilderWithListExistsOn459() = open459 { bridge ->
        val check = bridge.findMethod { matcher { strings("end_of_serp_recommendation") } }
            .filter {
                (it.accessFlags and DexAccessFlags.STATIC) != 0 &&
                    it.paramTypeNames.size == 1 && it.returnTypeName == "boolean"
            }
            .single()
        val askers = bridge.findMethod { matcher { addInvoke(check.descriptor) } }
        val staticBuilders = askers.filter {
            (it.accessFlags and DexAccessFlags.STATIC) != 0 &&
                it.paramTypeNames.count { p -> p == "java.util.List" } == 1
        }
        assertTrue(staticBuilders.isNotEmpty(), "459 must expose at least one List-taking static results builder")
    }

    @Test
    fun inboxSortHasNonInboxCallersAndSeeAllFragmentOuterOn459() = open459 { bridge ->
        val sorts = bridge.findMethod {
            matcher {
                strings("more_suggestions_removed_users")
                paramTypes("com.instagram.common.session.UserSession", "java.util.List")
                returnType("java.util.List")
                accessFlags(DexAccessFlags.STATIC)
            }
        }
        assertEquals(1, sorts.size)
        val sort = sorts.single()
        val callers = bridge.findMethod { matcher { addInvoke(sort.descriptor) } }
        val seeAllFragment = "instagram.features.direct.inbox.fragment.DirectSearchInboxSeeAllFragment"
        val inboxCallers = callers.filter { it.className == seeAllFragment }
        val otherCallers = callers.filter { it.className != seeAllFragment }
        assertTrue(inboxCallers.isNotEmpty(), "See All fragment must call the More suggestions sort")
        assertTrue(otherCallers.isNotEmpty(), "sort must have non-inbox callers (why scoping is required)")
    }

    @Test
    fun hideAdsHolderEnumTypeHasSingleKindFieldOn459() = open459 { bridge ->
        val holderClass = bridge.getClassData("X.08rj")!!
        val postFieldData = holderClass.fields.single { it.name == "A0z" }
        val itemData = bridge.getClassData(postFieldData.className)!!
        val itemName = itemData.name
        val helper = itemData.methods.filter {
            (it.accessFlags and DexAccessFlags.STATIC) != 0 &&
                it.paramTypeNames.size == 1 && it.returnTypeName == itemName
        }.first { m ->
            bridge.getMethodData(m.descriptor)!!.instructions.any { it.methodRef?.name == "parseFromJsonParser" }
        }
        assertEquals(itemName, helper.returnTypeName)
        val adUnits = listOf("INTENT_AWARE_AD_PIVOT", "STAND_ALONE_MULTI_AD_PIVOT")
        val holder = itemData.fields.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
            .map { it.typeName }.distinct()
            .filter { type ->
                val cls = bridge.getClassData(type) ?: return@filter false
                val clinit = cls.methods.singleOrNull { it.name == "<clinit>" } ?: return@filter false
                val strings = bridge.getMethodData(clinit.descriptor)!!.instructions.mapNotNull { it.string }.toSet()
                adUnits.all { it in strings }
            }
            .singleOrNull()
        assertTrue(holder != null, "feed item must have exactly one enum type holding all ADS_HIDE_UNITS")
        val kindFields = itemData.fields.filter {
            (it.accessFlags and DexAccessFlags.STATIC) == 0 && it.typeName == holder
        }
        assertEquals(1, kindFields.size, "holder enum type should map to exactly one instance kind field")
    }
}
