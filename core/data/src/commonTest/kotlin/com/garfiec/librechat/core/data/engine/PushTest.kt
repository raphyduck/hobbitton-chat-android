package com.garfiec.librechat.core.data.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The server's push notifications, as ntfy streams them (19/10/2026). */
class PushTest {

    @Test
    fun `a decision names its conversation`() {
        val line = """{"id":"abc123","time":1,"event":"message","topic":"t","title":"À décider : devis",""" +
            """"message":"Une décision t'attend dans Eva.","tags":["bell","decision"],""" +
            """"click":"at.hobbitton.chat://conversation/ses_eac49655fffeyMLLs9ywOJiMSE"}"""
        val message = parsePushLine(line)!!
        assertEquals("abc123", message.id)
        assertEquals("À décider : devis", message.title)
        assertEquals(PushKind.DECISION, message.kind)
        assertEquals("ses_eac49655fffeyMLLs9ywOJiMSE", message.sessionId)
    }

    @Test
    fun `keepalives and noise are not messages`() {
        assertNull(parsePushLine("""{"id":"k","time":1,"event":"keepalive","topic":"t"}"""))
        assertNull(parsePushLine("""{"id":"o","time":1,"event":"open","topic":"t"}"""))
        assertNull(parsePushLine("not json"))
    }

    @Test
    fun `a link to anything else opens no conversation`() {
        val line = """{"id":"x","event":"message","message":"m","tags":["question"],"click":"https://example.com/ses_abcdefgh"}"""
        val message = parsePushLine(line)!!
        assertEquals(PushKind.QUESTION, message.kind)
        assertNull(message.sessionId)
    }

    @Test
    fun `the app on screen or its own watcher keep a push quiet`() {
        assertFalse(shouldNotifyPush(PushKind.DECISION, appInForeground = true, watcherRunning = false))
        assertFalse(shouldNotifyPush(PushKind.QUESTION, appInForeground = false, watcherRunning = true))
        assertTrue(shouldNotifyPush(PushKind.DECISION, appInForeground = false, watcherRunning = true))
        assertTrue(shouldNotifyPush(PushKind.QUESTION, appInForeground = false, watcherRunning = false))
    }

    /** 11/11/2026: a session SSH waiting on the passkey; the tap opens the approval page. */
    @Test
    fun `an ssh request waiting for approval opens its page, even with the app on screen`() {
        val line = """{"id":"s1","event":"message","title":"Session SSH en attente","message":"À approuver : déployer",""" +
            """"tags":["bell","ssh"],"click":"https://mcpssh.example.com/pending"}"""
        val message = parsePushLine(line)!!
        assertEquals(PushKind.SSH, message.kind)
        assertEquals("https://mcpssh.example.com/pending", message.link)
        assertNull(message.sessionId)
        assertTrue(shouldNotifyPush(PushKind.SSH, appInForeground = true, watcherRunning = true))
        // Only an https link is ever opened.
        val odd = parsePushLine("""{"id":"s2","event":"message","tags":["ssh"],"click":"intent://x"}""")!!
        assertNull(odd.link)
    }

    @Test
    fun `a relay demand is its own kind, read before decision and question`() {
        val line = """{"id":"r1","time":1,"event":"message","topic":"t","title":"Réseau local",""" +
            """"message":"{\"id\":\"d1\"}","tags":["decision","relais_lan_demande"]}"""
        assertEquals(PushKind.RELAIS_LAN, parsePushLine(line)!!.kind)
    }

    @Test
    fun `a relay demand shows even on screen, a decision does not`() {
        assertTrue(shouldNotifyPush(PushKind.RELAIS_LAN, appInForeground = true, watcherRunning = true))
        assertFalse(shouldNotifyPush(PushKind.DECISION, appInForeground = true, watcherRunning = false))
    }

    @Test
    fun `the raw click of a relay demand is kept whatever its scheme`() {
        val deep = "at.hobbitton.chat://relais-lan/d-1?duree_min=30&demandeur=conversation"
        val line = """{"id":"r2","event":"message","message":"Eva demande l'accès à ton réseau local : x",""" +
            """"tags":["relais_lan_demande"],"click":"$deep"}"""
        val message = parsePushLine(line)!!
        assertEquals(PushKind.RELAIS_LAN, message.kind)
        assertEquals(deep, message.click)
        // Not a conversation, not an https page: the deep link belongs to the relay.
        assertNull(message.sessionId)
        assertNull(message.link)
    }

    @Test
    fun `a relay demand on screen still notifies, and its raw click survives a message without one`() {
        val line = """{"id":"r3","event":"message","message":"m","tags":["relais_lan_demande"]}"""
        val message = parsePushLine(line)!!
        assertNull(message.click)
        assertTrue(shouldNotifyPush(message.kind, appInForeground = true, watcherRunning = true))
    }
}
