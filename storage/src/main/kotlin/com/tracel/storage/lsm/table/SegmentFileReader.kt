package com.tracel.storage.lsm.table

import com.github.luben.zstd.Zstd
import com.tracel.storage.ffm.Bytes
import com.tracel.storage.ffm.Bytes.i32
import com.tracel.storage.ffm.Bytes.readBytes
import com.tracel.storage.ffm.MappedFile
import com.tracel.storage.ffm.SegmentCompare
import com.tracel.storage.lsm.iter.InternalKeys
import com.tracel.storage.lsm.seal.Seal
import java.lang.foreign.MemorySegment
import java.nio.file.Path
import java.util.zip.CRC32C
import java.lang.Long.compareUnsigned as compareUnsignedLongs

/**
 * One open [SegmentFileFormat]: the index searched in place, the bloom filter,
 * and blocks decoded through the [BlockCache].
 *
 * Owns the mapping. Every [MemorySegment] it hands out dies with [close],
 * which is why the engine retires a reader instead of closing it while a
 * snapshot may still read it.
 */
class SegmentFileReader internal constructor(
    private val mapped: MappedFile,
    val meta: SegmentMetadata,
    private val tables: MemorySegment,
    private val indexOffset: Long,
    private val indexEntries: IntArray,
    private val search: LongArray,
    private val dataEnd: Long,
    private val bloom: BloomFilter?,
    private val cache: BlockCache,
    val restarts: Boolean,
    private val checksums: Boolean,
    private val seal: Seal?,
) : AutoCloseable {
    private val firstUserKey: ByteArray =
        meta.firstKey.copyOf(maxOf(0, meta.firstKey.size - InternalKeys.TRAILER_BYTES))
    private val lastUserKey: ByteArray = meta.lastKey.copyOf(maxOf(0, meta.lastKey.size - InternalKeys.TRAILER_BYTES))

    val segment: MemorySegment get() = mapped.segment
    val path: Path get() = mapped.path
    val sealed: Boolean get() = seal != null

    /**
     * Data offset of the restart whose index key is the greatest one that is still `<=` the
     * target, or `0` when the target is before every index key.
     *
     * The binary search runs entirely over [search], an eight-byte big-endian prefix of every
     * index key, sitting in one flat contiguous array, and never ever dereferences an index record
     * at all unless two prefixes tie. Walking the prefix-encoded run from that restart is the
     * cursor's job: an offset in the data stream is not enough to reconstruct a key.
     */
    fun restartAt(internalKey: ByteArray, length: Int): Long {
        val target = SegmentCompare.prefixOf(internalKey, length)
        val table = search
        var low = 0
        var high = indexEntries.size - 1
        var block = 0L
        while (low <= high) {
            val mid = (low + high) ushr 1
            val slot = mid shl 1
            val prefix = table[slot]
            val cmp = if (prefix != target) {
                compareUnsignedLongs(prefix, target)
            } else {
                val entry = indexOffset + indexEntries[mid]
                SegmentCompare.compare(tables, entry + 4, tables.i32(entry), internalKey, length)
            }
            if (cmp <= 0) {
                block = table[slot + 1]
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return block
    }

    /**
     * @return whether [userKey] falls between the first and the last key this segment holds.
     */
    fun inRange(userKey: ByteArray): Boolean =
        compareUnsigned(userKey, firstUserKey) >= 0 && compareUnsigned(userKey, lastUserKey) <= 0

    /**
     * @return whether anything this segment holds can be at or after [from] and
     * under [prefix]. A window of history that is nowhere near is not even opened
     * for a scan.
     */
    fun mayHoldFrom(from: ByteArray, prefix: ByteArray): Boolean {
        if (meta.entries == 0) return false
        if (compareUnsigned(lastUserKey, from) < 0) return false
        val beyond = compareUnsigned(firstUserKey, prefix) > 0 && !startsWith(firstUserKey, prefix)
        return !beyond
    }

    /**
     * @return whether this segment holds anything before [to].
     */
    fun startsBefore(to: ByteArray): Boolean = meta.entries > 0 && compareUnsigned(firstUserKey, to) < 0

    /**
     * The user key each block starts with, for the blocks starting at
     * or after [from], before [to] and under [prefix].
     */
    fun blockKeys(prefix: ByteArray, from: ByteArray, to: ByteArray?, into: MutableList<ByteArray>) {
        for (i in indexEntries.indices) {
            val entry = indexOffset + indexEntries[i]
            val length = tables.i32(entry) - InternalKeys.TRAILER_BYTES
            if (SegmentCompare.compare(tables, entry + 4, length, from) < 0) continue
            if (!SegmentCompare.startsWith(tables, entry + 4, length, prefix)) {
                if (SegmentCompare.compare(tables, entry + 4, length, prefix) > 0) return
                continue
            }
            if (to != null && SegmentCompare.compare(tables, entry + 4, length, to) >= 0) return
            into += tables.readBytes(entry + 4, length)
        }
    }

    /**
     * @return true if the segment's bloom filter says the key might be present,
     * or if there is no filter.
     */
    fun mightContain(userKey: ByteArray): Boolean = bloom?.mightContain(userKey) ?: true

    /**
     * @return the offset of the first byte after the last block,
     * which is also the start of the index.
     */
    fun end(): Long = dataEnd

    /**
     * @return the uncompressed bytes of the block starting at [offset],
     * or an empty array if there is none.
     */
    @Suppress("ConvertTwoComparisonsToRangeCheck")
    fun blockAt(offset: Long): ByteArray {
        if (offset < 0 || offset >= dataEnd) return EMPTY_BLOCK
        return cache.get(meta.id, offset) { decodeBlock(offset) }
    }

    /**
     * The offset of the next block after the one starting at [offset],
     * or [dataEnd] if there is none.
     */
    @Suppress("ConvertTwoComparisonsToRangeCheck")
    fun nextBlock(offset: Long): Long {
        if (offset < 0 || offset >= dataEnd) return dataEnd
        val packed = segment.i32(offset + 4)
        val payload = packed and SegmentFileFormat.PAYLOAD_MASK
        return offset + 8 + payload + trailer()
    }

    /**
     * Reads every block and compares it with its checksum.
     *
     * @return where the first bad block is, or `-1`.
     */
    fun firstBadBlock(goOn: () -> Boolean): Long {
        if (!checksums) return -1
        var offset = 0L
        while (offset < dataEnd && goOn()) {
            val length = 8L + (segment.i32(offset + 4) and SegmentFileFormat.PAYLOAD_MASK)
            if (offset + length + SegmentFileFormat.CHECKSUM_BYTES > dataEnd) return offset
            val crc = CRC32C()
            crc.update(segment.asSlice(offset, length).asByteBuffer())
            if (crc.value.toInt() != segment.i32(offset + length)) return offset
            offset += length + SegmentFileFormat.CHECKSUM_BYTES
        }
        return -1
    }

    override fun close() {
        mapped.close()
    }

    private fun trailer(): Int = if (checksums) SegmentFileFormat.CHECKSUM_BYTES else 0

    private fun decodeBlock(offset: Long): ByteArray {
        val uncompressed = segment.i32(offset)
        val packed = segment.i32(offset + 4)
        val compressed = packed and SegmentFileFormat.FLAG_ZSTD != 0
        val payload = packed and SegmentFileFormat.PAYLOAD_MASK
        check(offset + 8L + payload + trailer() <= dataEnd) {
            "Segment ${path.fileName} block at $offset is corrupt: its length runs past the data."
        }
        val scratch = Scratch.current()
        val length = 8 + payload
        val buffer = scratch.buffer(length)
        MemorySegment.copy(segment, Bytes.I8, offset, buffer, 0, length)
        if (checksums) {
            scratch.crc.reset()
            scratch.crc.update(buffer, 0, length)
            check(scratch.crc.value.toInt() == segment.i32(offset + 8 + payload)) {
                "Segment ${path.fileName} block at $offset is corrupt: checksum mismatch."
            }
        }
        var body = buffer
        var from = 8
        var size = payload
        if (packed and SegmentFileFormat.FLAG_SEALED != 0) {
            body = checkNotNull(seal) { "Segment ${path.fileName} has a sealed block and is not sealed." }.open(offset, buffer, 8, payload)
            from = 0
            size = body.size
        }
        val block = ByteArray(uncompressed)
        if (!compressed) {
            System.arraycopy(body, from, block, 0, minOf(size, uncompressed))
            return block
        }
        val got = Zstd.decompressByteArray(block, 0, uncompressed, body, from, size)
        check(!Zstd.isError(got) && got == uncompressed.toLong()) {
            "Segment ${path.fileName} block at $offset is corrupt: ${if (Zstd.isError(got)) Zstd.getErrorName(got) else "$got of $uncompressed bytes"}."
        }
        if (packed and SegmentFileFormat.FLAG_PLANES != 0) return BlockPlaneCodec.decode(block)
        return block
    }

    private class Scratch {
        val crc = CRC32C()
        private var bytes = ByteArray(INITIAL)

        fun buffer(length: Int): ByteArray {
            if (bytes.size < length) bytes = ByteArray(maxOf(length, bytes.size * 2))
            return bytes
        }

        companion {
            private const val INITIAL = 1 shl 16
            private val local = ThreadLocal.withInitial { Scratch() }

            fun current(): Scratch = local.get()
        }
    }

    companion {
        private val EMPTY_BLOCK = ByteArray(0)
    }
}

private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
    val n = minOf(a.size, b.size)
    for (i in 0 until n) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return a.size - b.size
}

private fun startsWith(key: ByteArray, prefix: ByteArray): Boolean {
    if (key.size < prefix.size) return false
    for (i in prefix.indices) if (key[i] != prefix[i]) return false
    return true
}
