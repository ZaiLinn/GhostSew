package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import io.github.nexalloy.SkipTest
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.methodCall

/**
 * The host classes of RenderNext, which are not obfuscated.
 * Ported from the fingerprints of upstream PR #6375.
 */
internal const val PAINT_UNIT_PACKAGE = "Lcom/google/android/libraries/multiplatform/elements/paintunit"

internal const val PAINT_UNIT_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnit;"
internal const val PAINT_UNIT_OWNER_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnitOwner;"
internal const val PAINT_UNIT_LAYER_CLASS = "$PAINT_UNIT_PACKAGE/PaintUnitLayer;"

private const val ELEMENTS_PACKAGE = "Lcom/google/android/libraries/multiplatform/elements"

internal const val NODE_VIEW_INTERFACE = "$ELEMENTS_PACKAGE/NodeViewInterface;"
internal const val NODE_TREE_PROCESSOR_CLASS = "$ELEMENTS_PACKAGE/runtime/NodeTreeProcessorImpl;"
internal const val ELEMENTS_RETAINED_STATE_CLASS = "$ELEMENTS_PACKAGE/ElementsRetainedState;"

private const val ELEMENTS_RUNTIME_CLASS = "$ELEMENTS_PACKAGE/runtime/ElementsRuntimeImpl;"

/**
 * Draws the paint units of a RenderNext view, such as its texts, in order.
 * Matches the root view and the node view groups and views.
 */
@SkipTest
internal object PaintUnitOwnerOnDrawFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/ArrayList;"),
        methodCall(definingClass = "Ljava/util/List;", name = "size"),
        methodCall(definingClass = "Ljava/util/List;", name = "get"),
        checkCast(PAINT_UNIT_CLASS),
        methodCall(definingClass = PAINT_UNIT_CLASS, parameters = listOf("Landroid/graphics/Canvas;")),
    ),
)

/**
 * Draws the single paint unit of a RenderNext node view, after the paint units it draws as a node view,
 * such as a text with links or a "Read more" button.
 */
@SkipTest
internal object SinglePaintUnitOwnerOnDrawFingerprint : Fingerprint(
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "onDraw"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = PAINT_UNIT_CLASS),
        methodCall(definingClass = PAINT_UNIT_CLASS, parameters = listOf("Landroid/graphics/Canvas;")),
    ),
)

/**
 * The paint units drawn by a RenderNext layer.
 */
@SkipTest
internal object PaintUnitLayerGetPaintUnitsFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_LAYER_CLASS),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/ArrayList;"),
    ),
)

/**
 * Draws the background color of a RenderNext node, such as the background of a card.
 */
@SkipTest
internal object BackgroundPaintUnitDrawFingerprint : Fingerprint(
    interfaces = listOf(PAINT_UNIT_CLASS),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, definingClass = "this", type = "Landroid/graphics/Paint;"),
        // The paint unit of the borders reads its color after the paint.
        methodCall(smali = "Landroid/graphics/Paint;->setColor(I)V", location = MatchAfterImmediately()),
    ),
)

/**
 * Sets the text layout of the RenderNext text paint unit, and the callback of the images in the text.
 */
@SkipTest
internal object TextPaintUnitSetLayoutFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = "Landroid/text/style/ImageSpan;", name = "getDrawable"),
        methodCall(definingClass = "Landroid/graphics/drawable/Drawable;", name = "setCallback"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Landroid/text/Layout;"),
        methodCall(definingClass = "Landroid/text/Layout;", name = "getText"),
        methodCall(definingClass = "Landroid/text/Spanned;", name = "getSpans"),
    ),
)

/**
 * The text of the RenderNext text paint unit.
 */
@SkipTest
internal object TextPaintUnitGetTextFingerprint : Fingerprint(
    classFingerprint = TextPaintUnitSetLayoutFingerprint,
    returnType = "Ljava/lang/CharSequence;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/text/Layout;"),
        methodCall(definingClass = "Landroid/text/Layout;", name = "getText"),
    ),
)

/**
 * Draws the image of a RenderNext image paint unit, such as a thumbnail, an avatar or an icon.
 */
@SkipTest
internal object ImagePaintUnitDrawFingerprint : Fingerprint(
    interfaces = listOf("Landroid/graphics/drawable/Drawable\$Callback;"),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/drawable/Drawable;",
        ),
        methodCall(definingClass = "Landroid/graphics/drawable/Drawable;", name = "draw"),
    ),
)

/**
 * Attaches a RenderNext node tree processor to the root view that draws its element.
 */
@SkipTest
internal object NodeTreeProcessorAttachFingerprint : Fingerprint(
    definingClass = NODE_TREE_PROCESSOR_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(definingClass = ELEMENTS_RUNTIME_CLASS, name = "jniAttachNodeTreeProcessor"),
    ),
)

/**
 * Lays out a RenderNext view group: the root view of an element, or a node view group in it.
 */
@SkipTest
internal object PaintUnitOwnerLayoutFingerprint : Fingerprint(
    superclass = "Landroid/view/ViewGroup;",
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
)

/**
 * Dispatches the touches of a RenderNext view group: the root view of an element, or a node view group in it.
 */
@SkipTest
internal object PaintUnitOwnerTouchFingerprint : Fingerprint(
    superclass = "Landroid/view/ViewGroup;",
    interfaces = listOf(PAINT_UNIT_OWNER_CLASS),
    name = "dispatchTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
)

/**
 * Creates a styled text of RenderNext, which is laid out by the native code of the processor of its element.
 */
@SkipTest
internal object RenderNextStyledTextFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Ljava/lang/CharSequence;",
    parameters = listOf(
        "Landroid/content/Context;",
        "Landroid/util/DisplayMetrics;",
        "L", // TextType or Paragraph.
        "Ljava/lang/CharSequence;",
        "L",
        "L",
        "L",
        "Ljava/util/Map;",
        "L",
        "L",
        "I",
    ),
)
