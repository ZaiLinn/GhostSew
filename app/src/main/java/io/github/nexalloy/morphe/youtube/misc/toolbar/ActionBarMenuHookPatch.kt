package io.github.nexalloy.morphe.youtube.misc.toolbar

import android.view.Menu
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.string
import io.github.nexalloy.patch

private val actionBarMenuHooks = mutableListOf<(Menu) -> Unit>()

/**
 * Registers a callback invoked after the action bar menu of a page (such as a playlist page's
 * own overflow menu) is created. The first parameter of the hooked method is the [Menu].
 */
fun addActionBarMenuHook(hook: (Menu) -> Unit) {
    actionBarMenuHooks += hook
}

/**
 * Static helper that builds the action bar menu of a page. The first parameter is the menu.
 */
internal object ActionBarCreateMenuFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    filters = listOf(
        string("Unhandled menu item %s"),
        opcode(Opcode.RETURN_VOID)
    )
)

internal val actionBarMenuHookPatch = patch(
    description = "Hooks the creation of the action bar menu.",
) {
    ActionBarCreateMenuFingerprint.hookMethod {
        after {
            val menu = it.args[0] as? Menu ?: return@after
            actionBarMenuHooks.forEach { hook -> hook(menu) }
        }
    }
}
