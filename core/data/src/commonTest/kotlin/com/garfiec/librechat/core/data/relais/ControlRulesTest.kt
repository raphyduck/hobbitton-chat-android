package com.garfiec.librechat.core.data.relais

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ControlRulesTest {

    @Test
    fun `the control is active only while granted, in the control scope and before the deadline`() {
        assertTrue(ControlRules.controlActive(true, "controle", 2_000L, 1_000L))
        assertFalse(ControlRules.controlActive(false, "controle", 2_000L, 1_000L))
        assertFalse(ControlRules.controlActive(true, "controle", 1_000L, 1_000L))
        assertFalse(ControlRules.controlActive(true, "controle", 500L, 1_000L))
    }

    @Test
    fun `a relay in the network scope never grants the control, even granted and in time`() {
        assertFalse(ControlRules.controlActive(true, "reseau", 2_000L, 1_000L))
        assertFalse(ControlRules.controlActive(true, "", 2_000L, 1_000L))
    }

    @Test
    fun `the screen change is judged on the size the server sent, an absent size is not a change`() {
        val taille = JsonArray(listOf(JsonPrimitive(1080), JsonPrimitive(2400)))
        assertFalse(ControlRules.screenChanged(taille, 1080, 2400))
        assertTrue(ControlRules.screenChanged(taille, 720, 1600))
        assertFalse(ControlRules.screenChanged(null, 720, 1600))
        assertTrue(ControlRules.screenChanged(JsonNull, 1080, 2400))
        assertTrue(ControlRules.screenChanged(JsonPrimitive("x"), 1080, 2400))
    }

    @Test
    fun `a capture scales to the longest side bound, keeping the proportions, and never enlarges`() {
        assertEquals(1280 to 640, ControlRules.scaledSize(2560, 1280, 1280))
        assertEquals(576 to 1280, ControlRules.scaledSize(1080, 2400, 1280))
        assertEquals(800 to 400, ControlRules.scaledSize(1600, 800, 800))
        assertEquals(400 to 800, ControlRules.scaledSize(800, 1600, 800))
        assertEquals(600 to 300, ControlRules.scaledSize(600, 300, 1280))
        assertEquals(1 to 1, ControlRules.scaledSize(1, 1, 320))
    }

    @Test
    fun `a non positive size is refused`() {
        assertFailsWith<IllegalArgumentException> { ControlRules.scaledSize(0, 1200, 1280) }
        assertFailsWith<IllegalArgumentException> { ControlRules.scaledSize(540, -1, 1280) }
    }

    @Test
    fun `the capture throttle refuses a second capture within a second and allows it at a second`() {
        var horloge = 0L
        val limiteur = CaptureThrottle { horloge }
        assertTrue(limiteur.tryCapture())
        horloge = 999L
        assertFalse(limiteur.tryCapture())
        horloge = 1_000L
        assertTrue(limiteur.tryCapture())
    }

    @Test
    fun `the volume flows map to their stream index, an unknown flow to null`() {
        assertEquals(3, ControlRules.fluxVolume("alarme"))
        assertNull(ControlRules.fluxVolume("inconnu"))
    }

    @Test
    fun `a volume level scales onto the stream maximum`() {
        assertEquals(0, ControlRules.volumeIndex(0, 7))
        assertEquals(7, ControlRules.volumeIndex(100, 7))
        assertEquals(3, ControlRules.volumeIndex(50, 7))
    }

    @Test
    fun `the network settings are not writable without root, the others are`() {
        assertTrue(ControlRules.NON_PERMIS_SANS_ROOT.containsAll(listOf("wifi", "bluetooth")))
        assertFalse("luminosite" in ControlRules.NON_PERMIS_SANS_ROOT)
    }

    @Test
    fun `the root-only settings are disjoint from the writable ones`() {
        assertTrue(ControlRules.NON_PERMIS_SANS_ROOT.none { it in ControlRules.REGLAGES_ECRIRE })
    }

    @Test
    fun `the command lists match the contract`() {
        assertEquals(
            setOf(
                "ecran_capture", "arbre", "toucher", "glisser", "saisir", "touche",
                "ouvrir_app", "applis", "ouvrir_reglages", "reglage_lire", "reglage_ecrire",
            ),
            ControlRules.COMMANDES,
        )
        assertTrue(ControlRules.COMMANDES_AVEC_ACCESSIBILITE.all { it in ControlRules.COMMANDES })
        assertEquals(setOf("ecran_capture"), ControlRules.COMMANDES_CAPTURE)
    }

    @Test
    fun `a bounded integer takes its default when absent, and refuses a bad or out of bounds value`() {
        val args = JsonObject(mapOf("cote_max" to JsonPrimitive(1280), "qualite" to JsonPrimitive("abc")))
        assertEquals(400, ControlRules.entier(args, "max_noeuds", 400, 1, 2000))
        assertEquals(1280, ControlRules.entier(args, "cote_max", 1280, 320, 1920))
        assertFailsWith<IllegalArgumentException> { ControlRules.entier(args, "qualite", 70, 30, 95) }
        assertFailsWith<IllegalArgumentException> {
            ControlRules.entier(JsonObject(mapOf("cote_max" to JsonPrimitive(4000))), "cote_max", 1280, 320, 1920)
        }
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
    fun `a control demand with a duration of zero is refused`() {
        assertNull(
            parseControlDemand(
                "Eva demande à prendre la main sur ton téléphone : x",
                "at.hobbitton.chat://telephone-controle/c-1?duree_min=0&demandeur=conversation",
            ),
        )
    }

    @Test
    fun `a control demand whose text lacks the prefix is refused`() {
        assertNull(
            parseControlDemand(
                "Eva demande l'accès à ton réseau local : x",
                "at.hobbitton.chat://telephone-controle/c-1?duree_min=5&demandeur=conversation",
            ),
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
