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
    if (name == "testDebugUnitTest") {
        // AppRegistryConsistencyTest also reads these files in the APK-free tier.
        inputs.files("build.gradle.kts", "src/main/AndroidManifest.xml",
            "src/main/resources/META-INF/xposed/scope.list",
            rootProject.fileTree("testing/fingerprint-baselines") { include("*/*.json") },
        ).withPropertyName("registryFiles").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    if (!skipApkTests && name == "testDebugUnitTest") {
        // Source locations and constant bindings can change without changing compiled classes.
        inputs.files(fileTree("src/main/java/io/github/nexalloy") { include("**/*.kt") })
            .withPropertyName("reflectionSources").withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.file(layout.buildDirectory.file("reports/reflection/audit.txt"))
        if (providers.gradleProperty("nexalloy.reflectionAuditApk").isPresent) {
            // Triage may point outside the normal fixture directory and needs a fresh per-run report.
            outputs.upToDateWhen { false }
            outputs.doNotCacheIf("Explicit reflection APK") { true }
        }
    }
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
    // Method shapes are measured here only, never by the ordinary suite. They can be turned
    // off with -Pnexalloy.methodShapes=false to measure the plain scan.
    systemProperty(
        "fingerprints.shapes",
        providers.gradleProperty("nexalloy.methodShapes").orNull ?: "true",
    )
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
