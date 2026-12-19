package io.github.nexalloy

import io.github.nexalloy.build.QueryStamps
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QueryStampsTest {
    @Test
    fun `a compiled anchor edit invalidates its callers but a patch edit does not`(@TempDir dir: File) {
        val pkg = "io.github.nexalloy.morphe.youtube.interaction.chapterskip"
        val root = dir.resolve(pkg.replace('.', '/')).apply { mkdirs() }
        val facade = "DisableChapterSkipDoubleTapPatchKt"
        fun copy(name: String, change: String? = null) {
            val input = javaClass.classLoader.getResourceAsStream("${pkg.replace('.', '/')}/$name.class")!!
            val original = input.use { it.readBytes() }.toString(Charsets.ISO_8859_1)
            val edited = if (change == null) original else {
                assertTrue(change in original)
                original.replace(change, "X".repeat(change.length))
            }
            root.resolve("$name.class").writeBytes(edited.toByteArray(Charsets.ISO_8859_1))
        }
        fun stamps(): Map<String, String> {
            QueryStamps.main(arrayOf(dir.path, dir.path))
            return dir.resolve("nexalloy-query-stamps.txt").readLines().associate {
                it.substringBefore('\t').removePrefix("$pkg.") to it.substringAfter('\t')
            }
        }
        listOf("SeekTypeEnumFingerprint", "DoubleTapInfoCtorFingerprint", "FingerprintsKt", facade).forEach { copy(it) }
        val initial = stamps()
        assertTrue("$facade#doubleTapChapterSkipConfigMethod" in initial)
        copy(facade, "Disable double tap actions")
        assertEquals(initial, stamps())
        copy("SeekTypeEnumFingerprint", "SEEK_SOURCE_SEEK_TO_NEXT_CHAPTER")
        val changed = stamps()
        assertEquals(setOf("SeekTypeEnumFingerprint", "$facade#seekTypeEnumMethod",
            "$facade#doubleTapInfoGetSeekSourceMethod"), initial.keys.filter { initial[it] != changed[it] }.toSet())
    }
}
