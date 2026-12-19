/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.customfeeds

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.reddit.layout.hide.CommunityDrawerBindListFingerprint
import io.github.nexalloy.morphe.reddit.layout.hide.CommunityDrawerBuilderFingerprint
import org.luckypray.dexkit.DexKitBridge

private fun DexKitBridge.drawerPresenterDescriptor(): String =
    CommunityDrawerBindListFingerprint.instructionMatches.first().instruction.fieldRef!!.declaredClass.descriptor

/**
 * Presenter constructor that creates the Custom Feeds row.
 */
internal object CustomFeedsRowFieldFingerprint : Fingerprint(
    definingClass = { drawerPresenterDescriptor() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = { "V" },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/screens/drawer/community/GenericPredefinedUiModelType;",
            name = "CUSTOM_FEEDS"
        ),
        // Field of the row.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this"
        )
    )
)

internal val customFeedsRowField = findFieldDirect {
    CustomFeedsRowFieldFingerprint.instructionMatches.last().instruction.fieldRef!!
}

/**
 * Presenter method that adds the Custom Feeds row to the Communities section,
 * before the communities if the row is a favorite and after them otherwise.
 */
internal object CustomFeedsCommunitiesFingerprint : Fingerprint(
    definingClass = { drawerPresenterDescriptor() },
    returnType = { "V" },
    filters = listOf(
        fieldAccess(
            reference = { CustomFeedsRowFieldFingerprint.instructionMatches.last().instruction.fieldRef!! },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z", location = MatchAfterImmediately()),
        fieldAccess(
            reference = { CustomFeedsRowFieldFingerprint.instructionMatches.last().instruction.fieldRef!! },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(smali = "Ljava/util/List;->add(Ljava/lang/Object;)Z", location = MatchAfterImmediately())
    )
)

/**
 * Presenter method that adds the Favorites section,
 * with the Custom Feeds row first if the row is a favorite.
 */
internal object CustomFeedsFavoritesFingerprint : Fingerprint(
    definingClass = { drawerPresenterDescriptor() },
    returnType = { "V" },
    parameters = { listOf() },
    filters = listOf(
        fieldAccess(
            reference = { CustomFeedsRowFieldFingerprint.instructionMatches.last().instruction.fieldRef!! },
            opcode = Opcode.IGET_OBJECT
        ),
        // Kotlin plus(element, collection), which puts the row first.
        methodCall(
            parameters = listOf("Ljava/lang/Object;", "Ljava/util/Collection;"),
            returnType = "Ljava/util/ArrayList;",
            location = MatchAfterImmediately()
        ),
        // Adds the Favorites section.
        methodCall(reference = { CommunityDrawerBuilderFingerprint() })
    )
)
