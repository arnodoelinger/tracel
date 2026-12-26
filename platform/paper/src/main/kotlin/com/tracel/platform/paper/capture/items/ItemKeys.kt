package com.tracel.platform.paper.capture.items

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.game.item.totals
import com.tracel.platform.paper.server.handle
import org.bukkit.inventory.ItemStack

/**
 * Key this stack under in the ledger.
 */
fun ItemStack.toItemKey(): ItemKey = handle.toItemKey()

/**
 * How many of each item these are, with everything inside of them.
 */
fun Iterable<ItemStack?>.toItemTotals(): Map<ItemKey, Long> = mapNotNull { it?.handle }.totals()
