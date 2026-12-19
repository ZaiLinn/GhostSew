// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/feed/viewhistory/DontSendFeedViewHistoryPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/feed/FeedViewInfo.java
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.result.MethodData
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Don't send feed view history (Instagram 457.0.0.55.73).
 *
 * Every Home (`feed/timeline/`) page request carries `feed_view_info`: the posts you looked at
 * in Home since the last page, and for how long. Instagram only adds the parameter when its
 * request record is non-null, so HushGram handed the record to its extension which answered
 * null while the switch was on.
 *
 * Runtime port: each Home request builder loads the `feed_view_info` name and adds the record's
 * own string field through a virtual `(String, String)V` add method after null-testing the
 * record. This resolves that add method by replaying HushGram's site shape over the builder's
 * DexKit instructions and hooks it: when the parameter name is `feed_view_info` the add call is
 * skipped, which leaves the parameter out exactly as a null record does.
 *
 * Anchors (string literal + instruction shape, no obfuscated names hard-coded) were verified
 * against Instagram 457.0.0.55.73; on other builds the finder fails closed and the patch skips
 * with a log line. Unlike HushGram's build-time scanner, the Redex string-pool form of the name
 * load is not recognized; 457 loads the literal directly (const-string/jumbo).
 */
val InstagramDontSendFeedViewHistory = patch(
    name = "Don't send feed view history",
    description = "Stops Instagram from learning which posts in Home you looked at and for how long. " +
        "Posts you've already seen may come back. Starts off, like the original.",
    use = false,
) {
    runCatching {
        ::viewHistoryFeedViewInfoAddParam.hookMethod {
            before { param ->
                if (param.args[0] == FEED_VIEW_INFO) {
                    // Skip the add: the Home request goes out without feed_view_info.
                    param.result = null
                    if (heldFirst.compareAndSet(false, true)) {
                        Logger.printInfo {
                            "Don't send feed view history: left the posts you looked at out of a Home request"
                        }
                    }
                }
            }
        }
        Logger.printInfo { "Don't send feed view history installed" }
    }.onFailure { t ->
        Logger.printException({ "Don't send feed view history: incompatible Instagram build, skipping" }, t)
    }
}

private const val FEED_VIEW_INFO = "feed_view_info"
private const val STRING = "Ljava/lang/String;"

private val heldFirst = AtomicBoolean(false)

/**
 * The request builder's `(String, String)V` parameter-add method that carries
 * [FEED_VIEW_INFO]. Every method loading the literal is a Home request builder; the one this
 * resolves is where each builder hands the parameter name and its value over.
 */
internal val viewHistoryFeedViewInfoAddParam: FindMethodFunc = findMethodDirect {
    val builders = findMethod { matcher { strings(FEED_VIEW_INFO) } }
    if (builders.isEmpty()) {
        error("found no Home request builder loading \"$FEED_VIEW_INFO\"")
    }
    val adds = builders.mapNotNull(::feedViewInfoAddSite).distinctBy { it.descriptor }
    adds.singleOrNull()
        ?: error(
            "expected one request param-add method for \"$FEED_VIEW_INFO\", " +
                "found ${adds.size}: ${adds.joinToString { it.descriptor }}",
        )
}

/**
 * HushGram's site shape: the parameter name is loaded into a register, the request's record
 * field is read and null-tested, the record's own String field is read, and the name and that
 * string are passed to a virtual `(String, String)V` call on the builder's request object.
 * Returns the invoked method, or null when the builder has no such site.
 */
private fun feedViewInfoAddSite(builder: MethodData): MethodData? {
    val code = builder.instructions
    for (at in code.indices) {
        val load = code[at]
        if (load.string != FEED_VIEW_INFO) continue
        val name = load.registerOrNull(0) ?: continue

        val record = code.getOrNull(at + 1) ?: continue
        if (record.opcode != Opcode.IGET_OBJECT.opCode) continue
        val recordField = record.fieldRef ?: continue
        val recordReg = record.registerOrNull(0) ?: continue
        // The record is an object field that is not itself the value string.
        if (recordField.typeSign == STRING || !recordField.typeSign.startsWith("L")) continue

        val test = code.getOrNull(at + 2) ?: continue
        if (test.opcode != Opcode.IF_EQZ.opCode || test.registerOrNull(0) != recordReg) continue

        val value = code.getOrNull(at + 3) ?: continue
        if (value.opcode != Opcode.IGET_OBJECT.opCode || value.registerOrNull(1) != recordReg) continue
        val valueField = value.fieldRef ?: continue
        if (valueField.declaredClass.descriptor != recordField.typeSign ||
            valueField.typeSign != STRING
        ) {
            continue
        }

        val add = code.getOrNull(at + 4) ?: continue
        if (add.opcode != Opcode.INVOKE_VIRTUAL.opCode) continue
        val addRef = add.methodRef ?: continue
        if (addRef.returnType?.descriptor != "V") continue
        if (addRef.paramTypes.map { it.descriptor } != listOf(STRING, STRING)) continue
        if (add.registerCount != 3 ||
            add.registerOrNull(1) != name ||
            add.registerOrNull(2) != value.registerOrNull(0)
        ) {
            continue
        }
        return addRef
    }
    return null
}
