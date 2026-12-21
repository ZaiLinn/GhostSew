package io.github.nexalloy

import com.google.gson.GsonBuilder
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.name

object FingerprintTestReport {
    data class Result(
        val fingerprint: String,
        val status: String,
        val matches: List<String> = emptyList(),
        val duration_ms: Long? = null,
        val reason: String? = null,
        val error: String? = null,
    )

    data class Group(
        val package_name: String,
        val results: MutableList<Result> = mutableListOf(),
        var completed: Boolean = false,
        var error: String? = null,
    )

    data class Apk(
        val apk: String,
        val app: String,
        var version: String? = null,
        val groups: MutableList<Group> = mutableListOf(),
        var versionName: String? = null,
        /**
         * Method shapes keyed by full method descriptor. The map doubles as the per-APK
         * cache: a descriptor is measured at most once per scanned APK and no DexKit
         * object is retained once the entry has been written.
         */
        val methodShapes: MutableMap<String, MethodShape> = linkedMapOf(),
    ) {
        /** Returns the cached shape for [descriptor], measuring it once on a miss. */
        fun methodShape(descriptor: String, measure: () -> MethodShape): MethodShape =
            methodShapes.getOrPut(descriptor, measure)
    }

    private val apks = linkedMapOf<String, Apk>()
    private var startedAt = Instant.now().toString()

    internal val targets = mapOf(
        "com.google.android.youtube" to "youtube", "com.google.android.apps.youtube.music" to "music",
        "com.reddit.frontpage" to "reddit", "com.twitter.android" to "twitter",
        "tv.twitch.android.app" to "twitch", "com.instagram.android" to "instagram",
        "com.instagram.barcelona" to "threads", "com.facebook.katana" to "facebook",
        "com.tumblr" to "tumblr", "jp.pxv.android" to "pixiv",
        "com.google.android.gm" to "gmail", "com.google.android.apps.photos" to "googlephotos",
        "com.quora.android" to "quora", "com.medium.reader" to "medium",
        "org.wikipedia" to "wikipedia", "easy.sudoku.puzzle.solver.free" to "sudoku",
    )
    private val defaultApps = setOf("youtube", "music", "reddit", "twitter")
    val extended get() = !System.getProperty("fingerprints.apps").isNullOrBlank()

    /**
     * Method shapes are only measured by the baseline scan task, never by the ordinary
     * suite, so a normal test run pays nothing for them.
     */
    val collectMethodShapes get() = System.getProperty("fingerprints.shapes")?.toBoolean() == true

    fun appFor(path: Path): String? = targets[path.name.removeSuffix(".apk").substringBefore('_')]

    fun select(paths: List<Path>, requested: String): List<Path> {
        val apps = when {
            requested.isBlank() -> defaultApps
            requested == "all" -> targets.values.toSet()
            else -> requested.split(',').map { it.trim() }.toSet()
        }
        val selected = paths.filter { appFor(it) in apps }.sorted()
        if (requested.isNotBlank() && requested != "all") {
            val missing = apps - selected.mapNotNull(::appFor).toSet()
            require(missing.isEmpty()) { "Missing base APK or unsupported fingerprint target: $missing" }
        }
        require(selected.isNotEmpty()) { "No supported base APKs in binaries/" }
        return selected
    }

    fun start(paths: List<Path>) {
        startedAt = Instant.now().toString()
        apks.clear()
        paths.forEach { path ->
            appFor(path)?.let { app ->
                val key = path.toAbsolutePath().normalize().toString()
                apks[key] = Apk(key, app)
            }
        }
        write()
    }

    fun forApk(path: Path, version: AppVersion): Apk =
        apks.getValue(path.toAbsolutePath().normalize().toString()).apply {
            this.version = version.versionString
        }

    fun write() {
        val complete = apks.isNotEmpty() && apks.values.all { apk ->
            apk.version != null && apk.groups.isNotEmpty() && apk.groups.all { it.completed }
        }
        val report = linkedMapOf(
            "schema_version" to 1,
            "method_shape_version" to MethodShape.VERSION,
            "started_at" to startedAt,
            "written_at" to Instant.now().toString(),
            "complete" to complete,
            "apks" to apks.values.toList(),
        )
        val file = Path.of(System.getProperty(
            "fingerprints.report", "build/reports/fingerprints/results.json"
        )).toFile()
        file.parentFile?.mkdirs()
        file.resolveSibling(file.nameWithoutExtension + ".md").writeText(compatibilitySummary(apks.values))
        file.writer().use {
            GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(report, it)
        }
    }
}
