package com.tracel.storage.chrono.capsule

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.storage.chrono.Rows
import com.tracel.storage.ffm.Bytes.i64
import com.tracel.storage.ffm.Bytes.i8
import java.lang.foreign.MemorySegment

/**
 * Rows of pressed capsules, kept once decoded: range decoding is most of what a lookup
 * over old history costs, and the same capsules get asked about again and again.
 *
 * Keyed by what the capsule holds, not where it lies, so a capsule rewritten in place is
 * simply someone else. Rows are never changed once built, so one copy serves every reader.
 */
internal object DecodedRows {
    private const val MAX_BYTES = 64L shl 20
    private const val ROW_BYTES = 40
    private const val MAX_PART_BYTES = 16L shl 20

    private const val SEED_A = 0x2545F4914F6CDD1DL
    private const val SEED_B = -0x61c8864680b583ebL
    private const val MIX = -0x4b47d5b1c4ad4e31L

    data class Key(val size: Long, val firstSeq: Long, val lastSeq: Long, val hash: Long, val salt: Long)

    private data class Part(val capsule: Key, val part: Int)

    private val parts: Cache<Part, Any> = Caffeine.newBuilder()
        .maximumWeight(MAX_PART_BYTES)
        .weigher { _: Part, value: Any -> partWeight(value) }
        .build()

    private val cache: Cache<Key, Rows> = Caffeine.newBuilder()
        .maximumWeight(MAX_BYTES)
        .weigher { _: Key, rows: Rows -> weight(rows) }
        .build()

    /**
     * The rows of the capsule in [bytes], decoded by [decode] the first time they are asked for.
     */
    fun of(bytes: MemorySegment, firstSeq: Long, lastSeq: Long, decode: () -> Rows): Rows =
        cache.get(keyOf(bytes, firstSeq, lastSeq)) { decode() }

    /**
     * The rows of the capsule in [bytes], if somebody has asked for them lately.
     */
    fun known(bytes: MemorySegment, firstSeq: Long, lastSeq: Long): Rows? =
        cache.getIfPresent(keyOf(bytes, firstSeq, lastSeq))

    /**
     * What a capsule is known by here: its contents, not where they lie.
     */
    fun keyOf(bytes: MemorySegment, firstSeq: Long, lastSeq: Long): Key =
        Key(bytes.byteSize(), firstSeq, lastSeq, hash(bytes, SEED_A), hash(bytes, SEED_B))

    /**
     * Part [part] of the capsule known as [capsule], decoded by [decode] the first time.
     *
     * Never changed once built.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> part(capsule: Key, part: Int, decode: () -> T): T = parts.get(Part(capsule, part)) { decode() } as T

    private fun partWeight(value: Any): Int = when (value) {
        is IntArray -> value.size * 4 + 16
        is Pair<*, *> -> ((value.first as? IntArray)?.size ?: 0) * 4 + 32
        else -> 64
    }

    private fun weight(rows: Rows): Int {
        var bytes = rows.size.toLong() * ROW_BYTES
        rows.beforeExtras?.forEach { bytes += it?.size ?: 0 }
        rows.afterExtras?.forEach { bytes += it?.size ?: 0 }
        return bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun hash(bytes: MemorySegment, seed: Long): Long {
        val n = bytes.byteSize()
        var h = seed xor n
        var at = 0L
        while (at + 8 <= n) {
            h = (h xor mix(bytes.i64(at) * MIX)) * MIX
            h = h xor (h ushr 29)
            at += 8
        }
        while (at < n) {
            h = (h xor (bytes.i8(at).toLong() and 0xFF)) * MIX
            at++
        }
        return mix(h)
    }

    private fun mix(x: Long): Long {
        var z = x
        z = (z xor (z ushr 33)) * -0xae502812aa7333L
        z = (z xor (z ushr 33)) * -0x3b314601e57a13adL
        return z xor (z ushr 33)
    }
}
