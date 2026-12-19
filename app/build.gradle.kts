import com.android.build.api.variant.BuildConfigField
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import com.google.protobuf.gradle.proto
import groovy.json.JsonGenerator
import groovy.xml.MarkupBuilder
import groovy.xml.XmlSlurper
import groovy.xml.slurpersupport.NodeChild
import org.gradle.kotlin.dsl.support.uppercaseFirstChar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.protobuf)
}

val gitCommitHashProvider = providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
    isIgnoreExitValue = true
    workingDir = rootProject.rootDir
}.standardOutput.asText.map { it.trim().ifEmpty { "snapshot" } }

val gitCommitDateProvider = providers.exec {
    commandLine("git", "log", "-1", "--format=%ct")
    isIgnoreExitValue = true
    workingDir = rootProject.rootDir
}.standardOutput.asText.map { it.trim().ifEmpty { "0" } }

android {
    namespace = "io.github.nexalloy"

    defaultConfig {
        applicationId = "io.github.zailinn.nexalloy"
        targetSdk = 37
        // Build number that shipped 2.1.0. versionName's minor component counts builds
        // since then, so this one constant drives both the name and the counter seed.
        val versionNameBaseline = 170
        // Unbounded build counter, persisted in the gitignored build-number.properties.
        // Every APK-producing run (assemble*/package*/build) bumps it by one, so
        // versionCode increases on this machine. The counter is not version-controlled,
        // so a fresh clone or `git clean -xdf` starts over from the baseline.
        val bumpFile = rootProject.file("build-number.properties")
        val lastBuildNumber =
            if (bumpFile.exists()) {
                Properties().apply { bumpFile.inputStream().use { load(it) } }["BUILD_NUMBER"].toString().toInt()
            } else {
                // Restarting silently at the baseline would emit a versionCode below
                // whatever is already installed, which Android rejects as a downgrade
                // with INSTALL_FAILED_VERSION_DOWNGRADE. Say so instead of shipping an
                // APK that cannot be installed over the current one.
                project.logger.warn(
                    "build-number.properties is missing; seeding the build counter from " +
                        "the $versionNameBaseline baseline. versionCode will restart at " +
                        "$versionNameBaseline and may be rejected as a downgrade if a " +
                        "newer build is already installed."
                )
                versionNameBaseline - 1
            }
        val buildsApk = gradle.startParameter.taskNames.any {
            it.contains("assemble") || it.contains("package") || it.endsWith(":build") || it == "build"
        }
        val buildNumber = lastBuildNumber + if (buildsApk) 1 else 0
        versionCode = buildNumber
        versionName = "2.1.${buildNumber - versionNameBaseline}"
        if (buildsApk) {
            bumpFile.writeText("BUILD_NUMBER=$buildNumber\n")
        }
        val patchVersion = Properties().apply {
            rootProject.file("morphe-patches/gradle.properties").inputStream().use { load(it) }
        }["version"]
        buildConfigField("String", "PATCH_VERSION", "\"$patchVersion\"")

        // Per-app patch code stamps: SHA-256 over each host app's patch sources plus
        // the shared patch/fingerprint infrastructure. The runtime fingerprint cache
        // reuses a host app's results across module updates unless that app's stamp
        // (or the shared stamp) changed, so only code-touched apps re-index.
        // A host app's patch sources may span several source directories (e.g. Instagram
        // keeps its shared Meta patches and its app-specific patches apart), so each
        // package maps to a list of directories stamped together.
        val appPatchSourceDirs = mapOf(
            "com.google.android.youtube" to listOf("io/github/nexalloy/morphe/youtube"),
            "com.google.android.apps.youtube.music" to listOf("io/github/nexalloy/morphe/music"),
            "com.reddit.frontpage" to listOf("io/github/nexalloy/morphe/reddit"),
            "com.google.android.apps.photos" to listOf("io/github/nexalloy/revanced/googlephotos"),
            "com.google.android.gm" to listOf("io/github/nexalloy/revanced/gmail"),
            "com.instagram.android" to listOf(
                "io/github/nexalloy/revanced/meta",
                "io/github/nexalloy/revanced/instagram",
            ),
            "com.instagram.barcelona" to listOf(
                "io/github/nexalloy/revanced/meta",
                "io/github/nexalloy/revanced/threads",
            ),
            "com.tumblr" to listOf("io/github/nexalloy/revanced/tumblr"),
            "tv.twitch.android.app" to listOf("io/github/nexalloy/revanced/twitch"),
            "com.pinterest" to listOf("io/github/nexalloy/revanced/pinterest"),
            "com.twitter.android" to listOf("io/github/nexalloy/revanced/twitter"),
            "com.facebook.katana" to listOf("io/github/nexalloy/revanced/facebook"),
            "com.linkedin.android" to listOf("io/github/nexalloy/revanced/linkedin"),
            "jp.pxv.android" to listOf("io/github/nexalloy/revanced/pixiv"),
            "ca.vsong.scpreader" to listOf("io/github/nexalloy/revanced/scpreader"),
            "com.imdb.mobile" to listOf("io/github/nexalloy/revanced/imdb"),
            "org.wikipedia" to listOf("io/github/nexalloy/revanced/wikipedia"),
            "com.quora.android" to listOf("io/github/nexalloy/revanced/quora"),
            "easy.sudoku.puzzle.solver.free" to listOf("io/github/nexalloy/revanced/sudoku"),
            "com.medium.reader" to listOf("io/github/nexalloy/revanced/medium"),
        )
        val sourceRoot = file("src/main/java")
        val appDirPaths = appPatchSourceDirs.values.flatten().toSet()
        val stampDigest = MessageDigest.getInstance("SHA-256")
        fun stampDir(dir: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach {
                digest.update(it.path.toByteArray())
                digest.update(it.readBytes())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        // Shared patch/fingerprint infrastructure: only code that can change a DexKit query
        // result. Hooking utilities, the settings UI and the patch orchestration cannot, so
        // touching them must not force every host app to re-index. The DexKit version is folded
        // in because a query engine change invalidates everything.
        //
        // Keep this list narrow but correct: anything that can alter how a fingerprint resolves
        // belongs here, or a module update will reuse stale results.
        val dexkitVersion = Regex("""(?m)^dexkit = "([^"]+)"""")
            .find(rootProject.file("gradle/libs.versions.toml").readText())?.groupValues?.get(1) ?: ""
        stampDigest.update(dexkitVersion.toByteArray())
        val fingerprintSharedDirs = listOf("io/github/nexalloy/morphe")
        val fingerprintSharedFiles = setOf(
            "io/github/nexalloy/PatchExecutor.kt",
            "io/github/nexalloy/SharedPrefCache.kt",
            "io/github/nexalloy/HookTargets.kt",
        )
        sourceRoot.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach {
            val rel = it.relativeTo(sourceRoot).invariantSeparatorsPath
            if (appDirPaths.any { dir -> rel.startsWith("$dir/") }) return@forEach
            val affectsQueries = fingerprintSharedDirs.any { rel.startsWith("$it/") } ||
                rel in fingerprintSharedFiles
            if (affectsQueries) {
                stampDigest.update(it.path.toByteArray())
                stampDigest.update(it.readBytes())
            }
        }
        val sharedStamp = stampDigest.digest().joinToString("") { "%02x".format(it) }
        val appStamps = appPatchSourceDirs.entries
            .joinToString(";") { (pkg, dirs) ->
                "$pkg:" + dirs.joinToString(",") { dir -> stampDir(file("src/main/java/$dir")) }
            }
        buildConfigField("String", "PATCH_SHARED_CODE_STAMP", "\"$sharedStamp\"")
        buildConfigField("String", "PATCH_APP_CODE_STAMPS", "\"$appStamps\"")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }
    androidResources {
        additionalParameters += arrayOf("--allow-reserved-package-id", "--package-id", "0x4b")
        localeFilters += listOf("en")
    }
    packaging.resources {
        excludes.addAll(
            arrayOf(
                "META-INF/**", "**.bin"
            )
        )
    }
    val ksFile = rootProject.file("signing.properties")
    signingConfigs {
        if (ksFile.exists()) {
            create("release") {
                val properties = Properties().apply {
                    ksFile.inputStream().use { load(it) }
                }

                storePassword = properties["KEYSTORE_PASSWORD"] as String
                keyAlias = properties["KEYSTORE_ALIAS"] as String
                keyPassword = properties["KEYSTORE_ALIAS_PASSWORD"] as String
                storeFile = file(properties["KEYSTORE_FILE"] as String)
            }
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (ksFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
//            excludes += "**"
        }
    }

    lint {
        checkReleaseBuilds = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        // Extension logging uses android.util.Log, which is not mocked on the JVM.
        unitTests.isReturnDefaultValues = true
    }
    sourceSets {
        named("main") {
            val srcDirs = arrayOf(
                "../morphe-patches/extensions/shared/library/src/main/java",
                "../morphe-patches/extensions/shared-youtube/library/src/main/java",
                "../morphe-patches/extensions/youtube/src/main/java",
                "../morphe-patches/extensions/music/src/main/java",
                "../morphe-patches/extensions/reddit/src/main/java",
                "../morphe-patches-library/extension-library/src/main/java"
            )
            java.directories += srcDirs
            kotlin.directories += srcDirs

            proto {
                srcDirs(
                    "../morphe-patches/extensions/youtube/src/main/proto",
                    "../morphe-patches/extensions/shared-youtube/library/src/main/proto",
                )
            }
        }
    }
}

// The protobuf/innertube/javascriptengine dependencies are available in the
// module build, so no Morphe extension sources need to be excluded anymore.
kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xno-param-assertions",
            "-Xno-receiver-assertions",
            "-Xno-call-assertions"
        )
        jvmTarget = JvmTarget.JVM_17
    }
}
// Tests that open a host APK from app/binaries/. Those archives are gitignored, so a
// checkout without them cannot run this tier. The markers are the two shared APK entry
// points plus the raw `binaries` path literal that tests opening an APK directly with
// DexKitBridge/File use instead of going through the harness.
val apkTestMarkers = listOf("FilePathArgumentsProvider", "ApkContext", "binaries")

// Derived from the sources at configuration time so a new fingerprint test joins the
// APK-dependent tier without a build-file edit. Files without @Test are support code that
// happens to share the package (ApkContext, FilePathArgumentsProvider) and are not run.
val apkDependentTestClasses = file("src/test/java").walkTopDown()
    .filter { it.isFile && it.extension == "kt" }
    .mapNotNull { source ->
        val text = source.readText()
        if (!text.contains("@Test") || apkTestMarkers.none { text.contains(it) }) return@mapNotNull null
        val pkg = Regex("""(?m)^package\s+(\S+)""").find(text)?.groupValues?.get(1)
            ?: return@mapNotNull null
        "$pkg.${source.nameWithoutExtension}"
    }
    .sorted()
    .toList()

// Opt-in APK-free tier: -Pnexalloy.skipApkTests=true. When the property is absent the
// full suite runs exactly as before.
val skipApkTests = providers.gradleProperty("nexalloy.skipApkTests")
    .map { it.toBoolean() }
    .getOrElse(false)

tasks.withType<Test> {
    useJUnitPlatform()
    val nativeLibraries = layout.projectDirectory.dir(
        if (System.getProperty("os.name") == "Linux" &&
            System.getProperty("os.arch") in listOf("aarch64", "arm64")
        ) "src/test/jniLibs/linux-arm64" else "src/test/jniLibs"
    )
    systemProperty("java.library.path", nativeLibraries.asFile.absolutePath)
    inputs.files(fileTree(nativeLibraries)).withPropertyName("dexkitNativeLibraries")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    val fingerprintReport = layout.buildDirectory.file("reports/fingerprints/$name.json")
    systemProperty("fingerprints.report", fingerprintReport.get().asFile.absolutePath)
    systemProperty("fingerprints.apps", providers.gradleProperty("nexalloy.fingerprintApps").orNull.orEmpty())
    systemProperty("reflection.audit.apps", providers.gradleProperty("nexalloy.reflectionAuditApps").orNull.orEmpty())
    systemProperty("reflection.audit.apk", providers.gradleProperty("nexalloy.reflectionAuditApk").orNull.orEmpty())
    if (skipApkTests) {
        if (apkDependentTestClasses.isEmpty()) {
            project.logger.warn(
                "nexalloy.skipApkTests is set but no APK-dependent test classes were " +
                    "found under src/test/java; nothing will be excluded."
            )
        } else {
            project.logger.lifecycle(
                "nexalloy.skipApkTests: excluding ${apkDependentTestClasses.size} " +
                    "APK-dependent test classes."
            )
        }
        // Filtering at the Gradle level, not inside the provider: JUnit 5 treats an empty
        // argument stream for a @ParameterizedTest as a configuration error, so a provider
        // that returned nothing would still fail the container.
        filter {
            apkDependentTestClasses.forEach { excludeTestsMatching(it) }
        }
    } else {
        // The APK-free tier must not hash 2.7 GB of archives, nor declare a report only
        // the fingerprint tests write: an output that never appears can never satisfy the
        // up-to-date check. The full tier keeps both inputs.
        inputs.files(fileTree("binaries")).withPropertyName("fingerprintApks")
            .withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.file(fingerprintReport)
        outputs.file(layout.buildDirectory.file("reports/fingerprints/$name.md"))
    }
}

// Reuse the debug test runtime but keep the extended scan separate from the normal
// suite. A failed scan must never execute the task that writes reviewed snapshots.
val baselineScan = tasks.register<Test>("scanFingerprintBaselines") {
    val debugTests = providers.provider { tasks.getByName("testDebugUnitTest") as Test }
    testClassesDirs = files(debugTests.map { it.testClassesDirs })
    classpath = files(debugTests.map { it.classpath })
    filter.includeTestsMatching("io.github.nexalloy.FingerprintsKtTest")
    val selection = providers.gradleProperty("nexalloy.fingerprintApps").orNull.orEmpty().ifBlank { "all" }
    systemProperty("fingerprints.apps", selection)
    inputs.property("fingerprintSelection", selection)
    val disabled = skipApkTests
    doFirst { require(!disabled) { "Fingerprint baselines require host APKs" } }
    // Reports refer to local APK paths. Never reuse a report from a different checkout.
    outputs.doNotCacheIf("Local host APK paths") { true }
    outputs.upToDateWhen { false }
}

for (action in listOf("check", "update")) {
    tasks.register<Exec>("${action}FingerprintBaselines") {
        group = "verification"
        description = if (action == "check") "Compare host fingerprint targets with reviewed snapshots"
            else "Record current host fingerprint targets after a successful scan"
        dependsOn(baselineScan)
        workingDir(rootDir)
        commandLine(
            "python3", "tools/fingerprint_baselines.py", action,
            layout.buildDirectory.file("reports/fingerprints/scanFingerprintBaselines.json").get().asFile,
        )
    }
}

dependencies {
//    implementation(libs.dexkit)

    // DexKit fork with instruction operand introspection
    // https://github.com/NexAlloy/DexKit/commit/59d5d332a1ac1bc543d1588b9c9f0377ea3c6ea5
    implementation(":dexkit-android@aar")
    implementation("com.google.flatbuffers:flatbuffers-java:23.5.26") // dexkit dependency
    implementation(libs.annotation)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.fuel)
    implementation(platform(libs.okhttp.bom))
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.jadx.core)
    testImplementation(libs.slf4j.simple)
    debugImplementation(kotlin("reflect"))
    compileOnly(libs.xposed)
    compileOnly(libs.libxposed.api)
    // Fingerprint regression and hook unit tests reference Xposed APIs at compile and runtime.
    testImplementation(libs.xposed)
    testImplementation(libs.libxposed.api)
    implementation(libs.libxposed.service)
//    implementation(project(":extensions"))
    compileOnly(project(":stub"))
    implementation(libs.androidx.javascriptengine)
    implementation(libs.protobuf.javalite)
    implementation(libs.collections4)
    implementation(libs.lang3)
    implementation(libs.hiddenapibypass)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

abstract class GenerateStringsTask @Inject constructor(
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val assetsDirectory: DirectoryProperty

    private fun writeNode(builder: MarkupBuilder, node: Any?) {
        if (node !is NodeChild) return
        val attributes = node.attributes()
        builder.withGroovyBuilder {
            if (node.children().any()) {
                node.name()(attributes) {
                    node.children().forEach {
                        writeNode(builder, it)
                    }
                }
            } else {
                node.name()(attributes, node.text())
            }
        }
    }

    private fun readResources(inputFiles: List<File>): List<NodeChild> = buildList {
        val keys = mutableSetOf<String>()
        for (inputFile in inputFiles) {
            if (!inputFile.exists()) continue
            XmlSlurper().parse(inputFile).children().forEach {
                if (it !is NodeChild) return@forEach
                val key = it.attributes()["name"] as? String ?: return@forEach
                if (keys.add(key)) add(it)
            }
        }
    }

    private fun writeResources(resources: List<NodeChild>, output: File, translationsFile: String? = null) {
        output.parentFile.mkdirs()
        output.writer().use { writer ->
            val builder = MarkupBuilder(writer)
            builder.doubleQuotes = true
            builder.withGroovyBuilder {
                "resources" {
                    resources.forEach { writeNode(builder, it) }
                    if (translationsFile != null) {
                        "string"(mapOf("name" to "morphe_translations_file"), translationsFile)
                    }
                }
            }
        }
    }

    // Same Android string decoding as upstream TranslationsJson.resolve.
    private fun resolveString(text: String): String {
        val result = StringBuilder()
        var quoted = false
        var pendingSpace = false
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (!quoted && (char == ' ' || char == '\n' || char == '\t' || char == '\r')) {
                pendingSpace = result.isNotEmpty()
                continue
            }
            if (pendingSpace) {
                result.append(' ')
                pendingSpace = false
            }
            when (char) {
                '"' -> quoted = !quoted
                '\\' -> if (index < text.length) {
                    when (val escaped = text[index++]) {
                        'n' -> result.append('\n')
                        't' -> result.append('\t')
                        'u' -> {
                            result.append(text.substring(index, index + 4).toInt(16).toChar())
                            index += 4
                        }
                        else -> result.append(escaped)
                    }
                }
                else -> result.append(char)
            }
        }
        return result.toString()
    }

    // Subdirectories within each variant that contain resource files.
    private val subDirs = listOf("shared", "shared-youtube", "youtube", "music", "reddit", "sponsorblock")

    // YouTube reads the injected settings labels directly from native preference XML.
    private val nativeSettingsLabels = setOf("morphe_settings_title", "morphe_settings_submenu_title")

    @TaskAction
    fun action() {
        val inputDir = inputDirectory.get().asFile
        val outputDir = outputDirectory.get().asFile
        val assetsDir = assetsDirectory.get().asFile
        val defaultNames = readResources(subDirs.map { File(inputDir, "values/$it/strings.xml") })
            .mapTo(hashSetOf()) { it.attributes()["name"] as String }

        outputDir.deleteRecursively()
        assetsDir.deleteRecursively()
        assetsDir.mkdirs()

        runCatching {
            // Keep only the default English resources (`values`) to minimize APK size.
            inputDir.listFiles()?.filter { it.isDirectory && it.name == "values" }?.forEach { variant ->
                val genResDir = File(outputDir, variant.name).apply { mkdirs() }

                val stringFiles = subDirs.map { File(variant, "$it/strings.xml") }
                val locale = variant.name.removePrefix("values-")
                if (variant.name == "values") {
                    writeResources(readResources(stringFiles), File(genResDir, "strings.xml"), "")
                } else {
                    val strings = readResources(stringFiles)
                    val translations = strings
                        .filter { it.attributes()["name"] in defaultNames }
                        .associate { it.attributes()["name"] as String to resolveString(it.text()) }
                    File(assetsDir, "morphe/strings/$locale.json").apply {
                        parentFile.mkdirs()
                        writeText(JsonGenerator.Options().disableUnicodeEscaping().build().toJson(translations))
                    }
                    writeResources(
                        strings.filter { it.attributes()["name"] in nativeSettingsLabels },
                        File(genResDir, "strings.xml"), locale
                    )
                }

                // Merge arrays.xml from all subdirectories
                val arrayFiles = subDirs.map { File(variant, "$it/arrays.xml") }
                if (arrayFiles.any { it.exists() }) {
                    // YouTube and Music share these names but offer different clients.
                    // Keep Music's choices under separate names in the combined module.
                    val musicSpoofArrays = readResources(listOf(File(variant, "music/arrays.xml")))
                        .filter { it.attributes()["name"] in setOf(
                            "morphe_spoof_video_streams_client_type_entries",
                            "morphe_spoof_video_streams_client_type_entry_values"
                        ) }.onEach {
                            it.attributes()["name"] = "${it.attributes()["name"]}_music"
                        }
                    writeResources(readResources(arrayFiles) + musicSpoofArrays, File(genResDir, "arrays.xml"))
                }
            }
        }.onFailure {
            System.err.println(it)
            throw it
        }
    }
}

abstract class CopyResourcesTask @Inject constructor() : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun action() {
        val baseDir = inputDirectory.get().asFile
        val outputDir = outputDirectory.get().asFile
        outputDir.deleteRecursively()

        val resourcePaths = mapOf(
            "change-header/drawable" to null,
            "channelsearch/drawable" to null,
            "qualitybutton/drawable" to null,
            "settings/drawable" to null,
            "settings/menu" to null,
            "spoof/raw" to null,
            "settings/layout" to listOf("morphe_settings_with_toolbar.xml"),
            "sponsorblock/drawable" to null,
            "sponsorblock/layout" to listOf("morphe_sb_skip_sponsor_button.xml"),
            "swipecontrols/drawable" to null,
            "copyvideolinkbutton/drawable" to null,
            "romanisationbutton/drawable" to null,
            "lyricscurrentbutton/drawable" to null,
            "lyricsbrand/drawable" to null,
            "lyricsfullscreenbutton/drawable" to null,
            "downloads/drawable" to null,
            "dearrowbutton/drawable" to null,
            "reloadbutton/drawable" to null,
            "speedbutton/drawable" to null,
            "navigationbar/drawable" to null,
            "speed/drawable" to null,
        )

        for ((resourcePath, excludes) in resourcePaths) {
            val dir = resourcePath.substringAfter('/')
            val sourceDir = File(baseDir, resourcePath)
            val targetDir = File(outputDir, dir)
            sourceDir.listFiles()?.forEach { file ->
                if (excludes == null || !excludes.contains(file.name)) {
                    // The upstream patcher writes resource names the Android build tools reject
                    // (aapt2 allows only [a-z0-9_]). Store raw resources with sanitized names;
                    // the extension looks them up with the same sanitization (ScriptUtils).
                    val targetName = if (dir == "raw") {
                        file.name.substringBeforeLast('.').replace(Regex("[^a-z0-9_]"), "_")
                    } else {
                        file.name
                    }
                    file.copyTo(File(targetDir, targetName), overwrite = true)
                }
            }
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.resources.excludes.add("kotlin/**")
    }

    onVariants { variant ->
        variant.buildConfigFields?.put(
            "COMMIT_HASH",
            gitCommitHashProvider.map { BuildConfigField("String", "\"$it\"", null) }
        )
        variant.buildConfigFields?.put(
            "COMMIT_DATE",
            gitCommitDateProvider.map { BuildConfigField("long", "${it}L", null) }
        )

        val variantName = variant.name.uppercaseFirstChar()
        val strTask = project.tasks.register<GenerateStringsTask>("generateStrings$variantName") {
            inputDirectory.set(project.file("../morphe-patches/patches/src/main/resources/addresources"))
        }
        variant.sources.res?.addGeneratedSourceDirectory(
            strTask, GenerateStringsTask::outputDirectory
        )
        variant.sources.assets?.addGeneratedSourceDirectory(
            strTask, GenerateStringsTask::assetsDirectory
        )

        val resTask = project.tasks.register<CopyResourcesTask>("copyResources$variantName") {
            inputDirectory.set(project.file("../morphe-patches/patches/src/main/resources"))
        }
        variant.sources.res?.addGeneratedSourceDirectory(
            resTask, CopyResourcesTask::outputDirectory
        )

        val buildTypeName = variant.buildType ?: variant.name
        val apkDir = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.APK)
        val versionName = android.defaultConfig.versionName ?: "0"
        val apkFileName = if (buildTypeName == "release") {
            "NexAlloy-v$versionName.apk"
        } else {
            "NexAlloy-v$versionName-$buildTypeName.apk"
        }
        val archiveTask = project.tasks.register<Copy>("archiveApk$variantName") {
            from(apkDir) {
                include("*.apk")
                rename { apkFileName }
            }
            into(rootProject.layout.projectDirectory.dir("dist"))
            doLast {
                // One retention limit across variants. Only prune our own top-level archives.
                val archiveName = Regex("""NexAlloy-v\d+\.\d+\.\d+(?:-debug)?\.apk""")
                val files = checkNotNull(destinationDir.listFiles()) { "Cannot list $destinationDir" }
                files.filter {
                    archiveName.matches(it.name) && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
                }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name == apkFileName }.thenBy { it.name })
                    .dropLast(5)
                    .forEach { old ->
                        Files.delete(old.toPath())
                        logger.lifecycle("Removed old APK: ${old.name}")
                    }
            }
        }
        project.tasks.matching { it.name == "assemble$variantName" }.configureEach {
            finalizedBy(archiveTask)
        }
    }
}
