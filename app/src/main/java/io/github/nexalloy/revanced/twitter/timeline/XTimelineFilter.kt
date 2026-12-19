package io.github.nexalloy.revanced.twitter.timeline

import io.github.nexalloy.common.changedFeedOrNull
import app.morphe.extension.shared.Logger
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.requireField
import io.github.nexalloy.requireHookable
import io.github.nexalloy.requireSignature
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Filters promoted, RTB/Jetfuel and Han-language content out of the X timeline data
 * pipeline. One shared set of boundary hooks serves all timeline patches: the hooks are
 * installed once and read [filterPromoted] and [filterChinese] on every batch, so each
 * patch works on its own and together do not traverse the same list twice.
 *
 * The filter ports the proven XHideAds semantics:
 *  - home batches (FOR_YOU/FOLLOWING/RANKED_FOLLOWING/HOME_SUBSCRIBED plus HIDDEN_REPLIES)
 *    and conversation states (CONVERSATION/HIDDEN_REPLIES) are traversed;
 *  - a raw post is dropped when its promoted metadata field is set, or, for the language
 *    filter, when its text contains Han characters; the post that owns the opened
 *    conversation is always kept;
 *  - timeline modules are rebuilt with their surviving children and dropped entirely
 *    when nothing survives;
 *  - unknown timeline item classes are dropped once their `toString` output starts with
 *    a known ad prefix, which covers the RTB and Jetfuel ad items without hard-coded
 *    obfuscated class names.
 */
internal object XTimelineFilter {
    @Volatile
    var filterPromoted = false

    @Volatile
    var filterChinese = false

    @Volatile
    var filterSearchChinese = false

    private var rawPostClass: Class<*>? = null
    private var promotedField: Field? = null
    private var postTextMethod: Method? = null
    private var postIdMethod: Method? = null

    private var moduleClass: Class<*>? = null
    private var moduleConstructor: Constructor<*>? = null
    private var moduleFields = emptyList<Field>()

    private var wrapperClass: Class<*>? = null
    private var wrapperConstructor: Constructor<*>? = null
    private var wrapperContentField: Field? = null
    private var wrapperFlagField: Field? = null

    private var stateClass: Class<*>? = null
    private var stateConstructor: Constructor<*>? = null
    private var stateFields = emptyList<Field>()
    private var stateListIndex = -1
    private var stateScopeField: Field? = null
    private var stateRootIdField: Field? = null
    private var stateBoundaryClass: Class<*>? = null

    private var homeRepositoryField: Field? = null
    private var homeScopeGetter: Method? = null

    private val adPrefixes = listOf("UrtTimelineRtb", "UrtTimelineJetfuel")
    private val itemClassAdVerdicts = ConcurrentHashMap<Class<*>, Boolean>()
    private val postTextHanVerdicts: MutableMap<Any, Boolean> =
        Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

    private val homeBatchSeen = AtomicBoolean()
    private val searchBatchSeen = AtomicBoolean()
    private val commentStateSeen = AtomicBoolean()
    private val changeCount = AtomicInteger()
    private val persistentListApis = ConcurrentHashMap<Class<*>, PersistentListApi?>()

    private class PersistentListApi(val builder: Method, val build: Method)

    private fun homeScope(scope: String) =
        scope == "FOR_YOU" || scope == "FOLLOWING" ||
            scope == "RANKED_FOLLOWING" || scope == "HOME_SUBSCRIBED"

    internal fun searchScope(scope: String) =
        scope == "SEARCH_TOP" || scope == "SEARCH_LATEST" || scope == "SEARCH_MEDIA"

    internal fun shouldFilterChinese(scope: String, rootId: Any?): Boolean =
        if (searchScope(scope)) filterSearchChinese
        else filterChinese && (homeScope(scope) || scope == "HIDDEN_REPLIES" ||
            (scope == "CONVERSATION" && rootId != null))

    private fun commentsScope(scope: String) =
        scope == "CONVERSATION" || scope == "HIDDEN_REPLIES"

    private fun instanceFields(type: Class<*>): List<Field> = type.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) }
        .onEach { it.isAccessible = true }

    /**
     * Maps each constructor parameter to the instance field of the same type, consuming
     * each field once so repeated parameter types cannot alias.
     */
    private fun mapFieldsByType(constructor: Constructor<*>): List<Field> {
        val available = instanceFields(constructor.declaringClass).toMutableList()
        return constructor.parameterTypes.map { parameter ->
            val index = available.indexOfFirst { it.type == parameter }
            if (index < 0) {
                throw IllegalStateException(
                    "No ${parameter.name} field for ${constructor.declaringClass.name} copy"
                )
            }
            available.removeAt(index)
        }
    }

    private val homeInstalled = AtomicBoolean(false)
    private val commentsInstalled = AtomicBoolean(false)

    /**
     * Resolves every model shape through the fingerprints and installs the two boundary
     * hooks. Uses only type relationships, never obfuscated member names, so a rebased
     * host fails closed here instead of corrupting timeline data.
     */
    @Synchronized
    fun PatchExecutor.install() {
        if (homeInstalled.get() && commentsInstalled.get()) return
        val scopeClass = XScopeEnumInitFingerprint.declaredClass

        val rawClass = XRawPostToStringFingerprint.declaredClass
        val promotedClass = XPromotedMetadataToStringFingerprint.declaredClass
        rawPostClass = rawClass
        promotedField = rawClass.declaredFields.single { it.type == promotedClass }
            .apply { isAccessible = true }
        postTextMethod = rawClass.methods.firstOrNull {
            it.name == "getText" && it.parameterCount == 0
        }?.apply { isAccessible = true }
        postIdMethod = rawClass.methods.firstOrNull {
            it.name == "getId" && it.parameterCount == 0
        }?.apply { isAccessible = true }

        val moduleCtor = ::xTimelineModuleConstructor.constructor.apply { isAccessible = true }
        moduleClass = moduleCtor.declaringClass
        moduleConstructor = moduleCtor
        moduleFields = ::xTimelineModuleFields.fieldList.onEach { it.requireField(receiver = moduleCtor.declaringClass) }
        moduleCtor.requireSignature(*moduleFields.map { it.type }.toTypedArray())

        val wrapperClazz = XModuleItemToStringFingerprint.declaredClass
        wrapperClass = wrapperClazz
        wrapperConstructor = wrapperClazz.declaredConstructors.single {
            it.parameterTypes.size == 2
        }.apply { isAccessible = true }
        val wrapperFields = instanceFields(wrapperClazz)
        wrapperContentField = wrapperFields.single { it.type != Boolean::class.javaPrimitiveType }
        wrapperFlagField = wrapperFields.single { it.type == Boolean::class.javaPrimitiveType }

        val stateCtor = XCommentStateConstructorFingerprint.constructor
        stateClass = stateCtor.declaringClass
        stateConstructor = stateCtor
        stateFields = mapFieldsByType(stateCtor)
        stateListIndex = stateCtor.parameterTypes.indexOfFirst { List::class.java.isAssignableFrom(it) }
        check(stateListIndex == 1) { "Unexpected X state list parameter index $stateListIndex" }
        stateScopeField = stateFields[0]

        val boundary = ::xCommentBoundaryMethod.method.requireHookable()
            .requireSignature(stateCtor.declaringClass, returns = stateCtor.declaringClass, static = false)
        stateBoundaryClass = boundary.declaringClass
        val postIdType = postIdMethod?.returnType
        stateRootIdField = postIdType?.let { idType ->
            stateBoundaryClass!!.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
                .singleOrNull { it.type == idType }
        }?.apply { isAccessible = true }

        // The home batch boundary reads its scope from the unique repository field whose
        // type exposes a zero-argument scope getter (12.46.1: w0.c of type p2 with b()).
        val homeBoundary = XHomeBatchFingerprint.method.requireHookable()
            .requireSignature(List::class.java, returns = List::class.java, static = false)
        val scopeGetter = { owner: Class<*> ->
            owner.declaredMethods.firstOrNull {
                it.parameterCount == 0 && it.returnType == scopeClass
            }
        }
        homeRepositoryField = homeBoundary.declaringClass.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) }
            .singleOrNull { field -> scopeGetter(field.type) != null }
            ?.apply { isAccessible = true }
        homeScopeGetter = requireNotNull(homeRepositoryField?.let { scopeGetter(it.type) }) {
            "X home scope repository/getter is missing or ambiguous"
        }.apply { isAccessible = true }

        // Mark only completed installations. A failed first feature must not make
        // the second feature silently claim success without installing its hooks.
        if (!homeInstalled.get()) {
            hookHomeBatch(homeBoundary)
            homeInstalled.set(true)
        }
        if (!commentsInstalled.get()) {
            hookCommentBoundary(boundary)
            commentsInstalled.set(true)
        }

        Logger.printInfo {
            "X timeline filter bound: raw=${rawClass.name}, state=${stateClass!!.name}, " +
                "boundary=${stateBoundaryClass!!.name}, homeBoundary=${homeBoundary.declaringClass.name}, " +
                "rootId=${stateRootIdField != null}, text=${postTextMethod != null}"
        }
    }

    private fun hookHomeBatch(boundary: Method) {
        boundary.hookMethod {
            after { param ->
                val original = param.result as? List<*> ?: return@after
                val scope = readHomeScope(param.thisObject)
                if (!homeScope(scope) && scope != "HIDDEN_REPLIES" && !searchScope(scope)) return@after
                if (searchScope(scope) && searchBatchSeen.compareAndSet(false, true)) {
                    Logger.printInfo { "X search batch reached: page=$scope" }
                }
                if (homeBatchSeen.compareAndSet(false, true)) {
                    Logger.printDebug { "X home batch reached: page=$scope" }
                }
                val filtered = filterList(original, List::class.java, scope, null)
                if (filtered != null) param.result = filtered
            }
        }
    }

    private fun hookCommentBoundary(boundary: Member) {
        boundary.hookMethod {
            after { param ->
                val state = param.result ?: return@after
                if (state.javaClass != stateClass) return@after
                val scope = (stateScopeField?.get(state) as? Enum<*>)?.name ?: return@after
                if (!commentsScope(scope)) return@after
                if (commentStateSeen.compareAndSet(false, true)) {
                    Logger.printDebug { "X conversation data reached: page=$scope" }
                }
                val rootId = stateRootIdField?.get(param.thisObject)
                val list = stateFields[stateListIndex].get(state) as? List<*> ?: return@after
                val declared = stateFields[stateListIndex].type
                val filtered = filterList(list, declared, scope, rootId)
                if (filtered == null) return@after
                val args = Array<Any?>(stateFields.size) { index ->
                    if (index == stateListIndex) filtered else stateFields[index].get(state)
                }
                param.result = stateConstructor!!.newInstance(*args)
            }
        }
    }

    private fun readHomeScope(owner: Any?): String = runCatching {
        val field = homeRepositoryField ?: return ""
        val getter = homeScopeGetter ?: return ""
        val repository = field.get(owner) ?: return ""
        (getter.invoke(repository) as? Enum<*>)?.name.orEmpty()
    }.getOrDefault("")

    /**
     * Returns a replacement list with the filtered entries, or null when nothing changed
     * or the list type cannot be rebuilt.
     */
    private fun filterList(
        list: List<*>,
        declared: Class<*>,
        scope: String,
        rootId: Any?,
    ): Any? {
        if (list.isEmpty()) return null
        val promoted = filterPromoted && !searchScope(scope)
        val chinese = shouldFilterChinese(scope, rootId)
        if (!promoted && !chinese) return null

        val kept = list.changedFeedOrNull { item ->
            runCatching { filterItem(item, rootId, promoted, chinese, 0) }.getOrElse { item }
        } ?: return null
        noteChange(scope)
        if (declared.isAssignableFrom(ArrayList::class.java)) return kept
        return copyAsPersistentList(list, declared, kept)
    }

    /**
     * Returns the item unchanged, a filtered replacement of a module, or null to drop the
     * item. Null items are handled by the caller.
     */
    private fun filterItem(
        item: Any,
        rootId: Any?,
        promoted: Boolean,
        chinese: Boolean,
        depth: Int,
    ): Any? {
        val clazz = item.javaClass
        when (clazz) {
            rawPostClass -> {
                if (rootId != null && postIdMethod != null &&
                    rootId == postIdMethod!!.invoke(item)
                ) {
                    return item
                }
                if (promoted && promotedField!!.get(item) != null) return null
                if (chinese && postTextMethod != null && postHasHanText(item)) return null
                return item
            }
            moduleClass -> {
                if (depth >= 3) return item
                val children = moduleFields[0].get(item) as? List<*> ?: return item
                val keptChildren = children.changedFeedOrNull { child ->
                    if (child.javaClass != wrapperClass) return@changedFeedOrNull child
                    val content = wrapperContentField!!.get(child) ?: return@changedFeedOrNull child
                    val next = filterItem(content, rootId, promoted, chinese, depth + 1)
                    when {
                        next == null -> null
                        next === content -> child
                        else -> wrapperConstructor!!.newInstance(next, wrapperFlagField!!.getBoolean(child))
                    }
                } ?: return item
                if (keptChildren.isEmpty()) return null
                val rebuilt = rebuildChildList(
                    children,
                    moduleConstructor!!.parameterTypes[0],
                    keptChildren,
                ) ?: return item
                val moduleArgs = Array<Any?>(moduleFields.size) { index ->
                    if (index == 0) rebuilt else moduleFields[index].get(item)
                }
                return moduleConstructor!!.newInstance(*moduleArgs)
            }
            else -> {
                if (promoted && isAdItem(item)) return null
                return item
            }
        }
    }

    /** Rebuilds the child list with the declared module content type. */
    private fun rebuildChildList(
        original: List<*>,
        declared: Class<*>,
        children: List<Any?>,
    ): Any? {
        if (declared.isAssignableFrom(ArrayList::class.java)) return children
        return copyAsPersistentList(original, declared, children)
    }

    /**
     * Returns true when the item class lives in the timeline items package and its
     * `toString` output starts with a known ad prefix. The verdict is cached per class.
     */
    private fun isAdItem(item: Any): Boolean {
        val clazz = item.javaClass
        if (!clazz.name.startsWith("com.x.models.timelines.items.")) return false
        return itemClassAdVerdicts.getOrPut(clazz) {
            val rendered = runCatching { item.toString() }.getOrNull() ?: ""
            adPrefixes.any { rendered.startsWith(it) }
        }
    }

    private fun postHasHanText(post: Any): Boolean {
        return postTextHanVerdicts.getOrPut(post) {
            val text = runCatching { postTextMethod!!.invoke(post) as? CharSequence }.getOrNull()
                ?: return false
            containsHan(text)
        }
    }

    /**
     * Rebuilds a kotlinx.collections.immutable list of the same concrete type. Returns
     * null when the type has no usable builder API, in which case the caller keeps the
     * unfiltered list.
     */
    private fun copyAsPersistentList(original: List<*>, declared: Class<*>, entries: List<Any?>): Any? {
        if (!original.javaClass.name.startsWith("kotlinx.collections.immutable.")) return null
        val api = persistentListApis.getOrPut(original.javaClass) { resolvePersistentListApi(original.javaClass) }
            ?: return null
        @Suppress("UNCHECKED_CAST")
        val builder = runCatching { api.builder.invoke(original) as? MutableList<Any?> }.getOrNull()
            ?: return null
        return runCatching {
            builder.clear()
            builder.addAll(entries)
            val built = api.build.invoke(builder)
            if (declared.isInstance(built)) built else null
        }.getOrNull()
    }

    /**
     * Finds the builder/build method pair of a persistent list implementation: an
     * instance no-argument method that returns a non-persistent namespace list type,
     * paired with the no-argument build method of that builder type.
     */
    private fun resolvePersistentListApi(type: Class<*>): PersistentListApi? {
        val namespace = "kotlinx.collections.immutable."
        if (!type.name.startsWith(namespace)) return null
        val persistentInterfaces = namespaceTypes(type).filter { it.isInterface }
        fun isPersistent(candidate: Class<*>) = persistentInterfaces.any { it.isAssignableFrom(candidate) }

        for (builderMethod in type.declaredMethods) {
            if (!isInstanceNoArg(builderMethod)) continue
            val builderType = builderMethod.returnType
            if (!builderType.name.startsWith(namespace) || !List::class.java.isAssignableFrom(builderType) ||
                isPersistent(builderType)
            ) {
                continue
            }
            for (buildMethod in namespaceTypes(builderType).flatMap { it.declaredMethods.toList() }) {
                if (isInstanceNoArg(buildMethod) && isPersistent(buildMethod.returnType)) {
                    return runCatching {
                        builderMethod.isAccessible = true
                        buildMethod.isAccessible = true
                        PersistentListApi(builderMethod, buildMethod)
                    }.getOrNull()
                }
            }
        }
        return null
    }

    private fun isInstanceNoArg(method: Method) =
        !Modifier.isStatic(method.modifiers) && !method.isSynthetic && method.parameterCount == 0

    private fun namespaceTypes(start: Class<*>): LinkedHashSet<Class<*>> {
        val seen = LinkedHashSet<Class<*>>()
        var current: Class<*>? = start
        while (current != null) {
            seen.add(current)
            collectInterfaces(current, seen)
            current = current.superclass
        }
        return LinkedHashSet(seen.filter { it.name.startsWith("kotlinx.collections.immutable.") })
    }

    private fun collectInterfaces(type: Class<*>, seen: MutableSet<Class<*>>) {
        for (parent in type.interfaces) {
            if (seen.add(parent)) collectInterfaces(parent, seen)
        }
    }

    /** Counts a changed batch for the throttled log line. */
    fun noteChange(scope: String) {
        val count = changeCount.incrementAndGet()
        if (count == 1 || count % 100 == 0) {
            Logger.printInfo { "X timeline filtered batches: $count (last page=$scope)" }
        }
    }

    /**
     * True when the text contains any Han character, including traditional and
     * Japanese kanji. Ports XHideAds SimplifiedText exactly.
     */
    fun containsHan(text: CharSequence): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            if (codePoint >= 0x2E80) {
                if ((codePoint in 0x3400..0x9FFF) || (codePoint in 0xF900..0xFAFF) ||
                    (codePoint in 0x20000..0x3FFFF) ||
                    Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN
                ) {
                    return true
                }
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}

/** Installs the shared timeline boundary hooks once per host process. */
fun PatchExecutor.installXTimelineFilter() {
    with(XTimelineFilter) { install() }
}
