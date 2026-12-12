// Adapted from SysAdminDoc/HushPinterest (GPL-3.0): privacy/HideAdvertisingIdPatch.kt
// + extensions/pinterest/.../privacy/AdvertisingId.java (browzomje's
// "Neutralize advertising ID" for the plain getter replacement).
// While on, every reader of Google's advertising ID info object gets the answer
// Android gives after deleting the advertising ID: all zeros, with ad tracking
// limited. Pinterest's Block Store read of its browser ID record ("pid") answers
// "no record", and its save becomes Pinterest's own delete of that key on the
// save's continuation, so a record already there goes the next time Pinterest
// tries to save one. Fixed default: Block Store key "pid" (from AdvertisingId.java).
package io.github.nexalloy.revanced.pinterest

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

val PinterestHideAdvertisingId = patch(
    name = "Hide advertising ID",
    description = "Pinterest sees an empty advertising ID with ad tracking limited, the same as if you " +
        "deleted your advertising ID in Android. It also stops keeping its browser ID in Google's " +
        "Block Store, so a reinstall doesn't bring the old one back. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest advertising ID bindings support 14.45.0 only"
    }
    runCatching {
        // Google's public getters every reader goes through; both are bundled in the host.
        val info = classLoader.loadClass("com.google.android.gms.ads.identifier.AdvertisingIdClient\$Info")
        info.getDeclaredMethod("getId").hookMethod {
            before { param -> param.result = PINTEREST_ADVID_ZERO }
        }
        info.getDeclaredMethod("isLimitAdTrackingEnabled").hookMethod {
            before { param -> param.result = true }
        }
        XposedBridge.log("NexAlloy Pinterest: advertising ID getters answered empty and limited")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: advertising ID getters skipped: ${it.javaClass.simpleName} ${it.message}")
    }
    runCatching {
        val store = ::pinterestAdvIdBrowserIdStore.dexMethodList
        if (store.isEmpty()) throw NoSuchElementException("Block Store wrapper not found")
        val read = store[0].toMethod()
        val save = store[1].toMethod()
        val delete = store[2].toMethod()
        val skippedReads = java.util.concurrent.atomic.AtomicInteger()
        read.hookMethod {
            before { param ->
                // A coroutine resume passes no key; any other key reads as it always did.
                if (param.args[0] != PINTEREST_ADVID_BROWSER_ID_KEY) return@before
                // The same answer a phone that never had Pinterest gets: no record.
                param.result = null
                if (skippedReads.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: browser ID Block Store read answered empty")
                }
            }
        }
        save.hookMethod {
            before { param ->
                if (param.args[0] != PINTEREST_ADVID_BROWSER_ID_KEY) return@before
                // What Pinterest's own delete of that key answers, on the same continuation,
                // so nothing is saved and a record already there goes.
                param.result = delete.invoke(param.thisObject, listOf(PINTEREST_ADVID_BROWSER_ID_KEY), param.args[2])
            }
        }
        XposedBridge.log("NexAlloy Pinterest: browser ID Block Store hooks installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: browser ID Block Store hooks skipped: ${it.javaClass.simpleName} ${it.message}")
    }
}
