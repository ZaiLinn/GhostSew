package io.github.nexalloy

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Ensures every `morphe_*` string, string-array, and drawable resource referenced by active
 * Morphe extension classes exists in the packaged resources.
 */
class MorpheStringResourcesTest {

    private val subDirs = listOf("shared", "shared-youtube", "youtube", "music", "reddit", "sponsorblock")
    private val stringDefRegex = Regex("""<string\s+name="([^"]+)"""")
    private val arrayDefRegex = Regex("""<string-array\s+name="([^"]+)"""")
    private val stringRefRegex = Regex("""\b(?:str|sf|sfc|StringRef)\(\s*"(morphe_[a-zA-Z0-9_]+)"""")
    private val arrayRefRegex = Regex("""\bgetStringArray\(\s*"(morphe_[a-zA-Z0-9_]+)"""")
    private val drawableRefRegex = Regex("""(?:ResourceType\.DRAWABLE\s*,|\bCLEAR_SCREEN_ICON\s*=)\s*"(morphe_[a-zA-Z0-9_]+)"""")

    private fun activeExtensionFiles(): List<File> {
        val extensionsDir = File("../morphe-patches/extensions")
        val appSourceDir = File("src/main/java")
        val appCode = appSourceDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .joinToString("\n") { it.readText() }
        return extensionsDir.walkTopDown()
            .filter { it.isFile && it.extension == "java" && it.nameWithoutExtension in appCode }
            .toList()
    }

    @Test
    fun activeExtensionStringsExistInDefaultResources() {
        val addResourcesDir = File("../morphe-patches/patches/src/main/resources/addresources/values")
        val appResValuesDir = File("src/main/res/values")

        val definedNames = buildSet {
            for (subDir in subDirs) {
                val xml = File(addResourcesDir, "$subDir/strings.xml")
                if (xml.isFile) {
                    stringDefRegex.findAll(xml.readText()).forEach { add(it.groupValues[1]) }
                }
            }
            appResValuesDir.listFiles { file -> file.extension == "xml" }?.forEach { xml ->
                stringDefRegex.findAll(xml.readText()).forEach { add(it.groupValues[1]) }
            }
        }
        assertTrue(definedNames.isNotEmpty(), "Expected Morphe string definitions in $addResourcesDir")

        val missing = linkedMapOf<String, MutableList<String>>()
        for (file in activeExtensionFiles()) {
            val className = file.nameWithoutExtension
            stringRefRegex.findAll(file.readText()).forEach { match ->
                val key = match.groupValues[1]
                if (!key.endsWith("_") && key !in definedNames) {
                    missing.getOrPut(key) { mutableListOf() }.add(className)
                }
            }
        }

        assertTrue(
            missing.isEmpty(),
            "Missing Morphe string resources referenced by active extensions:\n" +
                missing.entries.joinToString("\n") { (k, classes) -> "  $k -> ${classes.distinct()}" },
        )
    }

    @Test
    fun activeExtensionStringArraysExistInDefaultResources() {
        val addResourcesDir = File("../morphe-patches/patches/src/main/resources/addresources/values")
        val appResValuesDir = File("src/main/res/values")

        val definedArrays = buildSet {
            for (subDir in subDirs) {
                val xml = File(addResourcesDir, "$subDir/arrays.xml")
                if (xml.isFile) {
                    arrayDefRegex.findAll(xml.readText()).forEach { add(it.groupValues[1]) }
                }
            }
            appResValuesDir.listFiles { file -> file.extension == "xml" }?.forEach { xml ->
                arrayDefRegex.findAll(xml.readText()).forEach { add(it.groupValues[1]) }
            }
        }
        assertTrue(definedArrays.isNotEmpty(), "Expected Morphe string-array definitions in $addResourcesDir")

        val missing = linkedMapOf<String, MutableList<String>>()
        for (file in activeExtensionFiles()) {
            val className = file.nameWithoutExtension
            arrayRefRegex.findAll(file.readText()).forEach { match ->
                val key = match.groupValues[1]
                if (!key.endsWith("_") && key !in definedArrays) {
                    missing.getOrPut(key) { mutableListOf() }.add(className)
                }
            }
        }

        assertTrue(
            missing.isEmpty(),
            "Missing Morphe string-array resources referenced by active extensions:\n" +
                missing.entries.joinToString("\n") { (k, classes) -> "  $k -> ${classes.distinct()}" },
        )
    }

    @Test
    fun activeExtensionDrawablesExistInPackagedResources() {
        val resourceRoots = listOf(
            File("../morphe-patches/patches/src/main/resources"),
            File("src/main/res"),
        )
        val definedDrawables = buildSet {
            for (root in resourceRoots) {
                root.walkTopDown()
                    .filter { it.isFile && it.parentFile?.name?.startsWith("drawable") == true }
                    .forEach { add(it.nameWithoutExtension) }
            }
        }
        assertTrue(definedDrawables.isNotEmpty(), "Expected Morphe drawable resources")

        val missing = linkedMapOf<String, MutableList<String>>()
        for (file in activeExtensionFiles()) {
            val className = file.nameWithoutExtension
            drawableRefRegex.findAll(file.readText()).forEach { match ->
                val key = match.groupValues[1]
                if (!key.endsWith("_") && key !in definedDrawables) {
                    missing.getOrPut(key) { mutableListOf() }.add(className)
                }
            }
        }

        assertTrue(
            missing.isEmpty(),
            "Missing Morphe drawable resources referenced by active extensions:\n" +
                missing.entries.joinToString("\n") { (k, classes) -> "  $k -> ${classes.distinct()}" },
        )
    }
}
