package app.morphe.extension.youtube.patches.components

import app.morphe.extension.youtube.innertube.ElementTexts.*
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ViewRepliesButtonViewModel
import app.morphe.extension.youtube.patches.components.CommentsSearchFilter.ReplyTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReplyTargetTest {
    private fun comment(id: String) = ElementModel.newBuilder().setCommentModel(
        CommentModel.newBuilder().setData(CommentData.newBuilder().setProperties(
            CommentProperties.newBuilder().setCommentId(id)
        ))
    ).build()

    private fun button(id: String) = ElementModel.newBuilder().setYoutubeModel(
        YoutubeModel.newBuilder().setViewModel(ViewModelHolder.newBuilder()
            .setViewRepliesButtonViewModel(ViewRepliesButtonViewModel.newBuilder().setCommentId(id)))
    ).build()

    @Test fun repliesAndButtonsResolveToTheirThread() {
        assertEquals("parent", ReplyTarget.from(comment("parent.reply")))
        assertEquals("parent", ReplyTarget.from(button("parent.reply")))
        assertEquals("parent", ReplyTarget.from(button("parent")))
    }

    @Test fun unrelatedOrIncompleteModelsDoNotIdentifyAParent() {
        assertNull(ReplyTarget.from(null))
        assertNull(ReplyTarget.from(comment("parent")))
        assertNull(ReplyTarget.from(button("")))
        assertNull(ReplyTarget.from(button(".reply")))
    }
}
