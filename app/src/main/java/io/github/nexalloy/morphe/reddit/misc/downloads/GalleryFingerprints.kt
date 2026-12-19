/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5193
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.misc.downloads

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.newInstance

private const val ACTION_SHEET_ARGS_CLASS = $$"Lcom/reddit/sharing/actions/ActionSheet$Args;"
private const val SHAREABLE_DATA_CLASS = "Lcom/reddit/sharing/custom/ShareableData;"
private const val SHAREABLE_POST_DATA_CLASS = $$"Lcom/reddit/sharing/custom/ShareableData$ShareablePostData;"
private const val DOWNLOAD_MEDIA_LAMBDA_CLASS =
    $$"Lcom/reddit/sharing/actions/handler/ActionsScreenShareActionHandler$downloadMedia$1;"
private const val LOAD_LINK_LAMBDA_CLASS =
    $$"Lcom/reddit/sharing/actions/handler/ActionsScreenEventHandler$loadLink$1;"

/**
 * Loads the post shown in the share sheet.
 */
@StrictQuery
internal object ShareSheetLoadLinkFingerprint : Fingerprint(
    definingClass = LOAD_LINK_LAMBDA_CLASS,
    name = "invokeSuspend",
    filters = listOf(
        checkCast("Lcom/reddit/domain/model/Link;"),
        methodCall(
            definingClass = "Lcom/reddit/domain/model/Link;",
            name = "getPromoted",
            location = MatchAfterWithin(10),
        ),
    ),
)

internal val shareSheetLinkGetPromotedMethod = findMethodDirect {
    ShareSheetLoadLinkFingerprint.instructionMatches[1].instruction.methodRef!!
}

/**
 * Reads the ShareablePostData post ID from ActionSheet$Args inside ActionsScreenEventHandler$loadLink$1.
 */
@StrictQuery
internal object ShareSheetLoadLinkArgsFingerprint : Fingerprint(
    definingClass = LOAD_LINK_LAMBDA_CLASS,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = ACTION_SHEET_ARGS_CLASS,
            type = SHAREABLE_DATA_CLASS,
        ),
        checkCast(
            SHAREABLE_POST_DATA_CLASS,
            location = MatchAfterWithin(3),
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = SHAREABLE_POST_DATA_CLASS,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3),
        ),
    ),
)

internal val actionSheetArgsShareableDataField = findFieldDirect {
    ShareSheetLoadLinkArgsFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val shareablePostDataIdField = findFieldDirect {
    ShareSheetLoadLinkArgsFingerprint.instructionMatches[2].instruction.fieldRef!!
}

/**
 * Full-screen media viewer activity. The gallery download chooser dialog must show over it.
 */
@StrictQuery
internal object FbpActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/fullbleedplayer/common/FbpActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

/**
 * Handles a share sheet action. The Download action launches the downloadMedia coroutine.
 */
@StrictQuery
internal object ShareActionDownloadMediaFingerprint : Fingerprint(
    filters = listOf(
        newInstance(DOWNLOAD_MEDIA_LAMBDA_CLASS),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(
                "L",
                "Lkotlin/coroutines/CoroutineContext;",
                "Lkotlinx/coroutines/CoroutineStart;",
                "Lkotlin/jvm/functions/Function2;",
                "I",
            ),
            location = MatchAfterWithin(8),
        ),
    ),
)

internal val shareActionLaunchCoroutineMethod = findMethodDirect {
    ShareActionDownloadMediaFingerprint.instructionMatches[1].instruction.methodRef!!
}

@StrictQuery
internal object DownloadMediaLambdaConstructorFingerprint : Fingerprint(
    definingClass = DOWNLOAD_MEDIA_LAMBDA_CLASS,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            name = $$"this$0",
        ),
    ),
)

internal val downloadMediaLambdaThis0Field = findFieldDirect {
    DownloadMediaLambdaConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}

@StrictQuery
internal object ShareActionHandlerConstructorFingerprint : Fingerprint(
    definingClass = {
        DownloadMediaLambdaConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!.type.descriptor
    },
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = ACTION_SHEET_ARGS_CLASS,
        ),
    ),
)

internal val shareActionHandlerArgsField = findFieldDirect {
    ShareActionHandlerConstructorFingerprint.instructionMatches[0].instruction.fieldRef!!
}
