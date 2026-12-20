package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RelayDemandTest {

    private val text = "Eva demande l'accès à ton réseau local : lecture du NAS"
    private val click = "at.hobbitton.chat://relais-lan/d-1?duree_min=30&demandeur=conversation"

    @Test
    fun `a demand reads its motif from the text, its id, duration and demandeur from the link`() {
        val d = parseRelayDemand(text, click)!!
        assertEquals("d-1", d.id)
        assertEquals("lecture du NAS", d.motif)
        assertEquals(30, d.minutes)
        assertEquals("conversation", d.demandeur)
    }

    @Test
    fun `a duration outside 5 to 120 refuses the demand, it is not clamped`() {
        assertNull(parseRelayDemand(text, click.replace("duree_min=30", "duree_min=900")))
        assertNull(parseRelayDemand(text, click.replace("duree_min=30", "duree_min=4")))
        assertEquals(5, parseRelayDemand(text, click.replace("duree_min=30", "duree_min=5"))!!.minutes)
        assertEquals(120, parseRelayDemand(text, click.replace("duree_min=30", "duree_min=120"))!!.minutes)
    }

    @Test
    fun `only the conversation and mission demandeurs are accepted`() {
        assertNull(parseRelayDemand(text, click.replace("conversation", "inconnu")))
        assertEquals("mission", parseRelayDemand(text, click.replace("conversation", "mission"))!!.demandeur)
    }

    @Test
    fun `a text without the prefix, or a link of another scheme, is not a demand`() {
        assertNull(parseRelayDemand("un autre message", click))
        assertNull(parseRelayDemand(text, "https://example.org/relais-lan/d-1?duree_min=30&demandeur=mission"))
        assertNull(parseRelayDemand(text, null))
    }

    @Test
    fun `a motif is kept on one line and at most 300 characters`() {
        val long = "x".repeat(400)
        val d = parseRelayDemand("${RelayProtocol.PUSH_TEXT_PREFIX}$long", click)!!
        assertEquals(300, d.motif.length)
        assertEquals("a b", parseRelayDemand("Eva demande l'accès à ton réseau local : a\nb", click)!!.motif)
    }


    @Test
    fun `the motif comes from the text body, never from the link`() {
        // A motif smuggled into the link is ignored: only the text names it.
        val d = parseRelayDemand(text, click + "&motif=autre")!!
        assertEquals("lecture du NAS", d.motif)
    }

    @Test
    fun `a demand with a mission demandeur and the text of a mission is read as such`() {
        val mission = "at.hobbitton.chat://relais-lan/m-9?duree_min=15&demandeur=mission"
        val d = parseRelayDemand("${RelayProtocol.PUSH_TEXT_PREFIX}sauvegarde", mission)!!
        assertEquals("mission", d.demandeur)
        assertEquals(15, d.minutes)
        assertEquals("m-9", d.id)
    }

    @Test
    fun `a link without a duration or a demandeur is refused`() {
        assertNull(parseRelayDemand(text, "at.hobbitton.chat://relais-lan/d-1?demandeur=mission"))
        assertNull(parseRelayDemand(text, "at.hobbitton.chat://relais-lan/d-1?duree_min=30"))
    }

    @Test
    fun `a network demand with a duration of zero is refused`() {
        assertNull(parseRelayDemand(text, "at.hobbitton.chat://relais-lan/d-1?duree_min=0&demandeur=conversation"))
    }

    @Test
    fun `a control link is not a network demand`() {
        assertNull(
            parseRelayDemand(
                text,
                "at.hobbitton.chat://telephone-controle/c-1?duree_min=5&demandeur=conversation",
            ),
        )
    }

    @Test
    fun `a link with an empty or multi-segment id is refused`() {
        assertNull(parseRelayDemand(text, "at.hobbitton.chat://relais-lan/?duree_min=30&demandeur=mission"))
        assertNull(parseRelayDemand(text, "at.hobbitton.chat://relais-lan/a/b?duree_min=30&demandeur=mission"))
    }

    @Test
    fun `the motif is at most 300 characters even when the text is longer`() {
        val d = parseRelayDemand("${RelayProtocol.PUSH_TEXT_PREFIX}${"y".repeat(1000)}", click)!!
        assertEquals(MOTIF_MAX_CHARS, d.motif.length)
    }
}
