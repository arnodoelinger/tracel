package com.tracel.storage.chrono

import com.tracel.engine.model.world.WorldId
import com.tracel.engine.store.Chronicle
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.diagenesis.Hint
import java.util.concurrent.ConcurrentHashMap

/**
 * Passes the server's working set on to the chronicle.
 */
class ChronoLog(private val storage: TracelStorage, private val chrono: Chrono = Chrono.of(storage)) : Chronicle {
    private val worldIds = ConcurrentHashMap<WorldId, Int>()
    private val warmed = ConcurrentHashMap<Long, Unit>()

    override suspend fun quiet(world: WorldId, tileX: Int, tileZ: Int) {
        val id = worldIdOf(world) ?: return
        chrono.quiet(Tile.of(id, tileX, tileZ))
    }

    override suspend fun retire(world: WorldId) {
        val id = worldIdOf(world) ?: return
        chrono.hint(Hint.Retire(id))
    }

    override suspend fun warm(world: WorldId, tileX: Int, tileZ: Int) {
        val id = worldIdOf(world) ?: return
        val tile = Tile.of(id, tileX, tileZ)
        if (warmed.putIfAbsent(tile.packed, Unit) != null) return
        if (warmed.size > WARMED_CAP) warmed.clear()
        chrono.warm(tile)
    }

    private suspend fun worldIdOf(world: WorldId): Int? =
        worldIds[world] ?: storage.read { storage.interning.findWorldId(this, world) }?.also { worldIds[world] = it }

    companion {
        private const val WARMED_CAP = 16_384
    }
}
