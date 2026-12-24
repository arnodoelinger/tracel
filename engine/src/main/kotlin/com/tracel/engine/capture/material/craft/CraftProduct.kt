package com.tracel.engine.capture.material.craft

import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Product

/**
 * What was made, in the pockets and on the ground together.
 *
 * `null` if nothing looks like it.
 */
internal fun PlayerCraft.productAmong(changes: List<HolderDelta>): Product? {
    val inPockets = gainedProduct(changes)
    val item = inPockets?.itemKey ?: thrown.firstOrNull(::looksMade)?.itemKey ?: return null
    val onGround = thrown.filter { looksMade(it) && it.itemKey == item }.sumOf { it.delta }
    return Product(player, item, Quantity((inPockets?.delta ?: 0L) + onGround))
}

/**
 * The only gain is the product. Among several, the recipe tells which one.
 */
private fun PlayerCraft.gainedProduct(changes: List<HolderDelta>): HolderDelta? {
    val gains = changes.filter { it.delta > 0 }
    return gains.singleOrNull() ?: gains.singleOrNull(::looksMade)
}

/**
 * Whether it is made of what the recipe makes.
 */
internal fun PlayerCraft.looksMade(change: HolderDelta): Boolean = change.itemKey.material == recipeMakes
