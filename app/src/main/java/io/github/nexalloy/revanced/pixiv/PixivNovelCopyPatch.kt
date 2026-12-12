// Adapted from Piracola/Pixiv-Patched (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/pixiv/novelcopy/PixivNovelCopyPatch.kt
// (build-time patch rewritten as runtime hooks for NexAlloy).
package io.github.nexalloy.revanced.pixiv

import android.app.Activity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch

/**
 * Pixiv release the hooked screens and the obfuscated member letters inside them were verified
 * against. The activity classes, the caption view and the shared WebViewClient survive
 * obfuscation (kept for manifest/layout references), but the reader's menu handler and the
 * WebViewClient are single-letter obfuscated names, so the whole patch stays version-guarded.
 */
private const val PIXIV_SUPPORTED_VERSION = "6.205.0"

private const val NOVEL_TEXT_ACTIVITY = "jp.pxv.android.feature.novelviewer.noveltext.NovelTextActivity"
private const val NOVEL_SERIES_ACTIVITY = "jp.pxv.android.feature.novelseriesdetail.NovelSeriesDetailActivity"
private const val CAPTION_VIEW_CLASS = "jp.pxv.android.feature.component.androidview.DetailCaptionAndTagsView"

/**
 * Re-enables text handling on the novel reader: long-press selection in the body (a WebView whose
 * page gets selection CSS injected), the caption and the series description (TextViews that get
 * setTextIsSelectable), and adds a reader menu with copy title, copy author and
 * download-full-text (title, caption, link and body saved as a .txt in Downloads, Android 10+).
 *
 * Runtime translation of the build-time patch, whose injected calls become hooks on the same six
 * methods (all shapes verified on Pixiv 6.205.0):
 *  - NovelTextActivity.onCreate / NovelSeriesDetailActivity.onCreate: a selectable pass is
 *    scheduled over the screen once it exists (the build-time patch ran the same pass first thing
 *    inside onCreate; the delayed passes make the timing equivalent);
 *  - NovelTextActivity.onCreateOptionsMenu: the three menu items are added after the app inflated
 *    its own (the build-time patch added them before, which lands in the same menu);
 *  - the reader toolbar's menu click handler (the static (NovelTextActivity, MenuItem) boolean
 *    method, u() on 6.205.0): observed before the original so the app's own items still work;
 *  - DetailCaptionAndTagsView's caption setter (the one (String) void method, b(String)):
 *    observed after the app installed LinkMovementMethod, so the novel caption becomes selectable
 *    again (illustration captions are left alone, their links stay clickable);
 *  - the shared WebViewClient's onPageFinished (found through its novel-asset loader string): the
 *    selection CSS is injected before the app's own page-finished handling.
 */
val PixivNovelTextCopy = patch(
    name = "Novel text copy",
    description = "Re-enables long-press text selection in the novel body, caption and series " +
        "description, and adds reader menu items to copy the title, copy the author and save the " +
        "full text as a .txt in Downloads (Android 10+). (Pixiv $PIXIV_SUPPORTED_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != PIXIV_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv novel copy: unsupported Pixiv version $versionName, skipping"
        }
        return@patch
    }

    val readerCreated = ::pixivNovelReaderOnCreate.memberOrNull
    if (readerCreated == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: novel reader onCreate not found, body/caption selection not restored" }
    } else {
        readerCreated.hookMethod {
            after { param -> PixivNovelCopyHelper.onScreenCreated(param.thisObject as? Activity) }
        }
    }

    val menuCreated = ::pixivNovelReaderMenuCreated.memberOrNull
    if (menuCreated == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: reader onCreateOptionsMenu not found, copy menu not added" }
    } else {
        menuCreated.hookMethod {
            after { param -> PixivNovelCopyHelper.onCreateOptionsMenu(param.args[0] as? Menu) }
        }
    }

    val menuClick = ::pixivNovelReaderMenuClick.memberOrNull
    if (menuClick == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: reader menu click handler not found, copy menu items do nothing" }
    } else {
        menuClick.hookMethod {
            before { param ->
                PixivNovelCopyHelper.onMenuItemClicked(param.args[0] as? Activity, param.args[1] as? MenuItem)
            }
        }
    }

    val captionBound = ::pixivNovelCaptionBound.memberOrNull
    if (captionBound == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: caption setter not found, novel captions stay non-selectable" }
    } else {
        captionBound.hookMethod {
            after { param -> PixivNovelCopyHelper.onCaptionBound(param.thisObject as? View) }
        }
    }

    val pageFinished = ::pixivNovelPageFinished.memberOrNull
    if (pageFinished == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: reader WebViewClient not found, body selection not restored" }
    } else {
        pageFinished.hookMethod {
            before { param -> PixivNovelCopyHelper.onPageFinished(param.args[0] as? WebView) }
        }
    }

    val seriesCreated = ::pixivNovelSeriesOnCreate.memberOrNull
    if (seriesCreated == null) {
        Logger.printException { "NexAlloy Pixiv novel copy: novel series onCreate not found, series description stays non-selectable" }
    } else {
        seriesCreated.hookMethod {
            after { param -> PixivNovelCopyHelper.onScreenCreated(param.thisObject as? Activity) }
        }
    }

    Logger.printInfo { "NexAlloy Pixiv novel copy installed (Pixiv $PIXIV_SUPPORTED_VERSION)" }
}

/** The novel reader screen's onCreate(Bundle). Unobfuscated: the activity is manifest-registered. */
private val pixivNovelReaderOnCreate = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(NOVEL_TEXT_ACTIVITY)
            name("onCreate")
            paramTypes("android.os.Bundle")
            returnType("void")
        }
    }.single()
}

/** The novel reader screen's onCreateOptionsMenu(Menu). */
private val pixivNovelReaderMenuCreated = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(NOVEL_TEXT_ACTIVITY)
            name("onCreateOptionsMenu")
            paramTypes("android.view.Menu")
            returnType("boolean")
        }
    }.single()
}

/**
 * The handler behind the reader toolbar's OnMenuItemClickListener: the one static
 * (NovelTextActivity, MenuItem) boolean method (u() on 6.205.0). Not found by name — only by
 * shape, so a re-obfuscation of the single letter cannot break it.
 */
private val pixivNovelReaderMenuClick = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(NOVEL_TEXT_ACTIVITY)
            paramTypes(NOVEL_TEXT_ACTIVITY, "android.view.MenuItem")
            returnType("boolean")
        }
    }.single()
}

/**
 * DetailCaptionAndTagsView's caption setter: the one (String) void method (b(String) on 6.205.0,
 * which installs LinkMovementMethod and only then sets the text, silently dropping the
 * textIsSelectable the layout declares). Located by shape, not by its single-letter name.
 */
private val pixivNovelCaptionBound = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(CAPTION_VIEW_CLASS)
            paramTypes("java.lang.String")
            returnType("void")
        }
    }.single()
}

/**
 * The shared in-app WebViewClient's onPageFinished. Pixiv folds every in-app web view into one
 * compiled client (jq6 on 6.205.0) that dispatches on a stored tag; only its novel branch knows the
 * reader. The class is renamed with each release, so it is found through the novel asset loader's
 * unique log string, then the client's own onPageFinished(WebView, String) is matched by shape.
 */
private val pixivNovelPageFinished = findMethodDirect {
    val clientClass = findMethod {
        matcher {
            strings("Error opening asset path")
        }
    }.single().className
    findMethod {
        matcher {
            declaredClass(clientClass)
            name("onPageFinished")
            paramTypes("android.webkit.WebView", "java.lang.String")
            returnType("void")
        }
    }.single()
}

/** The novel series screen's onCreate(Bundle). Unobfuscated: the activity is manifest-registered. */
private val pixivNovelSeriesOnCreate = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(NOVEL_SERIES_ACTIVITY)
            name("onCreate")
            paramTypes("android.os.Bundle")
            returnType("void")
        }
    }.single()
}
