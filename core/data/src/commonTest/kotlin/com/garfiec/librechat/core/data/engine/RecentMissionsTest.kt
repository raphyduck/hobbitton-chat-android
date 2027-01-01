package com.garfiec.librechat.core.data.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scheduler's title reading, which the drawer's conversation lists and the Programmées tab share:
 * which titles name a scheduled run, which mission a run belongs to, and how a mission's name reads.
 *
 * The titles below are the scheduler's real ones, read from the Tasks list on 23/09/2026.
 */
class RecentMissionsTest {

    @Test
    fun `the scheduler's titles are recognised by their shape`() {
        assertTrue(isScheduledRun("brief-crypto — 2026-09-23T06:45+0200"))
        assertTrue(isScheduledRun("suivi-dossiers-ouverts — manuel"))
        assertTrue(isScheduledRun("rapprochement-qonto — 2026-09-23T05:00+0200 reprise 2"))
        assertTrue(isScheduledRun("Aurou élec, sortir d'Engie, jour 1 — 2026-09-14T08:30+0200"))
        // 16/10/2026: the watch's runs, runs started with a text, dry runs.
        assertTrue(isScheduledRun("traiter-une-reponse — guet #12"))
        assertTrue(isScheduledRun("traiter-une-reponse — manuel (lancement) (à blanc)"))
        assertTrue(isScheduledRun("traiter-une-reponse — manuel reprise 3 (à blanc)"))
        assertTrue(isScheduledRun("suivi-dossiers-ouverts — reprise après panne"))
        // 19/10/2026: the unread watch's lots.
        assertTrue(isScheduledRun("traiter-les-non-lus — non-lus #8 (lancement)"))
    }

    @Test
    fun `a mission launched from the app is not mistaken for a scheduled run`() {
        assertFalse(isScheduledRun("Fais le point sur les factures de septembre"))
        // A dash in the objective is not enough: what follows it has to be a trigger.
        assertFalse(isScheduledRun("Relance Engie — facture de clôture"))
        assertFalse(isScheduledRun("— manuel"))
    }

    @Test
    fun `a scheduled run names its mission, even one whose name holds the separator`() {
        assertEquals("brief-crypto", scheduledMissionName("brief-crypto — 2026-09-23T06:45+0200"))
        assertEquals("rapprochement-qonto", scheduledMissionName("rapprochement-qonto — manuel reprise 2"))
        // 25/10/2026: a lot names its pass (the pré-tri, a palier); 03/11/2026: unmatched, the runs of
        // 31/10 older than the scheduler's history showed in the drawer as unread sessions.
        assertEquals("trier-les-non-lus", scheduledMissionName("trier-les-non-lus — non-lus #292 tri (lancement)"))
        assertEquals("traiter-les-non-lus", scheduledMissionName("traiter-les-non-lus — non-lus #292 moyen (lancement)"))
        assertEquals("traiter-les-non-lus", scheduledMissionName("traiter-les-non-lus — non-lus #342 moyen reprise 2 (lancement)"))
        assertEquals("traiter-les-non-lus", scheduledMissionName("traiter-les-non-lus — non-lus #343 haut (lancement)"))
        // The last separator is the scheduler's; any earlier one belongs to the name.
        assertEquals("Engie — clôture", scheduledMissionName("Engie — clôture — 2026-09-14T08:30+0200"))
    }
    @Test
    fun `a session launched by hand names no mission`() {
        assertNull(scheduledMissionName("Relance Engie — facture de clôture"))
        assertNull(scheduledMissionName("— manuel"))
    }
    @Test
    fun `a mission's name reads as words`() {
        assertEquals("Point mails matin", missionDisplayName("point-mails-matin"))
        assertEquals("Guet des non lus", missionDisplayName("guet_des-non_lus"))
        assertEquals("Veille", missionDisplayName("veille"))
        assertEquals("Déjà lisible", missionDisplayName("Déjà lisible"))
    }
}
