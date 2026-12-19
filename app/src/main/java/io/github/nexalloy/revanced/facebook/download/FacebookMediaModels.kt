package io.github.nexalloy.revanced.facebook.download

import android.net.Uri
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.net.URI
import java.util.IdentityHashMap

private const val VIDEO_DATA_SOURCE = "com.facebook.video.engine.api.VideoDataSource"
internal const val VIDEO_PLAYER_PARAMS = "com.facebook.video.engine.api.VideoPlayerParams"
private const val MAX_NODES = 256

/*
 * Field hashes and the video-source walk follow Hushfacebook's
 * extensions/facebook/src/main/java/app/morphe/extension/facebook/download/
 * {VideoMenuItem,PlayerSources,StoryPhoto}.java (GPL-3.0). The Uri fields of
 * VideoDataSource were verified with dexdump -d classes4.dex: A08=videoUri,
 * A07=videoHdUri, A06=captionsUri, A0C=abrManifestContent.
 */
internal class FacebookMediaModels(private val tree: Class<*>) {
    private val getString = tree.getMethod("getString", Int::class.javaPrimitiveType)
    private val getTree = tree.getMethod("getTree", Int::class.javaPrimitiveType)
    private val getTreeList = tree.getMethod("getTreeList", Int::class.javaPrimitiveType)
    private val isValid = tree.getMethod("isValidGraphServicesJNIModel")

    private val playableUrl = "playable_url".hashCode()
    private val hdPlayableUrl = "hd_playable_url".hashCode()
    private val attachments = "attachments".hashCode()
    private val subattachments = "subattachments".hashCode()
    private val attachedStory = "attached_story".hashCode()
    private val media = "media".hashCode()
    private val storiesPhotoUri = "stories_photo_uri".hashCode()
    private val uriField = "uri".hashCode()

    fun isTree(model: Any?): Boolean = model != null && tree.isInstance(model) &&
        runCatching { isValid.invoke(model) == true }.getOrDefault(false)

    private fun string(model: Any, field: Int): String? =
        runCatching { getString.invoke(model, field) as? String }
            .getOrNull()?.takeIf { it.startsWith("http", ignoreCase = true) }

    private fun child(model: Any, field: Int): Any? =
        runCatching { getTree.invoke(model, field) }.getOrNull()

    private fun children(model: Any, field: Int): Iterable<*> =
        runCatching { getTreeList.invoke(model, field) as? Iterable<*> }.getOrNull() ?: emptyList<Any>()

    private fun url(model: Any, field: Int): URI? = string(model, field)?.let(::facebookPhotoUri)

    /** Progressive addresses carried by a GraphQLMedia tree, best first. */
    fun videoUrls(model: Any?): List<URI> {
        if (!isTree(model)) return emptyList()
        val current = requireNotNull(model)
        return listOfNotNull(url(current, hdPlayableUrl), url(current, playableUrl)).distinct()
    }

    /** Feed posts keep their media behind attachments, shares and subattachments. */
    fun feedVideoUrls(story: Any?): List<URI> {
        val found = LinkedHashSet<URI>()
        walkFeed(story, 0, found)
        return found.toList()
    }

    private fun walkFeed(node: Any?, depth: Int, found: MutableSet<URI>) {
        if (depth > 2 || !isTree(node)) return
        val current = node ?: return
        found.addAll(videoUrls(current))
        child(current, attachedStory)?.let { walkFeed(it, depth + 1, found) }
        for (attachment in children(current, attachments)) {
            val tree = attachment ?: continue
            if (!isTree(tree)) continue
            child(tree, media)?.let { found.addAll(videoUrls(it)) }
            if (depth < 2) {
                for (sub in children(tree, subattachments)) {
                    child(sub ?: continue, media)?.let { found.addAll(videoUrls(it)) }
                }
            }
            if (found.size >= MAX_FACEBOOK_PHOTOS) return
        }
    }

    private fun mediaOf(card: Any?): Any? {
        if (card == null) return null
        // getMedia is a kept name on StoryCard; the viewer calls it before the menu opens.
        val viaGetter = runCatching { card.javaClass.getMethod("getMedia").invoke(card) }.getOrNull()
        return viaGetter?.takeIf(::isTree)
    }

    /** A story's own video address, from the media its kept getMedia() returns. */
    fun storyVideo(card: Any?): URI? {
        val media = mediaOf(card) ?: return null
        return videoUrls(media).firstOrNull()
            ?: harvestUrls(media, 1).firstOrNull { !isImage(it) }
    }

    /** A photo story's original image, from stories_photo_uri -> uri. */
    fun storyPhoto(card: Any?): URI? {
        val media = mediaOf(card) ?: return null
        if (!isTree(media)) return null
        val image = child(media, storiesPhotoUri) ?: return null
        if (!isTree(image)) return null
        return url(image, uriField)
    }

    fun playerVideoUrl(params: Any?): URI? {
        val source = params?.let { firstFieldValue(it, VIDEO_DATA_SOURCE) } ?: return null
        return sourceUris(source).firstOrNull()
    }

    private fun sourceUris(source: Any): List<URI> =
        fieldsOf(source).mapNotNull { field ->
            if (field.type != Uri::class.java) return@mapNotNull null
            val text = runCatching {
                field.apply { isAccessible = true }.get(source)?.toString()
            }.getOrNull() ?: return@mapNotNull null
            if (text.contains("vtt", true) || text.contains("caption", true) ||
                text.contains("subtitle", true)
            ) return@mapNotNull null
            facebookPhotoUri(text)
        }.distinctBy { it.toString() }
            .sortedByDescending { it.toString().contains("hd", true) }
            .toList()

    private fun isImage(uri: URI): Boolean {
        val path = uri.path.orEmpty().substringBefore('?').lowercase()
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".heic", ".avif", ".gif")
            .any(path::endsWith)
    }

    private fun harvestUrls(host: Any?, maxDepth: Int): List<URI> {
        if (host == null) return emptyList()
        val found = LinkedHashSet<URI>()
        val seen = java.util.Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        seen.add(host)
        queue.add(host to 0)
        var nodes = 0
        while (queue.isNotEmpty() && nodes++ < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            for (field in fieldsOf(node)) {
                val value = runCatching {
                    field.apply { isAccessible = true }.get(node)
                }.getOrNull() ?: continue
                if (value is CharSequence) {
                    facebookPhotoUri(value.toString())?.let(found::add)
                    continue
                }
                if (value is Uri) {
                    facebookPhotoUri(value.toString())?.let(found::add)
                    continue
                }
                if (depth >= maxDepth || value.javaClass.isPrimitive) continue
                val name = value.javaClass.name
                if (!name.startsWith("com.facebook.") && !name.startsWith("X.")) continue
                if (seen.add(value)) queue.add(value to depth + 1)
            }
            if (found.size >= MAX_FACEBOOK_PHOTOS) break
        }
        return found.toList()
    }

    private fun firstFieldValue(host: Any, typeName: String): Any? {
        val field = fieldsOf(host).singleOrNull { it.type.name == typeName } ?: return null
        return runCatching { field.apply { isAccessible = true }.get(host) }.getOrNull()
    }

    private fun fieldsOf(host: Any): Sequence<Field> =
        generateSequence(host.javaClass) { it.superclass }
            .takeWhile { it != null && it != Any::class.java }
            .flatMap { it.declaredFields.asSequence() }
            .filterNot { Modifier.isStatic(it.modifiers) }
}
