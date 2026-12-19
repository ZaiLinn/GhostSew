package io.github.nexalloy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs `tools/check_music_preferences.py` against the Debug generated resources so missing
 * preference titles, summaries and list arrays fail the regular unit test run, not only CI.
 *
 * `generateStringsDebug` runs before `testDebugUnitTest`, so the merged strings and arrays
 * the script reads already exist. CI keeps checking the Release variant separately.
 */
class MorphePreferenceDeclarationsTest {

    @ParameterizedTest
    @ValueSource(strings = ["youtube", "music"])
    fun preferenceDeclarationsMatchMergedResources(app: String) {
        val script = File("../tools/check_music_preferences.py").canonicalFile
        val process = ProcessBuilder("python3", script.path, "--app", app, "--variant", "Debug")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(2, TimeUnit.MINUTES)) { "check_music_preferences.py timed out" }
        assertEquals(0, process.exitValue(), "check_music_preferences.py --app $app failed:\n$output")
    }
}
