// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/direct/lock/LockMessagesPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/direct/MessagesLock.java
package io.github.nexalloy.revanced.instagram

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindFieldListFunc
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lock your messages (Instagram 457.0.0.55.73) — degraded runtime port.
 *
 * HushGram's original covers your inbox and chats behind the phone's own lock (BiometricPrompt
 * over the inbox and thread views), hides single chats and collections behind their own menus,
 * and rewrites message notifications to say only that a message came. Its unlock needs a
 * BiometricPrompt UI, per-view covers and host activity plumbing from the extension library,
 * which a pure on/off runtime patch here cannot ship; the inbox and thread screens on 457 are
 * obfuscated fragments inside MainActivity (no DirectActivity to gate), so the entry lock is
 * CUT. What survives, ported faithfully:
 *
 *  - Every direct-message notification is rewritten to a copy that keeps how it behaves (where
 *    a tap goes, its group, its channel) and drops what it says: the sender, the text, the
 *    picture and the reply buttons. Only the app name and a fixed "New message" line remain.
 *  - Instagram's in-app banner for a new DM (the InAppNotificationController's show method)
 *    never renders while the patch is on; other in-app banners (login alerts, time-limit
 *    reminders, live notifications) pass through untouched because the controller is shared.
 *
 * There is no biometric unlock: while the patch is on, DM content never reaches the shade or
 * the in-app banner; to read messages in-app, turn the patch off (bypass: module settings).
 * Both hooks are found by the same stable anchors HushGram uses (the androidx
 * NotificationManagerCompat.notify side-channel permission string, and the banner's
 * "no foreground activity" log line); no obfuscated names are hard-coded, so other builds
 * fail closed with a log line.
 */
val InstagramLockMessages = patch(
    name = "Lock your messages",
    description = "While on, direct-message notifications only say that a message came (no " +
        "sender or text) and Instagram's in-app DM banner never shows. Degraded port: the " +
        "original's fingerprint cover over the inbox and chats (BiometricPrompt) is not included; " +
        "turn the patch off to use messages normally.",
    use = false,
) {
    runCatching {
        ::messageLockNotificationPoster.hookMethod {
            before { param ->
                try {
                    val notification = param.args[2] as? Notification ?: return@before
                    if (!isDirectMessageNotification(notification)) return@before
                    if (isMasked(notification)) return@before
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val masked = maskDirectMessageNotification(appContext, notification)
                        if (masked != null) {
                            param.args[2] = masked
                            return@before
                        }
                    }
                    // Cannot rebuild the notification: post nothing rather than let the
                    // message through.
                    param.result = null
                    if (heldFirst.compareAndSet(false, true)) {
                        Logger.printInfo { "Lock your messages: held a message notification" }
                    }
                } catch (t: Throwable) {
                    Logger.printException({ "Lock your messages: masking failed, holding notification" }, t)
                    param.result = null
                }
            }
        }
        Logger.printInfo { "Lock your messages: notification masking installed" }
    }.onFailure { t ->
        Logger.printException({ "Lock your messages: notification poster not found, skipping that half" }, t)
    }
    runCatching {
        val typeField = ::messageLockBannerTypeField.fieldList.firstOrNull()
        if (typeField == null) {
            Logger.printException { "Lock your messages: banner type field not found, in-app banner left alone" }
            return@runCatching
        }
        typeField.isAccessible = true
        ::messageLockInAppBanner.hookMethod {
            before { param ->
                val model = param.args.getOrNull(1) ?: return@before
                val typeKey = runCatching { typeField.get(model) as? String }.getOrNull()
                if (!isDirectBannerTypeKey(typeKey)) return@before
                param.result = null
                if (bannerHeldFirst.compareAndSet(false, true)) {
                    Logger.printInfo { "Lock your messages: held a DM in-app banner" }
                }
            }
        }
        Logger.printInfo { "Lock your messages: DM-only in-app banner hold installed" }
    }.onFailure { t ->
        Logger.printException({ "Lock your messages: in-app banner not found, skipping that half" }, t)
    }
}

private const val SIDE_CHANNEL = "android.support.useSideChannel"
private const val NO_BANNER_ACTIVITY = "no foreground activity to render in-app notification"

/**
 * Whether the InAppNotificationController model's type string denotes a direct message.
 * The model's A0K field (compared against "bff_story"/"fan_club" in the show method) carries
 * the notification type key; DM notifications use keys starting with "direct" (direct_v2,
 * direct_reply_modal_notification_type, etc.). Non-DM banners never match.
 */
internal fun isDirectBannerTypeKey(typeKey: String?): Boolean {
    val normalized = typeKey?.trim()?.lowercase(java.util.Locale.ROOT) ?: return false
    return normalized.startsWith("direct") || normalized == "message"
}

/** Marks a notification this patch rewrote, so it is never masked twice. */
private const val HIDDEN_EXTRA = "nexalloy_message_lock_hidden"

/** The only text a masked notification carries. Fixed default: the patch has no value UI. */
private const val MASKED_TEXT = "New message"

private val heldFirst = AtomicBoolean(false)
private val bannerHeldFirst = AtomicBoolean(false)

/**
 * The notification poster: androidx's `NotificationManagerCompat.notify(tag, id, notification)`,
 * the instance `(String, int, Notification)V` checking [SIDE_CHANNEL] first. Instagram posts
 * every notification through it.
 */
internal val messageLockNotificationPoster: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            parameters("Ljava/lang/String;", "I", "Landroid/app/Notification;")
            returns("V")
            strings(SIDE_CHANNEL)
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one notification poster (String, int, Notification)V checking \"$SIDE_CHANNEL\"")
}

/**
 * The Direct in-app notification banner's show method: the one static method loading
 * [NO_BANNER_ACTIVITY], taking `(Context, notification, owner)`.
 */
internal val messageLockInAppBanner: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher { strings(NO_BANNER_ACTIVITY); returns("V") }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.map { it.descriptor }.let {
                it.size == 3 && it[0] == "Landroid/content/Context;"
            }
    }.singleOrNull()
        ?: error("expected one static in-app banner method logging \"$NO_BANNER_ACTIVITY\"")
}

/**
 * The String field on the banner's model parameter that the show method compares against
 * "bff_story" — found structurally as the String field of the model's class read just before
 * the "bff_story" literal, so no obfuscated field name is hard-coded (A0K on 457 and 459).
 */
internal val messageLockBannerTypeField: FindFieldListFunc = findFieldListDirect {
    val banner = messageLockInAppBanner()
    val modelType = banner.paramTypeNames.getOrNull(1)
        ?: error("banner method takes no model parameter")
    val code = banner.instructions
    val literal = code.indexOfFirst { it.string == "bff_story" }
    if (literal < 0) error("banner method no longer loads bff_story")
    val field = (literal - 1 downTo maxOf(0, literal - 6))
        .mapNotNull { code.getOrNull(it)?.fieldRef }
        .firstOrNull { it.typeName == "java.lang.String" && it.declaredClassName == modelType }
        ?: error("banner model type field not found before bff_story")
    listOf(field)
}

/**
 * A direct message, by what Instagram marks it with: the message category, a conversation's
 * messages, or one of Instagram's message channels. A call is left alone, since its screen
 * needs the caller and the buttons.
 */
private fun isDirectMessageNotification(notification: Notification): Boolean {
    if (Notification.CATEGORY_CALL == notification.category) return false
    if (Notification.CATEGORY_MESSAGE == notification.category) return true
    val extras = notification.extras
    if (extras != null && extras.containsKey(Notification.EXTRA_MESSAGES)) return true
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    val channel = notification.channelId ?: return false
    return channel.startsWith("ig_direct") && !channel.contains("video_chat")
}

private fun isMasked(notification: Notification): Boolean {
    val extras = notification.extras ?: return false
    return extras.getBoolean(HIDDEN_EXTRA, false)
}

/**
 * A copy that keeps how [original] behaves (where a tap goes, its group, its channel, when it
 * came) and drops what it says: the sender, the text, the picture, the reply and other
 * buttons, and the conversation it belongs to. Null when the copy cannot be built.
 */
private fun maskDirectMessageNotification(context: Context, original: Notification): Notification? {
    val channelId = original.channelId ?: return null
    val builder = Notification.Builder(context, channelId)
    val icon = original.smallIcon
        ?: Icon.createWithResource(context, android.R.drawable.stat_notify_chat)
    builder.setSmallIcon(icon)
    val marked = Bundle()
    marked.putBoolean(HIDDEN_EXTRA, true)
    builder.setContentTitle(appName(context))
        .setContentText(MASKED_TEXT)
        .setContentIntent(original.contentIntent)
        .setDeleteIntent(original.deleteIntent)
        .setWhen(original.`when`)
        .setShowWhen(true)
        .setAutoCancel((original.flags and Notification.FLAG_AUTO_CANCEL) != 0)
        .setOnlyAlertOnce((original.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        .addExtras(marked)
        .setGroup(original.getGroup())
        .setGroupSummary((original.flags and Notification.FLAG_GROUP_SUMMARY) != 0)
        .setSortKey(original.sortKey)
        .setCategory(original.category)
        .setColor(original.color)
        .setNumber(original.number)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
    builder.setTimeoutAfter(original.getTimeoutAfter())
        .setGroupAlertBehavior(original.getGroupAlertBehavior())
        .setBadgeIconType(original.getBadgeIconType())
    return builder.build()
}

private fun appName(context: Context): String {
    val label = context.applicationInfo?.loadLabel(context.packageManager)
    return label?.toString()?.takeIf { it.isNotEmpty() } ?: "Instagram"
}
