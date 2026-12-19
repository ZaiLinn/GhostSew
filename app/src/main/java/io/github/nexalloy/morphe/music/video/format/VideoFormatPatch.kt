package io.github.nexalloy.morphe.music.video.format

import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.patches.VideoFormat.FormatInterface
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Proxy

private lateinit var width: Field
private lateinit var height: Field
private lateinit var mimeType: Field
private lateinit var itag: Field

internal class FormatProxy(internal val raw: Any) : FormatInterface {
    override fun patch_getWidth() = width.getInt(raw)
    override fun patch_getHeight() = height.getInt(raw)
    override fun patch_getMimeType() = mimeType.get(raw) as String?
    override fun patch_getItag() = itag.getInt(raw)
}

private val adaptiveFormatHooks = mutableListOf<(String, List<FormatInterface>) -> Unit>()
internal fun hookAdaptiveFormat(hook: (String, List<FormatInterface>) -> Unit) { adaptiveFormatHooks += hook }

private val adaptiveFormatFilters =
    mutableListOf<(String, List<FormatInterface>) -> List<FormatInterface>>()

internal fun hookAdaptiveFormatFilter(hook: (String, List<FormatInterface>) -> List<FormatInterface>) {
    adaptiveFormatFilters += hook
}

private const val ORIGINAL_FORMATS_EXTRA = "nexalloy_original_adaptive_formats"

/**
 * Hooks the formats of the video streams. Infrastructure patch without preferences:
 * other patches register their format callbacks with [hookAdaptiveFormat] or
 * filtering transforms with [hookAdaptiveFormatFilter].
 */
internal val videoFormatPatch = patch {
    width = ::formatWidthField.field
    height = ::formatHeightField.field
    mimeType = ::formatMimeTypeField.field
    itag = ::formatItagField.field
    val videoId = ::streamingVideoIdField.field
    val formats = ::adaptiveFormatsField.field
    val videoIdParamIndex = VideoStreamingDataConstructorFingerprint.dexMethod
        .paramTypeNames.indexOf("java.lang.String")

    VideoStreamingDataConstructorFingerprint.hookMethod {
        before {
            if (adaptiveFormatFilters.isEmpty() || videoIdParamIndex < 0) return@before
            val streamingData = it.args.firstOrNull() ?: return@before
            val id = it.args.getOrNull(videoIdParamIndex) as? String ?: return@before
            if (id.isEmpty() || id == "zzzzzzzzzzz") return@before
            val adaptive = formats.get(streamingData) as? List<*> ?: return@before
            if (adaptive.isEmpty()) return@before

            runCatching {
                var current: List<FormatInterface> = adaptive.mapNotNull { item ->
                    item?.let(::FormatProxy)
                }
                for (filter in adaptiveFormatFilters) {
                    current = filter(id, current)
                }
                if (current.size != adaptive.size) {
                    val filteredRaw = current.map { (it as FormatProxy).raw }
                    val replacement = wrapForFieldType(formats.type, filteredRaw, adaptive)
                    if (replacement != null) {
                        it.setObjectExtra(ORIGINAL_FORMATS_EXTRA, adaptive)
                        formats.set(streamingData, replacement)
                    }
                }
            }.onFailure { err ->
                Logger.printException({ "Adaptive format filter failed" }, err)
            }
        }
        after {
            val original = it.getObjectExtra(ORIGINAL_FORMATS_EXTRA)
            if (original != null) {
                runCatching { formats.set(it.args[0], original) }
            }
            if (adaptiveFormatHooks.isEmpty()) return@after
            val id = videoId.get(it.thisObject) as? String
            val adaptive = formats.get(it.args[0]) as? List<*> ?: return@after
            if (!id.isNullOrEmpty() && id != "zzzzzzzzzzz" && adaptive.isNotEmpty()) {
                val proxies = adaptive.mapNotNull { format -> format?.let(::FormatProxy) }
                adaptiveFormatHooks.forEach { hook -> hook(id, proxies) }
            }
        }
    }
}

private fun wrapForFieldType(fieldType: Class<*>, filtered: List<Any>, original: List<*>): Any? {
    if (fieldType.isInstance(filtered)) return filtered
    if (!fieldType.isInterface) return null
    return Proxy.newProxyInstance(fieldType.classLoader, arrayOf(fieldType)) { _, method, args ->
        val target: Any = if (method.declaringClass.isAssignableFrom(List::class.java) ||
            method.declaringClass == Any::class.java
        ) filtered else original
        if (args == null) method.invoke(target) else method.invoke(target, *args)
    }
}
