package io.github.nexalloy.morphe.youtube.interaction.commentsearch

import android.view.View
import app.morphe.extension.youtube.patches.components.CommentsSearchFilter
import com.google.protobuf.CodedInputStream
import io.github.nexalloy.morphe.shared.misc.litho.filter.addLithoFilter
import io.github.nexalloy.morphe.shared.misc.proto.hookElement
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.engagement.EngagementPanelHook
import io.github.nexalloy.morphe.youtube.misc.proto.elementProtoParserHookPatch
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

val commentSearchPatch = patch(
    name = "Comment search",
    description = "Shows only the comments that contain the searched words in the comments panel.",
) {
    dependsOn(elementProtoParserHookPatch, EngagementPanelHook)

    PreferenceScreen.GENERAL.addPreferences(
        SwitchPreference("morphe_comment_search", summary = true),
    )

    // The comments are filtered when their Litho elements are loaded.
    addLithoFilter(CommentsSearchFilter())

    // Comment text that is not in the element is read from the entities sent by the server.
    hookElement(CommentsSearchFilter::onElementLoaded)

    val mutationBytes = ::entityMutationBytesMethod.method
    EntityMutationPayloadFingerprint.hookMethod {
        after {
            val payload = it.result as? ByteArray ?: return@after
            val bytes = mutationBytes.invoke(it.args[0]) as ByteArray
            val entityType = CodedInputStream.newInstance(bytes).readTag() ushr 3
            it.result = CommentsSearchFilter.onEntityLoaded(entityType, payload)
        }
    }

    // The comments panel reuses its header, so the search button is shown for every panel.
    PanelSubheaderFingerprint.hookMethod {
        after {
            CommentsSearchFilter.onPanelHeaderSetUp(it.args[0] as? View)
        }
    }
}
