package com.garfiec.librechat.core.data.relais

/**
 * A demand for the local relay (contract, « Notification »): an agent asks to reach the phone's
 * LAN for a while. The motif is read from the push's text (after [RelayProtocol.PUSH_TEXT_PREFIX]),
 * the id, the duration and the demandeur from its `Click` deep link. The motif never travels in
 * the link: it is what the text says, up to 300 characters.
 */
data class RelayDemand(
    val id: String,
    val motif: String,
    val minutes: Int,
    val demandeur: String,
)

/** The longest motif kept, in characters (the contract's bound). */
const val MOTIF_MAX_CHARS = 300

/**
 * The demand a relay push carries, or null when the push is not a demand. [text] is the push's
 * body, [click] its raw `Click` link. The duration must be 5 to 120 and the demandeur one of
 * `conversation` or `mission`; a demand that fails either is refused (null), not guessed at.
 */
fun parseRelayDemand(text: String, click: String?): RelayDemand? {
    val link = click?.let(::parseDeepLink) ?: return null
    val motif = text.removePrefix(RelayProtocol.PUSH_TEXT_PREFIX).takeIf { it != text } ?: return null
    val minutes = link.query[RelayProtocol.PARAM_DUREE]?.toIntOrNull() ?: return null
    if (minutes !in RelayProtocol.MIN_MINUTES..RelayProtocol.MAX_MINUTES) return null
    val demandeur = link.query[RelayProtocol.PARAM_DEMANDEUR] ?: return null
    if (demandeur != "conversation" && demandeur != "mission") return null
    return RelayDemand(
        id = link.id,
        motif = motif.replace('\n', ' ').replace('\r', ' ').take(MOTIF_MAX_CHARS),
        minutes = minutes,
        demandeur = demandeur,
    )
}

/** The id and query of a `at.hobbitton.chat://relais-lan/<id>?…` link. */
private class DeepLink(val id: String, val query: Map<String, String>)

private fun parseDeepLink(uri: String): DeepLink? {
    val prefix = "${RelayProtocol.DEEP_LINK_SCHEME}://${RelayProtocol.DEEP_LINK_HOST}/"
    if (!uri.startsWith(prefix)) return null
    val rest = uri.removePrefix(prefix)
    val id = rest.substringBefore('?')
    if (id.isBlank() || id.any { it == '/' || it.isWhitespace() }) return null
    val query = rest.substringAfter('?', missingDelimiterValue = "")
        .split('&')
        .filter { it.contains('=') }
        .associate { it.substringBefore('=') to it.substringAfter('=') }
    return DeepLink(id, query)
}
