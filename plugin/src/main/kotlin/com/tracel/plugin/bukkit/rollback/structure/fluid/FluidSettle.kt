package com.tracel.plugin.bukkit.rollback.structure.fluid

import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packCell
import com.tracel.plugin.bukkit.block.BlockDataCache
import com.tracel.plugin.bukkit.block.holdsFreeFluid
import com.tracel.plugin.bukkit.block.isFluidShape
import com.tracel.plugin.bukkit.block.makesBubbles
import com.tracel.plugin.bukkit.block.poursLikeFluid
import com.tracel.plugin.bukkit.world.ownsChunkAt
import com.tracel.plugin.services.monitoring.Throttle
import com.tracel.plugin.util.collection.LongHashSet
import com.tracel.plugin.util.geometry.chunkKey
import org.bukkit.World
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.Waterlogged

private const val FEEDS = 1
private const val TOUCHES = 2
private const val FLOWING = 4

private val flagCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

/**
 * Primitive chunk ownership cache.
 */
internal class ChunkOwnershipCache(
    private val world: World,
) : ChunkOwnership {
    private var keys = LongArray(16)
    private var values = ByteArray(16)
    private var generations = IntArray(16)
    private var generation = 1
    private var mask = 15
    private var size = 0

    override fun owns(x: Int, z: Int): Boolean {
        val key = chunkKey(x, z)
        var slot = slotOf(key)
        while (generations[slot] == generation) {
            if (keys[slot] == key) return values[slot].toInt() != 0
            slot = (slot + 1) and mask
        }

        val result = world.isChunkLoaded(x shr 4, z shr 4) && ownsChunkAt(world, x, z)
        if ((size + 1) * 10 >= keys.size * 7) {
            grow()
            slot = slotOf(key)
            while (generations[slot] == generation) {
                slot = (slot + 1) and mask
            }
        }

        keys[slot] = key
        values[slot] = if (result) 1 else 0
        generations[slot] = generation
        size++

        return result
    }

    /**
     * Clears the cache, so that the next [owns] call will re-check the world.
     */
    fun clear() {
        if (generation == Int.MAX_VALUE) {
            generations.fill(0)
            generation = 1
        } else {
            generation++
        }
        size = 0
    }

    private fun slotOf(value: Long): Int {
        var hash = value
        hash = (hash xor (hash ushr 33)) * -49064778989728563L
        hash = (hash xor (hash ushr 33)) * -4265267296055464877L
        hash = hash xor (hash ushr 33)
        return hash.toInt() and mask
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        val oldGenerations = generations

        val capacity = oldKeys.size shl 1
        keys = LongArray(capacity)
        values = ByteArray(capacity)
        generations = IntArray(capacity)
        mask = capacity - 1
        size = 0

        for (i in oldKeys.indices) {
            if (oldGenerations[i] != generation) continue

            val key = oldKeys[i]
            var slot = slotOf(key)
            while (generations[slot] == generation) {
                slot = (slot + 1) and mask
            }

            keys[slot] = key
            values[slot] = oldValues[i]
            generations[slot] = generation
            size++
        }
    }
}

/**
 * One tick for the fluids among [steps] and against them outside [footprint].
 */
internal suspend fun wakeFluids(
    world: World,
    steps: List<StructureStep.SetBlock>,
    footprint: LongHashSet,
    asItStood: LookupRegion?,
    owns: ChunkOwnership,
    throttle: Throttle,
    afterHop: () -> Unit,
) {
    var woken: LongHashSet? = null
    val stood = asItStood?.takeIf { it.world == WorldId(world.uid) }
    var index = 0
    while (index < steps.size) {
        throttle.yieldIfSpent(afterHop)
        val (at, target) = steps[index]
        index++
        val x = at.x
        val y = at.y
        val z = at.z
        if (!owns.owns(x, z)) continue
        val flags = flagsOf(target)
        if (flags and FEEDS != 0) {
            try {
                world.getBlockAt(x, y, z).tick()
            } catch (_: Throwable) {
            }
        }
        if (flags and TOUCHES != 0 && (stood == null || flags and FLOWING != 0)) {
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

private fun wake(world: World, x: Int, y: Int, z: Int, woken: LongHashSet) {
    if (!woken.add(packCell(x, y, z))) return
    val block = world.getBlockAt(x, y, z)
    if (!block.holdsFreeFluid()) return
    try {
        block.fluidTick()
    } catch (_: Throwable) { }
}

private fun flagsOf(shape: BlockShape): Int = flagCache.getOrPut(shape.data.value) {
    (if (shape.feedsBubbles()) FEEDS else 0) or
            (if (shape.touchesFluid()) TOUCHES else 0) or
            (if (shape.flowing()) FLOWING else 0)
}

private fun BlockShape.flowing(): Boolean {
    val data = BlockDataCache.of(data) as? Levelled ?: return false
    return data.material.poursLikeFluid() && data.level != 0
}

private fun BlockShape.touchesFluid(): Boolean {
    if (isFluidShape(this)) return true
    val data = BlockDataCache.of(data) ?: return true
    return data is Waterlogged
}

private fun BlockShape.feedsBubbles(): Boolean {
    val material = BlockDataCache.of(data)?.material ?: return false
    return material.makesBubbles()
}
