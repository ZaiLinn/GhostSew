package io.github.nexalloy.morphe.youtube.misc.contexthook

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.SkipTest
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionFilter
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.string
import io.github.nexalloy.morphe.youtube.shared.BuildClientContextBodyConstructorFingerprint
import io.github.nexalloy.morphe.youtube.shared.CLIENT_INFO_CLASS

// 21.20+
@SkipTest
internal object AuthenticationChangeListenerFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        returnType = "Ljava/util/List;",
        parameters = listOf(
            "Ljava/util/concurrent/Executor;",
            "Lcom/google/protobuf/MessageLite;",
            "L"
        ),
        filters = listOf(
            string("processFutAsync")
        )
    ),
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "L",
            parameters = emptyList()
        )
    )
)

object BuildClientContextBodyFingerprint : Fingerprint(
    classFingerprint = BuildClientContextBodyConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET, name = "SDK_INT"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_INFO_CLASS,
            type = "Ljava/lang/String;"
        ),
        opcode(Opcode.OR_INT_LIT16),
    )
)

internal object BuildDummyClientContextBodyFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, name = "instance"),
        string("10.29", location = MatchAfterWithin(10)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_INFO_CLASS,
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = CLIENT_INFO_CLASS,
        ),
    )
)

val clientInfoField = findFieldDirect {
    BuildDummyClientContextBodyFingerprint.instructionMatches.last().instruction.fieldRef!!
}

val clientVersionField = findFieldDirect {
    BuildDummyClientContextBodyFingerprint.instructionMatches[2].instruction.fieldRef!!
}

val messageLiteBuilderField = findFieldDirect {
    BuildDummyClientContextBodyFingerprint.instructionMatches.first().instruction.fieldRef!!
}

/**
 * Builds the user info of the context with the incognito flag of the identity.
 * The first match is the incognito getter of the identity, the second puts the flag
 * in the user info and the last puts the user info in the context.
 *
 * Several methods share the same signature, so instruction matching must disambiguate
 * the candidates.
 *
 * @param contextClass Context class, which is obfuscated in 21.30 and older.
 */
@StrictQuery
private class BuildIncognitoUserInfoFingerprint(contextClass: String) : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = contextClass,
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Z",
            parameters = emptyList()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            location = MatchAfterWithin(12)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = contextClass,
            location = MatchAfterWithin(14)
        ),
    )
)

internal val userIncognitoField = findFieldDirect {
    val contextClass = clientInfoField().declaredClass.descriptor
    BuildIncognitoUserInfoFingerprint(contextClass).instructionMatches[1].instruction.fieldRef!!
}

internal val userInfoField = findFieldDirect {
    val contextClass = clientInfoField().declaredClass.descriptor
    BuildIncognitoUserInfoFingerprint(contextClass).instructionMatches.last().instruction.fieldRef!!
}

@get:RequireAppVersion(maxVersion = "21.20.000")
val messageLiteBuilderMethodLegacy = findMethodDirect {
    val messageLiteBuilderClassName = messageLiteBuilderField().declaredClassName
    Fingerprint(
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
        returnType = "V",
        strings = listOf("Authentication changed while request was being made"),
        filters = listOf(
            methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = emptyList(), returnType = "L")
        )
    ).buildMethodMatcher().let {
        findMethod { matcher(it) }[0]
    }.invokes.single { it.returnTypeName == messageLiteBuilderClassName }
}

@get:RequireAppVersion("21.20.000")
val messageLiteBuilderMethod = findMethodDirect {
    val messageLiteBuilderClassName = messageLiteBuilderField().declaredClassName
    AuthenticationChangeListenerFingerprint.matchAll().mapNotNull {
        it.method.invokes.singleOrNull { it.returnTypeName == messageLiteBuilderClassName }
    }.single()
}

val osNameField = findFieldDirect {
    BuildClientContextBodyFingerprint.instructionMatches[1].instruction.fieldRef!!
}

@get:SkipTest /* unused */
val clientFormFactorField = findFieldDirect {
    val setClientFormFactorFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf("L"),
        filters = listOf(
            fieldAccess(
                opcode = Opcode.IGET,
                definingClass = CLIENT_INFO_CLASS,
                type = "I"
            ),
            methodCall(
                reference = ClientFormFactorEnumOrdinalFingerprint()
            )
        )
    )

    setClientFormFactorFingerprint.instructionMatches.first().instruction.fieldRef!!
}

private object ClientFormFactorEnumConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    strings = listOf(
        "UNKNOWN_FORM_FACTOR",
        "SMALL_FORM_FACTOR",
        "LARGE_FORM_FACTOR",
        "AUTOMOTIVE_FORM_FACTOR",
        "WEARABLE_FORM_FACTOR",
    )
)

internal object ClientFormFactorEnumOrdinalFingerprint : Fingerprint(
    classFingerprint = ClientFormFactorEnumConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("I")
)


/* Make following fingerprints directly match EndpointRequestBody */
open class EndpointRequestBodyFingerprint(
    classFingerprint: Fingerprint? = null,
    definingClass: String? = null,
    name: String? = null,
    accessFlags: List<AccessFlags>? = null,
    returnType: String? = null,
    parameters: List<String>? = null,
    filters: List<InstructionFilter>? = null,
    strings: List<String>? = null
) : Fingerprint(
    classFingerprint = Fingerprint(
        classFingerprint = classFingerprint,
        definingClass = definingClass,
        name = name,
        accessFlags = accessFlags,
        returnType = returnType,
        parameters = parameters,
        filters = filters,
        strings = strings
    ),
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
)

internal object BrowseEndpointParentFingerprint : EndpointRequestBodyFingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("browseId"),
)

/** Browse id used to construct the request's cache key, not its continuation token. */
internal object BrowseRequestIdFingerprint : Fingerprint(
    definingClass = { BrowseEndpointParentFingerprint().declaredClass!!.descriptor },
    returnType = "Ljava/lang/String;",
    strings = listOf("browseId"),
    filters = listOf(
        string("browseId"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(2)
        )
    )
)

internal val browseRequestIdField = findFieldDirect {
    BrowseRequestIdFingerprint.instructionMatches[1].instruction.fieldRef!!
}

/** Device platform written immediately after the OS name by the context builder. */
internal val clientDevicePlatformField = findFieldDirect {
    val match = BuildClientContextBodyFingerprint.match()
    match.method.instructions.drop(match.instructionMatches[1].index + 1).first {
        it.opcode == Opcode.IPUT.opCode &&
                it.fieldRef?.declaredClass?.descriptor == CLIENT_INFO_CLASS
    }.fieldRef!!
}

val GetWatchEndpointConstructor = findMethodListDirect {
    findClass {
        matcher {
            addMethod {
                accessFlags(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR)
                returns("V")
                addEqString("get_watch")
            }
        }
    }.findMethod {
        matcher {
            accessFlags(AccessFlags.PROTECTED, AccessFlags.FINAL)
            returns("V")
            parameters()
        }
    }
}

internal object GuideEndpointConstructorFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("guide"),
)

internal object NextEndpointParentFingerprint : EndpointRequestBodyFingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("watchNextType"),
)

internal object PlayerEndpointParentFingerprint : EndpointRequestBodyFingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("dataExpiredForSeconds"),
)

@RequireAppVersion(maxVersion = "21.21.00")
internal object ReelCreateItemsEndpointConstructorFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/create_reel_items"),
)

internal object ReelItemWatchEndpointConstructorFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/reel_item_watch"),
)

internal object ReelWatchSequenceEndpointConstructorFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/reel_watch_sequence"),
)

internal object SearchRequestBuildParametersFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("searchFormData"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "toByteArray",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    )
)

internal object TranscriptEndpointConstructorFingerprint : EndpointRequestBodyFingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("get_transcript"),
)
