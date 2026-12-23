package com.tracel.storage.chrono

import com.tracel.annotations.Stored
import com.tracel.storage.chrono.capsule.*
import com.tracel.storage.chrono.lith.Bursts
import com.tracel.storage.chrono.lith.Voids
import java.lang.foreign.MemorySegment

/**
 * A kind of history a tile keeps, each in capsules of its own format.
 */
@Stored
enum class Lane(val id: Int, val magic: Int) {
    BLOCKS(0, 0xC7) {
        override fun open(bytes: MemorySegment): CapsuleView =
            if (LithCapsule.isOne(bytes)) LithCapsule(bytes) else Capsule(bytes)

        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            blocks.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)

        override fun encodeCold(
            rows: Rows, window: Long, bounds: CapsuleView?, tile: Tile?, bursts: Bursts, voids: Voids,
        ): ByteArray = LithCapsule.encode(
            rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE, tile, bursts, voids,
        )

        override fun isCold(view: CapsuleView): Boolean = view is LithCapsule

        override val coldFormat: Boolean get() = true
    },
    ENTITIES(1, 0xC8) {
        override fun open(bytes: MemorySegment): CapsuleView = EntityCapsule(bytes, ENTITIES)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            entities.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    },
    EVENTS(2, 0xC9) {
        override fun open(bytes: MemorySegment): CapsuleView = EntityCapsule(bytes, EVENTS)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            events.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    },
    ITEMS(3, 0xCA) {
        override fun open(bytes: MemorySegment): CapsuleView = ItemsCapsule(bytes)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            items.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    },
    CONTAINERS(4, 0xCB) {
        override fun open(bytes: MemorySegment): CapsuleView = EntityCapsule(bytes, CONTAINERS)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            containers.get()
                .encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    },
    VISITS(5, 0xCC) {
        override fun open(bytes: MemorySegment): CapsuleView = EntityCapsule(bytes, VISITS)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            visits.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    },
    MODES(6, 0xCD) {
        override fun open(bytes: MemorySegment): CapsuleView = EntityCapsule(bytes, MODES)
        override fun encode(rows: Rows, window: Long, bounds: CapsuleView?): ByteArray =
            modes.get().encode(rows, window, bounds?.lastSeq ?: Long.MIN_VALUE, bounds?.maxMillis ?: Long.MIN_VALUE)
    };

    /**
     * Reads a capsule of this lane in place.
     */
    abstract fun open(bytes: MemorySegment): CapsuleView

    /**
     * Encodes [rows], all of this lane and all of [window], as one capsule.
     */
    abstract fun encode(rows: Rows, window: Long, bounds: CapsuleView? = null): ByteArray

    /**
     * [encode] for history nobody writes to any more: as small as this lane knows how,
     * whatever reading it costs.
     *
     * [tile] and [bursts] say where changes spread from, for a lane that can use it.
     *
     * Lanes with no cold format write their usual one.
     */
    open fun encodeCold(
        rows: Rows,
        window: Long,
        bounds: CapsuleView? = null,
        tile: Tile? = null,
        bursts: Bursts = Bursts.NONE,
        voids: Voids = Voids.NONE,
    ): ByteArray = encode(rows, window, bounds)

    /**
     * Whether this lane has a cold format of its own.
     */
    open val coldFormat: Boolean get() = false

    /**
     * Whether [view] is already in this lane's cold format.
     */
    open fun isCold(view: CapsuleView): Boolean = true

    /**
     * [encode] or [encodeCold], whichever [like] was written in.
     */
    fun encodeLike(like: CapsuleView, rows: Rows, window: Long, bounds: CapsuleView? = null): ByteArray =
        if (isCold(like)) encodeCold(rows, window, bounds, voids = (like as? LithCapsule)?.voids ?: Voids.NONE)
        else encode(rows, window, bounds)

    companion {
        private val blocks = ThreadLocal.withInitial { CapsuleEncoder() }
        private val entities = ThreadLocal.withInitial { EntityCapsuleEncoder(ENTITIES.magic) }
        private val events = ThreadLocal.withInitial { EntityCapsuleEncoder(EVENTS.magic) }
        private val items = ThreadLocal.withInitial { ItemsCapsuleEncoder() }
        private val containers = ThreadLocal.withInitial { EntityCapsuleEncoder(CONTAINERS.magic) }
        private val visits = ThreadLocal.withInitial { EntityCapsuleEncoder(VISITS.magic) }
        private val modes = ThreadLocal.withInitial { EntityCapsuleEncoder(MODES.magic) }

        private val BY_ID = entries.toTypedArray()

        val WORLD: List<Lane> = listOf(BLOCKS, ENTITIES)

        fun ofMagic(magic: Int): Lane? = BY_ID.firstOrNull { it.magic == magic }

        fun of(id: Int): Lane = BY_ID.getOrNull(id) ?: error("No lane $id.")
    }
}
