package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.ScopedHook
import io.github.nexalloy.emptyScopedCallback
import io.github.nexalloy.hookMethod
import java.lang.reflect.AccessibleObject
import java.lang.reflect.Member
import java.lang.reflect.Modifier

/**
 * One scoped-hook guard implementation shared by the IG ad/suggestion patches (AdsFeed,
 * AdsSurfaces, AdsIdentity).
 *
 * Every guard builds a single [ScopedHook] for one logical operation, hooks only non-abstract
 * inner methods (deduplicated), and attaches that scope only to non-abstract outer entry methods.
 * Inside the callbacks [IScopedHookCallback.outerParam] is the outer call's [MethodHookParam], so
 * predicates such as `inner.thisObject === outerParam.args[0]` or outer entry argument checks
 * never leak to unrelated callers of a shared method (collector AMP, BaseBundle.getBoolean,
 * unsafeParseFromJson, Reel page fetchers).
 */
internal object IgAdScope {
    fun before(
        outers: Collection<Member>,
        inners: Collection<Member>,
        before: IScopedHookCallback,
    ): Int = install(outers, inners, before, null)

    fun after(
        outers: Collection<Member>,
        inners: Collection<Member>,
        after: IScopedHookCallback,
    ): Int = install(outers, inners, null, after)

    private fun install(
        outers: Collection<Member>,
        inners: Collection<Member>,
        before: IScopedHookCallback?,
        after: IScopedHookCallback?,
    ): Int {
        val outerMethods = outers.filterNot { Modifier.isAbstract(it.modifiers) }.distinct()
        val innerMethods = inners.filterNot { Modifier.isAbstract(it.modifiers) }.distinct()
        if (outerMethods.isEmpty() || innerMethods.isEmpty()) return 0

        val scope = ScopedHook()
        for (innerMethod in innerMethods) {
            if (innerMethod is AccessibleObject) innerMethod.isAccessible = true
            scope.hookInnerMethod(
                innerMethod,
                before = before ?: emptyScopedCallback,
                after = after ?: emptyScopedCallback,
            )
        }
        for (outerMethod in outerMethods) {
            if (outerMethod is AccessibleObject) outerMethod.isAccessible = true
            outerMethod.hookMethod(scope)
        }
        return innerMethods.size
    }
}
