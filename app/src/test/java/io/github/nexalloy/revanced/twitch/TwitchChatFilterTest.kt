package io.github.nexalloy.revanced.twitch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TwitchChatFilterTest {

    @Test fun `filterDeletedChatFrames drops CLEARMSG and CLEARCHAT while preserving PRIVMSG`() {
        val clearMsg = "@login=alice;room-id=42;target-msg-id=abc :tmi.twitch.tv CLEARMSG #test :bad msg\r\n"
        val clearChat = "@room-id=42;target-user-id=123 :tmi.twitch.tv CLEARCHAT #test :alice\r\n"
        val privmsg = "@badges=subscriber/12;room-id=42 :bob!bob@bob.tmi.twitch.tv PRIVMSG #test :hello world\r\n"

        assertNull(filterDeletedChatFrames(clearMsg))
        assertNull(filterDeletedChatFrames(clearChat))
        assertEquals(privmsg, filterDeletedChatFrames(privmsg))
        assertEquals(privmsg, filterDeletedChatFrames(clearMsg + privmsg + clearChat))
    }

    @Test fun `detailed moderation keeps targeted events and preserves the room on full clears`() {
        val delete = "@target-msg-id=a :tmi.twitch.tv CLEARMSG #one :hey\r\n"
        val timeout = "@ban-duration=30;target-user-id=17 :tmi.twitch.tv CLEARCHAT #one :bob\r\n"
        val clear = ":tmi.twitch.tv CLEARCHAT #one\r\n"
        assertEquals(delete + timeout, filterDeletedChatFrames(delete + clear + timeout, true))
        assertNull(filterDeletedChatFrames(clear, true))
        assertEquals(7, deletedBodyStart("Alice: hi", 5))
        assertEquals(5, deletedBodyStart("Alice waves", 5))
    }

    @Test fun `stripChatBadges clears badges and badge-info tags on PRIVMSG only`() {
        val privmsg = "@badge-info=subscriber/24;badges=subscriber/24,vip/1;color=#FF0000 :bob!bob@bob.tmi.twitch.tv PRIVMSG #test :hi badges=keep"
        val expected = "@badge-info=;badges=;color=#FF0000 :bob!bob@bob.tmi.twitch.tv PRIVMSG #test :hi badges=keep"
        assertEquals(expected, stripChatBadges(privmsg))

        val roomState = "@room-id=42 :tmi.twitch.tv ROOMSTATE #test"
        assertEquals(roomState, stripChatBadges(roomState))
    }

    @Test fun `filterChatSpam filters bot commands repeated words and custom keywords`() {
        val drops = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!drops\r\n"
        val raffle = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!raffle 100\r\n"
        val flood = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :Pog Pog Pog Pog Pog Pog Pog Pog Pog\r\n"
        val normal = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :nice play!\r\n"
        val custom = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :check out promo link\r\n"

        assertNull(filterChatSpam(drops))
        assertNull(filterChatSpam(raffle))
        assertNull(filterChatSpam(flood))
        assertEquals(normal, filterChatSpam(normal))
        assertEquals(normal, filterChatSpam(drops + normal + flood))
        assertNull(filterChatSpam(custom, listOf("promo")))
        assertFalse(isSpamChatBody("hello chat!"))
        assertTrue(isSpamChatBody("!giveaway"))
    }
}
