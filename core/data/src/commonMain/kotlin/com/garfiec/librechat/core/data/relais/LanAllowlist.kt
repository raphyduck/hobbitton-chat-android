package com.garfiec.librechat.core.data.relais

/**
 * Whether a resolved address is one the relay may reach: a private IPv4 range (10/8, 172.16/12,
 * 192.168/16, link-local 169.254/16), or an IPv6 link-local (fe80::/10) or unique-local (fc00::/7)
 * address. An IPv4-mapped IPv6 address (`::ffff:a.b.c.d`) is judged as its IPv4. Everything else is
 * refused: loopback, unspecified, multicast, public addresses.
 *
 * Written by hand over the raw bytes, so it stays in commonMain (no `InetAddress`). The caller
 * checks the address it actually connects to, after resolution (anti DNS rebinding).
 */
fun isLanAddress(raw: ByteArray): Boolean = when (raw.size) {
    4 -> isPrivateIpv4(raw)
    16 -> isIpv4Mapped(raw)?.let(::isPrivateIpv4) ?: isPrivateIpv6(raw)
    else -> false
}

private fun isPrivateIpv4(b: ByteArray): Boolean {
    val a = b[0].toUByte().toInt()
    val c = b[1].toUByte().toInt()
    return when {
        a == 10 -> true
        a == 172 && c in 16..31 -> true
        a == 192 && c == 168 -> true
        a == 169 && c == 254 -> true
        else -> false
    }
}

/** The four trailing bytes of `::ffff:a.b.c.d`, or null for any other 16-byte address. */
private fun isIpv4Mapped(b: ByteArray): ByteArray? {
    for (i in 0 until 10) if (b[i] != 0.toByte()) return null
    if (b[10] != 0xFF.toByte() || b[11] != 0xFF.toByte()) return null
    return b.copyOfRange(12, 16)
}

private fun isPrivateIpv6(b: ByteArray): Boolean {
    val first = b[0].toUByte().toInt()
    val second = b[1].toUByte().toInt()
    // fe80::/10: the first ten bits are 1111111010.
    val linkLocal = first == 0xFE && (second and 0xC0) == 0x80
    // fc00::/7: the first seven bits are 1111110.
    val uniqueLocal = (first and 0xFE) == 0xFC
    return linkLocal || uniqueLocal
}
