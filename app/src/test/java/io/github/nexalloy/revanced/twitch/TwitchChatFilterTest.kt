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

    @Test fun `ircPrivmsgBody parses IRCv3 syntax with colons inside message body`() {
        assertEquals("!drops :D", ircPrivmsgBody("@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!drops :D\r"))
        assertEquals("!raffle :)", ircPrivmsgBody("@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!raffle :)\r"))
        assertEquals("hello :!drops", ircPrivmsgBody("@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :hello :!drops\r"))
        assertEquals("hi :there", ircPrivmsgBody(":a!a@a PRIVMSG #ch :hi :there"))
        assertEquals("hi :there", ircPrivmsgBody("PRIVMSG #ch :hi :there"))
        assertEquals("", ircPrivmsgBody(":a!a@a PRIVMSG #ch :"))
        assertNull(ircPrivmsgBody("@room-id=42 :tmi.twitch.tv ROOMSTATE #test"))
        assertNull(ircPrivmsgBody(":tmi.twitch.tv NOTICE #ch :hello :world"))
        assertNull(ircPrivmsgBody("PING :tmi.twitch.tv"))
        assertNull(ircPrivmsgBody(""))
    }

    @Test fun `filterChatSpam handles colons inside spam and non-spam bodies`() {
        val dropsEmote = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!drops :D\r\n"
        val raffleEmote = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :!raffle :)\r\n"
        val nonSpamColon = "@room-id=42 :a!a@a.tmi.twitch.tv PRIVMSG #test :hello :!drops\r\n"

        assertNull(filterChatSpam(dropsEmote))
        assertNull(filterChatSpam(raffleEmote))
        assertEquals(nonSpamColon, filterChatSpam(nonSpamColon))
        assertEquals(nonSpamColon, filterChatSpam(dropsEmote + nonSpamColon + raffleEmote))
    }
}
