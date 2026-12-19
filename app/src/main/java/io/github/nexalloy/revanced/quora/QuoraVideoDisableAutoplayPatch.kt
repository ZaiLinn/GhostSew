// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/quora/video/DisableVideoAutoplayPatch.kt
package io.github.nexalloy.revanced.quora

import android.webkit.WebView
import app.morphe.extension.shared.Logger
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicInteger

// QWebViewController.initWebView(QWebView) configures the app WebView and calls
// WebSettings.setMediaPlaybackRequiresUserGesture(false), which lets pages start videos
// on their own. Verified against Quora 3.2.47.
internal object QuoraVideoInitWebViewFingerprint : Fingerprint(
    definingClass = "Lcom/quora/android/fragments/qwvf/QWebViewController;",
    name = "initWebView",
    returnType = "V",
)

private val quoraVideoErrors = AtomicInteger()

/**
 * The build-time patch rewrites the false argument of the setMediaPlaybackRequiresUserGesture
 * call inside initWebView to true. Runtime hooks cannot rewrite the argument of an inner
 * call, so this port re-applies the requirement to the same WebView right after
 * initWebView returns, which covers exactly the call site the upstream patch changed.
 */
val QuoraVideoDisableAutoplay = patch(
    name = "Disable video autoplay",
    description = "Videos in the feed and in answers only play when you tap them. Adapted for Quora 3.2.47.",
    use = true,
) {
    QuoraVideoInitWebViewFingerprint.hookMethod {
        after { param ->
            runCatching {
                val webView = param.args[0] as? WebView ?: return@runCatching
                webView.settings.setMediaPlaybackRequiresUserGesture(true)
            }.onFailure {
                if (quoraVideoErrors.incrementAndGet() <= 3) {
                    Logger.printException({ "Quora video autoplay: failed to require user gesture" }, it)
                }
            }
        }
    }

    Logger.printInfo { "Quora video autoplay hook installed" }
}
