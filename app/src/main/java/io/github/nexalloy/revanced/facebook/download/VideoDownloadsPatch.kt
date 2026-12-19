package io.github.nexalloy.revanced.facebook.download

import android.os.Build
import android.view.Menu
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val TREE = "com.facebook.graphservice.tree.TreeJNI"
private const val FEED_VIDEO_MENU_ID = 0x4e410701
private const val REEL_ROW_ID = "nexalloy_download_reel"

internal val FacebookDownloadFeedVideos = patch(
    name = "Download feed videos",
    description = "Add a Download video item to the menu of videos in the feed and Watch (Facebook 588 and 591).",
    prewarmDexKit = false,
    supportedVersions = facebookDownloadVersions,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@patch

    val icon = facebookMenuBindings(installedVersionName).icon
    val models = FacebookMediaModels(classLoader.loadClass(TREE))
    val downloads = FacebookMediaDownloads(appContext)
    var count = 0
    for (method in ::feedVideoMenus.dexMethodList) {
        val types = method.paramTypeNames
        val menu = types.indexOf("android.view.Menu")
        // GraphQLStory is obfuscated to X.02iu on 588; the story model is the
        // second-to-last argument, immediately before PlayerOrigin.
        val story = types.lastIndex - 1
        if (menu < 0) continue
        method.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                runCatching {
                    val target = param.args.getOrNull(menu) as? Menu ?: return@runCatching
                    if (target.findItem(FEED_VIDEO_MENU_ID) != null) return@runCatching
                    val sources = models.feedVideoUrls(param.args.getOrNull(story))
                    if (sources.isEmpty()) return@runCatching
                    val title = appContext.facebookPhotoText("下载视频", "Download video")
                    target.add(Menu.NONE, FEED_VIDEO_MENU_ID, Menu.NONE, title)
                        .setIcon(icon)
                        .setOnMenuItemClickListener {
                            downloads.enqueue(sources)
                            true
                        }
                }.onFailure { error ->
                    Logger.printException({ "NexAlloy feed video menu: keeping Facebook's menu" }, error)
                }
            }
        }
        count++
    }
    check(count > 0) { "No Facebook feed video menu hooks matched for $installedVersionName" }
}

internal val FacebookDownloadReels = patch(
    name = "Download reels",
    description = "Add a Download row to the More menu of reels (Facebook 588 and 591).",
    prewarmDexKit = false,
    supportedVersions = facebookDownloadVersions,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@patch

    val models = FacebookMediaModels(classLoader.loadClass(TREE))
    val downloads = FacebookMediaDownloads(appContext)
    var count = 0
    for (dex in ::reelMoreSheetRows.dexMethodList) {
        val method = dex.toMethod()
        // Argument 6 holds a weak reference to the active player. Capture its params
        // while building the menu so a later click cannot select a different reel.
        val manager = method.parameterTypes[6]
        val active = manager.getMethod(if (installedVersionName == FACEBOOK_591) "A0F" else "A0E")
        val params = active.returnType.declaredMethods.single {
            it.parameterCount == 0 && it.returnType.name == VIDEO_PLAYER_PARAMS
        }
        method.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                runCatching {
                    val owner = param.args[6] ?: return@runCatching
                    val player = active.invoke(owner) ?: return@runCatching
                    val current = params.invoke(player) ?: return@runCatching
                    val list = param.args.lastOrNull { it is List<*> }
                    addSheetRow(
                        list,
                        appContext.facebookPhotoText("下载视频", "Download video"),
                        REEL_ROW_ID,
                    ) {
                        val source = models.playerVideoUrl(current)
                        if (source == null || !downloads.enqueue(listOf(source))) {
                            Utils.showToastShort(
                                appContext.facebookPhotoText("找不到视频地址", "Couldn't find the video address"),
                            )
                        }
                    }
                }.onFailure { error ->
                    Logger.printException({ "NexAlloy reel menu: keeping Facebook's rows" }, error)
                }
            }
        }
        count++
    }
    check(count > 0) { "No Facebook reel More-menu hooks matched for $installedVersionName" }
}
