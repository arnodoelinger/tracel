package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.paper.bukkit.bridge.block.*
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.entity.explosionActor
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.server.BlockClock
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.CargoStock
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.recordExplosion
import org.bukkit.ExplosionResult
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.ShulkerBox
import org.bukkit.block.data.type.Bed
import org.bukkit.entity.LivingEntity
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
        val causedBy = redstoneTriggers.explosionActor(event.entity)
            ?: (event.entity as? LivingEntity)?.let { HolderId.Entity(it.uniqueId) }
        if (causedBy != null) redstoneTriggers.recordExplosion(event.location, causedBy)
        capture(event.blockList(), causedBy, event.location)
    }

    @Observes
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (!event.explosionResult.destroys()) return
        val exploded = event.explodedBlockState
        val block = exploded.block
        val by = TouchCell.touched(block.spot())?.let(HolderId::Player)
            ?: redstoneTriggers.recentPressNear(block.toBlockPos())
        val self = explodedCells(exploded)
        if (self.isNotEmpty()) {
            shape.edits(
                action = ActionKind.BLOCK_BREAK,
                cause = CauseKind.EXPLOSION,
                causedBy = by,
                world = WorldId(exploded.world.uid),
                edits = self,
            )
        }
        if (by != null) redstoneTriggers.recordExplosion(exploded.location, by)
        capture(event.blockList(), causedBy = by, from = exploded.location)
    }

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

    private fun capture(blocks: List<Block>, causedBy: HolderId?, from: Location) {
        if (blocks.isEmpty()) return
        val epochMillis = System.currentTimeMillis()

        // The torch on a broken wall and the sand above it go with the blast
        (causedBy as? HolderId.Player)?.let { TouchCell.rememberAll(it.uuid, blocks.map(Block::toBlockPos), BlockClock.now(from.world)) }

        // The blast's own rays cross every block it broke: knowing where they started,
        // history keeps the crater small
        shape.burst(from, epochMillis)
        shape.emptyAround(epochMillis, blocks)

        // TNT in the crater primes, unless a plugin cancels the prime and it stays: read it a tick later
        val [tnt, broken] = blocks.partition { it.type == Material.TNT }
        shape.edits(
            action = ActionKind.BLOCK_BREAK,
            cause = CauseKind.EXPLOSION,
            causedBy = causedBy,
            world = WorldId(blocks.first().world.uid),
            edits = broken.map { BlockEdit(it.toBlockPos(), it.toShape(), AIR) },
            epochMillis = epochMillis,
        )
        if (tnt.isNotEmpty()) shape.reread(
            ActionKind.BLOCK_BREAK,
            CauseKind.EXPLOSION,
            causedBy,
            tnt
        ) { it.before != it.after }

        val crater = blocks.mapTo(HashSet(), Block::toBlockPos)
        for (block in blocks) {
            if (block.state is ShulkerBox) {
                val drop = runCatching { block.drops }.getOrNull()?.firstOrNull { it.type == block.type }
                if (drop != null) material.packedShulker(
                    deed = Deed(CauseKind.EXPLOSION, causedBy, block.toBlockPos()),
                    at = block.toBlockPos(),
                    product = drop.toItemKey(),
                    box = CargoStock(block),
                )
                continue
            }
            val chest = block.chest() ?: continue
            placed.unloaded(
                chest = chest,
                at = block.toBlockPos(),
                deed = Deed(CauseKind.EXPLOSION, causedBy, millis = epochMillis),
                crater = crater,
            )
        }

        material.releasing(
            deed = Deed(CauseKind.EXPLOSION, causedBy, millis = epochMillis),
            releases = blocks.map { it.toBlockPos().released },
        )

        val toWatch = LinkedHashSet<Block>(blocks.size * 3)
        val up = BlockFace.UP
        for (block in blocks) {
            toWatch += block
            toWatch += block.getRelative(up)
            for (face in BlockFace.entries) {
                if (!face.isCartesian) continue
                val n = block.getRelative(face)
                toWatch += n
                toWatch += n.getRelative(up)
            }
        }
        shape.reread(
            action = ActionKind.BLOCK_PLACE,
            cause = CauseKind.EXPLOSION,
            causedBy = causedBy,
            blocks = toWatch.toList(),
            delayTicks = 2L,
            gone = broken.toHashSet(),
        ) { it.after != AIR && BlockDataCache.of(it.after.data)?.material?.isFireBlock() != true }
    }
}

@Suppress("UnstableApiUsage")
private fun ExplosionResult.destroys(): Boolean =
    this == ExplosionResult.DESTROY || this == ExplosionResult.DESTROY_WITH_DECAY
