package com.garfiec.librechat.core.data.relais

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
    fun `the only screen command left is the tree, the others are not in the list`() {
        assertEquals(setOf("arbre"), ControlRules.COMMANDES)
        listOf(
            "ecran_capture", "toucher", "glisser", "saisir", "touche", "ouvrir_app", "applis",
            "ouvrir_reglages", "reglage_lire", "reglage_ecrire", "ouvrir_intention", "etat_appareil",
        ).forEach { assertFalse(it in ControlRules.COMMANDES, it) }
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
