package com.tracel.platform.paper.cartridges.entity

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.paper.bukkit.item.toItemKey
import org.bukkit.Material
import org.bukkit.entity.*
import org.bukkit.inventory.ItemStack

/**
 * What the world log does with this hull.
 *
 * @see [Entity]
 */
enum class WorldHull {
    /**
     * Players and ground items.
     */
    SKIP,

    /**
     * Placed scenery. Logged whoever put it there.
     */
    SCENERY,

    /**
     * Mobs. Logged only when a person made them.
     */
    CREATURE,
}

/**
 * How the world log treats this hull. Players and ground items are never a shape.
 */
fun Entity.worldHull(): WorldHull = when {
    this is Player || this is Item -> WorldHull.SKIP
    Scenery matches this -> WorldHull.SCENERY
    this is LivingEntity -> WorldHull.CREATURE
    else -> WorldHull.SKIP
}

/**
 * Placed scenery: boats, hangings, TNT, displays. Wildlife is not.
 */
fun Entity.isScenery(): Boolean = worldHull() == WorldHull.SCENERY

/**
 * Whether a spawn or removal of this hull can be a world-log row.
 *
 * `false` for players and dropped items — those are ledger material, not scenery.
 */
fun Entity.logsWorldShape(): Boolean = worldHull() != WorldHull.SKIP

/**
 * True if a player can pick this arrow up.
 */
fun AbstractArrow.isReclaimable(): Boolean = pickupStatus == AbstractArrow.PickupStatus.ALLOWED

/**
 * The item this hull is if the registry has one.
 */
fun Entity.hullItemKey(): ItemKey? {
    val material = Material.matchMaterial(type.key.toString()) ?: return null
    if (!material.isItem) return null
    val stack = ItemStack(material)
    // The game gives its name to what a boat, a cart or a stand leaves
    val name = if (this is Vehicle || this is ArmorStand) customName() else null
    if (name != null) stack.editMeta { it.customName(name) }
    return stack.toItemKey()
}

/**
 * The item this projectile really is.
 *
 * Keyed by the entity type, all of them came back plain and the decorated one read as burned.
 */
fun Entity.projectileItemKey(): ItemKey? {
    val stack = runCatching {
        when (this) {
            is AbstractArrow -> itemStack
            is ThrowableProjectile -> item
            is Firework -> item
            else -> null
        }
    }.getOrNull()
    if (stack != null && !stack.type.isAir) return stack.toItemKey()
    return hullItemKey()
}

/**
 * Whether this projectile is an item the ledger should book.
 *
 * A shot arrow a player can pick up, yes. A snow golem's snowball has no item and is not.
 */
fun Entity.shouldLogProjectile(): Boolean = when (this) {
    is AbstractArrow -> isReclaimable()
    is Projectile -> hullItemKey() != null
    else -> false
}
