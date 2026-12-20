package io.github.nexalloy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReflectionCallsTest {
    private fun scan(source: String, loaders: Boolean = false): List<AuditCall> {
        val calls = mutableListOf<AuditCall>()
        val member: (AuditCall) -> AuditMember? = { call ->
            when (call.name) {
                "getMedia" -> AuditMember("Link", "Media")
                "video" -> AuditMember("Media", "Video")
                else -> null
            }
        }
        ReflectionCalls(
            fingerprint = { id, _, direct ->
                when {
                    direct && id == "demo.fieldFinder" -> AuditMember("Post", "Media")
                    !direct && id == "demo.LinkFingerprint" -> AuditMember("Link", "void", listOf("Callback"))
                    else -> null
                }
            },
            resolve = member,
        ) { call ->
            calls += call
            member(call)
        }.scan("Sample.kt", source.trimIndent())
        return if (loaders) calls else calls.filterNot { it.kind in ReflectionCalls.loaders }
    }

    @Test fun followsFingerprintAndMemberTypes() {
        val calls = scan("""
            package demo
            val ctor = LinkFingerprint.constructor
            val link = ctor.declaringClass
            val alias = link
            val getMedia = alias.getMethod("getMedia")
            val video = getMedia.returnType.getDeclaredField("video")
            video.type.getMethod("play")
            val field = ::fieldFinder.field
            field.type.getMethod("play")
            ctor.parameterTypes[0].getDeclaredMethod("invoke")
        """)
        assertEquals(listOf("Link", "Media", "Video", "Media", "Callback"), calls.map { it.owner })
    }

    @Test fun distinguishesOverloadsAndVisibility() {
        val call = scan("""
            import android.view.View
            val cls = loader.loadClass("demo.Target")
            cls.getMethod("bind", View::class.java, Int::class.javaPrimitiveType, String::class.java,)
        """).single()
        val exact = AuditMember("demo.Target", "void", listOf("android.view.View", "int", "java.lang.String"))
        assertTrue(call.accepts(exact))
        assertFalse(call.accepts(exact.copy(parameters = listOf("android.view.View", "long", "java.lang.String"))))
        assertFalse(call.accepts(exact.copy(public = false)))
        assertTrue(call.copy(kind = "getDeclaredMethod").accepts(exact.copy(public = false)))
        assertFalse(call.copy(kind = "getField").accepts(exact.copy(public = false)))
    }

    @Test fun keepsScopesAndLocationsAndIgnoresComments() {
        val calls = scan("""
            val c = loader.loadClass("A")
            // c.getMethod("fake")
            run {
                val c = loader.loadClass("B")
                c.getField("field")
            }
            /* c.getMethod("fake") */
            c.getMethod("real")
            val text = "c.getMethod(fake)"
        """)
        assertEquals(listOf("B", "A"), calls.map { it.owner })
        assertEquals(listOf("Sample.kt:5", "Sample.kt:8"), calls.map { it.origin })
    }

    @Test fun keepsUncertaintyAndOptionalLookupsVisible() {
        val calls = scan("""
            runCatching { loader.loadClass("A").getMethod("optional", *signature) }.getOrNull()
            work.javaClass.getMethod("title")
            loader.loadClass("B").getDeclaredField(name)
        """)
        assertTrue(calls.first().optional)
        assertEquals(null, calls.first().parameters)
        assertEquals(null, calls[1].owner)
        assertEquals(null, calls.last().name)
        assertEquals("B", calls.last().owner)
    }

    @Test fun resolvesConstructorSpreadAndImportedNestedClass() {
        val calls = scan("""
            import android.app.DownloadManager
            val type = loader.loadClass("Post")
            val int = Int::class.javaPrimitiveType
            val signature = arrayOf(int, DownloadManager.Request::class.java)
            type.getDeclaredConstructor(*signature)
        """)
        assertEquals("<init>", calls.single().name)
        assertEquals(listOf("int", "android.app.DownloadManager\$Request"), calls.single().parameters)
    }

    @Test fun followsInlineFingerprintAndWrappedClassLookup() {
        val calls = scan("""
            package demo
            LinkFingerprint.method.declaringClass.getMethod("getMedia")
            val model = IgxReflect.clazz(loader, "example.Model")
            model.getField("url")
        """)
        assertEquals(listOf("Link", "example.Model"), calls.map { it.owner })
    }

    @Test fun mutableAndComputedInputsStayUnknown() {
        val calls = scan("""
            var model = loader.loadClass("A")
            model = other
            model.getMethod("run")
            loader.loadClass("A").getMethod("prefix" + "Suffix")
        """)
        assertEquals(null, calls.first().owner)
        assertEquals(null, calls.last().name)
    }

    @Test fun checksImdbHelperCallsByNameWithoutAssumingZeroParameters() {
        val call = scan("""
            internal fun PatchExecutor.imdbMethod(className: String, methodName: String) = Unit
            imdbMethod(
                "demo.Player",
                "play",
            )
        """).single()
        assertEquals("demo.Player", call.owner)
        assertEquals("play", call.name)
        assertEquals(null, call.parameters)
        assertTrue(call.accepts(AuditMember("demo.Player", "void", listOf("int"), public = false)))
    }

    private fun scanFiles(vararg files: String, modern: Boolean? = null, version: String? = null): List<AuditCall> {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(
            fingerprint = { id, _, _ ->
                when (id) {
                    "demo.mainClass" -> AuditMember("demo.Activity", "demo.Activity")
                    "demo.Row" -> ReflectionCalls.excluded
                    "demo.Setter" -> AuditMember("demo.Player", "void", listOf("demo.Options"))
                    else -> null
                }
            },
            version = version,
            instagram459 = { modern },
            resolve = { null },
        ) { call ->
            calls += call
            null
        }.scanAll(files.mapIndexed { i, file -> "Sample$i.kt" to file.trimIndent() }.toMap())
        return calls
    }

    /** Parameter propagation with a lookup that resolves members, so projections can resolve. */
    private fun scanResolving(source: String, member: (AuditCall) -> AuditMember?): List<AuditCall> {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(resolve = { null }) { call ->
            calls += call
            member(call)
        }.scanAll(mapOf("Sample.kt" to source.trimIndent()))
        return calls
    }

    @Test fun propagatesConstructorAndFunctionArgumentsAcrossFilesInEitherOrder() {
        val models = """
            package demo
            internal class Models(private val tree: Class<*>) {
                val read = tree.getMethod("read")
            }
            private fun PatchExecutor.install(activity: Class<*>) {
                activity.getDeclaredMethod("onStart")
            }
            val patches = patch {
                install(::mainClass.clazz)
            }
        """
        val caller = """
            package other
            import demo.Models
            val init = patch {
                val target = loader.loadClass("demo.Tree")
                Models(target)
                Models(loader.loadClass("demo.Tree"))
            }
        """
        for (calls in listOf(scanFiles(models, caller), scanFiles(caller, models))) {
            assertEquals("demo.Tree", calls.single { it.name == "read" }.owner)
            assertEquals("demo.Activity", calls.single { it.name == "onStart" }.owner)
        }
    }

    @Test fun neverGuessesFromConflictingOrUnknownArguments() {
        val unknown = scanFiles("""
            package demo
            private class Model(type: Class<*>) {
                val title = type.getMethod("title")
            }
            val a = Model(loader.loadClass("A"))
            val b = Model(other)
        """)
        // The resolved call site is verified; the unresolved one keeps the site visible.
        val titles = unknown.filter { it.name == "title" }
        assertEquals(listOf("A"), titles.filter { it.owner != null }.map { it.owner })
        assertEquals(listOf("partial-parameter"), titles.filter { it.owner == null }.map { it.reason })

        // Two agreed classes are two separate lookups, never one guessed owner.
        val candidates = scanFiles("""
            package demo
            private class Model(type: Class<*>) {
                val title = type.getMethod("title")
            }
            val a = Model(loader.loadClass("A"))
            val b = Model(loader.loadClass("B"))
        """)
        assertEquals(listOf("A", "B"), candidates.filter { it.name == "title" }.map { it.owner })
    }

    @Test fun followsOnlyKnownBranchesAndHonorsEarlyReturn() {
        val source = """
            package demo
            fun read() {
                val modern = loader.isInstagram459
                val model = IgxReflect.clazz(loader, if (modern) "New" else "Old")
                if (modern) {
                    val name = "current"
                    return IgxReflect.method(model, "current")
                }
                IgxReflect.method(model, "legacy")
            }
            fun separate() {
                loader.loadClass("Always")
            }
        """
        for (modern in listOf(true, false)) {
            val calls = scanFiles(source, modern = modern)
            val live = calls.single { it.kind == "getDeclaredMethod" }
            assertEquals(if (modern) "New" else "Old", live.owner)
            assertEquals(if (modern) "current" else "legacy", live.name)
            assertEquals(1, calls.count { it.owner == ReflectionCalls.excluded.owner })
            assertEquals("Always", calls.last().name)
        }
        val unknown = scanFiles(source)
        assertEquals(2, unknown.count { it.kind == "getDeclaredMethod" && it.owner == null })
    }

    @Test fun excludedFingerprintAndDexParameterAreDistinctFromUnknownTypes() {
        val calls = scanFiles("""
            package demo
            val method = Row.method
            val receiver = method.parameterTypes[1]
            receiver.getMethod("invoke")
            val options = loader.loadClass(Setter.dexMethod.paramTypeNames[0])
            options.getField("speed")
        """)
        assertEquals(ReflectionCalls.excluded.owner, calls.single { it.name == "invoke" }.owner)
        assertEquals("demo.Options", calls.single { it.name == "speed" }.owner)
    }

    @Test fun usesConstructorParameterOnlyWhenSelectionIsUnique() {
        for (unique in listOf(true, false)) {
            val calls = mutableListOf<AuditCall>()
            ReflectionCalls(
                fingerprint = { _, _, _ -> AuditMember("Renderer", "Renderer") },
                constructor = { query ->
                    assertEquals("Renderer", query.owner)
                    assertEquals("first", query.selector)
                    assertEquals(2, query.count)
                    if (unique) AuditMember(query.owner, "void", listOf("State", "Optional")) else null
                },
            ) { calls += it; null }.scan("Sample.kt", """
                val ctor: Constructor<*> = ::renderer.clazz
                    .declaredConstructors.first { it.parameterCount == 2 }
                val type = ctor.parameterTypes[1]
                type.getMethod("get")
            """.trimIndent())
            assertEquals(if (unique) "Optional" else null, calls.single().owner)
        }
    }

    @Test fun conditionalReturnDoesNotSuppressLaterLookups() {
        val calls = scanFiles("""
            package demo
            fun read() {
                if (loader.isInstagram459) {
                    if (enabled) return readFromCache()
                }
                loader.loadClass("Fallback")
            }
        """, modern = true)
        assertEquals("Fallback", calls.single().owner)
    }

    @Test fun selectsConstructorsBySupportedPredicatesOnly() {
        val queries = mutableListOf<AuditConstructor>()
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(
            fingerprint = { _, _, _ -> null },
            constructor = { query ->
                queries += query
                AuditMember(query.owner, "void", listOf("demo.First", "demo.Last"))
            },
        ) { calls += it; null }.scan("Sample.kt", """
            import android.view.View
            val pager = classLoader.loadClass("demo.Pager").declaredConstructors.single { !it.isSynthetic }
            val overlay = classLoader.loadClass("demo.Overlay").declaredConstructors.single {
                it.parameterTypes.getOrNull(1) == View::class.java
            }
            val odd = classLoader.loadClass("demo.Odd").declaredConstructors.single {
                it.parameterCount == 2 && !it.isSynthetic
            }
            val unsupported = classLoader.loadClass("demo.Other").declaredConstructors.single { it.name == "x" }
            pager.parameterTypes.first().getMethod("run")
            overlay.parameterTypes.last().getMethod("run")
            odd.parameterTypes.single().getMethod("run")
            unsupported.parameterTypes[0].getMethod("run")
        """.trimIndent())
        assertEquals(
            listOf(
                AuditConstructor("demo.Pager", "single", notSynthetic = true),
                AuditConstructor("demo.Overlay", "single", paramTypes = mapOf(1 to "android.view.View")),
                AuditConstructor("demo.Odd", "single", count = 2, notSynthetic = true),
            ),
            queries,
        )
        assertEquals(
            listOf("demo.First", "demo.Last", null, null),
            calls.filter { it.kind == "getMethod" }.map { it.owner },
        )
    }

    @Test fun convertsTypeDescriptorsToClassNames() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(superclass = { "demo.Base" }) { calls += it; null }.scan("Sample.kt", """
            const val TIME_BAR = "Ldemo/TimeBar;"
            val timeBarClass = classLoader.loadClass(
                TIME_BAR.removePrefix("L").removeSuffix(";").replace('/', '.')
            )
            timeBarClass.superclass!!.getMethod("onTouchEvent")
        """.trimIndent())
        assertEquals("demo.TimeBar", calls.first().name)
        assertEquals("demo.Base", calls.last().owner)
    }

    @Test fun followsDexReferencesAndDexMethodLists() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(
            fingerprint = { id, kind, _ ->
                if (id == "demo.registration" && kind == "dexMethod") {
                    AuditMember("demo.Host", "void", listOf("demo.Arg"))
                } else null
            },
            dexMembers = { id, _ ->
                if (id == "demo.layouts") {
                    listOf(AuditMember("demo.Row1", "void"), AuditMember("demo.Row2", "void"))
                } else null
            },
        ) { calls += it; null }.scan("Sample.kt", """
            package demo
            val registration: Method = ::registration.dexMethod.let { ref ->
                classLoader.loadClass(ref.className)
            }
            for (layout in ::layouts.dexMethodList) {
                classLoader.loadClass(layout.declaredClassName).getDeclaredMethod("bind")
            }
        """.trimIndent())
        assertEquals(
            listOf("demo.Host", "demo.Row1", "demo.Row2"),
            calls.filter { it.kind == "loadClass" }.mapNotNull { it.name },
        )
        assertEquals(
            listOf("demo.Row1", "demo.Row2"),
            calls.filter { it.kind == "getDeclaredMethod" }.map { it.owner },
        )
    }

    @Test fun traversesBoundListsAndInlineLists() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls() { calls += it; null }.scan("Sample.kt", """
            import android.graphics.Canvas
            val canvases = listOf(
                Canvas::class.java,
                Class.forName("android.graphics.RecordingCanvas")
            )
            canvases.map { it.getMethod("isHardwareAccelerated") }
            val bridge = classLoader.loadClass("demo.Bridge")
            for (name in listOf("onFrame", "onEncodedPacket")) {
                bridge.getDeclaredMethod(name)
            }
        """.trimIndent())
        assertEquals(
            listOf("android.graphics.Canvas", "android.graphics.RecordingCanvas"),
            calls.filter { it.kind == "getMethod" }.map { it.owner },
        )
        assertEquals(
            listOf("onFrame", "onEncodedPacket"),
            calls.filter { it.kind == "getDeclaredMethod" }.map { it.name },
        )
    }

    @Test fun unknownIterablesAndMixedItemsNeverResolve() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls() { calls += it; null }.scan("Sample.kt", """
            val item = loader.loadClass("Outer")
            for (item in unknown) {
                item.getMethod("shadowed")
            }
            val names = listOf("kept", dynamic)
            for (name in names) {
                target.getDeclaredMethod(name)
            }
        """.trimIndent())
        val lookups = calls.filterNot { it.kind in ReflectionCalls.loaders }
        assertEquals(listOf(null, null), lookups.map { it.owner })
        assertEquals(listOf("shadowed", null), lookups.map { it.name })
    }

    @Test fun reportsGatedFingerprintsAndUnresolvedShapes() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(
            fingerprint = { id, _, _ -> if (id == "demo.Row") ReflectionCalls.appExcluded else null },
        ) { calls += it; null }.scan("Sample.kt", """
            package demo
            val row = Row.method
            row.type.getMethod("contains")
            fun helper(target: Any, name: String) = target.javaClass.getMethod(name)
            fun field(type: Class<*>, name: String) = type.getDeclaredField(name)
        """.trimIndent())
        assertEquals(ReflectionCalls.appExcluded.owner, calls.first { it.name == "contains" }.owner)
        assertEquals("runtime-class", calls.first { it.kind == "getMethod" && it.name == null }.reason)
        assertEquals("unresolved-parameter", calls.first { it.kind == "getDeclaredField" }.reason)
    }

    @Test fun carriesAClassThroughSeveralHops() {
        val calls = scanFiles("""
            package demo
            private class Screen(context: Class<*>) {
                val screen = context.getMethod("getScreen")
            }
            private fun build(context: Class<*>): Screen {
                return Screen(context)
            }
            fun hook() {
                val screen = build(loader.loadClass("A"))
            }
        """)
        assertEquals("A", calls.single { it.name == "getScreen" }.owner)
    }

    @Test fun traversesSequencesArraysAndVersionCandidates() {
        val calls = scan("""
            package demo
            val media = classLoader.loadClass("demo.Media")
            sequenceOf("getId", "getUrl").mapNotNull { name -> media.getDeclaredMethod(name) }
            for (name in arrayOf("illustAiType", "x")) {
                media.getDeclaredField(name)
            }
        """.trimIndent())
        assertEquals(listOf("getId", "getUrl"), calls.filter { it.kind == "getDeclaredMethod" }.map { it.name })
        assertEquals(listOf("illustAiType", "x"), calls.filter { it.kind == "getDeclaredField" }.map { it.name })
        assertTrue(calls.all { it.owner == "demo.Media" })
    }

    @Test fun decidesVersionBranchesAndClassNameConditions() {
        val source = """
            package demo
            const val MODERN = "demo.Player"
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("a") else listOf("b", "c")) {
                    loader.loadClass(name)
                }
                val member = ::Setter.method
                val target = if (member.declaringClass.name == MODERN) "New" else "Old"
                loader.loadClass(target)
                val other = ::mainClass.method
                val fallback = if (other.declaringClass.name == MODERN) "New" else "Old"
                loader.loadClass(fallback)
            }
        """
        // The version decides the loop branch; the declaring class decides the name branch.
        assertEquals(
            listOf("a", "New", "Old"),
            scanFiles(source, version = "demo.Player").filter { it.kind == "loadClass" }.mapNotNull { it.name },
        )
        assertEquals(
            listOf("b", "c", "New", "Old"),
            scanFiles(source, version = "demo.Other").filter { it.kind == "loadClass" }.mapNotNull { it.name },
        )
        // An undecidable version condition must not invent loop items.
        val undecided = scanFiles(source).filter { it.kind == "loadClass" }.mapNotNull { it.name }
        assertEquals(listOf("New", "Old"), undecided)
    }

    @Test fun aliasesOfRuntimeClassesStayRuntimeClasses() {
        val calls = scan("""
            package demo
            fun hook(param: Any) {
                val original = param.args[4] ?: return
                val type = original.javaClass
                type.getMethod("hasKey")
            }
        """.trimIndent())
        assertEquals("runtime-class", calls.single { it.name == "hasKey" }.reason)
    }

    @Test fun propagatesThroughExpressionBodiesAndMethodReferences() {
        val models = """
            package demo
            private fun pageFields(page: Class<*>) = runCatching {
                page.getDeclaredField("A06")
            }
        """
        val caller = """
            package demo
            fun install() {
                val page = loader.loadClass("demo.Page")
                val fields = page?.let(::pageFields)
                fun sizeMethods(infoClass: Class<*>) = infoClass.getDeclaredMethod("getUrl")
                val info = IgxReflect.clazz(loader, "demo.Info")
                val methods = sizeMethods(info)
            }
        """
        for (calls in listOf(scanFiles(models, caller), scanFiles(caller, models))) {
            assertEquals("demo.Page", calls.single { it.name == "A06" }.owner)
            assertEquals("demo.Info", calls.single { it.name == "getUrl" }.owner)
        }
    }

    @Test fun ignoresNestedDeclarationsThatShareAName() {
        val calls = scanFiles(
            """
            package demo
            fun install() {
                fun pick(cls: Class<*>) = cls.getDeclaredField("A")
                val field = pick(loader.loadClass("demo.One"))
            }
            """,
            """
            package other
            fun pick(cls: Class<*>) = cls.getDeclaredField("B")
            """,
        )
        // Two declarations named `pick` make the unqualified call ambiguous, so nothing is verified.
        assertTrue(calls.none { it.kind == "getDeclaredField" && it.owner == "demo.One" })
        assertEquals("unresolved-parameter", calls.single { it.name == "A" }.reason)
    }

    // ---- conditional branch ranges -------------------------------------------------

    private fun loadedNames(source: String, version: String? = null): List<String?> =
        scanFiles(source, version = version).filter { it.kind == "loadClass" }.map { it.name }

    private val branchHeader = """
        package demo
        const val MODERN = "new"
        const val OLD_CLASS = "Old"
    """

    @Test fun picksTheBranchWhenBothMaskToTheSameText() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("New") else listOf("Old")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Old"), loadedNames(source, "old"))
        assertEquals(listOf("New"), loadedNames(source, "new"))
        // An undecidable version must not guess either side.
        assertEquals(listOf<String?>(null), loadedNames(source))
    }

    @Test fun picksTheBranchWhenBothListsDifferInLength() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("New") else listOf("Older")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Older"), loadedNames(source, "old"))
        assertEquals(listOf("New"), loadedNames(source, "new"))
    }

    @Test fun picksTheBranchWhenBothListsShareOneStructure() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("New", "Extra") else listOf("Old", "Other")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Old", "Other"), loadedNames(source, "old"))
        assertEquals(listOf("New", "Extra"), loadedNames(source, "new"))
    }

    @Test fun picksTheSwappedBranches() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("Old") else listOf("New")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("New"), loadedNames(source, "old"))
        assertEquals(listOf("Old"), loadedNames(source, "new"))
    }

    @Test fun picksTheBranchAcrossNewlinesAndUnevenSpacing() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (
                    name in if (installedVersionName == MODERN)
                        listOf("New")
                    else
                        listOf("Old")
                ) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Old"), loadedNames(source, "old"))
        assertEquals(listOf("New"), loadedNames(source, "new"))
        assertEquals(listOf<String?>(null), loadedNames(source))
    }

    @Test fun ignoresAnEarlierCopyOfTheSameExpression() {
        val source = """
            $branchHeader
            val earlier = listOf("New")
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("New") else listOf("Old")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Old"), loadedNames(source, "old"))
        assertEquals(listOf("New"), loadedNames(source, "new"))
    }

    @Test fun mixesConstantsAndLiteralsInBothBranches() {
        val source = """
            $branchHeader
            fun read(installedVersionName: String) {
                for (name in if (installedVersionName == MODERN) listOf("New", OLD_CLASS) else listOf(OLD_CLASS, "Old")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("Old", "Old"), loadedNames(source, "old"))
        assertEquals(listOf("New", "Old"), loadedNames(source, "new"))
    }

    @Test fun keepsAnUndecidableConditionUnknown() {
        val source = """
            package demo
            fun read(flag: Boolean) {
                for (name in if (flag) listOf("New") else listOf("Old")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf<String?>(null), loadedNames(source))
    }

    @Test fun resolvesNestedConditionalBranches() {
        val source = """
            package demo
            const val MODERN = "new"
            const val LEGACY = "legacy"
            fun read(installedVersionName: String, other: String) {
                for (name in if (installedVersionName == MODERN) listOf("New") else if (other == LEGACY) listOf("Mid") else listOf("Old")) {
                    loader.loadClass(name)
                }
            }
        """
        assertEquals(listOf("New"), loadedNames(source, "new"))
        assertEquals(listOf<String?>(null), loadedNames(source, "old"))
    }

    // ---- lexical scopes ------------------------------------------------------------

    @Test fun localFunctionParameterShadowsOuterVariable() {
        val calls = scanFiles("""
            package demo
            fun read() {
                val cls = loader.loadClass("Outer")
                fun helper(cls: Class<*>) {
                    cls.getMethod("method")
                }
                helper(loader.loadClass("Inner"))
            }
        """)
        assertEquals("Inner", calls.single { it.name == "method" }.owner)
    }

    @Test fun innerParameterShadowsOuterParameter() {
        val calls = scanFiles("""
            package demo
            fun outer(cls: Class<*>) {
                fun helper(cls: Class<*>) {
                    cls.getMethod("method")
                }
                helper(loader.loadClass("Inner"))
            }
            outer(loader.loadClass("Outer"))
        """)
        assertEquals("Inner", calls.single { it.name == "method" }.owner)
    }

    @Test fun unknownParameterStillShadowsAKnownOuterBinding() {
        val calls = scanFiles("""
            package demo
            fun read() {
                val cls = loader.loadClass("Outer")
                fun helper(cls: Class<*>) {
                    cls.getMethod("method")
                }
                helper(unknown)
            }
        """)
        val call = calls.single { it.name == "method" }
        assertEquals(null, call.owner)
        assertEquals("unresolved-parameter", call.reason)
    }

    @Test fun blockLocalShadowsParameterAndRestoresItAfterwards() {
        val calls = scanFiles("""
            package demo
            fun read(cls: Class<*>) {
                run {
                    val cls = loader.loadClass("Inner")
                    cls.getMethod("inside")
                }
                cls.getMethod("outside")
            }
            read(loader.loadClass("Outer"))
        """)
        assertEquals("Inner", calls.single { it.name == "inside" }.owner)
        assertEquals("Outer", calls.single { it.name == "outside" }.owner)
    }

    @Test fun nestedFunctionCapturesUnshadowedOuterParameter() {
        val calls = scanFiles("""
            package demo
            fun outer(cls: Class<*>) {
                fun middle(other: Class<*>) {
                    fun inner() {
                        cls.getMethod("method")
                    }
                    inner()
                }
                middle(loader.loadClass("Middle"))
            }
            outer(loader.loadClass("Outer"))
        """)
        assertEquals("Outer", calls.single { it.name == "method" }.owner)
    }

    @Test fun siblingFunctionsDoNotShareParameters() {
        val calls = scanFiles("""
            package demo
            fun first(cls: Class<*>) {
                cls.getMethod("first")
            }
            fun second(cls: Class<*>) {
                cls.getMethod("second")
            }
            first(loader.loadClass("A"))
            second(loader.loadClass("B"))
        """)
        assertEquals("A", calls.single { it.name == "first" }.owner)
        assertEquals("B", calls.single { it.name == "second" }.owner)
    }

    @Test fun qualifiedCallsDoNotFeedLocalFunctions() {
        val calls = scanFiles("""
            package demo
            fun read() {
                val owner = loader.loadClass("Owner")
                fun helper(cls: Class<*>) {
                    cls.getMethod("method")
                }
                owner.helper(loader.loadClass("Inner"))
                helper(loader.loadClass("Direct"))
            }
        """)
        val call = calls.single { it.name == "method" }
        // Only the unqualified call may feed the local function.
        assertEquals("Direct", call.owner)
    }

    @Test fun typeQualifiedCallsStillFeedDeclaredFunctions() {
        val calls = scanFiles("""
            package demo
            internal object Redirector {
                fun open(context: String, target: Class<*>) {
                    target.getMethod("method")
                }
            }
            fun install() {
                val activity = loader.loadClass("A")
                Redirector.open(context, activity)
            }
        """)
        assertEquals("A", calls.single { it.name == "method" }.owner)
    }

    @Test fun boundMethodReferenceDoesNotFeedLocalFunctions() {
        val calls = scanFiles("""
            package demo
            fun read() {
                fun helper(cls: Class<*>) {
                    cls.getMethod("method")
                }
                val other = loader.loadClass("Other")
                val bound = other::helper
                bound.getMethod("nope")
            }
        """)
        val call = calls.single { it.name == "method" }
        assertEquals(null, call.owner)
        assertEquals("unresolved-parameter", call.reason)
    }

    // ---- partial parameters --------------------------------------------------------

    @Test fun keepsUnresolvedSourcesThroughMultiHopCalls() {
        val calls = scanFiles("""
            package demo
            private fun inner(type: Class<*>) = type.getMethod("title")
            private fun outer(type: Class<*>) = inner(type)
            val known = outer(loader.loadClass("A"))
            val unknown = outer(other)
        """)
        val titles = calls.filter { it.name == "title" }
        assertEquals(listOf("A"), titles.filter { it.owner != null }.map { it.owner })
        assertEquals(listOf("partial-parameter"), titles.filter { it.owner == null }.map { it.reason })
    }

    @Test fun keepsUnresolvedSourcesThroughVariableAliases() {
        val calls = scanFiles("""
            package demo
            private fun helper(type: Class<*>) {
                val alias = type
                alias.getMethod("title")
            }
            helper(loader.loadClass("A"))
            helper(other)
        """)
        val titles = calls.filter { it.name == "title" }
        assertEquals(listOf("A"), titles.filter { it.owner != null }.map { it.owner })
        assertEquals(listOf("partial-parameter"), titles.filter { it.owner == null }.map { it.reason })
    }

    @Test fun keepsUnresolvedSourcesThroughTypeProjections() {
        val calls = scanResolving("""
            package demo
            private fun helper(type: Class<*>) {
                val method = type.getMethod("title")
                val owner = method.declaringClass
                owner.getMethod("extra")
            }
            helper(loader.loadClass("A"))
            helper(other)
        """) { call ->
            when (call.name) {
                "title" -> AuditMember("A", "java.lang.String")
                "extra" -> AuditMember("A", "void")
                else -> null
            }
        }
        val extras = calls.filter { it.name == "extra" }
        assertEquals(listOf("A"), extras.filter { it.owner != null }.map { it.owner })
        assertEquals(listOf("partial-parameter"), extras.filter { it.owner == null }.map { it.reason })
    }

    // ---- collection must not record ------------------------------------------------

    @Test fun collectingParametersNeverRecordsAuditCalls() {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls { call ->
            calls += call
            null
        }.scanAll(mapOf("Sample.kt" to """
            package demo
            private class Model(type: Class<*>) {
                val title = type.getMethod("title")
            }
            val a = Model(loader.loadClass("A"))
        """.trimIndent()))
        // Parameter collection runs several rounds; the declaration site is reported once.
        assertEquals(1, calls.count { it.name == "title" })
    }
}
