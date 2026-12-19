package io.github.nexalloy.morphe.youtube.interaction.commentsearch

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.resourceLiteral
import io.github.nexalloy.morphe.string

/**
 * Entity mutation payload parser. The single field holds the entity type, and the method
 * returns its payload bytes.
 */
internal object EntityMutationPayloadFingerprint : Fingerprint(
    returnType = "[B",
    filters = listOf(string("There can be only one field in EntityMutationPayload"))
)

/**
 * Inner method that extracts the entity bytes from the mutation payload passed to the
 * parser. Used to read the entity type off the payload tag at runtime.
 */
val entityMutationBytesMethod = findMethodDirect {
    val method = EntityMutationPayloadFingerprint()
    method.instructions.mapNotNull { it.methodRef }.distinct().single {
        it.declaredClass!!.descriptor == method.paramTypes.single().descriptor &&
            it.returnType!!.descriptor == "[B" && it.paramTypes.isEmpty()
    }
}

/**
 * Sets up the header of an engagement panel, such as the comments panel.
 * The first parameter is the layout of the panel, which holds its header.
 */
internal object PanelSubheaderFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "panel_header"),
        resourceLiteral(ResourceType.ID, "close_button"),
        resourceLiteral(ResourceType.ID, "panel_subheader"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, name = "removeAllViews")
    )
)
