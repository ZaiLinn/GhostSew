package io.github.nexalloy.revanced.twitter.downloads

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall

internal object XVideoMediaFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("MediaContentVideo(mediaId="),
)

internal object XGifMediaFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("MediaContentGif(mediaId="),
)

internal object XMediaVariantFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("MediaVariant(url="),
)

internal object XVideoVariantsFingerprint : Fingerprint(
    classFingerprint = XVideoMediaFingerprint, parameters = emptyList(),
    returnType = "Lkotlinx/collections/immutable/",
)

internal object XGifVariantsFingerprint : Fingerprint(
    classFingerprint = XGifMediaFingerprint, parameters = emptyList(),
    returnType = "Lkotlinx/collections/immutable/",
)

internal object XVideoDownloadableFingerprint : Fingerprint(
    classFingerprint = XVideoMediaFingerprint, parameters = emptyList(), returnType = "Z",
)

internal object XGifDownloadableFingerprint : Fingerprint(
    classFingerprint = XGifMediaFingerprint, parameters = emptyList(), returnType = "Z",
)

// Read the semantic field order from toString's DEX, not reflection enumeration:
// URL and content type have the same Java type and can otherwise be swapped.
internal val xVariantUrl = findFieldDirect {
    XMediaVariantFingerprint.run().instructions.mapNotNull { it.fieldRef }
        .first { it.typeName == "java.lang.String" }
}
internal val xVariantMime = findFieldDirect {
    XMediaVariantFingerprint.run().instructions.mapNotNull { it.fieldRef }
        .last { it.typeName == "java.lang.String" }
}
internal val xVariantBitrate = findFieldDirect {
    XMediaVariantFingerprint.run().instructions.mapNotNull { it.fieldRef }
        .single { it.typeName == "java.lang.Integer" }
}

internal object XGalleryControllerFingerprint : Fingerprint(
    name = "<init>", strings = listOf("immersive_thread_media_continuation_enabled"),
)

internal object XGallerySaveFingerprint : Fingerprint(
    classFingerprint = XGalleryControllerFingerprint, returnType = "V",
    parameters = { listOf(XVideoMediaFingerprint.run().declaredClass!!.superClass!!.descriptor) },
)

internal object XVideoDownloadActionFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("VideoDownloadClicked"),
)

internal object XVideoActionDispatcherFingerprint : Fingerprint(
    returnType = "V", strings = listOf("download_video"),
    parameters = { listOf(XVideoDownloadActionFingerprint.run().declaredClass!!.interfaces.single().descriptor) },
)

internal object XVideoCloseMenuFingerprint : Fingerprint(
    classFingerprint = XVideoActionDispatcherFingerprint, returnType = "V", parameters = emptyList(),
    isStatic = false,
    // The dismiss action clears the menu StateFlow. 12.52 also has a no-arg reader.
    filters = listOf(methodCall(definingClass = "Lkotlinx/coroutines/flow/",
        parameters = listOf("Ljava/lang/Object;"), returnType = "V")),
)

internal object XVideoProgressEventFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("ProgressEvent(event=", ", post="),
)

internal val xPlayerProgress = findFieldDirect {
    val event = XVideoProgressEventFingerprint.run().declaredClass!!.name
    XVideoActionDispatcherFingerprint.run().declaredClass!!.fields.single { it.typeName == event }
}

internal val xProgressEvent = findFieldDirect {
    XVideoProgressEventFingerprint.run().instructions.mapNotNull { it.fieldRef }.first()
}

internal val xProgressMedia = findFieldDirect {
    val video = XVideoMediaFingerprint.run().declaredClass!!
    val gif = XGifMediaFingerprint.run().declaredClass!!
    val shared = video.interfaces.map { it.name }.intersect(gif.interfaces.map { it.name }.toSet())
    xProgressEvent().type.fields.single { it.typeName in shared }
}

internal object XImageMediaFingerprint : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;",
    strings = listOf("MediaContentImage(mediaId=", ", imageUrl="),
)

internal val xPhotoUrl = findFieldDirect {
    XImageMediaFingerprint.run().instructions.mapNotNull { it.fieldRef }
        .filter { it.typeName == "java.lang.String" }[1]
}

// Follow the same state flow and list X uses to look up the current gallery index.
internal object XGalleryIndexFingerprint : Fingerprint(
    classFingerprint = XGalleryControllerFingerprint, returnType = "Ljava/lang/Integer;",
    parameters = { listOf(XVideoMediaFingerprint.run().declaredClass!!.superClass!!.descriptor) },
)

internal val xGalleryFlow = findFieldDirect {
    XGalleryIndexFingerprint.run().instructions.mapNotNull { it.fieldRef }.first()
}

internal val xGalleryValue = findMethodDirect {
    XGalleryIndexFingerprint.run().instructions.mapNotNull { it.methodRef }.single { it.name == "getValue" }
}

internal val xGalleryItems = findFieldDirect {
    XGalleryIndexFingerprint.run().instructions.mapNotNull { it.fieldRef }.single { it.typeName == "java.util.List" }
}

internal object XPhotoSave : Fingerprint(
    definingClass = "Lcom/x/media/", name = "toString", strings = listOf("Save"),
    returnType = "Ljava/lang/String;",
    custom = { usingEqStrings("Save") },
)

internal object XPhotoAction : Fingerprint(
    definingClass = "Lcom/x/media/", name = "toString", strings = listOf("DidClickPhotoAction(action="),
)

internal val xPhotoDispatch = findMethodDirect {
    XPhotoAction.run().declaredClass!!.methods.single { it.name == "<init>" }
        .callers.single { it.name == "invoke" }
}

internal object XPhotoDismiss : Fingerprint(
    classFingerprint = XGalleryControllerFingerprint, parameters = emptyList(), returnType = "V", isStatic = false,
)

internal object XSheetItem : Fingerprint(
    definingClass = "Lcom/x/ui/common/sheets/", name = "<init>",
    parameters = listOf("Ljava/lang/Object;", "Lcom/x/icons/", "Lcom/x/models/", "Lcom/x/models/",
        "Z", "Lcom/x/ui/common/sheets/", "I"),
)

internal object XSheetRows : Fingerprint(
    definingClass = "Lcom/x/ui/common/sheets/", isStatic = true, returnType = "V",
    parameters = listOf("Lkotlinx/collections/immutable/", "Lkotlin/jvm/functions/Function1;",
        "Landroidx/compose/ui/Modifier;", "Ljava/lang/String;", "Ljava/lang/String;",
        "Landroidx/compose/runtime/Composer;", "I", "I"),
)

internal val xPhotoSheetFactory = findMethodDirect {
    val save = XPhotoSave.run().declaredClass!!.name
    XSheetRows.run().callers.single { method ->
        method.name == "invoke" && method.instructions.any { it.fieldRef?.typeName == save }
    }.invokes.distinctBy { it.descriptor }.single { it.paramTypeNames == listOf("java.lang.Iterable") &&
        it.returnTypeName.startsWith("kotlinx.collections.immutable.") }
}

internal val xSheetKey = findFieldDirect {
    XSheetItem.run().declaredClass!!.fields.single { it.typeName == "java.lang.Object" }
}

internal val xSheetIcon = findFieldDirect {
    val item = XSheetItem.run()
    item.declaredClass!!.fields.single { it.typeName == item.paramTypeNames[1] }
}

internal val xPhotoHandler = findFieldDirect {
    val gallery = XGalleryControllerFingerprint.run().declaredClass!!
    val types = gallery.interfaces.map { it.name } + gallery.name
    xPhotoDispatch().declaredClass!!.fields.single { it.typeName in types }
}

internal val xSheetDispatch = findMethodDirect {
    val action = XPhotoAction.run().declaredClass!!.fields.single { it.typeName.startsWith("com.x.media.") }
    xSheetKey().readers.distinctBy { it.descriptor }.single { method ->
        method.name == "invoke" && method.paramTypeNames.size == 1 &&
            method.instructions.any { it.classRef?.name == action.typeName }
    }
}

internal val xSheetHandler = findFieldDirect {
    xSheetDispatch().declaredClass!!.fields.single {
        it.typeName == "kotlin.jvm.functions.Function1" || it.typeName == "java.lang.Object"
    }
}

// The top-right overflow is a separate Compose menu from the long-press photo sheet.
@RequireAppVersion(minVersion = "12.52.0")
internal object XOverflowMenu : Fingerprint(
    definingClass = "Lcom/x/ui/immersive/chrome/", returnType = "V", isStatic = true,
    parameters = listOf("Lkotlin/jvm/functions/Function0;", "Ljava/util/List;", "Lkotlin/jvm/functions/Function0;",
        "Landroidx/compose/ui/Modifier;", "Landroidx/compose/runtime/Composer;", "I", "I"),
)

@RequireAppVersion(minVersion = "12.52.0")
internal object XOverflowItem : Fingerprint(
    definingClass = "Lcom/x/ui/immersive/chrome/", name = "<init>",
    parameters = listOf("Lcom/x/icons/", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function0;"),
)

@get:RequireAppVersion(minVersion = "12.52.0")
internal val xOverflowClick = findFieldDirect {
    XOverflowItem.run().declaredClass!!.fields.single { it.typeName == "kotlin.jvm.functions.Function0" }
}

@get:RequireAppVersion(minVersion = "12.52.0")
internal val xOverflowIcon = findFieldDirect {
    XOverflowItem.run().declaredClass!!.fields.single { it.typeName.startsWith("com.x.icons.") }
}

@get:RequireAppVersion(minVersion = "12.52.0")
internal val xOverflowHandler = findFieldDirect {
    val media = XGallerySaveFingerprint.run().paramTypeNames.single()
    val render = XOverflowMenu.run().callers.single { it.declaredClassName.startsWith("com.x.media.") }
    val binding = render.callers.flatMap { it.invokes }.distinctBy { it.descriptor }.single {
        it.name == "<init>" && it.paramTypeNames.take(2) == listOf("kotlin.jvm.functions.Function1", media)
    }
    binding.declaredClass!!.fields.single { it.typeName == "kotlin.jvm.functions.Function1" }
}

@RequireAppVersion(minVersion = "12.52.0")
internal object XPopupRow : Fingerprint(
    definingClass = "Lcom/x/ui/common/ports/menu/", isStatic = true, returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Lkotlin/jvm/functions/Function0;", "Landroidx/compose/ui/Modifier;",
        "Lcom/x/icons/", "Z", "Landroidx/compose/ui/graphics/", "Z", "Z", "Z", "Z", "Ljava/lang/String;",
        "Landroidx/compose/runtime/internal/", "Landroidx/compose/runtime/Composer;", "I", "I", "I"),
)

@get:RequireAppVersion(minVersion = "12.52.0")
internal val xPopupRenderer = findMethodDirect {
    XPopupRow.run().callers.distinctBy { it.descriptor }.single { method ->
        method.invokes.any { it.name == "getTitleRes" && it.declaredClassName.startsWith("com.x.media.") }
    }
}

@get:RequireAppVersion(minVersion = "12.52.0")
internal val xPopupCallbacks = findFieldListDirect {
    val function = "kotlin.jvm.functions.Function0"
    val constructor = xPopupRenderer().invokes.single {
        it.name == "<init>" && it.paramTypeNames == listOf(function, function, "byte")
    }
    constructor.instructions.mapNotNull { it.fieldRef }.filter { it.typeName == function }.also { check(it.size == 2) }
}
