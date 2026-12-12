// Adapted from SysAdminDoc/HushPinterest (GPL-3.0): ui/OriginalImagesPatch.kt
// + extensions/pinterest/.../ui/UiHooks.java (imageSizes, closeupImage, pageImage,
// originalRetry, nextOriginal, dimension, mediaAddress and the ads package's
// ModelFields).
// Loads the original image for each pin and in collages, instead of the large
// size. Pinterest's image host can refuse an original's file extension (403/404);
// the follow-up paths then retry the next extension and finally the 736x copy,
// exactly like HushPinterest's injected retry. Fixed defaults from UiHooks:
// images keys "orig"/"originals", page minimum width 736x, page pixel cap 24M,
// rendition dimension bound 8192, retry chain .jpg -> .png -> .webp -> 736x.
package io.github.nexalloy.revanced.pinterest

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The images key that asks Pinterest's API for a pin's original; an "originals" entry still counts. */
internal const val PINTEREST_ORIG_IMAGES_KEY = "orig"
internal const val PINTEREST_ORIG_IMAGES_KEY_PLURAL = "originals"

/** A size key names a page's picture, not a thumbnail or placeholder, from this width up. */
private const val ORIG_IMAGES_LARGE_PAGE_WIDTH = 736
private const val ORIG_IMAGES_MAX_PAGE_PIXELS = 24_000_000.0

private val origImagesModelFields = ConcurrentHashMap<Class<*>, Map<String, Field>>()

/** Reads a Pinterest model's fields by the JSON name its Gson annotation carries (the annotation's own class is renamed too). */
private fun origImagesFieldsOf(type: Class<*>): Map<String, Field> =
    origImagesModelFields.computeIfAbsent(type) { cls ->
        val found = HashMap<String, Field>()
        var at: Class<*>? = cls
        while (at != null && at != Any::class.java) {
            for (field in at.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val name = origImagesJsonName(field) ?: continue
                if (found.containsKey(name)) continue
                runCatching { field.isAccessible = true }.onFailure { continue }
                found[name] = field
            }
            at = at.superclass
        }
        found
    }

private fun origImagesJsonName(field: Field): String? {
    for (annotation in field.declaredAnnotations) {
        val value = annotation.javaClass.declaredMethods.firstOrNull {
            it.name == "value" && it.returnType == String::class.java
        } ?: continue
        val name = runCatching { value.invoke(annotation) as? String }.getOrNull() ?: continue
        if (name.isNotEmpty()) return name
    }
    return null
}

private fun origImagesRead(fields: Map<String, Field>, model: Any, json: String): Any? =
    runCatching { fields[json]?.get(model) }.getOrNull()

/**
 * Pinterest's closeup reads both dimensions as doubles and a missing one as zero,
 * and steps down to a smaller size past the screen's texture limit.
 */
private fun origImagesDimension(value: Any?): Boolean {
    if (value !is Number) return false
    val number = value.toDouble()
    return number >= 1 && number <= 8192
}

/** A Pinterest media address, checked with the same CDN rules as the module's download patch. */
private fun origImagesMediaAddress(value: Any?): Boolean =
    value is String && pinterestCdnUri(value) != null

/** The pin's original image in place of the large one its closeup shows, with its dimensions and address checked. */
private fun origImagesCloseupOriginal(imagesGetter: Method, pin: Any?): Any? {
    if (pin == null) return null
    val images = runCatching { imagesGetter.invoke(pin) }.getOrNull() as? Map<*, *> ?: return null
    val original = images[PINTEREST_ORIG_IMAGES_KEY] ?: images[PINTEREST_ORIG_IMAGES_KEY_PLURAL] ?: return null
    val fields = origImagesFieldsOf(original.javaClass)
    if (!origImagesDimension(origImagesRead(fields, original, "width")) ||
        !origImagesDimension(origImagesRead(fields, original, "height")) ||
        !origImagesMediaAddress(origImagesRead(fields, original, "url"))) return null
    return original
}

/** An idea pin page's original address, or null to keep what Pinterest picked. Only large sizes change. */
private fun origImagesLargePageSize(size: String?): Boolean {
    if (size == null || !size.endsWith("x")) return false
    val width = size.dropLast(1).toIntOrNull() ?: return false
    return width >= ORIG_IMAGES_LARGE_PAGE_WIDTH
}

private fun origImagesPageOriginal(images: Map<*, *>): String? {
    val original = images[PINTEREST_ORIG_IMAGES_KEY] ?: images[PINTEREST_ORIG_IMAGES_KEY_PLURAL] ?: return null
    val fields = origImagesFieldsOf(original.javaClass)
    val width = origImagesRead(fields, original, "width") as? Number ?: return null
    val height = origImagesRead(fields, original, "height") as? Number ?: return null
    if (!origImagesDimension(width) || !origImagesDimension(height) ||
        width.toDouble() * height.toDouble() > ORIG_IMAGES_MAX_PAGE_PIXELS) return null
    val url = origImagesRead(fields, original, "url") ?: return null
    return if (origImagesMediaAddress(url)) url as String else null
}

/**
 * The next address for a refused original: .jpg, then .png, then .webp, then the
 * 736x copy every picture has. Only an original has a next address, so the walk
 * always ends. Ported from UiHooks.nextOriginal.
 */
private fun origImagesNextOriginal(address: String?): String? {
    if (address == null) return null
    val uri = runCatching { URI(address) }.getOrNull() ?: return null
    val path = uri.rawPath ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals("i.pinimg.com", ignoreCase = true) ||
        uri.port != -1 || uri.rawUserInfo != null || !path.startsWith("/originals/")) return null
    val dot = path.lastIndexOf('.')
    if (dot <= path.lastIndexOf('/')) return null
    val stem = path.substring(0, dot)
    val base = "https://i.pinimg.com"
    return when (path.substring(dot + 1).lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> base + stem + ".png"
        "png" -> base + stem + ".webp"
        else -> base + "/736x/" + stem.removePrefix("/originals/") + ".jpg"
    }
}

/**
 * The next request to try after the response refused an original, or null to let
 * the answer stand. Uses the network library's own redirect pieces: the resolved
 * address goes into the answered request's builder, and the builder builds the
 * next request.
 */
private fun origImagesRetryRequest(
    status: Field,
    answered: Field,
    address: Field,
    resolve: Method,
    newBuilder: Method,
    build: java.lang.reflect.Constructor<*>,
    builderAddress: Field,
    response: Any?,
): Any? {
    if (response == null) return null
    val code = runCatching { status.getInt(response) }.getOrNull() ?: return null
    if (code != 403 && code != 404) return null
    val asked = runCatching { answered.get(response) }.getOrNull() ?: return null
    val refused = runCatching { address.get(asked) }.getOrNull() ?: return null
    val next = origImagesNextOriginal(refused.toString()) ?: return null
    val resolved = runCatching { resolve.invoke(refused, next) }.getOrNull() ?: return null
    val builder = runCatching { newBuilder.invoke(asked) }.getOrNull() ?: return null
    if (runCatching { builderAddress.set(builder, resolved) }.isFailure) return null
    return runCatching { build.newInstance(builder) }.getOrNull()
}

val PinterestOriginalImages = patch(
    name = "Original-quality images",
    description = "Loads the original image for each pin and in collages, instead of the large " +
        "size. Pictures look sharper but use more data. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest original image bindings support 14.45.0 only"
    }

    // 1. The collage image model answers its original rendition first, where it has one.
    runCatching {
        val original = ::pinterestOrigImagesOriginalRendition.field
        val chooser = ::pinterestOrigImagesChooser.method
        val answered = AtomicInteger()
        chooser.hookMethod {
            before { param ->
                val image = runCatching { original.get(param.thisObject) }.getOrNull() ?: return@before
                param.result = image
                if (answered.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: collage image chooser answered the original")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: image model original chooser hook installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: image chooser skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // 2. The pin closeup asks for the original size and shows the original whenever one arrived.
    runCatching {
        val closeup = ::pinterestOrigImagesCloseup.dexMethodList.map { it.toMethod() }
        if (closeup.size != 4) throw NoSuchElementException("closeup chain incomplete")
        val builder = closeup[0]
        val largeHelper = closeup[1]
        val sizeSet = closeup[2]
        val imagesGetter = closeup[3]
        val added = AtomicInteger()
        sizeSet.hookMethod {
            after { param ->
                if (param.hasThrowable() || param.result == null) return@after
                runCatching {
                    @Suppress("UNCHECKED_CAST")
                    (param.result as MutableSet<Any?>).add(PINTEREST_ORIG_IMAGES_KEY)
                }.onFailure {
                    if (added.incrementAndGet() <= 3) XposedBridge.log("NexAlloy Pinterest: image size set unchanged (${it.javaClass.simpleName})")
                }
            }
        }
        // The helper is replaced only while the closeup builder runs, so other
        // callers of the large image helper keep Pinterest's own answer.
        val inBuilder = ThreadLocal.withInitial { false }
        builder.hookMethod {
            before { inBuilder.set(true) }
            after { inBuilder.set(false) }
        }
        val replaced = AtomicInteger()
        largeHelper.hookMethod {
            before { param ->
                if (!inBuilder.get()) return@before
                val original = origImagesCloseupOriginal(imagesGetter, param.args[0]) ?: return@before
                param.result = original
                if (replaced.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: closeup shows the original image")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: closeup original image hooks installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: closeup hooks skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // 3. Idea pin pages answer the page's original when asked for a large size.
    runCatching {
        val pages = ::pinterestOrigImagesPageLookups.dexMethodList.map { it.toMethod() }
        if (pages.size != 6) throw NoSuchElementException("page lookups incomplete")
        val answered = AtomicInteger()
        pages.chunked(3).forEach { (lookup, holder, images) ->
            lookup.hookMethod {
                before { param ->
                    if (!origImagesLargePageSize(param.args[1] as? String)) return@before
                    val pageImages = runCatching { images.invoke(holder.invoke(param.args[0])) }.getOrNull()
                        as? Map<*, *> ?: return@before
                    val url = origImagesPageOriginal(pageImages) ?: return@before
                    param.result = url
                    if (answered.incrementAndGet() <= 3) {
                        XposedBridge.log("NexAlloy Pinterest: idea pin page shows the original image")
                    }
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: page image original hooks installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: page image hooks skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // 4. Where the image host refused an original (wrong file extension in Pinterest's
    // data), the follow-up paths try the next address: the network library's own
    // follow-up answers the retry request, and Pinterest's Cronet client loop
    // re-proceeds through the chain after closing the refused response.
    runCatching {
        val parts = ::pinterestOrigImagesRetryParts.dexMethodList.map { it.toMember() }
        if (parts.size != 6) throw NoSuchElementException("retry parts incomplete")
        val stock = parts[0] as Method
        val loop = parts[1] as Method
        val resolve = parts[2] as Method
        val newBuilder = parts[3] as Method
        val build = parts[4] as java.lang.reflect.Constructor<*>
        val proceed = parts[5] as Method
        val fields = ::pinterestOrigImagesRetryFields.fieldList
        if (fields.size != 4) throw NoSuchElementException("retry fields incomplete")
        val status = fields[0]
        val answered = fields[1]
        val address = fields[2]
        val builderAddress = fields[3]
        val retried = AtomicInteger()
        stock.hookMethod {
            after { param ->
                if (param.hasThrowable() || param.result != null) return@after
                val next = origImagesRetryRequest(status, answered, address, resolve, newBuilder, build, builderAddress, param.args[0])
                    ?: return@after
                param.result = next
                if (retried.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: refused original retried through the follow-up")
                }
            }
        }
        loop.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                val response = param.result ?: return@after
                val chain = param.args[0] ?: return@after
                val next = origImagesRetryRequest(status, answered, address, resolve, newBuilder, build, builderAddress, response)
                    ?: return@after
                // The refused response never reaches its reader; close it like the
                // loop's own redirect path does, then re-proceed with the retry.
                runCatching { response.javaClass.getMethod("close").invoke(response) }
                param.result = runCatching { proceed.invoke(chain, next) }.getOrNull() ?: response
                if (retried.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: refused original retried through the Cronet loop")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: original retry hooks installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: original retry hooks skipped: ${it.javaClass.simpleName} ${it.message}")
    }
}
