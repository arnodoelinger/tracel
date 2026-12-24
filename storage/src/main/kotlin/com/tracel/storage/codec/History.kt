package com.tracel.storage.codec

import com.tracel.engine.model.log.LogKind
import com.tracel.storage.chrono.Lane
import com.tracel.storage.lsm.LsmOptions
import com.tracel.storage.lsm.table.SegmentClassifier
import java.lang.foreign.MemorySegment

/**
 * Which kind of history a row is, so the engine files it in a window of its own and
 * a purge can throw the window away.
 */
object History {
    private const val LANE_IN_CAPSULE_KEY = 3
    private const val LANE_IN_TIME_KEY = 4
    private const val LANE_IN_TRACK_KEY = 5

    const val BLOCKS = 1
    const val ITEMS = 2
    const val CONTAINERS = 3
    const val EVENTS = 4

    val classifier = object : SegmentClassifier {
        override fun categoryOf(keyTag: Int, valueFirst: Int): Int = History.categoryOf(keyTag, valueFirst)

        override fun categoryOfDeleted(key: ByteArray): Int = deletedCategoryOf(key)
    }

    /**
     * The kind of history a row with this [tag] and this first byte of value is, or [SegmentClassifier.STATE].
     */
    fun categoryOf(tag: Int, valueFirst: Int): Int = when (tag.toByte()) {
        Tag.WCHG.byte, Tag.WCHG_AT.byte, Tag.WCHG_AT_SECTION.byte, Tag.WCHG_ENTITY.byte -> BLOCKS
        Tag.CHRONO_CAPSULE.byte, Tag.CHRONO_FRAGMENT.byte -> Lane.ofMagic(valueFirst)
            .let { if (it == null) BLOCKS else categoryOf(it) }

        Tag.CHRONO_TRACK.byte, Tag.CHRONO_TIME.byte -> if (valueFirst in Lane.entries.indices) categoryOf(
            Lane.of(
                valueFirst
            )
        ) else BLOCKS

        Tag.CHRONO_BURST.byte, Tag.CHRONO_VOID.byte -> BLOCKS
        Tag.TXN.byte, Tag.TXN_BY_ID.byte, Tag.ITEM.byte, Tag.TXN_LOT.byte -> ITEMS
        Tag.CONTAINER_SLOT.byte, Tag.ACTOR_VISIT.byte -> CONTAINERS
        Tag.EVENT.byte, Tag.EVENT_ACTOR.byte, Tag.EVENT_TIME.byte, Tag.EVENT_ENTITY.byte -> EVENTS
        Tag.ACTOR.byte, Tag.TIME.byte, Tag.SPATIAL.byte -> when (valueFirst) {
            LogKind.WORLD.ordinal -> BLOCKS
            LogKind.TRANSACTION.ordinal -> ITEMS
            else -> SegmentClassifier.STATE
        }

        else -> SegmentClassifier.STATE
    }

    /**
     * The kind of history a lane's capsules are. Modes are state.
     */
    fun categoryOf(lane: Lane): Int = when (lane) {
        Lane.BLOCKS, Lane.ENTITIES -> BLOCKS
        Lane.EVENTS -> EVENTS
        Lane.ITEMS -> ITEMS
        Lane.CONTAINERS, Lane.VISITS -> CONTAINERS
        Lane.MODES -> SegmentClassifier.STATE
    }

    /**
     * The sequence number the record behind this row has, or `-1` for a row that is not tied to one.
     */
    fun seqOf(key: ByteArray, value: MemorySegment?): Long = when (key[0]) {
        Tag.WCHG.byte, Tag.TXN.byte, Tag.TXN_LOT.byte, Tag.EVENT.byte -> KeyReader.u64(key, 1)
        Tag.TXN_BY_ID.byte -> value?.let(Scalar::asLong) ?: -1L
        Tag.WCHG_AT.byte, Tag.WCHG_AT_SECTION.byte, Tag.WCHG_ENTITY.byte,
        Tag.ACTOR.byte, Tag.ITEM.byte, Tag.TIME.byte, Tag.SPATIAL.byte, Tag.EVENT_ACTOR.byte, Tag.EVENT_TIME.byte,
        Tag.EVENT_ENTITY.byte,
            -> Keys.invert(KeyReader.u64(key, key.size - 8))

        else -> -1L
    }

    /**
     * Whether rows with this [tag] are ever read by exact key. The ones named here are indexes, only ever walked by
     * prefix, and they are half the rows of a store: a filter over them is bytes nobody reads.
     */
    fun pointRead(tag: Int): Boolean = when (tag.toByte()) {
        Tag.ACTOR.byte, Tag.ITEM.byte, Tag.TIME.byte, Tag.SPATIAL.byte, Tag.TXN_LOT.byte,
        Tag.WCHG_AT.byte, Tag.WCHG_AT_SECTION.byte, Tag.WCHG_ENTITY.byte,
        Tag.EVENT_ACTOR.byte, Tag.EVENT_TIME.byte, Tag.EVENT_ENTITY.byte, Tag.ROLLED_JOB.byte, Tag.ROLLED_SET_JOB.byte,
        Tag.CHRONO_TRACK.byte, Tag.CHRONO_TIME.byte, Tag.CHRONO_FRAGMENT.byte, Tag.CHRONO_BURST.byte,
        Tag.CHRONO_VOID.byte,
            -> false

        else -> true
    }

    /**
     * The settings an engine needs to keep history in windows and index rows out of the filters.
     */
    fun configured(config: LsmOptions): LsmOptions =
        config.copy(classifier = classifier, pointRead = ::pointRead)

    private fun deletedCategoryOf(key: ByteArray): Int {
        val lane = when (key[0]) {
            Tag.CHRONO_CAPSULE.byte, Tag.CHRONO_FRAGMENT.byte -> Tag.CHRONO_CAPSULE.u8(key, LANE_IN_CAPSULE_KEY)
            Tag.CHRONO_TIME.byte -> Tag.CHRONO_TIME.u8(key, LANE_IN_TIME_KEY)
            Tag.CHRONO_TRACK.byte -> Tag.CHRONO_TRACK.u8(key, LANE_IN_TRACK_KEY)
            else -> return categoryOf(key[0].toInt() and 0xFF, -1)
        }
        return if (lane in Lane.entries.indices) categoryOf(Lane.of(lane)) else BLOCKS
    }
}
