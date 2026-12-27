package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.blaster
import com.tracel.platform.game.host
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.block.*
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.items.stock
import com.tracel.platform.paper.server.items.toItemKey
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.phys.Vec3
import org.bukkit.ExplosionResult
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.ShulkerBox
import org.bukkit.block.data.type.Bed
import org.bukkit.entity.Entity
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.entity.EntityExplodeEvent

/**
 * Explosion listener.
 *
 * One transaction per blast: shapes, contents, and placement releases share attribution.
 */
@Suppress("UnstableApiUsage")
class ExplosionListener(
    capture: EventCapture, private val placed: PlacedCapture,
    private val redstoneTriggers: RedstoneTrigger,
) : TracelListener(capture) {
    @Observes
    fun onEntityExplode(event: EntityExplodeEvent) {
        if (!event.explosionResult.destroys()) return
        capture(event.blockList(), event.location, blaster(event.location, event.entity))
    }

    @Observes
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (!event.explosionResult.destroys()) return
        val exploded = event.explodedBlockState
        val by = blaster(exploded.location, source = null)
        shape.edits(Reason(ActionKind.BLOCK_BREAK, CauseKind.EXPLOSION, by), exploded.world, explodedCells(exploded))
        capture(event.blockList(), exploded.location, by)
    }

    private fun blaster(from: Location, source: Entity?): HolderId? = redstoneTriggers.blaster(
        level = from.world.handle,
        from = Vec3(from.x, from.y, from.z),
        source = source?.handle,
    )

    private fun explodedCells(state: BlockState): List<BlockEdit> {
        if (state.type.isAir) return emptyList()
        val out = arrayListOf(BlockEdit(state.block.toBlockPos(), state.toShape(), AIR))
        val bed = state.blockData as? Bed ?: return out
        val other = bed.clone() as Bed
        other.part = if (bed.part == Bed.Part.HEAD) Bed.Part.FOOT else Bed.Part.HEAD
        val towards = if (bed.part == Bed.Part.HEAD) bed.facing.oppositeFace else bed.facing
        val partner = state.block.getRelative(towards)
        out += BlockEdit(partner.toBlockPos(), BlockShape(BlockDataKey(other.asString)), AIR)
        return out
    }

    private fun capture(blocks: List<Block>, from: Location, by: HolderId?) {
        if (blocks.isEmpty()) return
        val world = from.world
        val millis = System.currentTimeMillis()
        val blast = Reason(ActionKind.BLOCK_BREAK, CauseKind.EXPLOSION, by, millis)
        // The torch on a broken wall and the sand above it go with the blast
        if (by is HolderId.Player) TouchCell.rememberAll(by.uuid, blocks.map(Block::toBlockPos), host.tickOf(world.handle))
        // The blast's own rays cross every block it broke: knowing where they started,
        // history keeps the crater small
        shape.burst(from, millis)
        shape.emptyAround(millis, blocks)
        // Before the shapes are read: a chest that spilled its loot has none left to roll
        unload(blocks, by, millis)
        // TNT in the crater primes, unless a plugin cancels the prime and it stays: read it a tick later
        val [tnt, broken] = blocks.partition { it.type == Material.TNT }
        shape.edits(blast, world, broken.map { BlockEdit(it.toBlockPos(), it.toShape(), AIR) })
        shape.reread(blast, tnt)
        rereadAround(blocks, broken.toHashSet(), blast.copy(action = ActionKind.BLOCK_PLACE, millis = null))
    }

    private fun unload(blocks: List<Block>, by: HolderId?, millis: Long) {
        val crater = blocks.mapTo(HashSet(), Block::toBlockPos)
        for (block in blocks) {
            if (block.state is ShulkerBox) {
                val drop = runCatching { block.drops }.getOrNull()?.firstOrNull { it.type == block.type }
                if (drop != null) material.packedShulker(
                    deed = Deed(CauseKind.EXPLOSION, by, block.toBlockPos()),
                    at = block.toBlockPos(),
                    product = drop.toItemKey(),
                    box = block.stock(),
                )
                continue
            }
            val chest = block.chest() ?: continue
            placed.unloaded(
                chest = chest,
                at = block.toBlockPos(),
                deed = Deed(CauseKind.EXPLOSION, by, millis = millis),
                crater = crater,
            )
        }

        material.releasing(
            deed = Deed(CauseKind.EXPLOSION, by, millis = millis),
            releases = blocks.map { it.toBlockPos().released },
        )
    }

    private fun rereadAround(blocks: List<Block>, gone: Set<Block>, reason: Reason) {
        val toWatch = LinkedHashSet<Block>(blocks.size * 3)
        for (block in blocks) for (near in listOf(block) + block.around) {
            toWatch += near
            toWatch += near.getRelative(BlockFace.UP)
        }
        shape.reread(
            reason = reason,
            blocks = toWatch.toList(),
            delayTicks = 2L,
            gone = gone,
        ) { it.after != AIR && BlockStates.of(it.after.data.value)?.block !is BaseFireBlock }
    }
}

@Suppress("UnstableApiUsage")
private fun ExplosionResult.destroys(): Boolean =
    this == ExplosionResult.DESTROY || this == ExplosionResult.DESTROY_WITH_DECAY
