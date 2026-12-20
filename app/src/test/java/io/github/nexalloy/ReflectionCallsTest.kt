package io.github.nexalloy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReflectionCallsTest {
    private fun scan(source: String): List<AuditCall> {
        val calls = mutableListOf<AuditCall>()
        ReflectionCalls(fingerprint = { id, _, direct ->
            when {
                direct && id == "demo.fieldFinder" -> AuditMember("Post", "Media")
                !direct && id == "demo.LinkFingerprint" -> AuditMember("Link", "void", listOf("Callback"))
                else -> null
            }
        }) { call ->
            calls += call
            when (call.name) {
                "getMedia" -> AuditMember("Link", "Media")
                "video" -> AuditMember("Media", "Video")
                else -> null
            }
        }.scan("Sample.kt", source.trimIndent())
        return calls.filterNot { it.kind in ReflectionCalls.loaders }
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

    private fun scanFiles(vararg files: String, modern: Boolean? = null): List<AuditCall> {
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
            instagram459 = { modern },
        ) { call ->
            calls += call
            null
        }.scanAll(files.mapIndexed { i, file -> "Sample$i.kt" to file.trimIndent() }.toMap())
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
        for (second in listOf("other", "loader.loadClass(\"B\")")) {
            val calls = scanFiles("""
                package demo
                private class Model(type: Class<*>) {
                    val title = type.getMethod("title")
                }
                val a = Model(loader.loadClass("A"))
                val b = Model($second)
            """)
            assertEquals(null, calls.single { it.name == "title" }.owner)
        }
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
                byArity = { owner, count ->
                    assertEquals("Renderer", owner)
                    assertEquals(2, count)
                    if (unique) AuditMember(owner, "void", listOf("State", "Optional")) else null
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
}
