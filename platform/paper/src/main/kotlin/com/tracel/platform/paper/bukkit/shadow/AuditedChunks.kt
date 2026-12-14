package com.tracel.platform.paper.bukkit.shadow

import com.tracel.platform.common.collection.LongHashSet
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID

/**
 * Audited chunks.
 */
internal class AuditedChunks(private val folder: Path) {
    private val worlds = HashMap<UUID, LongHashSet>()

    @Synchronized
    operator fun contains(at: Pair<UUID, Long>): Boolean = at.second in of(at.first)

    /**
     * [chunks] of [world] are done; written through before this returns.
     */
    @Synchronized
    fun mark(world: UUID, chunks: Collection<Long>) {
        val set = of(world)
        val fresh = chunks.filter(set::add)
        if (fresh.isEmpty()) return
        Files.createDirectories(folder)
        DataOutputStream(
            Files.newOutputStream(fileOf(world), StandardOpenOption.CREATE, StandardOpenOption.APPEND).buffered(),
        ).use { out -> for (key in fresh) out.writeLong(key) }
    }

    private fun of(world: UUID): LongHashSet = worlds.getOrPut(world) {
        val set = LongHashSet(1024)
        val file = fileOf(world)
        if (Files.exists(file)) DataInputStream(Files.newInputStream(file).buffered()).use { input ->
            try {
                while (true) set += input.readLong()
            } catch (_: EOFException) {
                // A torn last write leaves a few bytes short of a key; the chunk is simply looked at again
            }
        }
        set
    }

    private fun fileOf(world: UUID): Path = folder.resolve("$world.chunks")
}
