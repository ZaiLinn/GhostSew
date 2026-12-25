package io.github.nexalloy.revanced.instagram

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.HashSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Central version map for Instagram's media/quality bindings.
 *
 * The quality and photo-size patches previously each held their own 457-vs-459 "if (isInstagram459)"
 * string literals and resolved them independently; when 460 lands, only this table plus the
 * structural checks in [IgxMediaBindings] need review.
 */
internal object IgMediaClassTable {
    const val MEDIA_EXT_459 = "X.09dk"
    const val MEDIA_EXT_457 = "com.instagram.feed.media.MediaExtKt"
    const val MEDIA_CLASS_457 = "com.instagram.feed.media.Media"

    const val STORY_UPLOAD_HOLDER_459 = "X.0eXQ"
    const val STORY_UPLOAD_HOLDER_457 = "X.0akU"
    const val STORY_UPLOAD_CHECK_METHOD = "A08"
    const val STORY_UPLOAD_BITRATE_SETTER = "A07"

    const val PHOTO_HDR_GATE_459 = "X.0bUM"
    const val PHOTO_HDR_GATE_457 = "X.0RjC"
    const val PHOTO_HDR_GATE_METHOD = "A00"
    const val PHOTO_HDR_COLOR_OWNER_459 = "X.0cRz"
    const val PHOTO_HDR_COLOR_OWNER_457 = "X.0SeO"
    const val PHOTO_HDR_COLOR_PROVIDER_FIELD = "A03"

    const val VIDEO_HDR_CANDIDATE_459 = "X.0KIF"
    const val VIDEO_HDR_CANDIDATE_457 = "X.0KEo"
    val VIDEO_HDR_SEARCH_459 = listOf("X.0KEb")
    val VIDEO_HDR_SEARCH_457 = listOf("X.0KCB", "X.0KEq")
    const val VIDEO_HDR_SEARCH_METHOD = "A00"

    fun storyUploadHolder(modern: Boolean) = if (modern) STORY_UPLOAD_HOLDER_459 else STORY_UPLOAD_HOLDER_457
    fun photoHdrGate(modern: Boolean) = if (modern) PHOTO_HDR_GATE_459 else PHOTO_HDR_GATE_457
    fun photoHdrColorOwner(modern: Boolean) = if (modern) PHOTO_HDR_COLOR_OWNER_459 else PHOTO_HDR_COLOR_OWNER_457
    fun videoHdrCandidate(modern: Boolean) = if (modern) VIDEO_HDR_CANDIDATE_459 else VIDEO_HDR_CANDIDATE_457
    fun videoHdrSearches(modern: Boolean) = if (modern) VIDEO_HDR_SEARCH_459 else VIDEO_HDR_SEARCH_457
}

/**
 * Single place that resolves Pando's Bu7(int) reader and structural quality bindings.
 * Pando Bu7(int) reflection lookups are cached per Class so FullResolutionPhotos, ProfilePicture,
 * DownloadMedia, and StoryDownload never repeat getDeclaredMethod("Bu7", int) on hot paths.
 */
internal object IgxMediaBindings {
    private val pandoReaderCache = ConcurrentHashMap<Class<*>, Method>()
    private val pandoMisses = ConcurrentHashMap.newKeySet<Class<*>>()

    /** Returns the cached Pando Bu7(int) instance method of [cls], or null when absent. */
    fun pandoReaderOrNull(cls: Class<*>): Method? {
        pandoReaderCache[cls]?.let { return it }
        if (cls in pandoMisses) return null
        val found = cls.declaredMethods.firstOrNull {
            it.name == "Bu7" &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.returnType != Void.TYPE &&
                !Modifier.isAbstract(it.modifiers) &&
                !Modifier.isStatic(it.modifiers)
        }?.apply { isAccessible = true }
        if (found != null) {
            pandoReaderCache[cls] = found
            return found
        }
        pandoMisses.add(cls)
        return null
    }

    fun pandoReader(cls: Class<*>): Method =
        pandoReaderOrNull(cls) ?: throw NoSuchMethodException("${cls.name} has no Pando Bu7(int) reader")

    fun imageInfoGetter(cls: Class<*>, imageInfo: Class<*>, modern: Boolean): Method {
        val reader = if (modern) pandoReader(cls) else IgxReflect.method(cls, "A3C")
        val expected = if (modern) Any::class.java else imageInfo
        if (reader.returnType != expected) {
            throw NoSuchMethodException("${cls.name}.${reader.name} must return ${expected.name}")
        }
        return reader
    }

    /** Story upload bindings resolved with structural field-type checks, not blind field names. */
    fun resolveStoryUpload(loader: ClassLoader): IgxStoryUploadBindings {
        val modern = loader.isInstagram459
        val owner = IgxReflect.clazz(loader, IgMediaClassTable.storyUploadHolder(modern))
        val checkMethod = owner.declaredMethods.single {
            it.name == IgMediaClassTable.STORY_UPLOAD_CHECK_METHOD &&
                it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterCount == 0 &&
                !Modifier.isAbstract(it.modifiers)
        }.apply { isAccessible = true }
        val bitrateSetter = owner.declaredMethods.single {
            it.name == IgMediaClassTable.STORY_UPLOAD_BITRATE_SETTER &&
                it.parameterCount == 1 &&
                !Modifier.isAbstract(it.modifiers)
        }.apply { isAccessible = true }

        val shareTypeField = owner.declaredFields.single {
            it.name == "A02" && !Modifier.isStatic(it.modifiers) && it.type.isEnum
        }.apply { isAccessible = true }

        val paramsField = bitrateSetter.parameterTypes.single().declaredFields.single {
            it.name == "A02" && !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive
        }.apply { isAccessible = true }
        val paramsClass = paramsField.type
        val bitrateFields = paramsClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType && it.name in setOf("A01", "A04")
        }
        val bitrateA = bitrateFields.singleOrNull { it.name == "A01" }?.apply { isAccessible = true }
            ?: throw NoSuchFieldException("Story bitrate field A01 not an int on ${paramsClass.name}")
        val bitrateB = bitrateFields.singleOrNull { it.name == "A04" }?.apply { isAccessible = true }
            ?: throw NoSuchFieldException("Story bitrate field A04 not an int on ${paramsClass.name}")
        return IgxStoryUploadBindings(checkMethod, bitrateSetter, shareTypeField, paramsField, bitrateA, bitrateB)
    }

    fun resolvePhotoHdrColor(loader: ClassLoader): Pair<Class<*>, Field> {
        val owner = IgxReflect.clazz(loader, IgMediaClassTable.photoHdrColorOwner(loader.isInstagram459))
        val field = owner.getDeclaredField(IgMediaClassTable.PHOTO_HDR_COLOR_PROVIDER_FIELD).apply { isAccessible = true }
        check(field.type.isInterface && !Modifier.isStatic(field.modifiers)) {
            "Photo HDR color provider field must be a non-static interface"
        }
        return owner to field
    }

    fun resolvePhotoHdrGate(loader: ClassLoader): Method {
        val cls = IgxReflect.clazz(loader, IgMediaClassTable.photoHdrGate(loader.isInstagram459))
        return cls.declaredMethods.single {
            it.name == IgMediaClassTable.PHOTO_HDR_GATE_METHOD &&
                Modifier.isStatic(it.modifiers) &&
                it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterCount == 1 &&
                it.parameterTypes[0].name.contains("UserSession")
        }.apply { isAccessible = true }
    }

    fun resolveVideoHdrCandidate(loader: ClassLoader): java.lang.reflect.Constructor<*> {
        val cls = IgxReflect.clazz(loader, IgMediaClassTable.videoHdrCandidate(loader.isInstagram459))
        return cls.declaredConstructors.single {
            it.parameterCount == 6 && it.parameterTypes[5] == Boolean::class.javaPrimitiveType
        }.apply { isAccessible = true }
    }

    fun resolveVideoHdrSearches(loader: ClassLoader): List<Method> {
        val out = ArrayList<Method>(2)
        for (name in IgMediaClassTable.videoHdrSearches(loader.isInstagram459)) {
            runCatching {
                val cls = IgxReflect.clazz(loader, name)
                cls.declaredMethods.single {
                    it.name == IgMediaClassTable.VIDEO_HDR_SEARCH_METHOD &&
                        it.parameterCount == 6 &&
                        it.returnType == HashSet::class.java &&
                        it.parameterTypes[4] == Boolean::class.javaPrimitiveType
                }.apply { isAccessible = true }.let(out::add)
            }
        }
        return out
    }
}

internal class IgxStoryUploadBindings(
    val checkMethod: Method,
    val bitrateSetter: Method,
    private val shareTypeField: Field,
    private val paramsField: Field,
    private val bitrateFieldA: Field,
    private val bitrateFieldB: Field,
) {
    fun isStory(holder: Any?): Boolean {
        if (holder == null) return false
        val shareType = runCatching { shareTypeField.get(holder) }.getOrNull() ?: return false
        return (shareType as? Enum<*>)?.name == "STORY"
    }

    fun raiseStoryBitrate(holder: Any?, setterArg: Any?, floor: Int) {
        if (holder == null || setterArg == null) return
        if (!isStory(holder)) return
        val params = paramsField.get(setterArg) ?: return
        val bitrate = bitrateFieldA.getInt(params)
        if (bitrate <= 0 || bitrate >= floor) return
        bitrateFieldA.setInt(params, floor)
        bitrateFieldB.setInt(params, floor)
    }
}
