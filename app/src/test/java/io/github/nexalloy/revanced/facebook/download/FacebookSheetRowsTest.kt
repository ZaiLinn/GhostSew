package io.github.nexalloy.revanced.facebook.download

import kotlin.test.Test
import kotlin.test.assertEquals

class FacebookSheetRowsTest {
    fun interface Click { fun click() }
    class Icon
    class Reel(val metadata: Any?, val click: Click, val icon: Icon, val flag: Boolean?,
               val title: CharSequence, val subtitle: CharSequence?, val id: CharSequence, val value: Int?)
    class Story(val click: Click, val icon: Icon, val title: CharSequence?, val a: Int?, val b: Int?,
                val c: Int?, val id: String, val extra: String?, val order: Int, val flag: Boolean)

    class Builder {
        val items = arrayOfNulls<Any>(4)
        var size = 0
        fun add(item: Any) { items[size++] = item }
    }

    @Test fun reelUsesSecondArgumentForClickAndKeepsDistinctId() {
        val rows = mutableListOf(Reel(null, { error("template") }, Icon(), null, "Host", null, "host", null))
        var clicks = 0
        repeat(2) { addSheetRow(rows, "Download", "save") { clicks++ } }
        assertEquals(2, rows.size)
        assertEquals("Download", rows.last().title)
        assertEquals("save", rows.last().id)
        rows.last().click.click()
        assertEquals(1, clicks)
    }

    @Test fun storyUsesFirstArgumentForClickAndBuilderInsertion() {
        val rows = Builder()
        rows.add(Story({ error("template") }, Icon(), null, null, null, null, "host", null, 1, true))
        var clicks = 0
        repeat(2) { addSheetRow(rows, "Download", "save") { clicks++ } }
        assertEquals(2, rows.size)
        val row = rows.items[1] as Story
        assertEquals("Download", row.title)
        assertEquals("save", row.id)
        row.click.click()
        assertEquals(1, clicks)
    }
}
