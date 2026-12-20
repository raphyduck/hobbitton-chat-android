package com.garfiec.librechat.core.data.relais

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ControlRulesTest {

    @Test
    fun `the control is active only while granted and before the deadline`() {
        assertTrue(ControlRules.controlActive(true, 2_000L, 1_000L))
        assertFalse(ControlRules.controlActive(false, 2_000L, 1_000L))
        assertFalse(ControlRules.controlActive(true, 1_000L, 1_000L))
        assertFalse(ControlRules.controlActive(true, 500L, 1_000L))
    }

    @Test
    fun `a window class change or a size change is a changed screen`() {
        assertFalse(ControlRules.screenChanged("a.Home", "a.Home", 1080 to 2400, 1080 to 2400))
        assertTrue(ControlRules.screenChanged("a.Home", "b.Mail", 1080 to 2400, 1080 to 2400))
        assertTrue(ControlRules.screenChanged("a.Home", "a.Home", 1080 to 2400, 720 to 1600))
        assertTrue(ControlRules.screenChanged(null, null, null, 1080 to 2400))
    }

    @Test
    fun `coordinates scale from the capture to the screen, and a zero size refuses`() {
        assertEquals(1080 to 2400, ControlRules.scaledSize(540, 1200, 540, 1200, 1080, 2400))
        assertEquals(540 to 1200, ControlRules.scaledSize(270, 600, 540, 1200, 1080, 2400))
        assertNull(ControlRules.scaledSize(10, 10, 0, 1200, 1080, 2400))
        assertNull(ControlRules.scaledSize(10, 10, 540, 1200, 0, 2400))
    }

    @Test
    fun `the volume flows map to their stream index, an unknown flow to null`() {
        assertEquals(3, ControlRules.volumeIndex("alarme"))
        assertNull(ControlRules.volumeIndex("inconnu"))
    }

    @Test
    fun `the network settings are not writable without root`() {
        assertFalse(ControlRules.reglageAutorise("wifi"))
        assertFalse(ControlRules.reglageAutorise("bluetooth"))
        assertTrue(ControlRules.reglageAutorise("luminosite"))
    }

    @Test
    fun `a frame longer than the limit is refused`() {
        assertTrue(ControlRules.trameAcceptee(RelayProtocol.TEXT_FRAME_MAX_CHARS))
        assertFalse(ControlRules.trameAcceptee(RelayProtocol.TEXT_FRAME_MAX_CHARS + 1))
    }

    @Test
    fun `a control demand reads its id, duration and demandeur`() {
        val demande = parseControlDemand(
            "Eva demande à prendre la main sur ton téléphone : vérifier la carte",
            "at.hobbitton.chat://telephone-controle/c-7?duree_min=15&demandeur=conversation",
        )
        assertEquals(
            ControlDemand("c-7", "vérifier la carte", 15, "conversation"),
            demande,
        )
    }

    @Test
    fun `an absent duration takes the default, an out of range one refuses`() {
        val sansDuree = parseControlDemand(
            "Eva demande à prendre la main sur ton téléphone : x",
            "at.hobbitton.chat://telephone-controle/c-1?demandeur=conversation",
        )
        assertEquals(RelayProtocol.CONTROL_DEFAULT_MINUTES, sansDuree?.minutes)
        assertNull(
            parseControlDemand(
                "Eva demande à prendre la main sur ton téléphone : x",
                "at.hobbitton.chat://telephone-controle/c-1?duree_min=31&demandeur=conversation",
            ),
        )
    }

    @Test
    fun `only the conversation demandeur is admitted, and the network link is not a control demand`() {
        assertNull(
            parseControlDemand(
                "Eva demande à prendre la main sur ton téléphone : x",
                "at.hobbitton.chat://telephone-controle/c-1?duree_min=5&demandeur=mission",
            ),
        )
        assertNull(
            parseControlDemand(
                "Eva demande l'accès à ton réseau local : x",
                "at.hobbitton.chat://relais-lan/c-1?duree_min=5&demandeur=conversation",
            ),
        )
    }
}
