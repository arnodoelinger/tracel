package com.tracel.platform.paper.bukkit.rollback.structure.apply

import com.tracel.annotations.Unstable
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.packed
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

    scope.launch {
        val loose = applied.loose().filterIsInstance<StructureStep.SetBlock>()
        val tiles = applied.packed() + groupByTile(loose) { it.at }.map(PackedBlocks::of)
        sweep(online, tiles)
        for (wait in FOLLOW_UPS_MILLIS) {
            delay(wait.milliseconds)
            sweep(online, tiles)
        }
    }
}

/**
 * A player who logged out inside what a rollback has since written.
 *
 * Nothing says what was written while they were away, so only the plain dangers are checked: buried,
 * or standing in something that hurts. A hole under them is left to vanilla.
 */
internal suspend fun StructureRestorer.checkJoined(uuid: UUID) {
    try {
        withContext(schedulers.entity(uuid)) {
            val player = Bukkit.getPlayer(uuid) ?: return@withContext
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

private suspend fun StructureRestorer.sweep(online: List<UUID>, tiles: List<PackedBlocks>) {
    coroutineScope {
        online.map { uuid ->
            async {
                try {
                    withContext(schedulers.entity(uuid)) {
                        val player = Bukkit.getPlayer(uuid) ?: return@withContext
                        rescue(player, tiles)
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

private suspend fun StructureRestorer.rescue(player: Player, tiles: List<PackedBlocks>) {
    if (player.isDead || player.gameMode == GameMode.SPECTATOR) return
    val here = player.location
    val world = here.world
    val px = here.blockX
    val py = here.blockY
    val pz = here.blockZ
    val fell = if (player.fallDistance > FALLING) player.fallDistance.toInt() else 0
    val uid = world.uid

    fun written(near: Int, above: Int): Boolean = tiles.any { tile ->
        tile.world.uuid == uid && tile.holdsAny(
            xs = px - near..px + near,
            ys = py - UNDERFOOT_REACH..py + above,
            zs = pz - near..pz + near,
        )
    }

    if (!written(WATCH_MARGIN, WATCH_MARGIN + 2 + fell)) return

    val flying = player.isFlying || player.isGliding
    val underfoot = written(1, 1 + fell)
    if (!endangered(world, player.boundingBox, flying, underfoot)) return

    // Folia moves the player across regions on its own; the check above is stale by then, which is fine
    move(player, here, SEARCH_UP + fell)
}
