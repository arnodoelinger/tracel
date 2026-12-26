package com.tracel.platform.common.capture.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.store.LiveEntities
import com.tracel.platform.common.util.concurrent.DiskMirror
import java.util.*

/**
 * Booked projectiles still in the world.
 */
public object LiveProjectile {
    private val uuids = DiskMirror<UUID, Unit>()

    /**
     * Starts from what [store] holds. Before any listener runs.
     */
    public fun open(store: LiveEntities) {
        uuids.open(store.loadAll().associateWith { }) { changes ->
            store.putAll(changes.mapValues { [_, live] -> live != null })
        }
    }

    /**
     * @return the projectile's holder, if it is still in the world.
     */
    public fun add(uuid: UUID): Unit = uuids.put(uuid, Unit)

    /**
     * Remove a projectile that is no longer in the world.
     */
    public fun remove(uuid: UUID): Boolean = uuids.remove(uuid) != null

    /**
     * @return whether the projectile is still in the world.
     */
    public operator fun contains(uuid: UUID): Boolean = uuid in uuids

    /**
     * @return the holders of all projectiles still in the world.
     */
    public fun holders(): Set<HolderId> = uuids.keys().mapTo(HashSet()) { HolderId.PlacedEntity(it) }

    public suspend fun flush(): Unit = uuids.flush()

    /**
     * Forget all projectiles.
     */
    public fun forgetAll(): Unit = uuids.forgetAll()
}
