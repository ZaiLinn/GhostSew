package io.github.nexalloy

import de.robv.android.xposed.XC_MethodHook
import io.github.libxposed.api.XposedInterface
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Constructor
import java.lang.reflect.Member
import java.lang.reflect.Method

typealias FindFunc = DexKitBridge.() -> Any
typealias FindClassFunc = DexKitBridge.() -> ClassData
typealias FindMethodFunc = DexKitBridge.() -> MethodData
typealias FindMethodListFunc = DexKitBridge.() -> List<MethodData>
typealias FindFieldFunc = DexKitBridge.() -> FieldData
typealias FindFieldListFunc = DexKitBridge.() -> List<FieldData>

fun patch(
    name: String = "",
    description: String = "",
    use: Boolean = true,
    prewarmDexKit: Boolean = true,
    supportedVersions: Set<String>? = null,
    func: PatchExecutor.() -> Unit,
) = Patch(name, description, use, prewarmDexKit, supportedVersions, func)

class Patch(
    val name: String,
    val description: String,
    val use: Boolean,
    val prewarmDexKit: Boolean,
    supportedVersions: Set<String>? = null,
    val run: PatchExecutor.() -> Unit,
) {
    // An unrestricted patch still has to resolve its own hook targets before installing.
    val supportedVersions = supportedVersions?.toSet()
    fun supportsVersion(version: String?): Boolean =
        supportedVersions == null || (version != null && version in supportedVersions)

    /** Internal infrastructure patches (unnamed or `<...>` wrapped) cannot be toggled in UI. */
    val isToggleable: Boolean
        get() = name.isNotEmpty() && !name.startsWith("<")
}

internal class PatchPlanRecorder(
    private val persist: (patchName: String, observed: Set<String>) -> Unit = { _, _ -> }
) {
    val appliedPatches = mutableSetOf<Patch>()
    val failedPatches = mutableListOf<Patch>()

    /**
     * Exclusive execution time per patch, dependencies included as their own entries.
     *
     * `dependsOn` runs inside the dependent, so timing the top level alone charges a whole
     * dependency chain to whichever patch happened to pull it in, and the dependencies never
     * appear at all (the executor skips patches that are already applied). Each frame therefore
     * pauses its parent while it runs, so a patch reports only its own body.
     */
    val timings = mutableListOf<Pair<String, Long>>()

    private class Frame(val name: String) {
        var ownNs = 0L
        var resumedAt = System.nanoTime()
    }

    private val frames = java.util.ArrayDeque<Frame>()

    private val observedPlans = java.util.IdentityHashMap<Patch, Set<String>>()
    private var activePlan: MutableSet<String>? = null

    fun recordDemand(fingerprintName: String) {
        activePlan?.add(fingerprintName)
    }

    /** Name of the patch whose body is running, or an empty string outside of a patch. */
    fun currentPatchName(): String = frames.peekLast()?.name ?: ""

    fun runTopLevel(
        patch: Patch,
        onError: (Throwable) -> Unit = {},
        execute: (Patch) -> Unit,
    ) {
        if (appliedPatches.contains(patch)) return
        runInternal(patch, execute).onFailure { err ->
            onError(err)
            failedPatches.add(patch)
        }
    }

    fun runDependency(patch: Patch, execute: (Patch) -> Unit) {
        val depPlan = runInternal(patch, execute).getOrElse { err ->
            throw DependedHookFailedException(patch.name, err)
        }
        activePlan?.addAll(depPlan)
    }

    private fun runInternal(patch: Patch, execute: (Patch) -> Unit): Result<Set<String>> {
        if (appliedPatches.contains(patch)) {
            return Result.success(observedPlans[patch].orEmpty())
        }
        val previous = activePlan
        val current = linkedSetOf<String>()
        activePlan = current
        val frame = Frame(patch.name)
        frames.peekLast()?.let { it.ownNs += System.nanoTime() - it.resumedAt }
        frames.addLast(frame)
        return try {
            runCatching { execute(patch) }.map {
                appliedPatches.add(patch)
                observedPlans[patch] = current
                if (patch.name.isNotEmpty()) {
                    persist(patch.name, current)
                }
                current
            }
        } finally {
            frames.removeLast()
            frame.ownNs += System.nanoTime() - frame.resumedAt
            if (patch.name.isNotEmpty()) {
                timings.add(patch.name to frame.ownNs / 1_000_000)
            }
            frames.peekLast()?.let { it.resumedAt = System.nanoTime() }
            activePlan = previous
        }
    }
}

abstract class IHook(val xposed: XposedInterface) : XposedInterface by xposed {
    abstract val classLoader: ClassLoader

    fun DexMethod.hookMethod(callback: XC_MethodHook) {
        toMember().hookMethod(callback)
    }

    fun DexMethod.hookMethod(block: HookDsl<IHookCallback>.() -> Unit) {
        toMember().hookMethod(block)
    }

    @Volatile internal var warmTargets: WarmHookTargets? = null

    fun DexClass.toClass() = warmTargets?.clazz(typeName) ?: getInstance(classLoader)
    fun DexMethod.toMethod(): Method = warmTargets?.take(this) as? Method ?: resolveMethod(classLoader)
    fun DexMethod.toConstructor(): Constructor<*> = warmTargets?.take(this) as? Constructor<*> ?: resolveConstructor(classLoader)

    fun DexMethod.toMember(): Member {
        return when {
            isMethod -> toMethod()
            isConstructor -> toConstructor()
            else -> throw HookTargetMismatch("method or constructor", toString())
        }
    }

    fun DexField.toField() = warmTargets?.take(this) as? java.lang.reflect.Field ?: resolveField(classLoader)

    override fun getApiVersion(): Int = xposed.apiVersion
}

class DependedHookFailedException(
    subHookName: String, exception: Throwable
) : Exception("Depended hook $subHookName failed.", exception)
