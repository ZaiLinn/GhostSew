/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

@file:Suppress("SpellCheckingInspection")

package io.github.nexalloy.morphe.youtube.layout.miniplayer

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.literal
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.newInstance
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.resourceLiteral
import io.github.nexalloy.morphe.string
import org.luckypray.dexkit.DexKitBridge

internal const val MINIPLAYER_MODERN_FEATURE_KEY = 45622882L
internal const val MINIPLAYER_DOUBLE_TAP_FEATURE_KEY = 45628823L
internal const val MINIPLAYER_INITIAL_SIZE_FEATURE_KEY = 45640023L
internal const val MINIPLAYER_DISABLED_FEATURE_KEY = 45657015L
internal const val MINIPLAYER_DISABLED_SEARCH_FEATURE_KEY = 45649493L
internal const val MINIPLAYER_DRAG_DROP_FEATURE_KEY = 45628752L
internal const val MINIPLAYER_ANIMATED_EXPAND_FEATURE_KEY = 45644360L
internal const val MINIPLAYER_HORIZONTAL_DRAG_FEATURE_KEY = 45658112L
internal const val MINIPLAYER_ROUNDED_CORNERS_FEATURE_KEY = 45652224L
internal const val MINIPLAYER_MODERN_FEATURE_LEGACY_KEY = 45630429L

private val miniplayerRoundedCornersFilters = listOf(
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        smali = "Landroid/view/View;->setClipToOutline(Z)V",
    ),
    methodCall(
        opcode = Opcode.INVOKE_VIRTUAL,
        smali = "Landroid/view/View;->setOutlineProvider(Landroid/view/ViewOutlineProvider;)V",
    ),
)

/** 21.45+ */
internal object MiniplayerRoundedCornersFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Z", "Z"),
    filters = miniplayerRoundedCornersFilters,
)

/** 21.44. */
@RequireAppVersion(minVersion = "21.44.0", maxVersion = "21.44.99")
internal object MiniplayerRoundedCorners2144Fingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Z"),
    filters = miniplayerRoundedCornersFilters,
)

/** 21.30 - 21.43. */
@RequireAppVersion(minVersion = "21.30.0", maxVersion = "21.43.99")
internal object MiniplayerRoundedCornersLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "L"),
    filters = miniplayerRoundedCornersFilters,
)

@StrictQuery
internal object MiniplayerDragAndDropFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/View;", "Landroid/view/MotionEvent;"),
    filters = listOf(
        opcode(opcode = Opcode.SUB_FLOAT_2ADDR),
        opcode(opcode = Opcode.APUT, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.AGET, location = MatchAfterImmediately()),
        opcode(opcode = Opcode.AGET, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/MotionEvent;->getActionMasked()I",
            location = MatchAfterImmediately(),
        ),
        opcode(opcode = Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    ),
)

/**
 * Rect of the miniplayer when it is dragged. The second instruction match is the
 * field of the previous rect, which is in the class of the miniplayer drag controller.
 */
@StrictQuery
internal object MiniplayerRectDragFieldsNameFingerprint : Fingerprint(
    filters = listOf(
        opcode(opcode = Opcode.IF_GEZ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately(),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->width()I",
            location = MatchAfterImmediately(),
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately(),
        ),
        opcode(
            opcode = Opcode.NEG_INT,
            location = MatchAfterImmediately(),
        ),
        opcode(
            opcode = Opcode.GOTO,
            location = MatchAfterImmediately(),
        ),
        fieldAccess(
            opcode = Opcode.IGET,
            type = "I",
            location = MatchAfterImmediately(),
        ),
    ),
)

/** Class that positions the floating miniplayer. */
context(bridge: DexKitBridge)
internal fun miniplayerControllerType(): String =
    MiniplayerRectDragFieldsNameFingerprint.instructionMatches[1].instruction.fieldRef!!.declaredClass.descriptor

val miniplayerPreviousRectField = findFieldDirect {
    MiniplayerRectDragFieldsNameFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal object MiniplayerAnimatedExpandFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        opcode(opcode = Opcode.IF_NE),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "L",
            location = MatchAfterImmediately(),
        ),
        opcode(opcode = Opcode.MOVE, location = MatchAfterWithin(7)),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "L",
            location = MatchAfterWithin(7),
        ),
    ),
)

@StrictQuery
val miniplayerAnimatedExpandCornerField = findFieldDirect {
    MiniplayerAnimatedExpandFingerprint.instructionMatches[1].instruction.fieldRef!!
}

val miniplayerAnimatedExpandResetMethod = findMethodDirect {
    val match = MiniplayerAnimatedExpandFingerprint.match()
    val startIndex = match.instructionMatches[1].index
    val endIndex = match.instructionMatches.last().index
    val instructions = match.method.instructions.toList()
    instructions.subList(startIndex, endIndex)
        .firstNotNullOf { ins ->
            ins.methodRef?.takeIf { it.paramCount == 0 && it.returnTypeName == "void" }
        }
}

@StrictQuery
internal object MiniplayerHorizontalDragPlaybackFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/animation/ValueAnimator;->addUpdateListener(Landroid/animation/ValueAnimator$AnimatorUpdateListener;)V",
        ),
        opcode(
            opcode = Opcode.NEW_INSTANCE,
            location = MatchAfterWithin(4),
        ),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            location = MatchAfterWithin(4),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/animation/ValueAnimator;->addListener(Landroid/animation/Animator$AnimatorListener;)V",
            location = MatchAfterWithin(4),
        ),
        opcode(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(4),
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Ljava/lang/Object;",
            location = MatchAfterWithin(4),
        ),
    ),
)

internal object MiniplayerHorizontalDragAnimationEndFingerprint : Fingerprint(
    definingClass = {
        MiniplayerHorizontalDragPlaybackFingerprint.instructionMatches[2].instruction.methodRef!!.declaredClass!!.descriptor
    },
    name = "onAnimationEnd",
    filters = listOf(
        methodCall(
            definingClass = { miniplayerControllerType() },
            parameters = listOf(),
            returnType = "V",
        ),
    ),
)

val miniplayerHorizontalDragControllerField = findFieldDirect {
    val controllerDesc = miniplayerControllerType()
    MiniplayerHorizontalDragAnimationEndFingerprint().instructions
        .firstNotNullOf { ins -> ins.fieldRef?.takeIf { it.typeSign == controllerDesc } }
}

val miniplayerHorizontalDragUpdateCornerMethod = findMethodDirect {
    MiniplayerHorizontalDragAnimationEndFingerprint.instructionMatches.first().instruction.methodRef!!
}

internal object MiniplayerHorizontalRepositionFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Rect;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "Landroid/graphics/Rect;",
            name = "left",
        ),
    ),
)

val miniplayerHorizontalRepositionAspectRatioMethods = findMethodListDirect {
    MiniplayerHorizontalRepositionFingerprint().instructions
        .mapNotNull { it.methodRef }
        .filter { method ->
            method.returnTypeName == "void" &&
                method.paramTypeNames == listOf("float", "android.graphics.Rect", "android.graphics.Rect")
        }
        .distinctBy { it.descriptor }
}

internal object MiniplayerOffscreenRectValidatorFingerprint : Fingerprint(
    parameters = listOf("I", "I", "I"),
    filters = listOf(
        opcode(opcode = Opcode.IGET_OBJECT),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately(),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->centerX()I",
            location = MatchAfterImmediately(),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/graphics/Rect;->centerY()I",
            location = MatchAfterWithin(3),
        ),
        newInstance(type = "Landroid/graphics/Point;", location = MatchAfterWithin(3)),
    ),
)

internal object MiniplayerOffscreenHandlerFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I", "I", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/graphics/Rect;"),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, smali = "Landroid/graphics/Rect;->set(IIII)V"),
    ),
)

val miniplayerRectField = findFieldDirect {
    MiniplayerOffscreenHandlerFingerprint.instructionMatches.first().instruction.fieldRef!!
}

/** 21.45 and lower. */
internal object MiniplayerSnapToCornerLegacyFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf("L"),
            returnType = "Landroid/graphics/Rect;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterWithin(5),
        ),
        methodCall(
            smali = "Landroid/animation/ValueAnimator;->start()V",
            location = MatchAfterWithin(10),
        ),
    ),
)

/** 21.46+. */
@RequireAppVersion(minVersion = "21.46.0")
internal object MiniplayerSnapToCornerFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf("L"),
            returnType = "Landroid/graphics/Rect;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf("Landroid/graphics/Rect;", "Z", "Z"),
            returnType = "V",
            location = MatchAfterWithin(5),
        ),
    ),
)

val miniplayerLegacyCornerRectMethod = findMethodDirect {
    MiniplayerSnapToCornerLegacyFingerprint.instructionMatches.first().instruction.methodRef!!
}

@get:RequireAppVersion(minVersion = "21.46.0")
val miniplayerCornerRectMethod = findMethodDirect {
    MiniplayerSnapToCornerFingerprint.instructionMatches.first().instruction.methodRef!!
}

@StrictQuery
internal object MiniplayerAnimateToFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/Rect;",
        ),
        methodCall(
            smali = "Landroid/graphics/Rect;->set(Landroid/graphics/Rect;)V",
            location = MatchAfterWithin(3),
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/animation/ValueAnimator;",
            location = MatchAfterWithin(5),
        ),
        methodCall(
            smali = "Landroid/animation/ValueAnimator;->isRunning()Z",
            location = MatchAfterImmediately(),
        ),
        methodCall(smali = "Landroid/animation/ValueAnimator;->start()V"),
    ),
)

val miniplayerDestinationRectField = findFieldDirect {
    MiniplayerAnimateToFingerprint.instructionMatches[0].instruction.fieldRef!!
}

val miniplayerAnimatorField = findFieldDirect {
    MiniplayerAnimateToFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal object MiniplayerLayoutFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "Landroid/graphics/Rect;",
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf("Landroid/graphics/Rect;"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
    ),
)

val miniplayerLayoutRectMethod = findMethodDirect {
    MiniplayerLayoutFingerprint.instructionMatches[0].instruction.methodRef!!
}

@StrictQuery
internal object MiniplayerBottomBarChangeFingerprint : Fingerprint(
    definingClass = { miniplayerControllerType() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = $$"Lj$/util/Optional;",
        ),
        checkCast("Landroid/graphics/Rect;"),
    ),
)

internal object MiniplayerFlingFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->atan2(DD)D"),
        literal(-135.0),
        methodCall(smali = $$"Lj$/util/Optional;->empty()Lj$/util/Optional;"),
    ),
)

internal object NextGenWatchLayoutOnInterceptTouchEventFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    name = "onInterceptTouchEvent",
    parameters = listOf("Landroid/view/MotionEvent;"),
)

private const val RECYCLER_VIEW_CLASS_TYPE = "Landroid/support/v7/widget/RecyclerView;"

internal object ListLayoutChangeFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(RECYCLER_VIEW_CLASS_TYPE),
    filters = listOf(
        methodCall(definingClass = RECYCLER_VIEW_CLASS_TYPE, name = "getWidth"),
        methodCall(definingClass = RECYCLER_VIEW_CLASS_TYPE, name = "getHeight", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(2)),
        methodCall(parameters = listOf(RECYCLER_VIEW_CLASS_TYPE), returnType = "V", location = MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z", location = MatchAfterImmediately()),
    ),
)

val listLayoutPendingField = findFieldDirect {
    ListLayoutChangeFingerprint.instructionMatches[8].instruction.fieldRef!!
}

val listLayoutWidthField = findFieldDirect {
    ListLayoutChangeFingerprint.instructionMatches[3].instruction.fieldRef!!
}

val listLayoutHeightField = findFieldDirect {
    ListLayoutChangeFingerprint.instructionMatches[4].instruction.fieldRef!!
}

private object MiniplayerModernViewParentFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("player_overlay_modern_mini_player_controls"),
    ),
)

internal object MiniplayerModernCloseButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_close"),
        checkCast("Landroid/widget/ImageView;"),
    ),
)

internal object MiniplayerModernExpandButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_expand"),
        checkCast("Landroid/widget/ImageView;"),
    ),
)

internal object MiniplayerModernActionButtonFingerprint : Fingerprint(
    classFingerprint = MiniplayerModernViewParentFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "modern_miniplayer_overlay_action_button"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterWithin(5)),
    ),
)

val miniplayerModernButtonWrapperViewField = findFieldDirect {
    MiniplayerModernActionButtonFingerprint().returnType!!
        .fields
        .first { it.typeSign == "Landroid/view/View;" }
}

internal object MiniplayerSetIconsFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Landroid/graphics/drawable/Drawable;",
        filters = listOf(
            resourceLiteral(ResourceType.DIMEN, "shadow_icon_offset_x"),
            resourceLiteral(ResourceType.DIMEN, "shadow_icon_offset_y"),
        ),
    ),
    returnType = "V",
    parameters = listOf("Landroid/graphics/drawable/Drawable;", "I"),
    filters = listOf(
        methodCall(smali = "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V"),
    ),
)

/** 21.43+ */
internal object ShowMiniplayerCommandFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            literal(164817L),
            literal(121253L),
        ),
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "Ljava/util/Map;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            returnType = "Z",
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT,
            location = MatchAfterImmediately(),
        ),
        opcode(
            opcode = Opcode.IF_EQZ,
            location = MatchAfterImmediately(),
        ),
    ),
)

val showMiniplayerCommandResumeCheckMethod = findMethodDirect {
    ShowMiniplayerCommandFingerprint.instructionMatches[0].instruction.methodRef!!
}

internal object MiniplayerControlsFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "controls_layout"),
        checkCast("Landroid/view/ViewGroup;", location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Landroid/view/ViewGroup;", location = MatchAfterImmediately()),
    ),
)

val miniplayerControlsLayoutField = findFieldDirect {
    MiniplayerControlsFingerprint.instructionMatches.last().instruction.fieldRef!!
}

internal object MiniplayerControlsVisibilityFingerprint : Fingerprint(
    classFingerprint = MiniplayerControlsFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = $$"Landroid/view/ViewGroup;->getLayoutParams()Landroid/view/ViewGroup$LayoutParams;",
        ),
        literal(8),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            smali = "Landroid/view/ViewGroup;->setVisibility(I)V",
            location = MatchAfterImmediately(),
        ),
    ),
)

internal object MiniplayerContainerMeasureFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    name = "onMeasure",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Landroid/graphics/Rect;",
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/view/View;", location = MatchAfterImmediately()),
    ),
)

internal object MiniplayerContainerVisibilityFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = { MiniplayerContainerMeasureFingerprint.instructionMatches[7].instruction.fieldRef!! }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Landroid/view/View;", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Landroid/view/View;", "Z"),
            returnType = "V",
            location = MatchAfterWithin(10),
        ),
    ),
)

val miniplayerContainerVisibilityHelperMethod = findMethodDirect {
    MiniplayerContainerVisibilityFingerprint.instructionMatches.last().instruction.methodRef!!
}

internal object BottomUiContainerReportHeightFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/ui/bottomui/BottomUiContainer;",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        methodCall(parameters = listOf("L", "I"), returnType = "V"),
    ),
)

internal object WatchLayoutChildrenOrderFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront"),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront"),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "bringChildToFront"),
    ),
)
