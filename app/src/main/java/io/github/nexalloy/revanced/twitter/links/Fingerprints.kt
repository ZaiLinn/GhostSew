package io.github.nexalloy.revanced.twitter.links

import io.github.nexalloy.morphe.*

private const val TEXT = "Ljava/lang/String;"
private const val STATUS = "https://x.com/i/status/"
private const val INTENT = "Landroid/content/Intent;"

internal object XShareSource : Fingerprint(
    isStatic = true, returnType = TEXT,
    parameters = listOf(TEXT, "Lcom/x/share/impl/attribution/"),
    strings = listOf("s="),
)

internal object XShareSheet : Fingerprint(
    definingClass = "Lcom/x/dms/components/sharesheet/", name = "<init>",
    filters = listOf(string(STATUS), fieldAccess(opcode = Opcode.IPUT_OBJECT, type = TEXT, definingClass = "this")),
)

internal val xSheetUrl = findFieldDirect { XShareSheet.match().instructionMatches.last().instruction.fieldRef!! }

internal val xPostUrls = findMethodListDirect {
    Fingerprint(
        definingClass = "Lcom/x/navigation/", parameters = emptyList(),
        returnType = TEXT, strings = listOf(STATUS),
    ).matchAllOrNull().orEmpty().map { it.method }.also { check(it.size == 2) }
}

internal object XShareIntent : Fingerprint(
    definingClass = "Lcom/x/share/impl/", returnType = INTENT,
    parameters = listOf("Lcom/x/share/api/"), strings = listOf(STATUS),
    filters = listOf(methodCall(parameters = listOf(TEXT, TEXT), returnType = INTENT, opcode = Opcode.INVOKE_STATIC)),
)

internal val xIntentFactory = findMethodDirect { XShareIntent.match().instructionMatches.single().instruction.methodRef!! }

internal object XTextUrl : Fingerprint(
    definingClass = "Lcom/x/models/text/", name = "toString",
    strings = listOf("UrlEntity(displayUrl=", ", expandedUrl=", ", url="),
)

internal val xUrlConstructors = findMethodListDirect {
    XTextUrl.run().declaredClass!!.methods.filter { method ->
        method.name == "<init>" && method.paramTypeNames.count { it == "java.lang.String" } == 3
    }.also { check(it.size == 2) }
}

internal object XOpenCard : Fingerprint(
    definingClass = "Lcom/x/urt/items/post/", returnType = "V",
    filters = listOf(methodCall(definingClass = "Lcom/x/navigation/",
        parameters = listOf(TEXT, "Lcom/x/models/", "Z"), returnType = TEXT)),
)

internal val xCardNavigation = findMethodDirect { XOpenCard.match().instructionMatches.single().instruction.methodRef!! }
