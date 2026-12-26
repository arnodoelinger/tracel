package com.tracel.platform.common.capture

import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.store.EntityKindSource
import java.time.Duration
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * What every mob in the world is, for the storage thread to ask the first time it writes one down.
 */
public class EntityKinds : EntityKindSource {
    private val living = ConcurrentHashMap<UUID, EntityTypeKey>()
    private val gone = Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(1)).maximumSize(GONE_KEPT)
        .build<UUID, EntityTypeKey>()

    override fun kindOf(uuid: UUID): EntityTypeKey? = living[uuid] ?: gone.getIfPresent(uuid)

    public fun appeared(entity: UUID, type: EntityTypeKey) {
        living[entity] = type
    }

    public fun left(entity: UUID) {
        living.remove(entity)?.let { gone.put(entity, it) }
    }

    companion {
        private const val GONE_KEPT = 50_000L
    }
}
