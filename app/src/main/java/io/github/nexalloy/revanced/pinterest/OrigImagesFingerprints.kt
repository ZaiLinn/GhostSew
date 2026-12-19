// Adapted from SysAdminDoc/HushPinterest (GPL-3.0): ui/OriginalImagesPatch.kt.
// Runtime discovery mirrors the build-time search, verified against the declared
// 14.45.0 APK:
//  - the collage image model is x43.d1 ("Image(largeInternal=" ... ", original="),
//    four renditions of x43.e1, chooser x43.d1.b() reading the large one first;
//  - the closeup builder is c92.a.a(uu)->List calling the size bucket uc2.a.a()
//    and two static (uu, uc2.a)->el helpers (vc2.a.a large, vc2.a.b other), with
//    the size set uc2.a.d() returning a fresh HashSet;
//  - the idea pin page lookups are vl0.a(kl0, String, String) and i0.h.s(ik0, ...),
//    both reading the page images map by the asked size;
//  - the network library follow-up is b80.a.a(response, exchange) (okhttp fork gk3)
//    and the Pinterest Cronet client loop is eh2.c0.intercept(chain).
package io.github.nexalloy.revanced.pinterest

import io.github.nexalloy.AllowAbstract
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.opcodeEnum
import io.github.nexalloy.morphe.writeRegister
import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.InstructionData
import org.luckypray.dexkit.result.MethodData

internal const val PINTEREST_ORIG_IMAGES_IMAGE_LABEL = "Image(largeInternal="
internal const val PINTEREST_ORIG_IMAGES_ORIGINAL_LABEL = ", original="
internal const val PINTEREST_ORIG_IMAGES_IMAGE_MODEL = "com.pinterest.api.model.el"
internal const val PINTEREST_ORIG_IMAGES_PROXY_AUTH =
    "Received HTTP_PROXY_AUTH (407) code while not using proxy"
internal const val PINTEREST_ORIG_IMAGES_FOLLOW_UP_LIMIT = "Too many follow-up requests: "
internal const val PINTEREST_ORIG_IMAGES_LOCATION = "Location"

/** The largest page size both page lookups name. */
internal const val PINTEREST_ORIG_IMAGES_LARGEST_PAGE_SIZE = "1200x"

/**
 * Each label the image model's description writes, with the rendition field it
 * reads after it. Ported from OriginalImagesPatch.imageLabels.
 */
private fun origImagesLabels(description: MethodData): LinkedHashMap<String, FieldData> {
    val labels = LinkedHashMap<String, FieldData>()
    var label: String? = null
    for (instruction in description.instructions ?: return labels) {
        val string = instruction.string
        if (string != null) label = string
        val field = instruction.fieldRef
        if (instruction.opcodeEnum == Opcode.IGET_OBJECT && field != null && label != null) {
            labels[label!!] = field
            label = null
        }
    }
    return labels
}

/** The image model's rendition description toString, which names all four renditions. */
internal val pinterestOrigImagesModelToString = findMethodDirect {
    findMethod { matcher {
        usingStrings(PINTEREST_ORIG_IMAGES_IMAGE_LABEL, PINTEREST_ORIG_IMAGES_ORIGINAL_LABEL)
    } }.single()
}

/**
 * The model's rendition chooser: its one instance method taking nothing and
 * answering a rendition, that reads all four and starts with the large one.
 * Verified in 14.45.0: x43.d1.b().
 */
internal val pinterestOrigImagesChooser = findMethodDirect {
    val description = pinterestOrigImagesModelToString()
    val labels = origImagesLabels(description)
    val large = labels[PINTEREST_ORIG_IMAGES_IMAGE_LABEL]
        ?: throw NoSuchElementException("image model has no large rendition")
    val renditions = labels.values.toSet()
    require(renditions.size == 4) { "image model no longer describes four renditions" }
    require(renditions.all {
        it.typeName == large.typeName && it.declaredClassName == description.declaredClassName
    }) { "image model renditions differ in kind" }
    val chooser = description.declaredClass!!.methods.single { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 && method.paramCount == 0 &&
            method.returnTypeName == large.typeName &&
            (method.instructions ?: emptyList()).mapNotNull { it.fieldRef }.toSet().containsAll(renditions)
    }
    require(chooser.instructions?.firstOrNull()?.fieldRef == large) {
        "image chooser no longer starts with the large rendition"
    }
    chooser
}

/** The model's original rendition field, which the chooser answers first while the switch is on. */
internal val pinterestOrigImagesOriginalRendition = findFieldDirect {
    origImagesLabels(pinterestOrigImagesModelToString())[PINTEREST_ORIG_IMAGES_ORIGINAL_LABEL]
        ?: throw NoSuchElementException("image model has no original rendition")
}

/** True when [method] invokes both of [helpers]. */
private fun origImagesInvokesBoth(method: MethodData, helpers: List<MethodData>): Boolean {
    val called = (method.instructions ?: return false).mapNotNull { it.methodRef?.descriptor }.toSet()
    return helpers.all { called.contains(it.descriptor) }
}

/**
 * The closeup boundary: [builder, largeHelper, sizeSet, imagesGetter] where the
 * builder is the static (pin)->List closeup helper caller, largeHelper the first
 * static (pin, bucket)->el helper it calls (the large image the closeup shows),
 * sizeSet the bucket's method answering a fresh HashSet of requested image sizes,
 * and imagesGetter the pin's images map getter. Verified in 14.45.0:
 * c92.a.a, vc2.a.a, uc2.a.d, uu.A5.
 */
internal val pinterestOrigImagesCloseup = findMethodListDirect {
    val helpers = findMethod { matcher {
        paramCount(2)
        returnType(PINTEREST_ORIG_IMAGES_IMAGE_MODEL)
    } }.filter { (it.accessFlags and DexAccessFlags.STATIC) != 0 }
    val sets = findMethod { matcher {
        paramCount(0)
        returnType("java.util.HashSet")
    } }
    val chains = sets.mapNotNull candidate@{ set ->
        // The bucket answers a new set each call, so the hook can add to the one it's handed.
        if ((set.accessFlags and DexAccessFlags.STATIC) != 0) return@candidate null
        val ins = set.instructions ?: return@candidate null
        if (ins.count { it.opcodeEnum == Opcode.RETURN_OBJECT } != 1) return@candidate null
        val first = ins.firstOrNull() ?: return@candidate null
        if (first.opcodeEnum != Opcode.NEW_INSTANCE ||
            first.classRef?.descriptor != "Ljava/util/HashSet;") return@candidate null
        val setRegister = first.registerOrNull(0) ?: return@candidate null
        if (ins.drop(1).any { it.writeRegister == setRegister }) return@candidate null
        if (ins.last().opcodeEnum != Opcode.RETURN_OBJECT || ins.last().registerOrNull(0) != setRegister) {
            return@candidate null
        }
        val bucket = set.declaredClass!!
        val pairs = helpers.filter { it.paramTypeNames[1] == bucket.name }
            .groupBy { it.declaredClassName }.values
            .filter { it.size == 2 && it[0].paramTypeNames[0] == it[1].paramTypeNames[0] }
        pairs.firstNotNullOfOrNull candidatePair@{ pair ->
            val pinType = pair[0].paramTypeNames[0]
            val builders = (pair[0].callers + pair[1].callers).distinct().filter { builder ->
                (builder.accessFlags and DexAccessFlags.STATIC) != 0 && builder.paramCount == 1 &&
                    builder.paramTypeNames[0] == pinType && builder.returnTypeName == "java.util.List" &&
                    origImagesInvokesBoth(builder, pair)
            }
            if (builders.size != 1) return@candidatePair null
            val builder = builders.single()
            val builderIns = builder.instructions ?: return@candidatePair null
            // The bucket getter: a static call answering the bucket itself.
            builderIns.mapNotNull { it.methodRef }.singleOrNull {
                it.declaredClassName == bucket.name && it.returnTypeName == bucket.name &&
                    it.paramTypeNames.isEmpty() && (it.accessFlags and DexAccessFlags.STATIC) != 0
            } ?: return@candidatePair null
            // The large image helper is the one the builder invokes first; it must be
            // handed the builder's own pin parameter, a register nothing writes.
            val firstInvoked = pair.minByOrNull { helper ->
                builderIns.indexOfFirst { it.methodRef?.descriptor == helper.descriptor }
            } ?: return@candidatePair null
            val invokeAt = builderIns.indexOfFirst { it.methodRef?.descriptor == firstInvoked.descriptor }
            if (invokeAt < 0) return@candidatePair null
            val pinRegister = builderIns[invokeAt].registerOrNull(0) ?: return@candidatePair null
            if (builderIns.any { it.writeRegister == pinRegister }) return@candidatePair null
            // The pin's images map getter, as the helper reads it.
            val imagesGetter = (firstInvoked.instructions ?: return@candidatePair null).mapNotNull { it.methodRef }
                .singleOrNull {
                    it.declaredClassName == pinType && it.paramTypeNames.isEmpty() &&
                        it.returnTypeName == "java.util.Map"
                } ?: return@candidatePair null
            listOf(builder, firstInvoked, set, imagesGetter)
        } ?: return@candidate null
    }
    chains.single()
}

/** A zero-arg instance call whose move-result writes [register], searching backwards from [fromIndex]. */
private class OrigImagesProducer(val method: MethodData, val invokeIndex: Int, val receiver: Int?)

private fun origImagesProducer(ins: List<InstructionData>, fromIndex: Int, register: Int): OrigImagesProducer? {
    for (i in fromIndex - 1 downTo 0) {
        if (ins[i].writeRegister != register) continue
        if (ins[i].opcodeEnum != Opcode.MOVE_RESULT_OBJECT) return null
        if (i == 0) return null
        val call = ins[i - 1]
        if (call.opcodeEnum != Opcode.INVOKE_VIRTUAL) return null
        val reference = call.methodRef ?: return null
        if (reference.paramTypeNames.isNotEmpty()) return null
        return OrigImagesProducer(reference, i - 1, call.registerOrNull(0))
    }
    return null
}

/**
 * Where the lookup reads the page's image map by the asked size: the map comes
 * from a zero-arg call on a value that comes from a zero-arg call on the page
 * parameter, and the asked size key register is never overwritten.
 * Verified in 14.45.0: kl0.q() -> jk0.d() -> Map; ik0.g() -> jk0.d() -> Map.
 */
private fun origImagesPageChain(lookup: MethodData): Pair<MethodData, MethodData>? {
    val ins = lookup.instructions ?: return null
    val readIndex = ins.indexOfFirst {
        it.opcodeEnum == Opcode.INVOKE_INTERFACE &&
            it.methodRef?.descriptor == "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;"
    }
    if (readIndex < 0) return null
    val read = ins[readIndex]
    val keyRegister = read.registerOrNull(1) ?: return null
    if (ins.take(readIndex).any { it.writeRegister == keyRegister }) return null
    val mapRegister = read.registerOrNull(0) ?: return null
    val map = origImagesProducer(ins, readIndex, mapRegister) ?: return null
    val holder = origImagesProducer(ins, map.invokeIndex, map.receiver ?: return null) ?: return null
    val pageRegister = holder.receiver ?: return null
    if (ins.any { it.writeRegister == pageRegister }) return null
    return holder.method to map.method
}

/**
 * The idea pin page image lookups: [lookup, pageImagesHolder, pageImagesMap] per
 * lookup, flattened in descriptor order. HushPinterest expected exactly two.
 * Verified in 14.45.0: vl0.a and i0.h.s with kl0.q/jk0.d and ik0.g/jk0.d.
 */
internal val pinterestOrigImagesPageLookups = findMethodListDirect {
    val lookups = findMethod { matcher {
        returnType("java.lang.String")
        paramCount(3)
        usingStrings(listOf(PINTEREST_ORIG_IMAGES_LARGEST_PAGE_SIZE), StringMatchType.Contains)
    } }.filter { lookup ->
        (lookup.accessFlags and DexAccessFlags.STATIC) != 0 &&
            lookup.paramTypeNames[1] == "java.lang.String" &&
            lookup.paramTypeNames[2] == "java.lang.String" &&
            origImagesPageChain(lookup) != null
    }.sortedBy { it.descriptor }
    if (lookups.size != 2) {
        throw NoSuchElementException("expected 2 idea pin page image lookups, found ${lookups.size}")
    }
    lookups.flatMap { lookup ->
        val (holder, map) = origImagesPageChain(lookup)!!
        listOf(lookup, holder, map)
    }
}

/**
 * The retry parts, all found before any hook goes in, in order
 * [stockFollowUp, cronetLoop, resolve, newBuilder, build, proceed]:
 * the network library's follow-up method (takes the response first, answers the
 * next request), the loop Pinterest's Cronet client runs (answers the response,
 * holds the chain), the address resolver, the request's builder factory and
 * build constructor, and the chain's proceed. Verified in 14.45.0: b80.a.a,
 * eh2.c0.intercept, gk3.d0.l, gk3.o0.a, gk3.o0.<init>(ap.t), gk3.e0.b.
 */
@get:AllowAbstract // proceed (gk3.e0.b) is an interface method invoked on the chain instance, not hooked.
internal val pinterestOrigImagesRetryParts = findMethodListDirect {
    val stock = findMethod { matcher {
        usingStrings(PINTEREST_ORIG_IMAGES_PROXY_AUTH)
    } }.single { it.paramTypeNames.size == 2 }
    val response = stock.paramTypeNames[0]
    val request = stock.returnTypeName
    val ins = stock.instructions ?: throw NoSuchElementException("follow-up has no code")
    val locationIndex = ins.indexOfFirst { it.string == PINTEREST_ORIG_IMAGES_LOCATION }
    if (locationIndex < 0) throw NoSuchElementException("follow-up names no Location")
    val resolve = ins.drop(locationIndex).mapNotNull { it.methodRef }.firstOrNull {
        it.paramTypeNames == listOf("java.lang.String") && it.declaredClassName == it.returnTypeName
    } ?: throw NoSuchElementException("no address resolver")
    val calls = ins.mapNotNull { it.methodRef }.distinct()
    val newBuilder = calls.single {
        it.declaredClassName == request && it.name != "<init>" && it.paramTypeNames.isEmpty()
    }
    val build = calls.single {
        it.declaredClassName == request && it.name == "<init>" &&
            it.paramTypeNames == listOf(newBuilder.returnTypeName)
    }
    val loop = findMethod { matcher {
        usingStrings(PINTEREST_ORIG_IMAGES_LOCATION, PINTEREST_ORIG_IMAGES_FOLLOW_UP_LIMIT)
    } }.filter { it.returnTypeName == response }.single()
    if (loop.paramTypeNames.size != 1) throw NoSuchElementException("Cronet loop holds no single chain")
    val proceed = (loop.instructions ?: throw NoSuchElementException("Cronet loop has no code"))
        .mapNotNull { it.methodRef }.single {
            it.declaredClassName == loop.paramTypeNames[0] &&
                it.paramTypeNames == listOf(request) && it.returnTypeName == response
        }
    listOf(stock, loop, resolve, newBuilder, build, proceed)
}

/**
 * The retry fields, in order [status, answered, address, builderAddress]: the
 * response's status int and the request it answers, the request's resolved
 * address, and the builder field the redirect path writes the resolved address
 * into right before it builds the next request.
 */
internal val pinterestOrigImagesRetryFields = findFieldListDirect {
    val stock = findMethod { matcher {
        usingStrings(PINTEREST_ORIG_IMAGES_PROXY_AUTH)
    } }.single { it.paramTypeNames.size == 2 }
    val response = stock.paramTypeNames[0]
    val request = stock.returnTypeName
    val ins = stock.instructions ?: throw NoSuchElementException("follow-up has no code")
    val locationIndex = ins.indexOfFirst { it.string == PINTEREST_ORIG_IMAGES_LOCATION }
    if (locationIndex < 0) throw NoSuchElementException("follow-up names no Location")
    val resolve = ins.drop(locationIndex).mapNotNull { it.methodRef }.firstOrNull {
        it.paramTypeNames == listOf("java.lang.String") && it.declaredClassName == it.returnTypeName
    } ?: throw NoSuchElementException("no address resolver")
    val fields = ins.mapNotNull { it.fieldRef }.distinct()
    val status = fields.single { it.declaredClassName == response && it.typeName == "int" }
    val answered = fields.single { it.declaredClassName == response && it.typeName == request }
    val address = fields.single { it.declaredClassName == request && it.typeName == resolve.declaredClassName }
    val newBuilder = ins.mapNotNull { it.methodRef }.distinct().single {
        it.declaredClassName == request && it.name != "<init>" && it.paramTypeNames.isEmpty()
    }
    val loop = findMethod { matcher {
        usingStrings(PINTEREST_ORIG_IMAGES_LOCATION, PINTEREST_ORIG_IMAGES_FOLLOW_UP_LIMIT)
    } }.filter { it.returnTypeName == response }.single()
    val loopIns = loop.instructions ?: throw NoSuchElementException("Cronet loop has no code")
    val builderAddress = loopIns.indices.mapNotNull { i ->
        val at = loopIns[i]
        if (at.opcodeEnum == Opcode.NEW_INSTANCE && at.classRef?.name == request) {
            val previous = loopIns.getOrNull(i - 1)
            if (previous != null && previous.opcodeEnum == Opcode.IPUT_OBJECT) previous.fieldRef else null
        } else null
    }.distinct().single { it.declaredClassName == newBuilder.returnTypeName }
    listOf(status, answered, address, builderAddress)
}
