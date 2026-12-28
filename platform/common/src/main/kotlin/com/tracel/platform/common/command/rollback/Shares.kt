package com.tracel.platform.common.command.rollback

import com.tracel.api.rollback.ItemBalance
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.formatCount
import net.kyori.adventure.text.Component
import java.util.*

private const val INDENT = "  "

/**
 * One part of what a rollback did.
 */
internal data class Share(val key: String, val count: Int)

/**
 * What a rollback did, without the parts it had nothing of.
 */
internal fun sharesOf(restored: Int, removed: Int, items: ItemBalance, foreign: Int): List<Share> = listOf(
    Share("rollback.summary.restored", restored),
    Share("rollback.summary.removed", removed),
    Share("rollback.summary.returned", items.taken + items.minted),
    Share("rollback.summary.uncrafted", items.unmade),
    Share("rollback.summary.foreign", foreign),
).filter { it.count > 0 }

/**
 * [label], and under it each on a line of its own.
 */
internal fun List<Share>.lines(label: String, locale: Locale): Array<Component> {
    val counts = map { [key, count] ->
        Component.text(INDENT).append(tr(key, "count" to formatCount(locale, count.toLong()), "n" to count))
    }
    return arrayOf(tr(label), *counts.toTypedArray())
}
