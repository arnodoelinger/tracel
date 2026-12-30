package com.tracel.storage

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.store.EntityKindSource
import com.tracel.storage.codec.Keys
import com.tracel.storage.codec.Packed
import com.tracel.storage.codec.Scalar
import com.tracel.storage.codec.Tag
import com.tracel.storage.ffm.Key
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Where the counters of the ID namespaces start, past every other counter.
 */
internal const val COUNTER_BASE: Int = 0x7000_0000

/**
 * Turns holders, item keys, worlds, block states and entity types into 4-byte ids, and does it
 * fast enough to sit on a region thread.
 *
 * Two paths, because two callers with nothing in common:
 *
 * - Capture ([holderIdForCapture], [itemKeyIdForCapture]) runs on a Minecraft server region thread
 * and may not touch the store, block, or allocate in the steady state. It is a bounded-cache lookup
 * and nothing else. A miss — a chest nobody has touched since the cache last evicted — hands
 * back a provisional negative ID and files the value for the storage thread to canonicalize.
 * - Storage ([internHolder], [resolveHolder], etc.) runs on the storage thread inside an open
 * unit of work, is allowed to read and write, and is the only thing that ever assigns a real ID.
 *
 * IDs start at 1. Zero is "nobody", which is what makes a transaction with no cause and a
 * transaction caused by holder zero different records.
 */
class Interning(
    cacheSize: Long = DEFAULT_CACHE_SIZE,
    private val compactAt: Int = PROVISIONAL_COMPACT_AT,
) {
    private val holders = Interned(
        "holder", Keys.NS_HOLDER, cacheSize, Packed::holder, Packed::decodeHolder, ::noteKind,
    )
    private val itemKeys =
        Interned("item key", Keys.NS_ITEM_KEY, ITEM_KEY_CACHE, Packed::itemKey, Packed::decodeItemKey)
    private val worlds = Interned("world", Keys.NS_WORLD, WORLD_CACHE, Packed::world, Packed::decodeWorld)
    private val blockData =
        Interned("block data", Keys.NS_BLOCK_DATA, BLOCK_DATA_CACHE, Packed::blockData, Packed::decodeBlockData)
    private val entityTypes =
        Interned("entity type", Keys.NS_ENTITY_TYPE, ENTITY_TYPE_CACHE, Packed::entityType, Packed::decodeEntityType)

    @Volatile
    var entityKinds: EntityKindSource? = null

    private val tables = listOf(holders, itemKeys, worlds, blockData, entityTypes)

    // Сapture path: region threads

    private val local = ThreadLocal.withInitial { ThreadCache() }

    @RunsOn(ThreadContext.REGION)
    fun holderIdForCapture(holder: HolderId): Int = forCapture(holders, holder)

    @RunsOn(ThreadContext.REGION)
    fun itemKeyIdForCapture(itemKey: ItemKey): Int = forCapture(itemKeys, itemKey)

    @RunsOn(ThreadContext.REGION)
    fun blockDataIdForCapture(blockData: BlockDataKey): Int = forCapture(this.blockData, blockData)

    @RunsOn(ThreadContext.REGION)
    fun worldIdForCapture(world: WorldId): Int = forCapture(worlds, world)

    private fun <T : Any> forCapture(table: Interned<T>, value: T): Int {
        val cache = local.get()
        val cached = cache.lookup(value)
        if (cached != 0) return cached
        val id = table.cached(value) ?: return provisional(value)
        cache.store(value, id)
        return id
    }

    /**
     * A direct-mapped cache per thread, in front of the shared one.
     *
     * A region thread sees the same handful of holders over and over... One hopper, its chest,
     * one item key — and a shared bounded cache still costs a hash, a table probe and an
     * eviction-policy record for every one of them. This is an array index and an `equals`.
     */
    private inner class ThreadCache {
        val thread = WeakReference(Thread.currentThread())

        // Owner-written
        @Volatile
        var since = IDLE
        var depth = 0

        private val keys = arrayOfNulls<Any>(SLOTS)
        private val ids = IntArray(SLOTS)
        private var era = 0L

        private fun fresh() {
            val now = reloads
            if (era != now) {
                keys.fill(null)
                era = now
            }
        }

        init {
            sections.add(this)
        }

        /**
         * @return the ID for [value], or zero if it is not in this thread's cache.
         */
        fun lookup(value: Any): Int {
            fresh()
            val slot = slotOf(value)
            return if (keys[slot] == value) ids[slot] else 0
        }

        /**
         * Stores the mapping from [value] to [id] in this thread's cache.
         */
        fun store(value: Any, id: Int) {
            fresh()
            val slot = slotOf(value)
            keys[slot] = value
            ids[slot] = id
        }

        private fun slotOf(value: Any): Int {
            val hash = value.hashCode()
            return (hash xor (hash ushr 16)) and (SLOTS - 1)
        }
    }

    // Provisional IDs: the hand-off from a region thread to the storage thread

    private class Generation {
        val ids = ConcurrentHashMap<Any, Int>()
        val values = ConcurrentHashMap<Int, Any>()
        val toReal = ConcurrentHashMap<Int, Int>()
    }

    @Volatile
    private var current = Generation()

    @Volatile
    private var retired = Generation()

    @Volatile
    private var epoch = 0L

    @Volatile
    private var reloads = 0L

    private val sections = ConcurrentLinkedQueue<ThreadCache>()

    private val nextProvisional = AtomicInteger(0)
    private val drops = AtomicLong(0)

    val droppedForCapacity: Long get() = drops.get()

    /**
     * Runs one capture: every id [block] takes and the claim or overflow it lands in.
     *
     * A provisional ID taken before a swap and claimed after it sits past the fence,
     * so the drain would let its generation go before applying it.
     *
     * [quiescent] waits these sections out.
     */
    inline fun <T> capturing(block: () -> T): T {
        enterCapture()
        try {
            return block()
        } finally {
            exitCapture()
        }
    }

    @PublishedApi
    internal fun enterCapture() {
        val cache = local.get()
        if (cache.depth++ == 0) cache.since = epoch
    }

    @PublishedApi
    internal fun exitCapture() {
        val cache = local.get()
        if (--cache.depth == 0) cache.since = IDLE
    }

    /**
     * `true` once no capture that started before the last swap is still running.
     */
    fun quiescent(): Boolean {
        val now = epoch
        val iterator = sections.iterator()
        while (iterator.hasNext()) {
            val cache = iterator.next()
            val since = cache.since
            if (since == IDLE) {
                if (cache.thread.get()?.isAlive != true) iterator.remove()
                continue
            }
            if (since < now) return false
        }
        return true
    }

    /**
     * The value behind provisional [id] in either generation, or null once both have let it go.
     */
    internal fun provisionalValue(id: Int): Any? = current.values[id] ?: retired.values[id]

    private fun provisional(value: Any): Int {
        val generation = current
        if (generation.values.size >= PROVISIONAL_LIMIT) {
            drops.incrementAndGet()
            return 0
        }
        return generation.ids.computeIfAbsent(value) { fresh ->
            val id = -nextProvisional.incrementAndGet()
            generation.values[id] = fresh
            id
        }
    }

    /**
     * Resolves a provisional id to a real one, interning the value if it has to.
     */
    fun canonical(unit: StorageUnit, id: Int): Int {
        if (id >= 0) return id
        val live = current
        val generation = if (live.values.containsKey(id)) live else retired
        generation.toReal[id]?.let { return it }
        val value = generation.values[id] ?: return 0
        val [real, table] = when (value) {
            is HolderId -> holders.intern(unit, value) to holders
            is ItemKey -> itemKeys.intern(unit, value) to itemKeys
            is WorldId -> worlds.intern(unit, value) to worlds
            is BlockDataKey -> blockData.intern(unit, value) to blockData
            is EntityTypeKey -> entityTypes.intern(unit, value) to entityTypes
            else -> error("Nothing else is ever interned provisionally: ${value::class}.")
        }
        val toReal = generation.toReal
        if (table.isPending(unit, real)) unit.afterCommit { toReal[id] = real } else toReal[id] = real
        return real
    }

    /**
     * Forgets the retired generation and, once the current one is big enough, retires it in turn.
     * Call only when every event claimed before the fence taken after the previous swap went
     * [quiescent] has been applied: that is what makes the retired ids unreachable.
     *
     * @return whether a new generation was retired, so the caller waits for [quiescent] and takes
     * a new fence.
     */
    fun retireProvisional(): Boolean {
        if (current.values.size < compactAt) {
            retired = Generation()
            return false
        }
        retired = current
        current = Generation()
        epoch++
        return true
    }

    // Storage path: inside an open unit

    @RunsOn(ThreadContext.STORAGE)
    fun internHolder(unit: StorageUnit, holder: HolderId): Int = holders.intern(unit, holder)

    @RunsOn(ThreadContext.STORAGE)
    fun internItemKey(unit: StorageUnit, itemKey: ItemKey): Int = itemKeys.intern(unit, itemKey)

    @RunsOn(ThreadContext.STORAGE)
    fun internWorld(unit: StorageUnit, world: WorldId): Int = worlds.intern(unit, world)

    @RunsOn(ThreadContext.STORAGE)
    fun internBlockData(unit: StorageUnit, blockData: BlockDataKey): Int = this.blockData.intern(unit, blockData)

    @RunsOn(ThreadContext.STORAGE)
    fun internEntityType(unit: StorageUnit, entityType: EntityTypeKey): Int = entityTypes.intern(unit, entityType)

    fun findHolderId(unit: StorageUnit, holder: HolderId): Int? = holders.find(unit, holder)

    fun findEntityTypeId(unit: StorageUnit, entityType: EntityTypeKey): Int? = entityTypes.find(unit, entityType)

    fun findItemKeyId(unit: StorageUnit, itemKey: ItemKey): Int? = itemKeys.find(unit, itemKey)

    fun findWorldId(unit: StorageUnit, world: WorldId): Int? = worlds.find(unit, world)

    fun resolveHolder(unit: StorageUnit, id: Int): HolderId = holders.resolve(unit, id)

    fun resolveItemKey(unit: StorageUnit, id: Int): ItemKey = itemKeys.resolve(unit, id)

    fun resolveWorld(unit: StorageUnit, id: Int): WorldId = worlds.resolve(unit, id)

    fun resolveBlockData(unit: StorageUnit, id: Int): BlockDataKey = blockData.resolve(unit, id)

    fun resolveEntityType(unit: StorageUnit, id: Int): EntityTypeKey = entityTypes.resolve(unit, id)

    fun restore(unit: StorageUnit) {
        for (table in tables) table.restore(unit)
    }

    /**
     * Forgets every cached id and reads the counters again: the store under it was replaced.
     */
    fun reload(unit: StorageUnit) {
        for (table in tables) table.forget()
        current.toReal.clear()
        retired.toReal.clear()
        reloads++
        restore(unit)
    }

    private fun noteKind(unit: StorageUnit, holder: HolderId, id: Int) {
        val uuid = (holder as? HolderId.Entity)?.uuid ?: return
        val kind = entityKinds?.kindOf(uuid) ?: return
        unit.put(Tag.ACTOR_KIND[id], Scalar.int(internEntityType(unit, kind)))
    }

    companion {
        private const val DEFAULT_CACHE_SIZE = 262_144L
        private const val ITEM_KEY_CACHE = 16_384L
        private const val WORLD_CACHE = 256L
        private const val BLOCK_DATA_CACHE = 65_536L
        private const val ENTITY_TYPE_CACHE = 512L

        private const val PROVISIONAL_LIMIT = 65_536
        private const val PROVISIONAL_COMPACT_AT = 4_096
        private const val IDLE = Long.MAX_VALUE
        private const val SLOTS = 256
    }
}

/**
 * One kind of value and its IDs, directions. Cached.
 */
private class Interned<T : Any>(
    private val name: String,
    private val namespace: Byte,
    cacheSize: Long,
    private val pack: (T) -> ByteArray,
    private val decode: (MemorySegment) -> T,
    private val onAssigned: ((StorageUnit, T, Int) -> Unit)? = null,
) {
    private val byValue: Cache<T, Int> = bounded(cacheSize)
    private val byId: Cache<Int, T> = bounded(cacheSize)
    private val counter = AtomicInteger(0)
    private val hashed = Long2IntOpenHashMap().apply { defaultReturnValue(0) }
    private val shared = HashMap<ByteBuffer, Int>()

    /**
     * What the shared cache already knows, without touching the store. The capture path's second look.
     */
    fun cached(value: T): Int? = byValue.getIfPresent(value)

    /**
     * The ID [value] has, or null. Reads the store, writes nothing but the cache.
     */
    fun find(unit: StorageUnit, value: T): Int? =
        byValue.getIfPresent(value) ?: idOf(unit, pack(value))?.also { remember(unit, value, it) }

    /**
     * The ID [value] has, assigning and writing one if it has none.
     */
    fun intern(unit: StorageUnit, value: T): Int {
        byValue.getIfPresent(value)?.let { return it }
        val packed = pack(value)
        idOf(unit, packed)?.let {
            remember(unit, value, it)
            return it
        }

        val id = counter.incrementAndGet()
        check(id > 0) { "Intern namespace $namespace ran out of IDs." }
        unit.putPinned(Tag.INTERN_FORWARD[namespace, id], packed)
        register(packed, id)
        unit.afterAbort { unregister(packed, id) }
        unit.putPinned(Tag.COUNTER[COUNTER_BASE + namespace], Scalar.long(id.toLong()))
        unit.afterCommit { remember(value, id) }
        onAssigned?.invoke(unit, value, id)
        return id
    }

    /**
     * The value behind [id].
     */
    fun resolve(unit: StorageUnit, id: Int): T =
        byId.getIfPresent(id) ?: decode(
            unit.get(Tag.INTERN_FORWARD[namespace, id]) ?: error("$name ID $id was never interned."),
        ).also { remember(unit, it, id) }

    fun forget() {
        byValue.invalidateAll()
        byId.invalidateAll()
        synchronized(hashed) {
            hashed.clear()
            shared.clear()
        }
    }

    /**
     * Restores the counter from the store.
     */
    fun restore(unit: StorageUnit) {
        counter.set(unit.get(Tag.COUNTER[COUNTER_BASE + namespace])?.let(Scalar::asLong)?.toInt() ?: 0)
        val prefix = byteArrayOf(Tag.INTERN_FORWARD.byte, namespace)
        unit.scan(prefix).use { cursor ->
            while (cursor.next()) {
                val value = cursor.value()
                register(value.toArray(ValueLayout.JAVA_BYTE), Tag.INTERN_FORWARD.int(cursor, 1))
            }
        }
    }

    /**
     * Whether [id] came out of [unit]'s own batch and has not landed yet.
     */
    fun isPending(unit: StorageUnit, id: Int): Boolean = unit.batch.touches(Key(Tag.INTERN_FORWARD[namespace, id]))

    private fun idOf(unit: StorageUnit, packed: ByteArray): Int? {
        val id = synchronized(hashed) { shared[ByteBuffer.wrap(packed)] ?: hashed.get(hashOf(packed)) }
        if (id == 0) return null
        val stored = unit.get(Tag.INTERN_FORWARD[namespace, id]) ?: return null
        return if (stored.byteSize() == packed.size.toLong() && stored.mismatch(MemorySegment.ofArray(packed)) == -1L) id else null
    }

    private fun register(packed: ByteArray, id: Int) = synchronized(hashed) {
        val hash = hashOf(packed)
        val held = hashed.get(hash)
        if (held == 0 || held == id) hashed.put(hash, id) else shared[ByteBuffer.wrap(packed)] = id
    }

    private fun unregister(packed: ByteArray, id: Int) = synchronized(hashed) {
        if (shared.remove(ByteBuffer.wrap(packed), id)) return@synchronized
        val hash = hashOf(packed)
        if (hashed.get(hash) == id) hashed.remove(hash)
    }

    private fun hashOf(packed: ByteArray): Long {
        var h = -0x340d631b7bdddcdbL
        for (b in packed) h = (h xor (b.toLong() and 0xFF)) * 0x100000001b3L
        h = h xor (h ushr 33)
        h *= -0xae502812aa7333L
        h = h xor (h ushr 33)
        h *= -0x3b314601e57a13adL
        return h xor (h ushr 33)
    }

    private fun remember(unit: StorageUnit, value: T, id: Int) {
        if (isPending(unit, id)) unit.afterCommit { remember(value, id) } else remember(value, id)
    }

    private fun remember(value: T, id: Int) {
        byValue.put(value, id)
        byId.put(id, value)
    }

    companion {
        private fun <K : Any, V : Any> bounded(size: Long): Cache<K, V> =
            Caffeine.newBuilder().maximumSize(size).executor(Runnable::run).build()
    }
}
