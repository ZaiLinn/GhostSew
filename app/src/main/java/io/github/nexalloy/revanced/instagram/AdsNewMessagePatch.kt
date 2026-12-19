// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/direct/newmessage/HideNewMessagePatch.kt
// with extensions/instagram/src/main/java/app/hushgram/extension/instagram/direct/NewMessageButton.java
// and .../direct/NewMessageSuggestions.java. The button half reaches the same buttons through the
// shapes the ghost entry patch (direct/ghost/GhostModeEntryPatch.kt) found them by.
//
// Runtime-hook port for NexAlloy: the build-time patch injected itself into both inbox top bars'
// binders and marked the New message action model as its maker answered it, and marked the
// recipient pickers' row controller as the picker made it. Here the same model is marked by an
// after-hook on its maker, the binder hides marked buttons in an after-hook (the bar keeps a
// button it reuses for another action visible again), and the picker's row controller is marked by
// an after-hook on the picker controller's constructor, with the two fillers answering an empty
// list for a marked controller. The older inbox top bar's button configurations are not ported:
// telling that bar's New message button apart needs the switch-case analysis of its tap listener
// the build-time patch ran on the smali, which a runtime hook can't reproduce, so a build that
// serves the older bar keeps its New message button (logged as a degradation). Everything resolves
// through string literals, kept names and call shapes; no obfuscated names are hard-coded.
package io.github.nexalloy.revanced.instagram

import android.view.View
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import org.luckypray.dexkit.DexAccessFlags

/**
 * Takes the New message button off the top bar of your messages, and the Suggested people off the
 * New message screen and the new group picker. Search still works: a search with text in it lists
 * its matches as before.
 *
 * The build-time original was two switches, both starting off; this port is a pure switch with no
 * UI, so both halves are always on together (fixed default). The same row controller elsewhere,
 * such as the share sheet, is never marked and keeps its rows.
 */
val InstagramHideNewMessageButton = patch(
    name = "Hide New message button and suggestions",
    description = "Takes the New message button off the top of your messages, and the Suggested people " +
        "off the New message screen and the new group picker. Searching for someone still works.",
    use = false,
) {
    // --- 1. The New message button on the newer inbox top bar (IgdsActionBar) ---

    runCatching {
        val binder = ::newMessageBinder.memberOrNull as? Method
        val makers = ::newMessageModelMakers.dexMethodList
            .map { runCatching { it.toMember() }.getOrNull() }
            .filterIsInstance<Method>()
        if (binder == null || makers.isEmpty()) {
            Logger.printException {
                "NexAlloy IG new message: bar binder or action model maker not found, the button stays"
            }
        } else if (makers.size > 1) {
            Logger.printException {
                "NexAlloy IG new message: ${makers.size} methods make the New message action, " +
                    "the button stays rather than the wrong one go"
            }
        } else {
            val maker = makers[0]
            maker.hookMethod {
                after { param ->
                    val model = param.result ?: return@after
                    newMessageMarkedModels[model] = true
                }
            }
            binder.hookMethod {
                after { param ->
                    try {
                        val button = param.args[0] as? View ?: return@after
                        val model = param.args[1]
                        if (model != null && newMessageMarkedModels.containsKey(model)) {
                            button.visibility = View.GONE
                            newMessageHiddenButtons[button] = true
                        } else if (newMessageHiddenButtons.remove(button) != null) {
                            // A button the bar reuses for another action comes back.
                            button.visibility = View.VISIBLE
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG new message: hiding the button failed" }, e)
                    }
                }
            }
            Logger.printInfo { "NexAlloy IG new message: leaving the button off the inbox top bar" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG new message: button half not installed" } }

    // --- 2. The Suggested people on the New message and new group pickers ---

    runCatching {
        val rowsMarker = ::newMessageRowsMarker.memberOrNull as? Method
        val suggested = ::newMessageRowsSuggested.memberOrNull as? Method
        val results = ::newMessageRowsResults.memberOrNull as? Method
        val pickerInit = ::newMessagePickerInit.memberOrNull
        if (rowsMarker == null || suggested == null || results == null || pickerInit == null) {
            Logger.printException {
                "NexAlloy IG new message: recipient picker not found, the Suggested people stay"
            }
        } else {
            val rowsClass = rowsMarker.declaringClass
            pickerInit.hookMethod {
                after { param ->
                    try {
                        val controller = param.thisObject ?: return@after
                        var walker: Class<*>? = controller.javaClass
                        while (walker != null) {
                            for (field in walker.declaredFields) {
                                if (Modifier.isStatic(field.modifiers) || field.type != rowsClass) continue
                                field.isAccessible = true
                                val rows = field.get(controller) ?: continue
                                newMessagePickerRows[rows] = true
                            }
                            walker = walker.superclass
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG new message: marking the picker's rows failed" }, e)
                    }
                }
            }
            suggested.hookMethod {
                before { param ->
                    val rows = param.thisObject
                    if (rows != null && newMessagePickerRows.containsKey(rows)) {
                        param.args[0] = emptyList<Any?>()
                    }
                }
            }
            results.hookMethod {
                before { param ->
                    val rows = param.thisObject ?: return@before
                    if (!newMessagePickerRows.containsKey(rows)) return@before
                    val query = param.args[0] as? String
                    if (query.isNullOrEmpty()) param.args[1] = emptyList<Any?>()
                }
            }
            Logger.printInfo { "NexAlloy IG new message: leaving the Suggested people out of the pickers" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG new message: picker half not installed" } }
}

/** The models this hid, held weakly, so one the bar hands another action shows again. */
private val newMessageMarkedModels: MutableMap<Any, Boolean> =
    Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

/** The buttons this hid, held weakly, so one the bar reuses comes back visible. */
private val newMessageHiddenButtons: MutableMap<View, Boolean> =
    Collections.synchronizedMap(WeakHashMap<View, Boolean>())

/** The pickers' row controllers, held weakly so a closed picker lets its controller go. */
private val newMessagePickerRows: MutableMap<Any, Boolean> =
    Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

/**
 * The newer inbox top bar's binder: the one method of Instagram's IgdsActionBar (a name the
 * layouts keep) that takes an ImageView and an action model and sets the button's tap listener
 * (IgdsActionBar.A00 on 457.0.0.55.73). The build-time patch bound the same place.
 */
private val newMessageBinder = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("com.instagram.igds.components.actionbar.IgdsActionBar")
            addInvoke("Landroid/view/View;->setOnClickListener(Landroid/view/View\$OnClickListener;)V")
            paramCount(2)
            returnType("void")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes[0].descriptor == "Landroid/widget/ImageView;"
    }.singleOrNull()
        ?: error("expected one IgdsActionBar binder taking an ImageView and an action model")
}

/** What Instagram logs when the New message button in the inbox's top bar is tapped. */
private const val NEW_MESSAGE_TAPPED = "direct_new_message_button_tapped"

/**
 * The New message tap: the one no-argument instance method that logs [NEW_MESSAGE_TAPPED]
 * (X.C01Qn.A07 on 457). The build-time patch found the same tap the same way.
 */
private val newMessageTap = findMethodDirect {
    findMethod {
        matcher { strings(NEW_MESSAGE_TAPPED) }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes.isEmpty() && method.returnType?.descriptor == "V"
    }.singleOrNull()
        ?: error("expected one New message tap logging $NEW_MESSAGE_TAPPED")
}

/**
 * The methods that start a new message: the no-argument instance void callers of the tap. The
 * inbox header's is the one the bar's lambda reaches (X.C01OZ.A0F on 457); another surface has one
 * of its own, and the maker filter below tells the bar's model maker from anything it makes.
 */
private val newMessageStarts = findMethodListDirect {
    findMethod { matcher { addInvoke(newMessageTap().descriptor) } }
        .filter { method ->
            (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
                method.paramTypes.isEmpty() && method.returnType?.descriptor == "V"
        }
}

/**
 * The Function0 lambda classes that start a new message: the no-argument invoke methods calling
 * one of the starts, on a class that implements kotlin's Function0 (X.08KI's invoke, whose case 0
 * reaches the inbox header's start, on 457).
 */
private val newMessageTapLambdas = findMethodListDirect {
    newMessageStarts().flatMap { start ->
        findMethod { matcher { addInvoke(start.descriptor) } }
            .filter { invoke ->
                invoke.name == "invoke" && invoke.paramTypes.isEmpty() &&
                    invoke.declaredClass?.interfaces?.any { it.descriptor == "Lkotlin/jvm/functions/Function0;" } == true
            }
    }.distinctBy { it.descriptor }
}

/**
 * The New message action model's makers: the methods that create one of the start-reaching lambdas
 * and answer the bar's action model type (X.C02Gv.A06 on 457, which creates the lambda the tap
 * reaches the inbox header through). The build-time patch bound the same maker by the same two
 * facts, plus the case number its switch analysis read; here more than one maker refuses rather
 * than hide the wrong button.
 */
private val newMessageModelMakers = findMethodListDirect {
    if (isInstagram459) {
        // The inbox action uses a FunctionReferenceImpl on 459.
        val action = newMessageBinder().paramTypeNames[1]
        return@findMethodListDirect findMethod {
            matcher {
                declaredClass("X.07GE")
                name("A06")
                returnType(action)
            }
        }.filter { method -> method.instructions.any { it.methodRef?.className == "X.08Ln" } }
    }
    val actionType = newMessageBinder().paramTypes[1].descriptor
    newMessageTapLambdas().flatMap { lambda ->
        findMethod { matcher { declaredClass(lambda.className); name("<init>") } }
            .filter { ctor ->
                ctor.paramTypes.map { it.descriptor } == listOf("Ljava/lang/Object;", "I")
            }
            .flatMap { ctor ->
                findMethod { matcher { addInvoke(ctor.descriptor) } }
                    .filter { maker -> maker.returnType?.descriptor == actionType }
            }
    }.distinctBy { it.descriptor }
}

/** The row key only the recipient row controller builds. */
private const val COMMUNITY_ROW = "_community_row_"

/**
 * A method of the recipient row controller: the only class of the app that loads [COMMUNITY_ROW]
 * (marked by its own class here, so the class name can be read off the match).
 */
private val newMessageRowsMarker = findMethodDirect {
    findMethod {
        matcher { strings(COMMUNITY_ROW) }
    }.distinctBy { it.className }.singleOrNull()
        ?: error("expected exactly one class loading $COMMUNITY_ROW")
}

/**
 * The row controller's list of suggestions: the one instance (List)V method of its class, the
 * people Instagram suggests before anything is typed.
 */
private val newMessageRowsSuggested = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(newMessageRowsMarker().className)
            paramTypes("java.util.List")
            returnType("void")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one (List)V list of suggestions in the recipient row controller")
}

/**
 * The row controller's list of matches: the one instance (String, List)V method of its class, the
 * people matching what you type.
 */
private val newMessageRowsResults = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(newMessageRowsMarker().className)
            paramTypes("java.lang.String", "java.util.List")
            returnType("void")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one (String, List)V list of matches in the recipient row controller")
}

/** What the pickers' own controller says when it's built without its list. */
private const val PICKER_ADAPTER = "igRecyclerViewAdapter must not be null"

/**
 * The pickers' controller's constructor: the one constructor loading [PICKER_ADAPTER], which makes
 * the recipient row controller and keeps it in a field. The share sheet's controller never loads
 * it, so its rows are never marked.
 */
private val newMessagePickerInit = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            if (modern) declaredClass("X.0JUe") else strings(PICKER_ADAPTER)
            name("<init>")
        }
    }.singleOrNull()
        ?: error("expected one picker controller constructor loading the adapter log")
}
