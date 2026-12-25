package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaKind
import java.io.File
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.Test
import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.DexKitBridge

/**
 * Regression checks for Batch D consolidation (shared link cleaner, IgxMediaSaver magic/host checks,
 * single MediaBindings table, and unchanged patch declarations across the three ad files).
 */
class InstagramBatchDConsolidationTest {
    private val apk457 = "binaries/com.instagram.android_457.0.0.55.73.apk"
    private val apk459 = "binaries/com.instagram.android_459.1.0.56.68.apk"

    @Test
    fun externalBrowserTargetUnwrapsNestedShimsAndDropsClickIds() {
        val innerEncoded = java.net.URLEncoder.encode("https://example.com/p?fbclid=abc&utm_source=ig&keep=1", "UTF-8")
        val outerParam = java.net.URLEncoder.encode("https://l.instagram.com/?u=$innerEncoded", "UTF-8")
        val target = "https://l.instagram.com/?u=$outerParam"
        val cleaned = LinkSanitizeLinkCleaner.externalBrowserTarget(target)
        assertNotNull(cleaned)
        assertTrue(cleaned!!.startsWith("https://example.com/p?"), "should land on inner host: $cleaned")
        assertTrue(cleaned.contains("keep=1"), "business query param must survive: $cleaned")
        assertFalse(cleaned.contains("fbclid"), "fbclid must be removed: $cleaned")
        assertFalse(cleaned.contains("utm_source"), "utm_source must be removed: $cleaned")

        val igLink = LinkSanitizeLinkCleaner.externalBrowserTarget("https://instagram.com/p/abc?igsh=xyz&fbclid=123")
        assertNotNull(igLink)
        assertFalse(igLink!!.contains("igsh"))
        assertFalse(igLink.contains("fbclid"))
        assertNull(LinkSanitizeLinkCleaner.externalBrowserTarget(null))
    }

    @Test
    fun textLinkCleanerDoesNotSwallowTrailingParenthesisOrBracket() {
        val text = "(https://www.instagram.com/p/abc?igsh=abc)"
        val cleaned = LinkSanitizeLinkCleaner.sanitizedText(text).toString()
        assertTrue(cleaned.endsWith(")"), "closing paren must stay outside URL: $cleaned")
        assertFalse(cleaned.contains("igsh"), "igsh should be cleaned from IG link: $cleaned")

        val md = "[link](https://www.instagram.com/reel/xyz?igshid=abc)"
        val mdCleaned = LinkSanitizeLinkCleaner.sanitizedText(md).toString()
        assertTrue(mdCleaned.endsWith(")"), "markdown closing brackets preserved: $mdCleaned")
        assertFalse(mdCleaned.contains("igshid"))
    }

    @Test
    fun pandoReaderIsResolvedOnceAndCachedPerClass() {
        val reader = IgxMediaBindings.pandoReaderOrNull(FakePando::class.java)
        assertNotNull(reader)
        assertSame(reader, IgxMediaBindings.pandoReaderOrNull(FakePando::class.java))
        assertEquals("abc".hashCode() and 0xFFFF, reader!!.invoke(FakePando(), "abc".hashCode()))
        assertNull(IgxMediaBindings.pandoReaderOrNull(EmptyClass::class.java))
    }

    private class EmptyClass

    private class FakePando {
        @Suppress("unused")
        fun Bu7(key: Int): Any? = key and 0xFFFF or 0x0000
    }

    @Test
    fun mediaSaverHostAllowlistRejectsLookalikesAndNonHttps() {
        assertTrue(IgxMediaSaver.isAllowedMediaUrl("https://scontent.cdninstagram.com/v/t51.1/photo.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("https://video.fcdn.net/a.mp4"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("https://scontent.fcdn.net/v/t1/a.mp4"))
        assertTrue(IgxMediaSaver.isAllowedMediaUrl("https://scontent-fra5-1.cdninstagram.com:443/v/x.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("https://cdninstagram.com.evil.example/x.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("http://scontent.cdninstagram.com/x.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("https://user:pass@scontent.cdninstagram.com/x.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("https://scontent.cdninstagram.com:444/x.jpg"))
        assertFalse(IgxMediaSaver.isAllowedMediaUri(URI("https://scontent.cdninstagram.com/x.jpg#frag")))
        assertFalse(IgxMediaSaver.isAllowedMediaUrl("not a url"))
    }

    @Test
    fun magicSnifferHandlesImagesVideosAndOggOpus() {
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg" to "jpg", IgxMediaSaver.sniffFormatBytes(MediaKind.IMAGE, jpg, null))

        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals("image/png" to "png", IgxMediaSaver.sniffFormatBytes(MediaKind.IMAGE, png, null))

        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)
        assertEquals("image/webp" to "webp", IgxMediaSaver.sniffFormatBytes(MediaKind.IMAGE, webp, null))

        val heic = ftyp("heic")
        assertEquals("image/heic" to "heic", IgxMediaSaver.sniffFormatBytes(MediaKind.IMAGE, heic, null))
        val avif = ftyp("avif")
        assertEquals("image/avif" to "avif", IgxMediaSaver.sniffFormatBytes(MediaKind.IMAGE, avif, null))

        val oggOpus = "OggS".toByteArray() + ByteArray(24) + "OpusHead".toByteArray() + ByteArray(16)
        val (opusMime, opusExt) = IgxMediaSaver.sniffFormatBytes(MediaKind.AUDIO, oggOpus, null)
        assertEquals("audio/ogg", opusMime)
        assertEquals("opus", opusExt)
        // Without OpusHead it falls back to .ogg rather than misreading granule position bytes.
        val oggPlain = "OggS".toByteArray() + ByteArray(32)
        assertEquals("ogg", IgxMediaSaver.sniffFormatBytes(MediaKind.AUDIO, oggPlain, null).second)

        assertEquals("audio/mp4" to "m4a", IgxMediaSaver.sniffFormatBytes(MediaKind.AUDIO, ftyp("M4A "), null))
        assertEquals("mp4", IgxMediaSaver.sniffFormatBytes(MediaKind.VIDEO, ftyp("isom"), null).second)
        val webm = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals("video/webm" to "webm", IgxMediaSaver.sniffFormatBytes(MediaKind.VIDEO, webm, null))
    }

    private fun ftyp(brand: String) = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()) + brand.padEnd(4).toByteArray() + ByteArray(8)

    @Test
    fun mediaBindingsTableMatchesBothHostApksWithoutFalseRejection() {
        for ((apkPath, modern) in listOf(apk457 to false, apk459 to true)) {
            assertTrue(File(apkPath).isFile, "host APK must exist: $apkPath")
            runCatching { System.loadLibrary("dexkit") }
            DexKitBridge.create(File(apkPath).absolutePath).use { bridge ->
                val holderName = IgMediaClassTable.storyUploadHolder(modern)
                val holder = bridge.getClassData(holderName) ?: error("missing holder $holderName in $apkPath")
                val check = holder.methods.single {
                    it.name == IgMediaClassTable.STORY_UPLOAD_CHECK_METHOD &&
                        it.returnTypeName == "boolean" && it.paramTypeNames.isEmpty() &&
                        (it.accessFlags and DexAccessFlags.ABSTRACT) == 0
                }
                assertTrue(check != null)
                val setter = holder.methods.single {
                    it.name == IgMediaClassTable.STORY_UPLOAD_BITRATE_SETTER &&
                        it.paramTypeNames.size == 1 && (it.accessFlags and DexAccessFlags.ABSTRACT) == 0
                }
                val shareField = holder.fields.single { it.name == "A02" && (it.accessFlags and DexAccessFlags.STATIC) == 0 }
                assertTrue(shareField.typeName.contains("."), "shareType A02 must be an object/enum type: ${shareField.typeName}")
                val paramClassName = setter.paramTypeNames[0]
                val paramsField = bridge.getClassData(paramClassName)?.fields?.single {
                    it.name == "A02" && (it.accessFlags and DexAccessFlags.STATIC) == 0
                } ?: error("params field A02 missing on $paramClassName")
                val paramsData = bridge.getClassData(paramsField.typeName.removePrefix("L").removeSuffix(";").replace('/', '.')) ?: error("params class missing for ${paramsField.typeName}")
                val a01 = paramsData.fields.single { it.name == "A01" && it.typeName == "int" && (it.accessFlags and DexAccessFlags.STATIC) == 0 }
                val a04 = paramsData.fields.single { it.name == "A04" && it.typeName == "int" && (it.accessFlags and DexAccessFlags.STATIC) == 0 }
                assertTrue(a01 != null && a04 != null)

                // Photo HDR gate: check whether parameter type name actually contains "UserSession".
                val gateName = IgMediaClassTable.photoHdrGate(modern)
                val gate = bridge.getClassData(gateName)?.methods?.single {
                    it.name == IgMediaClassTable.PHOTO_HDR_GATE_METHOD &&
                        it.returnTypeName == "boolean" && it.paramTypeNames.size == 1 &&
                        (it.accessFlags and DexAccessFlags.STATIC) != 0
                } ?: error("photo hdr gate missing in $apkPath")
                val gateParamType = gate.paramTypeNames[0]
                println("PhotoHdrGate param type on ${if (modern) 459 else 457}: $gateParamType")

                // Photo HDR color owner A03: non-static interface field
                val colorOwner = IgMediaClassTable.photoHdrColorOwner(modern)
                val colorField = bridge.getClassData(colorOwner)?.fields?.single {
                    it.name == IgMediaClassTable.PHOTO_HDR_COLOR_PROVIDER_FIELD && (it.accessFlags and DexAccessFlags.STATIC) == 0
                } ?: error("photo hdr color field A03 missing on $colorOwner")
                val fieldTypeName = colorField.typeName
                val fieldInternal = fieldTypeName.removePrefix("L").removeSuffix(";").replace('/', '.')
                val fieldClass = bridge.getClassData(fieldInternal) ?: error("color field class missing: $fieldInternal")
                val isInterface = (fieldClass.accessFlags and DexAccessFlags.INTERFACE) != 0
                println("PhotoHdrColor field type on ${if (modern) 459 else 457}: $fieldTypeName isInterface=$isInterface")

                // Video HDR candidate constructor 6th param
                val candidateName = IgMediaClassTable.videoHdrCandidate(modern)
                val candidateCtors = bridge.getClassData(candidateName)?.methods?.filter { it.name == "<init>" && it.paramTypeNames.size == 6 }
                assertTrue(!candidateCtors.isNullOrEmpty(), "candidate 6-arg ctor on $candidateName ($apkPath)")
                println("VideoHdrCandidate 6-arg param types on ${if (modern) 459 else 457}: ${candidateCtors!!.map { it.paramTypeNames }}")

                // Video HDR searches param 4 (index 4) type: multiple ABI/version candidates, at least one must match.
                var matchedSearches = 0
                for (searchName in IgMediaClassTable.videoHdrSearches(modern)) {
                    val searches = bridge.getClassData(searchName)?.methods?.filter {
                        it.name == IgMediaClassTable.VIDEO_HDR_SEARCH_METHOD && it.paramTypeNames.size == 6 &&
                            it.returnTypeName == "java.util.HashSet" && it.paramTypeNames[4] == "boolean"
                    }
                    if (!searches.isNullOrEmpty()) {
                        matchedSearches += searches.size
                        println("VideoHdrSearch $searchName params on ${if (modern) 459 else 457}: ${searches.map { it.paramTypeNames }}")
                    }
                }
                assertTrue(matchedSearches >= 1, "at least one video hdr search must resolve in $apkPath")
            }
        }
    }
}
