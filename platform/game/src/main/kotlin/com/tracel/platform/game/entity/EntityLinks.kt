package com.tracel.platform.game.entity

import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.player.Player
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Ties this to [holder], or unties it. `false` if the holder is not in the world yet.
 */
public fun Entity.tieTo(holder: UUID?): Boolean {
    if (this !is Leashable) return holder == null
    if (holder == null) {
        if (leashHolder !is Player) removeLeash()
        return true
    }
    val wanted = EntityAliases.resolve(level() as ServerLevel, holder)
    if (leashHolder?.uuid == wanted) return true
    setLeashedTo((level() as ServerLevel).getEntity(wanted) ?: return false, true)
    return true
}

/**
 * Puts this on [mount], or gets it off. `false` if the mount is not in the world yet.
 */
public fun Entity.seatOn(mount: UUID?): Boolean {
    if (vehicle?.uuid == mount) return true
    if (mount == null) {
        stopRiding()
        return true
    }
    val under = (level() as ServerLevel).getEntity(mount) ?: return false
    return startRiding(under, true, false)
}

/**
 * Unties this, and whoever is tied to it if it is a knot.
 */
public fun Entity.untie() {
    (this as? Leashable)?.removeLeash()
    if (this is LeashFenceKnotEntity) Leashable.leashableLeashedTo(this).forEach(Leashable::removeLeash)
}

/**
 * Leash knots by the names history has for them: a fence gets another one every time.
 */
internal object EntityAliases {
    private val byOldId = ConcurrentHashMap<UUID, UUID>()

    fun remember(recorded: UUID, actual: UUID) {
        if (recorded != actual) byOldId[recorded] = actual
    }

    fun resolve(level: ServerLevel, recorded: UUID): UUID {
        val actual = byOldId[recorded] ?: return recorded
        if (level.getEntity(actual) != null) return actual
        byOldId.remove(recorded, actual)
        return recorded
    }
}
