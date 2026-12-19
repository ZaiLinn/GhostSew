package io.github.nexalloy

/**
 * Decides whether a failure means the running host does not have what a patch asked for.
 * Such a capability is unavailable on this host version and is skipped with a fallback.
 * Any other failure is a defect and keeps failing the patch.
 */
internal object CapabilityFailure {
    private const val MAX_CAUSE_DEPTH = 16

    private fun unavailableCause(error: Throwable): Throwable? =
        generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).firstOrNull {
            it is HookTargetMismatch || it is ReflectiveOperationException || it is LinkageError
        }

    fun isUnavailable(error: Throwable): Boolean = unavailableCause(error) != null

    /** Short reason taken from the first cause that made the capability unavailable. */
    fun reason(error: Throwable): String {
        val cause = unavailableCause(error) ?: error
        val message = cause.message
        return if (message.isNullOrBlank()) cause.javaClass.simpleName else message
    }
}
