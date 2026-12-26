package io.github.nexalloy.revanced.gmail

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.getResourceId
import io.github.nexalloy.morphe.hasResourceId
import io.github.nexalloy.patch

private const val MAIL_SERVICE_CLASS = "com.google.android.apps.gmail.libraries.intent.GmailIntentService"
private const val ACTION_MARK_READ_RESEND = "com.android.mail.action.MARK_READ_RESEND_NOTIFICATIONS"
private const val MAX_REMEMBERED_NOTIFICATIONS = 64

private data class RememberedConversation(
    val account: Parcelable,
    val folder: Parcelable,
    val conversationUri: Uri,
)

private object GmailMarkReadHelper {
    private val conversations = object : LinkedHashMap<Int, RememberedConversation>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, RememberedConversation>?): Boolean =
            size > MAX_REMEMBERED_NOTIFICATIONS
    }

    fun remember(id: Int, account: Parcelable?, folder: Parcelable?, conversationUri: Uri?) {
        if (account == null || folder == null || conversationUri == null) return
        synchronized(conversations) {
            conversations[id] = RememberedConversation(account, folder, conversationUri)
        }
    }

    fun addAction(context: Context, id: Int, notification: Notification?, iconResId: Int, labelResId: Int) {
        if (notification == null) return
        val conversation = synchronized(conversations) { conversations[id] } ?: return
        runCatching {
            val intent = Intent(ACTION_MARK_READ_RESEND)
                .setComponent(ComponentName(context, MAIL_SERVICE_CLASS))
                .setData(conversation.conversationUri)
                .putExtra("mail_account", conversation.account)
                .putExtra("folder", conversation.folder)
                .putExtra("conversationUri", conversation.conversationUri)
            val pending = PendingIntent.getService(
                context,
                id,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val builder = Notification.Action.Builder(
                Icon.createWithResource(context, iconResId),
                context.getString(labelResId),
                pending,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
            }
            val action = builder.build()
            val old = notification.actions ?: emptyArray()
            val updated = arrayOfNulls<Notification.Action>(old.size + 1)
            val insertAt = minOf(1, old.size)
            System.arraycopy(old, 0, updated, 0, insertAt)
            updated[insertAt] = action
            System.arraycopy(old, insertAt, updated, insertAt + 1, old.size - insertAt)
            notification.actions = updated
        }.onFailure {
            XposedBridge.log("GhostSew Gmail: failed adding Mark as read notification action: $it")
        }
    }
}

internal fun resolveMarkReadIconResId(): Int =
    listOf(
        "ic_mark_read_wht_24dp",
        "gs_mark_email_read_vd_theme_24",
        "gs_mark_email_read_fill1_vd_theme_24",
    ).firstNotNullOfOrNull { name ->
        if (hasResourceId(ResourceType.DRAWABLE, name)) {
            getResourceId(ResourceType.DRAWABLE, name)
        } else {
            null
        }
    } ?: error("Could not find mark-as-read notification drawable resource")

val GmailMarkAsReadNotification = patch(
    name = "Mark as read in notifications",
    description = "Adds Mark as read to new-mail notifications of Exchange, IMAP and POP3 accounts.",
) {
    val uriField = ::gmailConversationUriField.field.apply { isAccessible = true }
    val actionCtor = ::gmailNotificationActionConstructor.constructor
    val postNotification = ::gmailNonGoogleNotificationPost.method
    val iconResId = resolveMarkReadIconResId()
    val labelResId = getResourceId(ResourceType.STRING, "bt_action_mark_as_read")

    actionCtor.hookMethod {
        after { param ->
            val account = param.args[1] as? Parcelable ?: return@after
            val conversation = param.args[2] ?: return@after
            val folder = param.args[4] as? Parcelable ?: return@after
            val notificationId = param.args[7] as? Int ?: return@after
            val uri = uriField.get(conversation) as? Uri ?: return@after
            GmailMarkReadHelper.remember(notificationId, account, folder, uri)
        }
    }

    postNotification.hookMethod {
        before { param ->
            val context = param.args[0] as? Context ?: return@before
            val notificationId = param.args[1] as? Int ?: return@before
            val notification = param.args[2] as? Notification ?: return@before
            GmailMarkReadHelper.addAction(context, notificationId, notification, iconResId, labelResId)
        }
    }

    XposedBridge.log("GhostSew Gmail: Mark as read in notifications hooks installed")
}
