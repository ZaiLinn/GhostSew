/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.doubletap

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.newInstance
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.reddit.layout.feed.autoscroll.FeedContextToStringFingerprint
import io.github.nexalloy.morphe.string

/**
 * Feed vote button click, which sends OnVoteClicked to the onEvent function of the feed context.
 * Reads the fields of the score bar in this order: link id, vote, promoted, unique id, identifier.
 */
@StrictQuery
internal object VoteButtonClickFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { FeedContextToStringFingerprint().declaredClass!!.descriptor },
            type = "Lkotlin/jvm/functions/Function1;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/reddit/domain/model/vote/VoteDirection;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(6)
        ),
        newInstance(
            type = "Lcom/reddit/feeds/ui/events/OnVoteClicked;",
            location = MatchAfterWithin(6)
        ),
        methodCall(
            definingClass = "Lcom/reddit/feeds/ui/events/OnVoteClicked;",
            name = "<init>",
            location = MatchAfterWithin(6)
        )
    )
)

/**
 * Constructor of the score bar model.
 */
@StrictQuery
internal object ScoreBarConstructorFingerprint : Fingerprint(
    definingClass = { VoteButtonClickFingerprint.instructionMatches[1].instruction.fieldRef!!.declaredClass.descriptor },
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/vote/VoteDirection;"
        ),
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * Constructor of the feed context, which sets the onEvent function that receives all feed events.
 */
@StrictQuery
internal object FeedContextConstructorFingerprint : Fingerprint(
    classFingerprint = FeedContextToStringFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/jvm/functions/Function1;"
        )
    )
)

@StrictQuery
internal object PostTransitionParamsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("PostTransitionParams(postBounds="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/RectF;",
            location = MatchAfterWithin(4)
        ),
        string(", postMediaBounds="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/RectF;",
            location = MatchAfterWithin(4)
        )
    )
)

@StrictQuery
internal object OnClickLinkConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickLink;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/ads/analytics/ClickLocation;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint().declaredClass!!.descriptor }
        )
    )
)

@StrictQuery
internal object OnClickImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickImage;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint().declaredClass!!.descriptor }
        )
    )
)

@StrictQuery
internal object OnClickGalleryImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickGalleryImage;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint().declaredClass!!.descriptor }
        )
    )
)

internal val scoreBarLinkIdField = findFieldDirect {
    VoteButtonClickFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val scoreBarVoteField = findFieldDirect {
    VoteButtonClickFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val scoreBarPromotedField = findFieldDirect {
    VoteButtonClickFingerprint.instructionMatches[3].instruction.fieldRef!!
}

internal val scoreBarUniqueIdField = findFieldDirect {
    VoteButtonClickFingerprint.instructionMatches[4].instruction.fieldRef!!
}

internal val scoreBarIdentifierField = findFieldDirect {
    VoteButtonClickFingerprint.instructionMatches[5].instruction.fieldRef!!
}

internal val onVoteClickedConstructor = findMethodDirect {
    VoteButtonClickFingerprint.instructionMatches[7].instruction.methodRef!!
}

internal val feedContextOnEventField = findFieldDirect {
    FeedContextConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val transitionPostBoundsField = findFieldDirect {
    PostTransitionParamsToStringFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val transitionPostMediaBoundsField = findFieldDirect {
    PostTransitionParamsToStringFingerprint.instructionMatches[3].instruction.fieldRef!!
}

internal val onClickLinkIdField = findFieldDirect {
    OnClickLinkConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val onClickLinkLocationField = findFieldDirect {
    OnClickLinkConstructorFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val onClickLinkTransitionField = findFieldDirect {
    OnClickLinkConstructorFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val onClickImageLinkIdField = findFieldDirect {
    OnClickImageConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val onClickImageTransitionField = findFieldDirect {
    OnClickImageConstructorFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val onClickGalleryLinkIdField = findFieldDirect {
    OnClickGalleryImageConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val onClickGalleryTransitionField = findFieldDirect {
    OnClickGalleryImageConstructorFingerprint.instructionMatches[1].instruction.fieldRef!!
}
