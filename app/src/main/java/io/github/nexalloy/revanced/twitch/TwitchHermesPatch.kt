package io.github.nexalloy.revanced.twitch

import android.content.res.AssetManager
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

@Volatile internal var twitchDetailedDeletes = false
private const val TWITCH_BUNDLE_NAME = "index.android.bundle"
private const val HERMES_FOOTER_BYTES = 20

internal val TwitchHideExtensions = patch(
    "Hide extensions", "Hide the live player’s extension entry while keeping shared chat available.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {}

internal val TwitchAutoHideChatPin = patch(
    "Auto-hide pinned chat messages",
    "Hide each pinned message locally after one minute. Earlier expiration and moderator unpins still apply.",
    use = true, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {}

internal val TwitchHermesSupport = patch(
    "<Twitch React Native>", prewarmDexKit = false, supportedVersions = setOf(TWITCH_322),
) {
    val packageInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
    val enabled = mapOf(
        TwitchHermesFeature.ANALYTICS to TwitchDisableAnalytics,
        TwitchHermesFeature.AUTOPLAY to TwitchDisableAutoplay,
        TwitchHermesFeature.BITS to TwitchHideBitsTipping,
        TwitchHermesFeature.CHANNEL_POINTS to TwitchAutoClaimChannelPoints,
        TwitchHermesFeature.CHAT_HIGHLIGHTS to TwitchHideChatHighlights,
        TwitchHermesFeature.CHAT_PIN to TwitchAutoHideChatPin,
        TwitchHermesFeature.CLIPS to TwitchHideClips,
        TwitchHermesFeature.DELETED_MESSAGES to TwitchShowDeletedMessages,
        TwitchHermesFeature.DISPLAY_ADS to TwitchHideDisplayAds,
        TwitchHermesFeature.EXTENSIONS to TwitchHideExtensions,
        TwitchHermesFeature.MATURE_WARNING to TwitchHideMatureWarning,
        TwitchHermesFeature.PLAYER_BUTTONS to TwitchHidePlayerButtons,
        TwitchHermesFeature.SUBSCRIPTIONS to TwitchHideSubscriptionUpsells,
        TwitchHermesFeature.TIMESTAMPS to TwitchChatTimestamps,
    ).filterValues(::isPatchEnabled).keys
    if (enabled.isEmpty()) return@patch

    val delegate = classLoader.loadClass("com.facebook.react.runtime.ReactInstance\$loadJSBundle\$1")
    val loadAsset = delegate.getDeclaredMethod(
        "loadScriptFromAssets", AssetManager::class.java, String::class.java, Boolean::class.javaPrimitiveType,
    )
    val loadFile = delegate.getDeclaredMethod(
        "loadScriptFromFile", String::class.java, String::class.java, Boolean::class.javaPrimitiveType,
    ).apply { isAccessible = true }
    val edits = twitchHermesEdits.filter { it.feature in enabled }
    val cache = File(appContext.codeCacheDir, "nexalloy-twitch")
    val cacheKey = MessageDigest.getInstance("SHA-256").digest(
        "${packageInfo.lastUpdateTime}:$edits".toByteArray(),
    ).toHexString().take(24)
    val bundle = File(cache, "$cacheKey.hbc")
    val lock = Any()

    // Mirrors Lurk's ReactInstance asset loader redirect. Bundle preparation only runs on this loader.
    loadAsset.hookMethod {
        before { param ->
            val url = param.args[1] as? String ?: return@before
            if (url != "assets://$TWITCH_BUNDLE_NAME") return@before
            val assets = param.args[0] as AssetManager
            val prepared = synchronized(lock) {
                try {
                    prepareTwitchBundle(bundle, assets, edits)
                    true
                } catch (error: Exception) {
                    XposedBridge.log("GhostSew Twitch: React Native bundle preparation failed (${error.javaClass.simpleName})")
                    false
                }
            }
            twitchDetailedDeletes = prepared && TwitchHermesFeature.DELETED_MESSAGES in enabled
            if (!prepared) return@before
            loadFile.invoke(param.thisObject, bundle.absolutePath, url, param.args[2])
            param.result = null
        }
    }
}

private fun prepareTwitchBundle(bundle: File, assets: AssetManager, edits: List<TwitchHermesEdit>) {
    if (bundle.isFile && bundle.length() == TWITCH_HERMES_SIZE.toLong()) return
    val directory = requireNotNull(bundle.parentFile)
    check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
    val temporary = File.createTempFile("twitch-bundle-", ".tmp", directory)
    try {
        assets.open(TWITCH_BUNDLE_NAME, AssetManager.ACCESS_STREAMING).use { stock ->
            temporary.outputStream().buffered().use { output -> applyTwitchHermesEdits(stock, output, edits) }
        }
        try {
            Files.move(temporary.toPath(), bundle.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), bundle.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        directory.listFiles()?.filter { it.extension == "hbc" && it.lastModified() < cutoff && it != bundle }
            ?.forEach(File::delete)
    } finally {
        temporary.delete()
    }
}

internal fun applyTwitchHermesEdits(stock: InputStream, output: OutputStream, edits: List<TwitchHermesEdit>) {
    val sourceDigest = MessageDigest.getInstance("SHA-256")
    val hermesDigest = MessageDigest.getInstance("SHA-1")
    val checkedSource = DigestInputStream(stock, sourceDigest)
    val checkedOutput = DigestOutputStream(output, hermesDigest)
    val buffer = ByteArray(64 * 1024)
    val footer = TWITCH_HERMES_SIZE - HERMES_FOOTER_BYTES
    var position = 0

    fun copyTo(target: Int) {
        require(target in position..footer)
        while (position < target) {
            val count = checkedSource.read(buffer, 0, minOf(buffer.size, target - position))
            if (count < 0) throw EOFException("Incomplete Twitch bundle")
            checkedOutput.write(buffer, 0, count)
            position += count
        }
    }

    for (edit in edits) {
        val expected = edit.original.hexToByteArray()
        val replacement = edit.replacement.hexToByteArray()
        require(expected.size == replacement.size && edit.offset <= footer - expected.size)
        copyTo(edit.offset)
        for (byte in expected) check(checkedSource.read() == (byte.toInt() and 0xff))
        checkedOutput.write(replacement)
        position += expected.size
    }
    copyTo(footer)
    repeat(HERMES_FOOTER_BYTES) { check(checkedSource.read() >= 0) }
    check(checkedSource.read() == -1 && sourceDigest.digest().toHexString() == TWITCH_HERMES_SHA256)
    output.write(hermesDigest.digest())
}
