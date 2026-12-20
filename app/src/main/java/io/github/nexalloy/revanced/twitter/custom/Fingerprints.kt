package io.github.nexalloy.revanced.twitter.custom

import io.github.nexalloy.morphe.*

private const val TEXT = "Ljava/lang/String;"

internal val xBottomBar = findMethodDirect {
    findMethod { searchPackages("com.x.ui.common.glass") }
        .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" }.single {
            val types = it.paramTypeNames
            types.firstOrNull() == "kotlin.jvm.functions.Function3" &&
                types.count { type -> type == "java.util.List" } == 1 &&
                types.any { type -> type.startsWith("com.x.navigation.") } &&
                "androidx.compose.runtime.Composer" in types
        }
}

internal val xDrawerRows = findMethodListDirect {
    findMethod { searchPackages("com.x.main.drawer") }
        .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" }.filter {
            val types = it.paramTypeNames
            types.size in 7..11 && types.count { type -> type == "java.lang.String" } == 1 &&
                "androidx.compose.runtime.Composer" in types &&
                (types.any { type -> type.startsWith("com.x.icons.") } ||
                    (types.size == 9 && types[1] == "java.lang.String"))
        }.also { check(it.size == 4) }
}

internal object XImageUrl : Fingerprint(
    definingClass = "Lcom/x/media/imageloader/", isStatic = true, returnType = TEXT,
    parameters = listOf(TEXT, TEXT), strings = listOf("format", "name"),
)

// Media3's ideal track selector takes elapsed time and an already calculated bitrate budget.
internal object XAdaptiveTrack : Fingerprint(
    definingClass = "Landroidx/media3/exoplayer/trackselection/", isStatic = false,
    parameters = listOf("J", "J"), returnType = "I",
    filters = listOf(methodCall(parameters = listOf("I", "J"), returnType = "Z")),
)
