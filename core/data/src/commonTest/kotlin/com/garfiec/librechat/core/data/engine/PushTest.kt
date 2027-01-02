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
    fun `a control demand is its own kind, and shows even on screen`() {
        val line = """{"id":"c1","time":1,"event":"message","topic":"t","title":"Contrôle du téléphone",""" +
            """"message":"Eva demande à prendre la main sur ton téléphone : x","tags":["bell","telephone_controle_demande"]}"""
        assertEquals(PushKind.TELEPHONE_CONTROLE, parsePushLine(line)!!.kind)
        assertTrue(shouldNotifyPush(PushKind.TELEPHONE_CONTROLE, appInForeground = true, watcherRunning = true))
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
    fun `a relay demand expires 120 seconds after its publication`() {
        // time est en secondes : 1 000 s + 120 s, en ms.
        assertEquals(1_120_000L, demandExpiresAtMs(1_000L))
        assertNull(demandExpiresAtMs(null))
    }

    @Test
    fun `a relay demand is fresh for 119 seconds, stale at 121, and never without a date`() {
        val now = 1_000_000_000_000L // epoch ms
        val published = now / 1_000 - 119
        assertTrue(isFreshDemand(published, now))
        assertTrue(isFreshDemand(now / 1_000 + 5, now)) // horloge du téléphone en retard
        assertFalse(isFreshDemand(now / 1_000 - 121, now))
        assertFalse(isFreshDemand(null, now))
    }

    @Test
    fun `the time of a push line is read, and absent when the line has none`() {
        val line = """{"id":"r4","time":1700000000,"event":"message","message":"m","tags":["relais_lan_demande"]}"""
        assertEquals(1_700_000_000L, parsePushLine(line)!!.time)
        assertNull(parsePushLine("""{"id":"r5","event":"message","message":"m","tags":["relais_lan_demande"]}""")!!.time)
    }

    @Test
    fun `a relay demand on screen still notifies, and its raw click survives a message without one`() {
        val line = """{"id":"r3","event":"message","message":"m","tags":["relais_lan_demande"]}"""
        val message = parsePushLine(line)!!
        assertNull(message.click)
        assertTrue(shouldNotifyPush(message.kind, appInForeground = true, watcherRunning = true))
    }

    /** 01/01/2027: an urgent alert reads its tag and its expiry, beside its kind. */
    @Test
    fun `an urgent alert reads its tag and its expiry, kind unchanged`() {
        val line = """{"id":"u1","time":1000,"event":"message","message":"Validation","tags":["bell","question","urgent","exp-1060"]}"""
        val message = parsePushLine(line)!!
        assertEquals(PushKind.QUESTION, message.kind)
        assertTrue(message.urgent)
        assertEquals(1_060_000L, message.expiresAtMs)
    }

    @Test
    fun `a plain alert is not urgent and an exp tag without a number is no expiry`() {
        val plain = parsePushLine("""{"id":"p","event":"message","message":"m","tags":["question"]}""")!!
        assertFalse(plain.urgent)
        assertNull(plain.expiresAtMs)
        val broken = parsePushLine("""{"id":"b","event":"message","message":"m","tags":["urgent","exp-soon","exp-0"]}""")!!
        assertTrue(broken.urgent)
        assertNull(broken.expiresAtMs)
    }

    @Test
    fun `an urgent alert rings only fresh and before its expiry`() {
        val now = 1_000_000_000L
        val fresh = parsePushLine("""{"id":"f","event":"message","time":${now / 1000 - 60},"tags":["urgent"]}""")!!
        assertTrue(shouldRingUrgent(fresh, now))
        // Past its expiry: silent.
        val expired = parsePushLine("""{"id":"e","event":"message","time":${now / 1000 - 60},"tags":["urgent","exp-${now / 1000 - 1}"]}""")!!
        assertFalse(shouldRingUrgent(expired, now))
        // Replayed after a reconnection, older than ten minutes: silent.
        val replay = parsePushLine("""{"id":"r","event":"message","time":${now / 1000 - 601},"tags":["urgent"]}""")!!
        assertFalse(shouldRingUrgent(replay, now))
        // Not urgent, or no date: silent.
        assertFalse(shouldRingUrgent(fresh.copy(urgent = false), now))
        assertFalse(shouldRingUrgent(fresh.copy(time = null), now))
    }

    private val nowMs = 1_800_000_000_000L
    private val freshUrgent = PushMessage(
        id = "u", title = "", text = "", sessionId = null, kind = PushKind.OTHER,
        urgent = true, time = nowMs / 1000 - 30, expiresAtMs = nowMs + 60_000,
    )

    private fun route(
        message: PushMessage = freshUrgent,
        soundOn: Boolean = true,
        urgentOn: Boolean = true,
        looking: Boolean = false,
        alreadyRung: Boolean = false,
    ) = pushRoute(message, soundOn, urgentOn, looking, alreadyRung, nowMs)

    @Test
    fun `a plain push is ordinary while the sound is on, nothing when it is off`() {
        val plain = freshUrgent.copy(urgent = false)
        assertEquals(PushRoute.ORDINARY, route(plain))
        assertEquals(PushRoute.NONE, route(plain, soundOn = false))
    }

    @Test
    fun `an urgent alert already handled does nothing`() {
        assertEquals(PushRoute.NONE, route(alreadyRung = true))
    }

    @Test
    fun `an urgent alert with its setting off is an ordinary push`() {
        assertEquals(PushRoute.ORDINARY, route(urgentOn = false))
        assertEquals(PushRoute.NONE, route(urgentOn = false, soundOn = false))
    }

    @Test
    fun `an expired or too old urgent alert is silent`() {
        assertEquals(PushRoute.SILENT, route(freshUrgent.copy(expiresAtMs = nowMs)))
        assertEquals(PushRoute.SILENT, route(freshUrgent.copy(time = nowMs / 1000 - 601)))
    }

    @Test
    fun `an urgent alert in the open conversation chimes, the others ring`() {
        assertEquals(PushRoute.CHIME, route(looking = true))
        assertEquals(PushRoute.RING, route())
    }

    @Test
    fun `expiry is exact to the millisecond`() {
        assertEquals(PushRoute.RING, route(freshUrgent.copy(expiresAtMs = nowMs + 1)))
        assertEquals(PushRoute.SILENT, route(freshUrgent.copy(expiresAtMs = nowMs - 1)))
    }

    private fun cancelLine(tags: String, title: String = "Demande close"): String =
        """{"id":"can1","time":1,"event":"message","topic":"t","title":"$title",""" +
            """"message":"","priority":1,"tags":[$tags]}"""

    @Test
    fun `a cancellation names the alert it withdraws, and keeps its own id`() {
        val message = parsePushLine(cancelLine(""""annulation","annule-AbC123""""))!!
        assertEquals(PushKind.ANNULATION, message.kind)
        assertEquals("AbC123", message.cancelsId)
        assertEquals("can1", message.id)
        assertFalse(message.urgent)
        assertNull(message.click)
    }

    @Test
    fun `a cancellation without a usable alert id is still a cancellation, never an alert`() {
        val bare = parsePushLine(cancelLine(""""annulation""""))!!
        assertEquals(PushKind.ANNULATION, bare.kind)
        assertNull(bare.cancelsId)
        val empty = parsePushLine(cancelLine(""""annulation","annule-""""))!!
        assertEquals(PushKind.ANNULATION, empty.kind)
        assertNull(empty.cancelsId)
    }

    @Test
    fun `a cancellation is never urgent, whatever its other tags`() {
        val tags = "\"annulation\",\"annule-X1\",\"urgent\",\"question\",\"exp-4102444800\""
        val message = parsePushLine(cancelLine(tags))!!
        assertEquals(PushKind.ANNULATION, message.kind)
        assertEquals("X1", message.cancelsId)
        assertFalse(message.urgent)
    }

    @Test
    fun `an annule tag alone changes nothing`() {
        val message = parsePushLine(cancelLine(""""question","annule-X1""""))!!
        assertEquals(PushKind.QUESTION, message.kind)
        assertNull(message.cancelsId)
    }

    @Test
    fun `a cancellation is not notified, on screen or not`() {
        assertFalse(shouldNotifyPush(PushKind.ANNULATION, appInForeground = true, watcherRunning = false))
        assertFalse(shouldNotifyPush(PushKind.ANNULATION, appInForeground = false, watcherRunning = false))
    }
}
