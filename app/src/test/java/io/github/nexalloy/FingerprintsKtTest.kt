package io.github.nexalloy

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.revanced.twitch.inspectTwitchBundle
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.params.AfterParameterizedClassInvocation
import org.junit.jupiter.params.ParameterizedClass
import org.junit.jupiter.params.provider.ArgumentsSource
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarFile
import kotlin.io.path.Path
import kotlin.io.path.invariantSeparatorsPathString

@ParameterizedClass
@ArgumentsSource(FilePathArgumentsProvider::class)
class FingerprintsKtTest(val apkPath: Path) {
    val context = contexts.computeIfAbsent(apkPath) { ApkContext(it.toString()) }
    val dexkit: DexKitBridge = context.dexkit
    val appVersion: AppVersion = context.appVersion

    // region Test runner

    private val errors = mutableListOf<Throwable>()
    private lateinit var resultGroup: FingerprintTestReport.Group
    private lateinit var apkReport: FingerprintTestReport.Apk

    companion object {
        private val contexts = ConcurrentHashMap<Path, ApkContext>()

        @AfterParameterizedClassInvocation
        @JvmStatic
        fun closeApkContext(apkPath: Path) {
            contexts.remove(apkPath)?.close()
        }

        @AfterAll
        @JvmStatic
        fun writeJsonReport() = FingerprintTestReport.write()
    }

    private fun validateMatch(value: Any?, allowAbstract: Boolean) {
        when (value) {
            is MethodData -> check(allowAbstract || !Modifier.isAbstract(value.modifiers)) {
                "Matched abstract method: ${value.descriptor}"
            }
            is List<*> -> {
                assertTrue(value.isNotEmpty())
                value.forEach { validateMatch(it, allowAbstract) }
            }
        }
    }

    private fun Any?.toMatchDescriptor(): String = when (this) {
        is ClassData -> descriptor
        is FieldData -> descriptor
        is MethodData -> descriptor
        else -> toString()
    }

    /**
     * Measure the matched methods while the bridge is open. Failures are swallowed on
     * purpose: a shape problem must never turn a matching fingerprint into a failure,
     * and it must never hide one either.
     */
    private fun collectShapes(value: Any?) {
        val methods = when (value) {
            is MethodData -> listOf(value)
            is List<*> -> value.filterIsInstance<MethodData>()
            else -> emptyList()
        }
        for (method in methods) {
            try {
                apkReport.methodShape(method.descriptor) { MethodShapeCollector.extract(method) }
            } catch (_: Throwable) {
                // Recorded as unavailable by MethodShapeCollector; nothing to do here.
            }
        }
    }

    /**
     * Run a named fingerprint test, printing result and timing.
     */
    private fun runTest(name: String, annotations: Array<Annotation>, block: DexKitBridge.() -> Any?) {
        print("$name: ")
        val started = System.nanoTime()
        try {
            val value = block(dexkit)
            if (value is List<*> && value.isEmpty() && annotations.any { it is OptionalFingerprint }) {
                resultGroup.results.add(FingerprintTestReport.Result(name, "skipped", reason = "optional_empty"))
                return
            }
            validateMatch(value, annotations.any { it is AllowAbstract })
            val matches = when (value) {
                is List<*> -> value.map { it.toMatchDescriptor() }
                null -> emptyList()
                else -> listOf(value.toMatchDescriptor())
            }
            if (FingerprintTestReport.collectMethodShapes) collectShapes(value)
            print(if (value is List<*>) value.joinToString(", ") else "$value")
            val time = (System.nanoTime() - started) / 1_000_000
            if (time > 20) print(", slow match: ${time}ms")
            println()
            resultGroup.results.add(FingerprintTestReport.Result(
                name, if (value == null) "unvalidated" else "matched", matches, time
            ))
        } catch (e: Throwable) {
            println()
            errors.add(e)
            System.err.println(e.stackTraceToString())
            resultGroup.results.add(FingerprintTestReport.Result(
                name, "failed", duration_ms = (System.nanoTime() - started) / 1_000_000,
                error = e.stackTraceToString()
            ))
        }
    }

    /**
     * Check @SkipTest / @RequireAppVersion / @TargetApp annotations.
     * Returns true if the test should be skipped.
     */
    private fun shouldSkip(
        name: String,
        annotations: Array<Annotation>,
        app: String,
    ): Boolean {
        fun skip(reason: String): Boolean {
            resultGroup.results.add(FingerprintTestReport.Result(name, "skipped", reason = reason))
            return true
        }

        if (annotations.any { it is SkipTest }) return skip("skip_test")

        annotations.filterIsInstance<TargetApp>().firstOrNull()?.let {
            if (it.app != app) return skip("target_app")
        }

        annotations.filterIsInstance<RequireAppVersion>().firstOrNull()?.let { anno ->
            try {
                match(appVersion, anno.minVersion, anno.maxVersion)
            } catch (e: VersionConstraintFailedException) {
                print("$name: ")
                System.out.flush()
                System.err.println("Skipping: ${e.message}")
                return skip("version")
            }
        }

        return false
    }

    // endregion

    // region Fingerprint discovery

    // Only evaluate statically typed DexKit lambdas, including private properties beside hooks.
    private fun testInlineQueries(app: String, pkg: String, loader: ClassLoader) {
        for (name in findClassNamesInPackage(pkg, loader).sorted()) {
            if (!name.endsWith("Kt") || name.endsWith(".FingerprintsKt")) continue
            val owner = loader.loadClass(name)
            for (field in owner.declaredFields.sortedBy { it.name }) {
                if (!Modifier.isStatic(field.modifiers) || field.type != Function1::class.java) continue
                val type = field.genericType as? ParameterizedType ?: continue
                if (type.actualTypeArguments.first() != DexKitBridge::class.java) continue
                val key = "${owner.simpleName}.${field.name}"
                val getter = owner.declaredMethods.firstOrNull {
                    it.name == "get" + field.name.replaceFirstChar(Char::uppercaseChar) && it.parameterCount == 0
                }
                val annotations = field.annotations + (getter?.annotations ?: emptyArray())
                if (shouldSkip(key, annotations, app)) continue
                runTest(key, annotations) {
                    field.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    (field.get(null) as FindFunc).invoke(this)
                }
            }
        }
    }

    /**
     * Test all fingerprints for a given package:
     * - val properties returning [FindFunc] on the FingerprintsKt class (if it exists)
     * - object : Fingerprint(...) declarations in the same package
     */
    fun testFingerprints(app: String, group: FingerprintTestReport.Group) {
        resultGroup = group
        errors.clear()
        try {
            context.setupCurrentThread()

            val classLoader = Thread.currentThread().contextClassLoader!!

            // Test val properties on FingerprintsKt (may not exist if all fingerprints are objects).
            val fingerprintsKtClass = try {
                classLoader.loadClass("${group.package_name}.FingerprintsKt")
            } catch (_: ClassNotFoundException) {
                null
            }
            if (fingerprintsKtClass != null) {
                testValProperties(app, fingerprintsKtClass)
            }

            if (FingerprintTestReport.extended &&
                (".revanced." in group.package_name || ".morphe.youtube." in group.package_name)
            ) {
                testInlineQueries(app, group.package_name, classLoader)
            }

            // Test object : Fingerprint(...) declarations.
            testFingerprintObjects(app, group.package_name, classLoader)
            if (FingerprintTestReport.extended && ".revanced." in group.package_name) {
                check(group.results.isNotEmpty()) { "No application queries found in ${group.package_name}" }
            }
        } catch (e: Throwable) {
            group.error = e.stackTraceToString()
            throw e
        } finally {
            ApkContext.jadxResourceReader.remove()
            group.completed = true
        }
        if (errors.isNotEmpty()) throw AssertionError()
    }

    /**
     * Test top-level val properties whose getter returns [FindFunc].
     */
    private fun testValProperties(app: String, clazz: Class<*>) {
        clazz.methods.asSequence()
            .filter { it.isStatic && Function1::class.java.isAssignableFrom(it.returnType) }
            .sortedBy { it.name }
            .forEach { method ->
                val name = method.name.drop(3) // drop "get" prefix
                if (shouldSkip(name, method.annotations, app)) return@forEach

                runTest(name, method.annotations) {
                    @Suppress("UNCHECKED_CAST")
                    val func = method(null) as FindFunc
                    func()
                }
            }
    }

    /**
     * Test `object : Fingerprint(...)` declarations in [packageName].
     */
    private fun testFingerprintObjects(app: String, packageName: String, classLoader: ClassLoader) {
        for (className in findClassNamesInPackage(packageName, classLoader).sorted()) {
            // Java adapters cannot be Kotlin object declarations. Their host-only base
            // classes (such as Instagram AudioSourceSink) are absent from the test JVM.
            if (Files.isRegularFile(Path("src/main/java", className.replace('.', '/') + ".java"))) continue
            val cls = try {
                classLoader.loadClass(className)
            } catch (e: NoClassDefFoundError) {
                // Some non-query classes implement host-only interfaces absent from the test JVM.
                resultGroup.results.add(FingerprintTestReport.Result(className.substringAfterLast('.'), "unvalidated", reason = e.message))
                continue
            } catch (_: ClassNotFoundException) {
                continue
            }

            if (!Fingerprint::class.java.isAssignableFrom(cls)) continue
            val instance = try {
                cls.kotlin.objectInstance as? Fingerprint ?: continue
            } catch (_: IllegalAccessException) {
                // Private object declarations cannot be accessed via reflection.
                continue
            }

            val name = cls.simpleName
            if (shouldSkip(name, cls.annotations, app)) continue

            runTest(name, cls.annotations) {
                instance.run().also { method ->
                    instance.validateDescriptor(org.luckypray.dexkit.wrap.DexMethod(method.descriptor))
                    instance.validateModifiers(method.modifiers)
                }
            }
        }
    }

    /**
     * Find all class names in [packageName],
     * handling both directory-based and JAR-based classpaths.
     */
    private fun findClassNamesInPackage(
        packageName: String,
        classLoader: ClassLoader,
    ): Set<String> {
        val packagePath = packageName.replace('.', '/')
        val result = mutableSetOf<String>()

        // Try to find the package directory via classpath resources.
        val urls = classLoader.getResources(packagePath)
        for (url in urls.asSequence()) {
            when (url.protocol) {
                "file" -> {
                    val dir = File(url.toURI())
                    if (!dir.isDirectory) continue
                    dir.listFiles { f -> f.isClassFile }
                        ?.forEach { result.add("$packageName.${it.nameWithoutExtension}") }
                }
            }
        }

        // Test classes may share the package with a separate application JAR.
        val scanApplication = packageName.startsWith("io.github.nexalloy.morphe.music.") ||
            packageName.startsWith("io.github.nexalloy.morphe.youtube.") ||
            (FingerprintTestReport.extended && ".revanced." in packageName)
        if (result.isEmpty() || scanApplication) {
            // Gradle workers can expose only gradle-worker.jar on java.class.path.
            val classpath = System.getProperty("java.class.path").orEmpty().split(File.pathSeparator).toMutableSet()
            if (scanApplication) {
                Patch::class.java.protectionDomain?.codeSource?.location?.let { classpath.add(File(it.toURI()).path) }
            }
            for (entry in classpath) {
                val file = File(entry)
                if (!file.isFile || !file.name.endsWith(".jar")) continue
                try {
                    JarFile(file).use { jar ->
                        jar.entries().asSequence()
                            .map { it.name }
                            .filter { it.startsWith("$packagePath/") && it.endsWith(".class") }
                            .filter { !it.contains('$') }
                            .filter { it.removePrefix("$packagePath/").indexOf('/') < 0 }
                            .forEach { result.add(it.removeSuffix(".class").replace('/', '.')) }
                    }
                } catch (_: Exception) {
                    // Skip unreadable JARs.
                }
            }
        }

        return result
    }

    private val File.isClassFile get() = name.endsWith(".class") && !name.contains('$')

    // endregion

    // region Test factory

    @TestFactory
    fun fingerprintTest(): Iterator<DynamicTest> {
        val app = FingerprintTestReport.appFor(apkPath) ?: return emptyList<DynamicTest>().iterator()
        val report = FingerprintTestReport.forApk(apkPath, appVersion)
        report.versionName = context.versionName
        apkReport = report

        fun findFingerprintPackages(rootPackage: String): MutableList<String> =
            Files.walk(Path(rootPackage)).use { paths ->
                paths.filter { Files.isRegularFile(it) && (it.fileName.toString() == "Fingerprints.kt" ||
                    (FingerprintTestReport.extended &&
                        ("/revanced/" in rootPackage || rootPackage.endsWith("/morphe/youtube")) &&
                        it.toString().endsWith(".kt") &&
                        Files.readString(it).let { text ->
                            "findMethodDirect {" in text || "findMethodListDirect {" in text ||
                                "findFieldDirect {" in text || "findFieldListDirect {" in text ||
                                "findClassDirect {" in text || ": Fingerprint(" in text
                        })) }
                .map {
                    // drop src/main/java, drop filename → package name
                    it.parent.invariantSeparatorsPathString.split("/").drop(3)
                        .joinToString(".")
                }.distinct().sorted().toList().toMutableList()
            }

        // morphe hosts youtube/music/reddit; migrated apps live under revanced.
        val appRoot = listOf(
            "src/main/java/io/github/nexalloy/morphe/$app",
            "src/main/java/io/github/nexalloy/revanced/$app",
        ).firstOrNull { Files.exists(Path(it)) }

        val packageNames =
            appRoot?.let { findFingerprintPackages(it) } ?: mutableListOf()

        check(packageNames.isNotEmpty()) { "No fingerprint packages discovered for $app" }
        if (app == "threads" || app == "instagram") {
            packageNames.add("io.github.nexalloy.revanced.meta.ads")
        }
        // Add shared fingerprints packages.
        if (app == "youtube"  || app == "music"){
            packageNames.addAll(findFingerprintPackages("src/main/java/io/github/nexalloy/morphe/shared"))
        }

        val tests = packageNames.distinct().mapTo(mutableListOf()) { packageName ->
            val group = FingerprintTestReport.Group(packageName)
            report.groups.add(group)
            var category = packageName.split(".").drop(5).joinToString(".")
            if (category == "") category = "shared"
            DynamicTest.dynamicTest(category) { testFingerprints(app, group) }
        }
        if (app == "twitch") {
            val group = FingerprintTestReport.Group("twitch.hermes")
            report.groups.add(group)
            tests.add(DynamicTest.dynamicTest("Hermes bundle and feature offsets") {
                try {
                    group.results.addAll(inspectTwitchBundle(apkPath, context.versionName))
                    val failures = group.results.filter { it.status != "matched" }
                    assertTrue(failures.isEmpty()) { failures.joinToString { it.fingerprint } }
                } catch (e: Exception) {
                    group.error = e.stackTraceToString()
                    throw e
                } finally {
                    group.completed = true
                }
            })
        }
        return tests.iterator()
    }

    // endregion
}
