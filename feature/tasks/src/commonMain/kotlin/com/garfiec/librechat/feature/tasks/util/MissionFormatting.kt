package com.garfiec.librechat.feature.tasks.util

import kotlin.math.round

/** Four decimals, because a day of the cheap models lands well under a cent. */
internal fun money(value: Double): String {
    val cents = round(value * 10_000).toLong()
    return "${cents / 10_000}.${(cents % 10_000).toString().padStart(4, '0')} $"
}

/** « 7 748 977 » — a raw seven-digit number is unreadable at a glance. */
internal fun groupThousands(value: Long): String =
    value.toString().reversed().chunked(3).joinToString("\u202f").reversed()

/**
 * A model's name without its provider in front: « vendor/model-x » and « Vendor: Model X » both
 * come back as the model alone, for the composer's narrow pill. A label with nothing to strip, or
 * nothing left once stripped, comes back as it was.
 */
internal fun shortModelLabel(label: String): String =
    label.substringAfterLast('/').substringAfter(": ").trim().ifEmpty { label }
