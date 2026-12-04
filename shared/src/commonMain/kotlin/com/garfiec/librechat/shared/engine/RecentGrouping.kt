package com.garfiec.librechat.shared.engine

import com.garfiec.librechat.core.data.engine.EngineChatSummary
import com.garfiec.librechat.core.data.engine.inboxOrder
import com.garfiec.librechat.core.data.engine.matchesSearch
import com.garfiec.librechat.core.data.engine.needsAttention

/**
 * The drawer's headers over the recent conversations, in the order they are shown: « À suivre »
 * first, whatever their day (13/11/2026, Raphaël: the unread, then those waiting on him, then
 * those at work, in one group), then the paused, then the rest by day.
 */
internal enum class RecentDay { IN_TITLE, IN_MESSAGES, ATTENTION, PAUSED, TODAY, YESTERDAY, PREVIOUS_WEEK, OLDER }

/** One header and the conversations under it, in the order the list gave them. */
internal data class RecentGroup(val day: RecentDay, val chats: List<EngineChatSummary>)

/**
 * Which header a conversation goes under, by its last activity on the phone's own calendar: days
 * are counted between local midnights, not in 24-hour slices, so 23:50 yesterday is « Yesterday »
 * at 00:10 today.
 *
 * [utcOffsetMillis] gives the local time zone's offset at an instant — a function rather than a
 * number, so a conversation from before a daylight-saving change is placed on its own day. A
 * conversation with no known activity goes under « Older »; one stamped in the future (a clock
 * ahead of the phone's) under « Today ».
 */
internal fun recentDay(
    lastActivityMillis: Long?,
    nowMillis: Long,
    utcOffsetMillis: (epochMillis: Long) -> Long,
): RecentDay {
    if (lastActivityMillis == null) return RecentDay.OLDER
    val days = localDay(nowMillis, utcOffsetMillis) - localDay(lastActivityMillis, utcOffsetMillis)
    return when {
        days <= 0L -> RecentDay.TODAY
        days == 1L -> RecentDay.YESTERDAY
        days <= PREVIOUS_WEEK_DAYS -> RecentDay.PREVIOUS_WEEK
        else -> RecentDay.OLDER
    }
}

/**
 * The conversations under their headers, in the lists' order (`inboxOrder`: under « À suivre »
 * the unread, then the waiting, then those at work; the latest activity first in each); empty
 * headers are left out.
 */
internal fun groupRecent(
    chats: List<EngineChatSummary>,
    nowMillis: Long,
    utcOffsetMillis: (epochMillis: Long) -> Long,
): List<RecentGroup> {
    val byDay = inboxOrder(chats).groupBy {
        when {
            needsAttention(it) -> RecentDay.ATTENTION
            it.paused -> RecentDay.PAUSED
            else -> recentDay(it.lastActivityMillis, nowMillis, utcOffsetMillis)
        }
    }
    return RecentDay.entries.mapNotNull { day -> byDay[day]?.let { RecentGroup(day, it) } }
}

/**
 * A search's results under two headers (14/11/2026, Raphaël: tell what the title matched from
 * what the messages did): « Dans le titre » first, then « Dans les messages », the latest activity
 * first in each. A row the search has not placed yet (the rows already drawn, filtered on their
 * title until the answer lands) goes under the title.
 */
internal fun groupSearch(chats: List<EngineChatSummary>): List<RecentGroup> {
    val (inTitle, inMessages) = searchOrder(chats).partition { it.match?.inTitle != false }
    return listOfNotNull(
        inTitle.takeIf { it.isNotEmpty() }?.let { RecentGroup(RecentDay.IN_TITLE, it) },
        inMessages.takeIf { it.isNotEmpty() }?.let { RecentGroup(RecentDay.IN_MESSAGES, it) },
    )
}

/** The title's matches, then the messages', the latest activity first in each. */
internal fun searchOrder(chats: List<EngineChatSummary>): List<EngineChatSummary> =
    chats.sortedWith(
        compareBy<EngineChatSummary> { it.match?.inTitle == false }
            .thenByDescending { it.lastActivityMillis ?: Long.MIN_VALUE },
    )

/**
 * What a list shows while [query] is typed: the engine's results once complete and not failed,
 * else the rows already drawn filtered here, accents folded (21/10/2026).
 */
internal fun shownForSearch(chats: List<EngineChatSummary>, query: String, search: EngineChatsState?): List<EngineChatSummary> =
    when {
        query.isBlank() -> chats
        search != null && !search.loading && !search.failed -> search.chats
        else -> chats.filter { it.title.matchesSearch(query) }
    }

/** The phone's time zone offset from UTC at [epochMillis], daylight saving included. */
internal expect fun localUtcOffsetMillis(epochMillis: Long): Long

private fun localDay(epochMillis: Long, utcOffsetMillis: (Long) -> Long): Long =
    (epochMillis + utcOffsetMillis(epochMillis)).floorDiv(MILLIS_PER_DAY)

private const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
private const val PREVIOUS_WEEK_DAYS = 7L
