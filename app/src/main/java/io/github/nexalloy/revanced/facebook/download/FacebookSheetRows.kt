package io.github.nexalloy.revanced.facebook.download

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/*
 * Facebook's reel and story "More" sheets are ImmutableList<Row>, not an
 * android.view.Menu, so a MenuItem cannot be injected there. The row class name
 * changes every build; this clones a row Facebook just built, substituting our
 * click handler, title and id. Inspired by Hushfacebook's ReelMoreSheet.kt and
 * DownloadStoryPatch.kt (GPL-3.0), adapted to runtime reflection.
 */
internal fun addSheetRow(list: Any?, title: String, rowId: String, onClick: () -> Unit) {
    val target = list ?: return
    val rows = elementsOf(target).filterNotNull()
    val template = rows.firstNotNullOfOrNull { row ->
        rowConstructor(row.javaClass)?.let { row to it }
    } ?: return
    val (row, constructor) = template
    val types = constructor.parameterTypes
    val reel = types.size == 8
    val idType = if (reel) CharSequence::class.java else String::class.java
    val fields = fieldsOf(row).toList()
    val ids = fields.filter { it.type == idType }
    if (rows.any { item -> row.javaClass.isInstance(item) && ids.any { read(it, item) == rowId } }) return
    val iconType = types[if (reel) 2 else 1]
    val icon = fields.singleOrNull { it.type == iconType }?.let { read(it, row) } ?: return
    // Reels keeps its click listener in the superclass. Copying it would trigger
    // the template action. Stories use a different constructor and ID slot.
    val inserted = if (reel) {
        constructor.newInstance(null, clickProxy(types[1], rowId, onClick), icon, null, title, null, rowId, null)
    } else {
        constructor.newInstance(clickProxy(types[0], rowId, onClick), icon, title, null, null, null, rowId, null, 1, false)
    }
    if (target is MutableList<*>) {
        @Suppress("UNCHECKED_CAST")
        (target as MutableList<Any?>).add(inserted)
    } else {
        target.javaClass.getMethod("add", Any::class.java).invoke(target, inserted)
    }
}

/** ImmutableList.Builder keeps its rows in an Object[] plus a count, not a List. */
private fun elementsOf(target: Any): List<Any?> {
    if (target is List<*>) return target.toList()
    val arrayField = fieldsOf(target).firstOrNull { it.type == Array<Any>::class.java }
    val countField = fieldsOf(target).firstOrNull { it.type == Int::class.javaPrimitiveType }
    val array = arrayField?.let { read(it, target) as? Array<*> } ?: return emptyList()
    val count = countField?.let { read(it, target) as? Int } ?: array.size
    return array.take(count.coerceIn(0, array.size)).toList()
}

private fun rowConstructor(type: Class<*>): Constructor<*>? =
    type.constructors.singleOrNull { constructor ->
        val types = constructor.parameterTypes
        when (types.size) {
            8 -> types[1].isInterface && types.drop(3) == listOf(
                Boolean::class.javaObjectType, CharSequence::class.java, CharSequence::class.java,
                CharSequence::class.java, Int::class.javaObjectType,
            )
            10 -> types[0].isInterface && types.drop(2) == listOf(
                CharSequence::class.java, Int::class.javaObjectType, Int::class.javaObjectType,
                Int::class.javaObjectType, String::class.java, String::class.java,
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            )
            else -> false
        }
    }

private fun clickProxy(type: Class<*>, id: String, onClick: () -> Unit): Any =
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.get(0)
            "toString" -> id
            else -> {
                runCatching(onClick)
                null
            }
        }
    }

private fun read(field: Field, host: Any): Any? =
    runCatching { field.apply { isAccessible = true }.get(host) }.getOrNull()

private fun fieldsOf(host: Any): Sequence<Field> =
    generateSequence(host.javaClass) { it.superclass }
        .takeWhile { it != null && it != Any::class.java }
        .flatMap { it.declaredFields.asSequence() }
        .filterNot { Modifier.isStatic(it.modifiers) }
