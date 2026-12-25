import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.variant.ScopedArtifacts
import com.android.build.api.variant.BuildConfigField
import com.google.protobuf.gradle.proto
import org.gradle.kotlin.dsl.support.uppercaseFirstChar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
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
        applicationId = "io.github.zailinn.ghostsew"
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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

        // A revision change triggers a query stamp comparison. Only host updates and
        // incompatible query engines require dropping every result for that host.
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
                digest.update(it.relativeTo(dir).invariantSeparatorsPath.toByteArray())
                digest.update(it.readBytes())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        // Hash the actual local DexKit fork, including its native libraries. Shared
        // query definitions below morphe/shared are tracked by the bytecode graph.
        val engineDigest = MessageDigest.getInstance("SHA-256")
        engineDigest.update(rootProject.file("libs/dexkit-android.aar").readBytes())
        engineDigest.update(rootProject.file("gradle/query-stamps/QueryStamps.java").readBytes())
        val fingerprintSharedDirs = listOf("io/github/nexalloy/morphe")
        val fingerprintSharedFiles = setOf(
            "io/github/nexalloy/Patch.kt",
            "io/github/nexalloy/PatchExecutor.kt",
            "io/github/nexalloy/SharedPrefCache.kt",
            "io/github/nexalloy/HookTargets.kt",
            "io/github/nexalloy/WarmHookTargets.kt",
        )
        sourceRoot.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach {
            val rel = it.relativeTo(sourceRoot).invariantSeparatorsPath
            if (appDirPaths.any { dir -> rel.startsWith("$dir/") }) return@forEach
            val affectsQueries = fingerprintSharedDirs.any { rel.startsWith("$it/") } ||
                rel in fingerprintSharedFiles
            if (affectsQueries) {
                if (rel in fingerprintSharedFiles || it.parentFile == sourceRoot.resolve("io/github/nexalloy/morphe")) {
                    engineDigest.update(rel.toByteArray())
                    engineDigest.update(it.readBytes())
                }
                stampDigest.update(rel.toByteArray())
                stampDigest.update(it.readBytes())
            }
        }
        val engineStamp = engineDigest.digest().joinToString("") { "%02x".format(it) }
        buildConfigField("String", "QUERY_ENGINE_STAMP", "\"$engineStamp\"")
        stampDigest.update(engineStamp.toByteArray())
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

dependencies {
    // DexKit fork with instruction operand introspection
    // https://github.com/NexAlloy/DexKit/commit/59d5d332a1ac1bc543d1588b9c9f0377ea3c6ea5
    implementation(":dexkit-android@aar")
    implementation("com.google.flatbuffers:flatbuffers-java:23.5.26") // dexkit dependency
    implementation(libs.annotation)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter.params)
    testImplementation(libs.jadx.core)
    testImplementation(libs.slf4j.simple)
    debugImplementation(kotlin("reflect"))
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    compileOnly(libs.xposed)
    compileOnly(libs.libxposed.api)
    // Fingerprint regression and hook unit tests reference Xposed APIs at compile and runtime.
    testImplementation(libs.xposed)
    testImplementation(libs.libxposed.api)
    implementation(libs.libxposed.service)
    compileOnly(project(":stub"))
    implementation(libs.androidx.javascriptengine)
    implementation(libs.protobuf.javalite)
    implementation(libs.collections4)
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

apply(from = rootProject.file("gradle/apk-archive.gradle.kts"))
apply(from = rootProject.file("gradle/morphe-resources.gradle"))
apply(from = rootProject.file("gradle/fingerprint-baselines.gradle.kts"))

@Suppress("UNCHECKED_CAST")
val registerApkArchive = extra["registerApkArchive"] as (String, String, String, Provider<Directory>) -> Unit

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
        registerApkArchive(
            variant.name.uppercaseFirstChar(),
            variant.buildType ?: variant.name,
            android.defaultConfig.versionName ?: "0",
            variant.artifacts.get(SingleArtifact.APK),
        )
    }
}

// Analyze compiled project classes before D8. The generator and ASM never enter the APK.
val queryStampTools by configurations.creating { isCanBeConsumed = false }
dependencies { add(queryStampTools.name, "org.ow2.asm:asm-tree:9.9.1") }

val compileQueryStamps = tasks.register<JavaCompile>("compileQueryStamps") {
    source(rootProject.file("gradle/query-stamps"))
    classpath = queryStampTools
    destinationDirectory.set(layout.buildDirectory.dir("query-stamp-tools"))
    options.release.set(17)
}

val queryStampJar = tasks.register<Jar>("queryStampJar") {
    from(compileQueryStamps)
    archiveFileName.set("query-stamps.jar")
}
dependencies {
    testImplementation(files(queryStampJar))
    testImplementation(files(queryStampTools))
}

abstract class GenerateQueryStamps : JavaExec() {
    @get:Classpath abstract val jars: ListProperty<RegularFile>
    @get:Classpath abstract val directories: ListProperty<Directory>
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction
    override fun exec() {
        setArgs(listOf(assets.get().asFile.absolutePath) +
            directories.get().map { it.asFile.absolutePath } + jars.get().map { it.asFile.absolutePath })
        super.exec()
    }
}

androidComponents.onVariants { variant ->
    val generate = tasks.register<GenerateQueryStamps>("generate${variant.name.uppercaseFirstChar()}QueryStamps") {
        mainClass.set("io.github.nexalloy.build.QueryStamps")
        classpath(compileQueryStamps, queryStampTools)
        maxHeapSize = "384m"
    }
    variant.artifacts.forScope(ScopedArtifacts.Scope.PROJECT).use(generate)
        .toGet(ScopedArtifact.CLASSES, GenerateQueryStamps::jars, GenerateQueryStamps::directories)
    variant.sources.assets?.addGeneratedSourceDirectory(generate, GenerateQueryStamps::assets)
}
