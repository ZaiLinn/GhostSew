/*
 * Ported from HushPinterest (https://github.com/SysAdminDoc/HushPinterest), GPL-3.0-only:
 * patches/src/main/kotlin/app/morphe/patches/pinterest/ui/ShowPostedDatePatch.kt
 * extensions/pinterest/src/main/java/app/hushpinterest/extension/pinterest/ui/PostedDate.java
 * Runtime hook translation for NexAlloy; Pinterest 14.45.0.
 */
package io.github.nexalloy.revanced.pinterest

import android.widget.LinearLayout
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger

/** All obfuscated members below were verified against Pinterest 14.45.0. */
val PinterestShowPostedDate = patch(
    name = "Show posted date",
    description = "Shows the day a Pin was posted under its title when you open it. " +
        "Pinterest sends that date with every Pin but never shows it. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest closeup bindings support 14.45.0 only"
    }
    // lu.n3 is the closeup title module (PinCloseupBaseModule subclass whose
    // constructor builds the title row with the closeup_metadata_expand_chevron
    // and whose one-Pin updatePin checks the android_closeup_holistic_metadata
    // experiment; the description module lu.l3 builds its row later and is left out).
    val (updatePin, createdAt) = runCatching {
        val pinType = classLoader.loadClass("com.pinterest.api.model.uu")
        // M4() reads the field Gson maps from the JSON name "created_at".
        val createdAt = pinType.getDeclaredMethod("M4").apply {
            check(returnType == Date::class.java)
            isAccessible = true
        }
        val updatePin = classLoader.loadClass("lu.n3").getDeclaredMethod("updatePin", pinType).apply {
            check(returnType == Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
        }
        updatePin to createdAt
    }.getOrElse {
        XposedBridge.log("NexAlloy Pinterest: posted date skipped, title module binding missing (${it.javaClass.simpleName})")
        return@patch
    }
    val errors = AtomicInteger()
    updatePin.hookMethod {
        before { param ->
            runCatching {
                val module = param.thisObject as? LinearLayout ?: return@runCatching
                val pin = param.args[0] ?: return@runCatching
                val text = postedDateText(module, createdAt.invoke(pin) as? Date)
                ImageInfoTitleLine.update(module, ImageInfoTitleLine.POSTED_DATE, text)
            }.onFailure { if (errors.incrementAndGet() <= 5) XposedBridge.log(it) }
        }
    }
    XposedBridge.log("NexAlloy Pinterest: posted date line installed")
}

/** 2009-01-01 UTC, before Pinterest's first Pin. An earlier time is a placeholder, not a date. */
private const val POSTED_DATE_EARLIEST = 1_230_768_000_000L

/** Room for a phone clock that runs a little behind the server's. */
private const val POSTED_DATE_CLOCK_SLACK = 24L * 60 * 60 * 1000

/**
 * The day alone, written the way the line's language writes dates, in the phone's
 * time zone; null for no date or one that cannot be right (donor's posted()/text()).
 */
private fun postedDateText(module: LinearLayout, posted: Date?): String? {
    if (posted == null) return null
    val at = posted.time
    if (at < POSTED_DATE_EARLIEST || at > System.currentTimeMillis() + POSTED_DATE_CLOCK_SLACK) return null
    val locale = module.resources.configuration.locales[0]
    // Isolate the formatted date for bidirectional text (FSI/PDI), as the donor does.
    return "⁨" + DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(posted) + "⁩"
}
