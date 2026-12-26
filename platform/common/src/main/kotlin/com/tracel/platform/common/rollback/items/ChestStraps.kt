package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.rollback.world.LiveEntity

private val CHEST = ItemKey("CHEST")

internal val LEAD = ItemKey("LEAD")

/**
 * Applies [deltas] to an entity whose own chest is one of them: a donkey, a llama.
 * The chest goes on before [rest] is applied, or its slots are not there yet,
 * and comes off after it.
 */
internal fun Exchange.strap(
    entity: LiveEntity,
    deltas: Map<ItemKey, Long>,
    moves: Moves,
    rest: (Map<ItemKey, Long>) -> Unit,
) {
    val wanted = deltas[CHEST] ?: 0L
    val worn = entity.hasChest
    if (worn == null || wanted == 0L) return rest(deltas)
    val inside = entity.slots?.all()?.values.orEmpty().sumOf { if (it.key == CHEST) it.count.toLong() else 0L }
    val on = !worn && wanted > 0L
    val off = worn && wanted < 0L && inside < -wanted
    if (on) entity.hasChest = true
    val left = wanted + (if (off) 1L else 0L) - (if (on) 1L else 0L)
    rest(if (left == 0L) deltas - CHEST else deltas + (CHEST to left))
    if (!off) return
    val slots = entity.slots ?: return
    // Whatever still sits in it goes on the ground first, as the game drops it, instead of vanishing with it
    for ([slot, stack] in slots.all()) if (slot >= slots.size - entity.chestSize) {
        moves.overflow += stack
        slots[slot] = null
    }
    entity.hasChest = false
}

/**
 * Applies [deltas] to an entity whose lead is one of them. It comes and goes with the knot,
 * not through a slot.
 */
internal fun leash(entity: LiveEntity, deltas: Map<ItemKey, Long>, rest: (Map<ItemKey, Long>) -> Unit) {
    val wanted = deltas[LEAD] ?: 0L
    val tied = entity.tiedTo != null
    val byKnot = when {
        wanted > 0L && tied -> 1L
        wanted < 0L && !tied && entity.slots?.all()?.values.orEmpty().none { it.key == LEAD } -> -1L
        else -> return rest(deltas)
    }
    rest(if (wanted == byKnot) deltas - LEAD else deltas + (LEAD to wanted - byKnot))
}
