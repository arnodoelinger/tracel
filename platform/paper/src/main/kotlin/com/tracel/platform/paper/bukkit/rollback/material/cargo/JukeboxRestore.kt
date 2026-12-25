package com.tracel.platform.paper.bukkit.rollback.material.cargo

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.paper.bukkit.rollback.material.item.Moves
import com.tracel.platform.paper.bukkit.rollback.material.item.matches
import com.tracel.platform.paper.bukkit.rollback.material.item.stackFor
import com.tracel.platform.paper.bukkit.rollback.material.item.stacksOf
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import org.bukkit.block.Jukebox
import org.bukkit.inventory.ItemStack

/**
 * Applies [deltas] to a jukebox's disc slot.
 */
@Suppress("UsePropertyAccessSyntax")
internal fun MaterialRestorer.applyJukebox(
    jukebox: Jukebox,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    moves: Moves,
) {
    for ([itemKey, delta] in deltas) {
        val template = stackFor(itemKey, 1, forms[itemKey])
        if (template == null) {
            moves.problem("${itemKey.material} is not an item this server can build")
            continue
        }
        val current = jukebox.inventory.getItem(0) ?: jukebox.record
        val held = if (current.isEmpty || current.type.isAir) null else current
        if (delta > 0) {
            when {
                held != null -> for (over in stacksOf(delta, template)) moves.overflow += itemKey to over
                else -> {
                    jukebox.setRecord(template)
                    if (delta > 1) {
                        for (over in stacksOf(delta - 1, template)) moves.overflow += itemKey to over
                    }
                }
            }
        } else {
            when {
                held == null -> moves.short(itemKey, -delta)
                held matches itemKey -> {
                    jukebox.setRecord(ItemStack.empty())
                    if (-delta > 1) moves.short(itemKey, -delta - 1)
                }

                else -> moves.short(itemKey, -delta)
            }
        }
    }
}
