package io.github.nexalloy.revanced.twitter.downloads

import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.ExtensionResourceHook
import io.github.nexalloy.R
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Proxy
import io.github.nexalloy.revanced.twitter.custom.XImageUrl
import io.github.nexalloy.revanced.twitter.settings.SettingsTitleConstructor
import io.github.nexalloy.revanced.twitter.settings.xUnit

// The sheet key also identifies the gallery snapshot. Never use a global "last seen" post.
private class BatchSave(val items: List<*>)

val XBatchSave = patch(
    name = "Batch save media",
    description = "Adds Save all media beside Save in multi-item photo menus. Saves original images to Pictures/X and MP4 files to Movies/X.",
    use = false,
) {
    dependsOn(ExtensionResourceHook)
    val source = mediaSource()
    val photo = ::xPhotoUrl.field
    val imageUrl = XImageUrl.method
    val flow = ::xGalleryFlow.field
    val value = ::xGalleryValue.method
    val media = ::xGalleryItems.field
    val dismiss = XPhotoDismiss.method
    val downloads = MediaDownloads(appContext)
    val save = XPhotoSave.declaredClass
    val key = ::xSheetKey.field
    val icon = ::xSheetIcon.field
    val item = XSheetItem.constructor
    val title = ::SettingsTitleConstructor.constructor
    val immutableList = ::xPhotoSheetFactory.method
    val dispatch = ::xSheetDispatch.method
    val handler = ::xSheetHandler.field
    val owner = ::xPhotoHandler.field
    val unit = classLoader.xUnit()
    val rows = XSheetRows.method

    fun controller(callback: Any?): Any? {
        if (!handler.declaringClass.isInstance(callback)) return null
        val action = handler.get(callback)
        if (!owner.declaringClass.isInstance(action)) return null
        return owner.get(action)?.takeIf(flow.declaringClass::isInstance)
    }
    fun items(controller: Any) = media.get(value.invoke(flow.get(controller))) as? List<*>
    fun report(error: Throwable) {
        XposedBridge.log("NexAlloy X: batch save failed (${error.javaClass.simpleName})")
    }

    fun enqueue(gallery: Any, request: BatchSave) {
        if (items(gallery) != request.items) return
        val sources = gallerySources(request.items) { model ->
            when {
                source.supports(model) -> source.source(model)
                photo.declaringClass.isInstance(model) -> {
                    val raw = photo.get(model) as? String
                    if (photoCdnUri(raw) == null) null
                    else photoCdnUri(imageUrl.invoke(null, raw, "orig") as? String)
                }
                else -> null
            }
        }
        downloads.enqueue(sources, request.items.size)
    }

    val labelId = if (appContext.resources.configuration.locales[0].language == "zh")
        R.string.x_batch_save_zh else R.string.x_batch_save

    // Handle only our row before X casts the key to its sealed photo action type.
    dispatch.hookMethod {
        before { param ->
            val row = param.args[0]
            if (!key.declaringClass.isInstance(row)) return@before
            val request = key.get(row) as? BatchSave ?: return@before
            param.result = unit
            runCatching {
                val gallery = controller(param.thisObject) ?: return@runCatching
                if (items(gallery) != request.items) return@runCatching
                dismiss.invoke(gallery)
                enqueue(gallery, request)
            }.onFailure {
                report(it)
                Utils.showToastShort("Could not save gallery")
            }
        }
    }
    rows.hookMethod {
        before { param ->
            val original = param.args[0] as? List<*> ?: return@before
            if (!handler.declaringClass.isInstance(param.args[1])) return@before
            runCatching {
                val gallery = controller(param.args[1]) ?: return@runCatching
                val current = items(gallery)?.takeIf { it.size in 2..8 } ?: return@runCatching
                val index = original.indexOfFirst { save.isInstance(key.get(it)) }
                if (original.any { key.get(it) is BatchSave }) return@runCatching
                val label = title.newInstance(labelId)
                // Match X's native Save icon and default optional sheet fields.
                val extra = item.newInstance(BatchSave(current.toList()), original.getOrNull(index)?.let(icon::get), label, null, false, null, 120)
                val updated = ArrayList<Any?>(original)
                updated.add(if (index >= 0) index + 1 else updated.size, extra)
                param.args[0] = immutableList.invoke(null, updated)
            }.onFailure(::report)
        }
    }

    if (installedVersionName != "12.52.0-prod.01") return@patch
    val bound = ::xOverflowHandler.field
    val callbacks = ::xPopupCallbacks.fieldList
    val popup = XPopupRow.method
    val function = popup.parameterTypes[1]
    val invoke = function.getDeclaredMethod("invoke")
    val label = appContext.getString(labelId)

    fun batchClick(action: Any?, close: Any?): Any? {
        if (!bound.declaringClass.isInstance(action)) return null
        val handlerObject = bound.get(action)
        if (!owner.declaringClass.isInstance(handlerObject)) return null
        val gallery = owner.get(handlerObject)?.takeIf(flow.declaringClass::isInstance) ?: return null
        val current = items(gallery)?.takeIf { it.size in 2..8 } ?: return null
        val request = BatchSave(current.toList())
        return Proxy.newProxyInstance(classLoader, arrayOf(function)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> {
                    runCatching {
                        if (close != null) invoke.invoke(close)
                        enqueue(gallery, request)
                    }.onFailure(::report)
                    unit
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> "Save all media"
            }
        }
    }

    // X uses a compact popup for a single available action. The callback wraps
    // both the dismiss action and the gallery-bound Save action.
    ::xPopupRenderer.method.hookMethod(scopedHook(popup) {
        after { param ->
            val original = param.args[1]
            if (!callbacks.first().declaringClass.isInstance(original)) return@after
            runCatching {
                val pair = callbacks.map { it.get(original) }
                val action = pair.singleOrNull(bound.declaringClass::isInstance) ?: return@runCatching
                val click = batchClick(action, pair.single { it !== action }) ?: return@runCatching
                val extra = param.args.copyOf()
                extra[0] = label
                extra[1] = click
                popup.invoke(null, *extra)
            }.onFailure(::report)
        }
    })

    // When quality, speed or Load in 4K are also offered, X renders a tray.
    val trayItem = XOverflowItem.constructor
    val onClick = ::xOverflowClick.field
    val trayIcon = ::xOverflowIcon.field
    XOverflowMenu.method.hookMethod {
        before { param ->
            val original = param.args[1] as? List<*> ?: return@before
            runCatching {
                for ((index, row) in original.withIndex()) {
                    if (!onClick.declaringClass.isInstance(row)) continue
                    val click = batchClick(onClick.get(row), null) ?: continue
                    val updated = ArrayList<Any?>(original)
                    updated.add(index + 1, trayItem.newInstance(trayIcon.get(row), label, click))
                    param.args[1] = updated
                    break
                }
            }.onFailure(::report)
        }
    }
}
