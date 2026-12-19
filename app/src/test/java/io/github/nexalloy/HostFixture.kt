package io.github.nexalloy

import java.io.File
import java.util.zip.ZipFile

/**
 * Resolves a host base APK for tests, in order: an explicit environment variable, the base APK
 * staged under the documented `<packageName>_<versionName>.apk` name (see AGENTS.md), or a
 * legacy `<App>_<version>.apks` bundle whose `base.apk` is extracted to a temporary file.
 *
 * Paths are relative to the `app` module, the working directory of the unit tests.
 */
internal object HostFixture {
    fun baseApk(
        env: String,
        packageName: String,
        versionName: String,
        legacyBundle: String,
        tempPrefix: String,
    ): File? {
        System.getenv(env)?.let { return File(it) }
        val staged = File("binaries/${packageName}_$versionName.apk")
        if (staged.isFile) return staged
        val bundle = File("binaries/$legacyBundle")
        if (!bundle.isFile) return null
        return File.createTempFile(tempPrefix, ".apk").apply {
            deleteOnExit()
            ZipFile(bundle).use { zip ->
                val entry = zip.getEntry("base.apk")
                    ?: error("base.apk not found in ${bundle.absolutePath}")
                zip.getInputStream(entry).use { input ->
                    outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }
}
