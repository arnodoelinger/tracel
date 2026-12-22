package com.tracel.platform.paper.bukkit.rollback.structure.apply

import com.tracel.annotations.Unstable
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.eachBlock
import com.tracel.platform.common.failure.failed
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.FALLING
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.FOLLOW_UPS_MILLIS
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.SEARCH_UP
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.UNDERFOOT_REACH
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.WATCH_MARGIN
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.endangered
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.safeSpotNear
import com.tracel.platform.paper.bukkit.rollback.structure.rescue.surfaceSpotNear
import com.tracel.platform.paper.rollback.StructureRestorer
import kotlinx.coroutines.*
import kotlinx.coroutines.future.await
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerTeleportEvent
import java.util.*
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

/**
 * Get players out of the way of what [applied] just wrote.
 *
 * Buried in a block, standing in lava or fire, or left over a drop the rollback dug: moved to the
 * nearest cell with air at the feet and head and honest ground below. Everyone else stays put.
 */
@Unstable
internal fun StructureRestorer.rescuePlayers(applied: List<StructureStep>) {
    if (applied.none { it is StructureStep.SetBlock }) return
    val online = Bukkit.getOnlinePlayers().map { it.uniqueId }
    if (online.isEmpty()) return

    services.scope.launch {
        sweep(online, applied)
        for (wait in FOLLOW_UPS_MILLIS) {
            delay(wait.milliseconds)
            sweep(online, applied)
        }
    }
}

/**
 * A player who logged out inside what a rollback has since written.
 *
 * Nothing says what was written while they were away, so only the plain dangers are checked: buried,
 * or standing in something that hurts. A hole under them is left to vanilla.
 */
internal suspend fun StructureRestorer.rescueJoined(player: Player) {
    try {
        withContext(services.schedulers.entity(player.uniqueId)) {
            if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return@withContext
            val here = player.location
            if (!endangered(here.world, player.boundingBox, flying = true, underfoot = false)) return@withContext
            move(player, here)
        }
    } catch (failure: Throwable) {
        if (failure is CancellationException) throw failure
        logger.failed("Could not check a joining player's safety", failure)
    }
}

private suspend fun StructureRestorer.sweep(online: List<UUID>, applied: List<StructureStep>) {
    coroutineScope {
        online.map { uuid ->
            async {
                try {
                    withContext(services.schedulers.entity(uuid)) {
                        val player = Bukkit.getPlayer(uuid) ?: return@withContext
                        rescue(player, applied)
                    }
                } catch (failure: Throwable) {
                    if (failure is CancellationException) throw failure
                    logger.failed("Could not check a player's safety after a restore", failure)
                }
            }
        }.awaitAll()
    }
}

private suspend fun StructureRestorer.move(player: Player, here: Location, up: Int = SEARCH_UP) {
    val spot = safeSpotNear(here.world, here, up) ?: surfaceSpotNear(here.world, here)
    ?: return
    if (player.teleportAsync(spot, PlayerTeleportEvent.TeleportCause.PLUGIN).await()) {
        player.fallDistance = 0f
        player.fireTicks = 0
    }
}

private suspend fun StructureRestorer.rescue(player: Player, applied: List<StructureStep>) {
    if (player.isDead || player.gameMode == GameMode.SPECTATOR) return
    val here = player.location
    val world = here.world
    val px = here.blockX
    val py = here.blockY
    val pz = here.blockZ
    val fell = if (player.fallDistance > FALLING) player.fallDistance.toInt() else 0
    val uid = world.uid

    fun written(near: Int, above: Int): Boolean {
        applied.eachBlock { id, x, y, z, _, _ ->
            if (id.uuid == uid && x in px - near..px + near && z in pz - near..pz + near &&
                y in py - UNDERFOOT_REACH..py + above
            ) return true
        }
        return false
    }

    if (!written(WATCH_MARGIN, WATCH_MARGIN + 2 + fell)) return

    val flying = player.isFlying || player.isGliding
    val underfoot = written(1, 1 + fell)
    if (!endangered(world, player.boundingBox, flying, underfoot)) return

    // Folia moves the player across regions on its own; the check above is stale by then, which is fine
    move(player, here, SEARCH_UP + fell)
}
