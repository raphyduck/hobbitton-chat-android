package com.garfiec.librechat.core.data.engine

/**
 * Whether [title] is one the scheduler wrote: `<mission> — <trigger>`, where the trigger is the due
 * minute (`2026-09-23T06:30+0200`), `manuel`, `reprise après panne` (a retry on a fresh session)
 * or the watch's `guet #N`, optionally followed by
 * ` reprise N`, then ` (lancement)` for a run started with a text and ` (à blanc)` for a dry run
 * (16/10/2026: the bench's dry runs filled the drawer, read as launched by hand).
 *
 * Read from the title's **shape**, not by matching a mission name the scheduler still lists. A
 * deleted mission leaves its sessions behind on the engine, and a name-based match would suddenly
 * reclassify every one of them as launched by hand — the flood the conversation lists must not
 * show, released by a delete. The format is the server's (`boucle.py`, `titre=f"{mission.nom} —
 * {etiquette}"`); a session launched from the app is titled with its objective and never ends this
 * way.
 */
internal fun isScheduledRun(title: String): Boolean = scheduledMissionName(title) != null

/**
 * The scheduled mission [title] is a run of, or null when the scheduler did not write it — same
 * reading of the title's shape as [isScheduledRun], which is what lets the Tasks tab list one
 * mission's runs without asking the scheduler which sessions were its own (it keeps only the last).
 */
fun scheduledMissionName(title: String): String? {
    val separator = title.lastIndexOf(SCHEDULER_SEPARATOR)
    if (separator <= 0) return null
    if (!SCHEDULER_TRIGGER.matches(title.substring(separator + SCHEDULER_SEPARATOR.length))) return null
    return title.substring(0, separator)
}

/**
 * A mission's name as a person reads it (19/10/2026): `point-mails-matin` reads « Point mails
 * matin ». The name itself stays the key everywhere; only what is shown changes.
 */
fun missionDisplayName(name: String): String =
    name.replace('-', ' ').replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }

private const val SCHEDULER_SEPARATOR = " — "

// A lot of the non-lus names its pass since 25/10/2026 (the pré-tri, then one pass per palier):
// « non-lus #292 tri », « non-lus #292 moyen ». Unmatched, such a title named no mission, and a run
// older than the scheduler's last 200 showed in the drawer as an unread session with its raw title
// (03/11/2026, Raphaël's screenshot: lots #287 to #292 of 31/10, thirteen rows).
private val SCHEDULER_TRIGGER =
    Regex(
        """(manuel|reprise après panne|\d{4}-\d{2}-\d{2}T\d{2}:\d{2}[+-]\d{4}|guet #\d+|non-lus #\d+( tri| bas| moyen| haut)?)""" +
            """( reprise \d+)?( \(lancement\))?( \(à blanc\))?""",
    )
