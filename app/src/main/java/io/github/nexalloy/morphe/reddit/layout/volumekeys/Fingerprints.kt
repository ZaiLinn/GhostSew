/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.volumekeys

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterLast
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.InstructionLocation.MatchFirst
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.newInstance
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.reddit.layout.feed.PostDetailPagerSetupFingerprint
import io.github.nexalloy.morphe.string

private const val SCROLL_TO_NEXT_ROOT_CLASS =
    "Lcom/reddit/comments/elements/scrolltarget/request/ScrollToTargetRequester\$requestScrollToNextRoot\$1;"
private const val POST_DETAIL_PAGER_SCREEN_CLASS =
    "Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;"

/**
 * AppCompatActivity.dispatchKeyEvent. R8 made it final, so activities can't override it.
 */
@StrictQuery
internal object AppCompatActivityDispatchKeyEventFingerprint : Fingerprint(
    name = "dispatchKeyEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/KeyEvent;"),
    filters = listOf(
        // The key code is unused, so no move-result follows.
        methodCall(smali = "Landroid/view/KeyEvent;->getKeyCode()I"),
        // getDelegate()
        methodCall(parameters = emptyList(), location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "dispatchKeyEvent"),
    ),
)

/**
 * ScrollToTargetRequester.requestScrollToNextRoot(animate), used by the "next comment" button.
 */
@StrictQuery
internal object RequestScrollToNextRootFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/scrolltarget/request/",
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        newInstance(SCROLL_TO_NEXT_ROOT_CLASS),
    ),
)

internal object ScrollRequesterConstructorFingerprint : Fingerprint(
    classFingerprint = RequestScrollToNextRootFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID, MatchAfterLast()),
    ),
)

/**
 * Coroutine of requestScrollToNextRoot. It reads the current list position from the scroll
 * state, scrolls to the comments if the position is above them, and otherwise searches the
 * comment ids after the current position for the next top-level comment.
 */
@StrictQuery
internal object ScrollToNextRootFingerprint : Fingerprint(
    definingClass = SCROLL_TO_NEXT_ROOT_CLASS,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = "this\$0"),
        // Scroll state of the comment list.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlinx/coroutines/flow/",
            location = MatchAfterImmediately(),
        ),
        // Current position, checked for the "above the comments" case.
        opcode(Opcode.IF_GEZ),
        methodCall(smali = "Ljava/util/List;->subList(II)Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(smali = "Lcom/reddit/domain/model/IComment;->getDepth()I"),
    ),
)

internal val scrollToNextRootThis0Field = findFieldDirect {
    ScrollToNextRootFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val scrollRequesterStateField = findFieldDirect {
    ScrollToNextRootFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val scrollStateFlowField = findFieldDirect {
    ScrollToNextRootFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val scrollStatePositionField = findFieldDirect {
    val match = ScrollToNextRootFingerprint.match()
    val flowIndex = match.instructionMatches[2].index
    val ifGezIndex = match.instructionMatches[3].index
    val instructions = match.method.instructions.toList()
    instructions.subList(flowIndex + 1, ifGezIndex)
        .last { it.opcode == Opcode.IGET.opCode && it.fieldRef?.type?.descriptor == "I" }
        .fieldRef!!
}

internal object PostDetailPagerScreenConstructorFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    name = "<init>",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID, MatchAfterLast()),
    ),
)

/**
 * Page selected callback of the post detail pager. The first field it reads is the id
 * of the selected post.
 */
@StrictQuery
internal object PostDetailPagerPageSelectedFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    isStatic = true,
    returnType = "V",
    parameters = listOf(POST_DETAIL_PAGER_SCREEN_CLASS, "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
            type = "Ljava/lang/String;",
            location = MatchFirst(),
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/domain/model/SwipeDirection;",
        ),
    ),
)

internal val pagerSelectedPostIdField = findFieldDirect {
    PostDetailPagerPageSelectedFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val pagerViewField = findFieldDirect {
    PostDetailPagerSetupFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal object CommentsParamsToStringFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/models/CommentsParams;",
    name = "toString",
    filters = listOf(
        string("CommentsParams(linkKindWithId="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3),
        ),
    ),
)

internal val commentsParamsPostIdField = findFieldDirect {
    CommentsParamsToStringFingerprint.instructionMatches[1].instruction.fieldRef!!
}

/**
 * Constructor of the comment list item provider, which keeps the comments params
 * and the scroll state of the list.
 */
@StrictQuery
internal object CommentListConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/presentation/composables/",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/comments/models/CommentsParams;",
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { scrollRequesterStateField().type.descriptor },
        ),
        opcode(Opcode.RETURN_VOID, MatchAfterLast()),
    ),
)

internal val commentListParamsField = findFieldDirect {
    CommentListConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val commentListScrollStateField = findFieldDirect {
    CommentListConstructorFingerprint.instructionMatches[1].instruction.fieldRef!!
}

/**
 * Coroutine in rememberFeedListStateHolder that reports the visible feed items.
 * It reads the viewport start from the list layout info, and the offset, index and size of each item.
 */
@StrictQuery
internal object FeedVisibleItemsFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/composables/feed/LazyListStateWithPostTrackingKt\$rememberFeedListStateHolder\$",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", name = "\$isScreenVisible"),
        // Content offset top in dp. The field name differs between app versions.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "F"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = "\$listState"),
        // Layout info.
        methodCall(parameters = emptyList(), location = MatchAfterWithin(3)),
        // Viewport start offset.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(5)),
        newInstance("Ljava/util/ArrayList;", MatchAfterWithin(5)),
        // Item offset.
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        newInstance("Ljava/util/ArrayList;"),
        // Item index and size.
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(3)),
        newInstance("Lcom/reddit/feeds/ui/events/VisibleItemsChangedEvent;"),
    ),
)

internal val feedIsScreenVisibleField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val feedContentOffsetTopField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val feedListStateField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val lazyListLayoutInfoMethod = findMethodDirect {
    FeedVisibleItemsFingerprint.instructionMatches[3].instruction.methodRef!!
}

internal val lazyListViewportStartField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[4].instruction.fieldRef!!
}

internal val lazyListItemOffsetField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[6].instruction.fieldRef!!
}

internal val lazyListItemIndexField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[8].instruction.fieldRef!!
}

internal val lazyListItemSizeField = findFieldDirect {
    FeedVisibleItemsFingerprint.instructionMatches[9].instruction.fieldRef!!
}

/**
 * LazyListState.requestScrollToItem(index, scrollOffset).
 */
@StrictQuery
internal object LazyListRequestScrollToItemFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/lazy/",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        newInstance("Landroidx/compose/foundation/lazy/LazyListState\$requestScrollToItem\$1;"),
    ),
)

/**
 * LazyListState method that reads the visible items of a layout result.
 */
@StrictQuery
internal object LazyListVisibleItemsFingerprint : Fingerprint(
    classFingerprint = LazyListRequestScrollToItemFingerprint,
    returnType = "V",
    parameters = listOf("L", "Z", "Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { lazyListViewportStartField().declaredClass.descriptor },
            type = "Ljava/util/List;",
        ),
    ),
)

internal val lazyListVisibleItemsField = findFieldDirect {
    LazyListVisibleItemsFingerprint.instructionMatches[0].instruction.fieldRef!!
}
