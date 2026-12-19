/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5217
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.collapseall

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.literal
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.resourceLiteral
import io.github.nexalloy.morphe.string

/**
 * Space between the buttons of [ActionBarCommentRowFingerprint], in dp.
 */
internal const val ACTION_BAR_BUTTON_SPACING = 6f

/**
 * Action bar of the post page. Its third parameter is the click handler of the comment button.
 */
@StrictQuery
internal object PostActionBarFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "L",
        "Lkotlin/jvm/functions/Function1;",
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "L",
        "I",
    ),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "action_repost_on_reddit"),
    ),
)

/**
 * Static initializer of the class that draws the action bar buttons.
 * The matched field holds the test tags of the comment button.
 */
internal object ActionBarCommentButtonFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("actionBar_comment_button"),
        opcode(Opcode.SPUT_OBJECT, location = MatchAfterWithin(5)),
    ),
)

private fun drawCommentButtonFilters() = listOf(
    fieldAccess(
        reference = { ActionBarCommentButtonFingerprint.instructionMatches[1].instruction.fieldRef!! },
        opcode = Opcode.SGET_OBJECT,
    ),
    methodCall(
        definingClass = "this",
        returnType = "V",
        location = MatchAfterWithin(10),
    ),
)

/**
 * Draws a comment button of the action bar. The comment button is drawn by the rows of
 * [ActionBarCommentButtonGroupFingerprint] and [ActionBarCommentRowFingerprint],
 * and by the action bar refresh variant.
 */
internal object DrawCommentButtonFingerprint : Fingerprint(
    classFingerprint = ActionBarCommentButtonFingerprint,
    filters = drawCommentButtonFilters(),
)

internal val drawCommentButtonCallers = findMethodListDirect {
    DrawCommentButtonFingerprint.matchAll().map { it.method }
}

internal val drawCommentButtonCallees = findMethodListDirect {
    DrawCommentButtonFingerprint.matchAll().map { it.instructionMatches[1].instruction.methodRef!! }
}

/**
 * Draws the comment button in its own row, then a fixed width spacer before each next button.
 */
@StrictQuery
internal object ActionBarCommentRowFingerprint : Fingerprint(
    classFingerprint = ActionBarCommentButtonFingerprint,
    filters = drawCommentButtonFilters() + listOf(
        literal(ACTION_BAR_BUTTON_SPACING, location = MatchAfterWithin(12)),
        // Modifier.width(dp)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L",
            location = MatchAfterWithin(3),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Spacer(composer, modifier)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L"),
            returnType = "V",
            location = MatchAfterWithin(3),
        ),
    ),
)

internal val actionBarWidthModifierMethod = findMethodDirect {
    ActionBarCommentRowFingerprint.instructionMatches[3].instruction.methodRef!!
}

internal val actionBarSpacerMethod = findMethodDirect {
    ActionBarCommentRowFingerprint.instructionMatches[5].instruction.methodRef!!
}

/**
 * Draws the comment button in the action bar with weighted gaps.
 * The group of each next button draws a weighted spacer before the button.
 */
@StrictQuery
internal object ActionBarCommentButtonGroupFingerprint : Fingerprint(
    classFingerprint = ActionBarCommentButtonFingerprint,
    filters = drawCommentButtonFilters() + listOf(
        // startReplaceGroup(key)
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterWithin(2),
        ),
        // Weighted spacer(composer, changed)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "this",
            parameters = listOf("L", "I"),
            returnType = "V",
            location = MatchAfterWithin(5),
        ),
        // endReplaceGroup()
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Z"),
            returnType = "V",
        ),
    ),
)

internal val actionBarStartGroupMethod = findMethodDirect {
    ActionBarCommentButtonGroupFingerprint.instructionMatches[2].instruction.methodRef!!
}

internal val actionBarWeightedSpacerMethod = findMethodDirect {
    ActionBarCommentButtonGroupFingerprint.instructionMatches[3].instruction.methodRef!!
}

internal val actionBarEndGroupMethod = findMethodDirect {
    ActionBarCommentButtonGroupFingerprint.instructionMatches[4].instruction.methodRef!!
}

private object ModifierCompanionToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("Modifier"),
    ),
)

/**
 * Creates the empty Modifier.
 */
@StrictQuery
internal object ModifierCompanionFingerprint : Fingerprint(
    classFingerprint = ModifierCompanionToStringFingerprint,
    name = "<clinit>",
    filters = listOf(
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this"),
    ),
)

internal val emptyModifierField = findFieldDirect {
    ModifierCompanionFingerprint.instructionMatches.first().instruction.fieldRef!!
}

internal object ActionBarActionToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("ActionBarAction(contentDescription="),
    ),
)

/**
 * Constructor of an action bar button. The matched field is the click handler.
 */
@StrictQuery
internal object ActionBarActionConstructorFingerprint : Fingerprint(
    classFingerprint = ActionBarActionToStringFingerprint,
    name = "<init>",
    parameters = listOf(
        "Ljava/lang/String;",
        "L",
        "L",
        "Z",
        "Lkotlin/jvm/functions/Function0;",
        "J",
        "I",
    ),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Lkotlin/jvm/functions/Function0;"),
    ),
)

internal val actionBarActionOnClickField = findFieldDirect {
    ActionBarActionConstructorFingerprint.instructionMatches.first().instruction.fieldRef!!
}

internal object IconToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("Icon(resourceId="),
    ),
)

/**
 * Icon constructor (size, resource id, flag).
 */
@StrictQuery
internal object IconConstructorFingerprint : Fingerprint(
    classFingerprint = IconToStringFingerprint,
    name = "<init>",
    parameters = listOf("J", "I", "Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN),
        fieldAccess(opcode = Opcode.IPUT_WIDE),
    ),
)

internal val iconFlagField = findFieldDirect {
    IconConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val iconSizeField = findFieldDirect {
    IconConstructorFingerprint.instructionMatches[1].instruction.fieldRef!!
}

/**
 * Comment tree store (RedditCommentTreeStore) method that returns the position of a comment.
 */
@StrictQuery
internal object CommentTreeIndexOfFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/tree/",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = "this",
            location = MatchAfterWithin(3),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/util/List;",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val commentTreeStateField = findFieldDirect {
    CommentTreeIndexOfFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val commentTreeGetLoadedStateMethod = findMethodDirect {
    CommentTreeIndexOfFingerprint.instructionMatches[1].instruction.methodRef!!
}

internal val commentTreeVisibleIdsField = findFieldDirect {
    CommentTreeIndexOfFingerprint.instructionMatches[4].instruction.fieldRef!!
}

/**
 * Comment tree store method that returns a loaded comment by id.
 */
internal object CommentTreeGetCommentFingerprint : Fingerprint(
    classFingerprint = CommentTreeIndexOfFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Lcom/reddit/domain/model/IComment;",
    parameters = listOf("Ljava/lang/String;"),
)

/**
 * Comment tree store method that applies an operation, such as collapsing a comment:
 * `static void apply(RedditCommentTreeStore store, Operation operation)`
 */
@StrictQuery
internal object CommentTreeApplyOperationFingerprint : Fingerprint(
    classFingerprint = CommentTreeIndexOfFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L"),
    filters = listOf(
        methodCall(smali = "Lkotlin/jvm/internal/Intrinsics;->areEqual(Ljava/lang/Object;Ljava/lang/Object;)Z"),
    ),
)

internal object CollapseCommentOperationToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("CollapseComment(kindWithId="),
    ),
)

internal object ExpandCommentOperationToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("ExpandComment(kindWithId="),
    ),
)
