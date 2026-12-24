package com.tracel.platform.paper.bukkit.rollback.structure.fluid

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packCell
import com.tracel.platform.common.collection.LongHashSet
import com.tracel.platform.common.geometry.chunkKey
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits.Trait
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.services.monitoring.Throttle
import org.bukkit.World
import org.bukkit.block.Block

/**
 * Who owns which chunks, remembered until [clear] so a pass asks the server once per chunk.
 *
 * [clear] after every hop: the region may have changed hands while the tick was given back.
 */
internal class ChunkOwnershipCache(private val world: World) : ChunkOwnership {
    private val owned = HashMap<Long, Boolean>()
    private var lastKey = Long.MIN_VALUE
    private var lastOwned = false

    override fun owns(x: Int, z: Int): Boolean {
        val key = chunkKey(x, z)
        if (key == lastKey) return lastOwned
        lastOwned = owned.getOrPut(key) { world.isChunkLoaded(x shr 4, z shr 4) && ownsChunkAt(world, x, z) }
        lastKey = key
        return lastOwned
    }

    fun clear() {
        owned.clear()
        lastKey = Long.MIN_VALUE
    }
}

/**
 * One tick for the fluids among [steps] and against them outside [footprint].
 */
internal suspend fun wakeFluids(
    world: World,
    steps: List<StructureStep.SetBlock>,
    footprint: CellSet,
    asItStood: LookupRegion?,
    owns: ChunkOwnership,
    throttle: Throttle,
    afterHop: () -> Unit,
) {
    var woken: LongHashSet? = null
    val stood = asItStood?.takeIf { it.world == WorldId(world.uid) }
    steps.eachBlock { _, x, y, z, target, _ ->
        throttle.yieldIfSpent(afterHop)
        if (!owns.owns(x, z)) return@eachBlock
        val traits = ShapeTraits.of(target)
        if (Trait.FEEDS_BUBBLES in traits) world.getBlockAt(x, y, z).tickSafely()
        if (Trait.TOUCHES_FLUID in traits && (stood == null || Trait.FLOWING in traits)) {
            val seen = woken ?: LongHashSet().also { woken = it }
            wake(world, x, y, z, seen)
        }
        var faceIndex = 0
        while (faceIndex < ADJACENT.size) {
            val face = ADJACENT[faceIndex]
            faceIndex++
            val nx = x + face.modX
            val ny = y + face.modY
            val nz = z + face.modZ
            if (packCell(nx, ny, nz) in footprint || !owns.owns(nx, nz)) continue
            if (stood != null && stood.containsBlock(nx, ny, nz)) continue
            val seen = woken ?: LongHashSet().also { woken = it }
            wake(world, nx, ny, nz, seen)
        }
    }
}

/**
 * [Block.fluidTick] for the fluid in this block; a block that refuses is left as it is.
 */
internal fun Block.fluidTickSafely() {
    try {
        fluidTick()
    } catch (_: Throwable) {
    }
}

private fun wake(world: World, x: Int, y: Int, z: Int, woken: LongHashSet) {
    if (!woken.add(packCell(x, y, z))) return
    val block = world.getBlockAt(x, y, z)
    if (block.holdsFreeFluid()) block.fluidTickSafely()
}

private fun Block.tickSafely() {
    try {
        tick()
    } catch (_: Throwable) {
    }
}
