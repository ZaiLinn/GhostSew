package io.github.nexalloy.revanced.wikipedia.reading

import android.net.Uri
import android.webkit.WebResourceRequest
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.wikipedia.WIKIPEDIA_50625

private const val HD_WIDTH = 1920
private val thumbnail = Regex(
    """https://(?:upload|thumb)\.wikimedia\.org/wikipedia/[\w-]+/thumb/[a-f0-9]/[a-f0-9]{2}/""" +
        """[^/?#]+\.(?:jpe?g|png|webp|svg)/([0-9]{1,5})px-[^/?#]+\.(?:jpe?g|png|webp)(?:[?#].*)?""",
    RegexOption.IGNORE_CASE,
)

internal fun highResolutionUrl(url: String): String {
    val width = thumbnail.matchEntire(url)?.groups?.get(1) ?: return url
    if (width.value.toInt() !in 200 until HD_WIDTH) return url
    return url.replaceRange(width.range, HD_WIDTH.toString())
}

val HighResolutionImages = patch(
    name = "High resolution images",
    description = "Requests 1920 px Wikimedia thumbnails in articles and native views. Uses more data.",
    supportedVersions = setOf(WIKIPEDIA_50625),
    prewarmDexKit = false,
) {
    // Coil uses this URL for both the disk cache key and the network request.
    runCatching {
        classLoader.loadClass("coil3.network.NetworkFetcher").declaredConstructors.single {
            it.parameterTypes.firstOrNull() == String::class.java &&
                it.parameterTypes.getOrNull(1)?.name == "coil3.request.Options"
        }
    }.onSuccess { fetcher ->
        fetcher.hookMethod {
            before { param ->
                val url = param.args[0] as? String ?: return@before
                param.args[0] = highResolutionUrl(url)
            }
        }
    }.onFailure {
        Logger.printInfo { "NexAlloy Wikipedia: Coil NetworkFetcher not found, skipping native HD images: $it" }
    }

    // Inline article images bypass Coil. Delegate all original request metadata.
    runCatching {
        classLoader.loadClass("org.wikipedia.dataclient.okhttp.OkHttpWebViewClient")
            .getDeclaredMethod("request", WebResourceRequest::class.java)
    }.onSuccess { request ->
        request.hookMethod {
            before { param ->
                val original = param.args[0] as? WebResourceRequest ?: return@before
                if (original.method != "GET" || original.isForMainFrame) return@before
                val url = original.url?.toString() ?: return@before
                val upgraded = highResolutionUrl(url)
                if (upgraded == url) return@before
                val uri = Uri.parse(upgraded)
                param.args[0] = object : WebResourceRequest by original {
                    override fun getUrl(): Uri = uri
                }
            }
        }
    }.onFailure {
        Logger.printInfo { "NexAlloy Wikipedia: OkHttpWebViewClient.request not found, skipping article HD images: $it" }
    }
}
