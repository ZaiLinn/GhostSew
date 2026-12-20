package io.github.nexalloy.revanced.twitter.timeline

import io.github.nexalloy.AllowAbstract
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.getTypeNameCompat
import io.github.nexalloy.morphe.string
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.matchers.MethodMatcher
import org.luckypray.dexkit.result.MethodData

/**
 * Fingerprints for the X (Twitter) timeline item pipeline. Every anchor is a decompiled
 * `toString` literal or a server-driven feature-switch key, which R8 keeps verbatim;
 * none of them depends on an obfuscated class, field or method name.
 */

/**
 * The timeline scope enum (12.46.1: com.x.models.timelines.u), whose static initializer
 * references the constant names of the home and conversation scopes.
 */
internal object XScopeEnumInitFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("RANKED_FOLLOWING"),
        string("HOME_SUBSCRIBED"),
    ),
)

/** The raw timeline post item (12.46.1: com.x.models.timelines.items.k1). */
internal object XRawPostToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(string("UrtTimelinePost(postResult=")),
)

/** The promoted post metadata (12.46.1: com.x.models.ef). */
internal object XPromotedMetadataToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(string("TimelinePromotedMetadata(impressionId=")),
)

/** The timeline module (12.46.1: com.x.models.timelines.items.a1). */
internal object XTimelineModuleToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(string("UrtTimelineModule(innerContent=")),
)

// X 12.48 adds module metadata and secondary constructors. Resolve the constructor
// from the timeline model and read fields in assignment order, including repeated types.
internal val xTimelineModuleConstructor = findMethodDirect {
    val model = XTimelineModuleToStringFingerprint.run().declaredClass!!
    model.methods.single { method ->
        method.name == "<init>" &&
            method.paramTypeNames.firstOrNull() == "java.util.List" &&
            method.moduleParameterFields().map { it.typeName } == method.paramTypeNames
    }
}

internal val xTimelineModuleFields = findFieldListDirect {
    xTimelineModuleConstructor().moduleParameterFields()
}

private fun MethodData.moduleParameterFields() = instructions.asSequence()
    .filter { it.opcode in Opcode.IPUT.opCode..Opcode.IPUT_SHORT.opCode }
    .mapNotNull { it.fieldRef }
    .filter { it.declaredClass.descriptor == declaredClass?.descriptor }
    .distinctBy { it.descriptor }
    .take(paramTypeNames.size)
    .toList()

/** The timeline module item wrapper (12.46.1: com.x.models.timelines.items.e1). */
internal object XModuleItemToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(string("UrtTimelineModuleItem(item=")),
)

/**
 * The home timeline batch boundary (12.46.1: com.x.urt.w0.Z), which post-processes every
 * completed home data batch before it reaches the timeline state. The method body reads
 * the sports post context spacing feature switches, which are the only methods in the
 * host that reference all of these keys together.
 */
internal object XHomeBatchFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    parameters = { listOf("Ljava/util/List;") },
    filters = listOf(
        string("x_sports_post_context_enabled"),
        string("x_sports_post_context_min_spacing"),
    ),
)

/**
 * The constructor of the paged timeline state (12.46.1: com.x.urt.x3), which holds the
 * scope, the immutable entry list and two paging flags. The first parameter is the scope
 * enum, the second an immutable persistent list and the last two booleans.
 */
internal object XCommentStateConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = {
        listOf(
            xScopeEnumDescriptor(),
            "Lkotlinx/collections/immutable/",
            "L",
            "Z",
            "Z",
        )
    },
)

/**
 * The conversation data boundary (12.46.1: com.x.postdetail.r.W), the only host method
 * that transforms the paged timeline state into the next state of the same type.
 */
internal val xCommentBoundaryMethod = findMethodDirect {
    val stateDescriptor = XCommentStateConstructorFingerprint.run().declaredClass!!.descriptor
    // DexKit matches type names, not descriptors.
    val stateName = getTypeNameCompat(stateDescriptor)
        ?: stateDescriptor.removePrefix("L").removeSuffix(";").replace('/', '.')
    val methodMatcher = MethodMatcher().paramCount(1).addParamType(stateName)
    methodMatcher.returnType = stateName
    val matches = findMethod { matcher(methodMatcher) }.distinctBy { it.descriptor }
    matches.singleOrNull() ?: throw IllegalStateException(
        "Expected 1 X conversation boundary, found ${matches.size}: ${matches.joinToString { it.descriptor }}"
    )
}

/**
 * Resolves the descriptor of the timeline scope enum through [XScopeEnumInitFingerprint].
 * The fingerprint is evaluated lazily inside whatever DexKit query needs the descriptor.
 */
context(bridge: DexKitBridge)
internal fun xScopeEnumDescriptor(): String =
    XScopeEnumInitFingerprint.run().declaredClass!!.descriptor

// Both converters return nullable items. Filtering here also covers profile and search pages.
private const val ITEMS = "Lcom/x/models/timelines/items/"
private const val FRAGMENT = "Lcom/x/android/main/fragment/"
private const val MODEL = "Lcom/x/models/"

internal object XConvertItem : Fingerprint(
    isStatic = true, returnType = ITEMS,
    parameters = listOf(FRAGMENT, MODEL, "J", "Ljava/lang/String;", MODEL),
    strings = listOf("POLITICAL", "SEE_MORE"),
)

internal object XConvertEntry : Fingerprint(
    isStatic = true, returnType = ITEMS,
    parameters = listOf(FRAGMENT, MODEL),
    filters = listOf(
        methodCall(definingClass = { XTimelineModuleToStringFingerprint.run().declaredClass!!.descriptor },
            name = "<init>"),
    ),
)

@get:AllowAbstract
internal val xEntryId = findMethodDirect {
    val type = XConvertItem.run().returnType!!
    check(type == XConvertEntry.run().returnType)
    type.methods.single { it.paramTypeNames.isEmpty() && it.returnTypeName == "java.lang.String" }
}

internal object XTimelineUser : Fingerprint(
    definingClass = ITEMS, name = "toString", strings = listOf("UrtTimelineUser(user="),
)

internal object XTimelineTrend : Fingerprint(
    definingClass = ITEMS, name = "toString", strings = listOf("UrtTimelineTrend(timelineTrend="),
)

internal object XTrend : Fingerprint(
    definingClass = MODEL, name = "toString", strings = listOf("TimelineTrend(thumbnailImageUrl="),
)

private fun MethodData.fieldOfType(model: MethodData) =
    declaredClass!!.fields.single { it.typeName == model.declaredClassName }

internal val xUserPromotion = findFieldDirect { XTimelineUser.run().fieldOfType(XPromotedMetadataToStringFingerprint.run()) }
internal val xTrendPromotion = findFieldDirect { XTrend.run().fieldOfType(XPromotedMetadataToStringFingerprint.run()) }
internal val xTrendModel = findFieldDirect { XTimelineTrend.run().fieldOfType(XTrend.run()) }
