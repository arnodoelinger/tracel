package com.tracel.platform.common.rollback.structure.rescue

import com.tracel.engine.common.io.failed
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.structure.groupByTile
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveWorld
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

private val FOLLOW_UPS = listOf(400.milliseconds, 1_200.milliseconds)
private const val WATCH_MARGIN = 3
private const val SEARCH_UP = 10
private const val FALLING = 2
private const val UNDERFOOT_REACH = 8

/**
 * Gets players out of the way of what a restore just wrote.
 *
 * Buried in a block, standing in lava or fire, or left over a drop the rollback dug:
 * moved to the nearest cell with air at the feet and head and honest ground below.
 *
 * Everyone else stays put.
 */
internal class Rescue(private val restorer: StructureRestorer) {
    fun after(applied: List<StructureStep>) {
        if (applied.none { it is StructureStep.SetBlock }) return
        val online = restorer.server.players
        if (online.isEmpty()) return
        val _ = restorer.scope.launch {
            val loose = applied.loose().filterIsInstance<StructureStep.SetBlock>()
            val tiles = applied.packed() + groupByTile(loose) { it.at }.map(PackedBlocks::of)
            sweep(online, tiles)
            for (wait in FOLLOW_UPS) {
                delay(wait)
                sweep(online, tiles)
            }
        }
    }

    /**
     * Nothing says what was written while they were away, so only the plain dangers are checked: buried,
     * or standing in something that hurts. A hole under them is left to vanilla.
     */
    suspend fun joined(uuid: UUID) = onTheirs(uuid) { player ->
        if (Danger(restorer, player.world).threatens(player.box, flying = true, underfoot = false)) move(player)
    }

    private suspend fun sweep(online: List<UUID>, tiles: List<PackedBlocks>) = coroutineScope {
        online.map { async { onTheirs(it) { player -> check(player, tiles) } } }.awaitAll()
    }

    private suspend fun onTheirs(uuid: UUID, work: suspend (LivePlayer) -> Unit) {
        try {
            withContext(restorer.schedulers.entity(uuid)) {
                restorer.server.player(uuid)?.takeUnless { it.isAway }?.let { work(it) }
            }
        } catch (failure: Throwable) {
            if (failure is CancellationException) throw failure
            restorer.logger.failed("Could not check a player's safety after a restore", failure)
        }
    }

    private suspend fun check(player: LivePlayer, tiles: List<PackedBlocks>) {
        (val x, val y, val z) = player.at
        val fell = player.fallDistance.toInt().takeIf { it >= FALLING } ?: 0
        fun written(near: Int, above: Int): Boolean = tiles.any { tile ->
            tile.world == player.world.id && tile.holdsAny(
                xs = x - near..x + near,
                ys = y - UNDERFOOT_REACH..y + above,
                zs = z - near..z + near,
            )
        }
        if (!written(WATCH_MARGIN, WATCH_MARGIN + 2 + fell)) return
        val underfoot = written(1, 1 + fell)
        // Folia moves the player across regions on its own; this check is stale by then, which is fine
        if (Danger(restorer, player.world).threatens(player.box, player.isFlying, underfoot)) move(player, SEARCH_UP + fell)
    }

    private suspend fun move(player: LivePlayer, up: Int = SEARCH_UP) {
        val spot = SafeSpots(restorer, player.world, player.at).find(up) ?: return
        player.move(spot.x + 0.5, spot.y.toDouble(), spot.z + 0.5)
    }
}

/**
 * Runs [work] on the thread that owns the chunk, which may be this one.
 */
internal suspend fun <T> StructureRestorer.inChunk(world: LiveWorld, cx: Int, cz: Int, work: () -> T): T =
    if (world.owns(cx, cz)) work()
    else withContext(schedulers.region(HolderId.Block(world.id, cx shl TILE_SHIFT, 0, cz shl TILE_SHIFT))) { work() }
