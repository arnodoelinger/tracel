package com.tracel.storage.lsm.table

import com.tracel.platform.common.Versions
import com.tracel.storage.ffm.Bytes.i32
import com.tracel.storage.ffm.Bytes.i64
import com.tracel.storage.ffm.Bytes.readBytes
import com.tracel.storage.ffm.MappedFile
import com.tracel.storage.ffm.SegmentCompare
import com.tracel.storage.lsm.io.Disk
import com.tracel.storage.lsm.io.LocalDisk
import com.tracel.storage.lsm.seal.Vault
import com.tracel.storage.lsm.table.SegmentFileFormat.open
import java.lang.foreign.MemorySegment
import java.nio.file.Path
import java.util.zip.CRC32C

/**
 * An immutable sorted run.
 *
 * ```
 * data   -> repeated block:
 *           [u32 uncompressed][u32 flags|payload][payload][u32 crc32c]
 *           payload, uncompressed: the records, then [u32 offset] per restart, then [u32 restarts]
 *           or, with FLAG_PLANES, the same block as [BlockPlaneCodec]; v2 on
 *           crc32c covers the eight header bytes and the payload as stored; absent before v2
 * index  -> [u32 keyLen][internal key][u64 blockOffset]  ... one per block
 * bloom  -> [u32 bitCount][u32 hashCount][bits]
 * footer -> at EOF: [u32 crc32c of footer][u32 crc32c of index and bloom] from v3, [u32 flags] from v4, then
 *           [u64 indexOffset][u32 indexBytes][u64 bloomOffset][u32 bloomBytes][u64 count][u32 version][magic]
 *           the footer crc covers everything after itself
 *
 * sealed -> the footer has FLAG_SEALED, and so has every block: its payload is what [Vault] made of it;
 *           index and bloom are sealed as one, the footer says where they would lie if they were not
 * ```
 *
 * Written once by [SegmentFileBuilder], `fsync`ed, then never touched again; [open] maps it for a [SegmentFileReader].
 * Capture never reads this file.
 *
 * This object is the format: the constants every writer and reader of a segment agree on.
 */
object SegmentFileFormat {
    val MAGIC = "TSEG".toByteArray(Charsets.US_ASCII)

    const val VERSION = Versions.Format.SEGMENT
    const val OLDEST_VERSION = 1
    const val RESTARTS_SINCE = 2
    const val CHECKSUMS_SINCE = 2
    const val PLANES_SINCE = 2
    const val TABLE_CHECKSUMS_SINCE = 3
    const val FLAGS_SINCE = 4
    const val CHECKSUM_BYTES = 4
    const val RESTART_INTERVAL = 32
    const val FOOTER_BYTES = 40
    const val BLOCK_TARGET = 32 * 1024
    const val FLAG_ZSTD = 1 shl 31
    const val FLAG_PLANES = 1 shl 30
    const val FLAG_SEALED = 1 shl 29
    const val PAYLOAD_MASK = 0x1FFFFFFF
    const val FLUSH_ZSTD_LEVEL = 5
    const val COMPACTION_ZSTD_LEVEL = 19

    /**
     * How long the footer of a segment v[version] is.
     */
    fun footerBytes(version: Int): Int =
        FOOTER_BYTES + (if (version >= TABLE_CHECKSUMS_SINCE) 8 else 0) + (if (version >= FLAGS_SINCE) 4 else 0)

    /**
     * Opens a segment for reading. The file is not modified, and the caller must close the reader.
     */
    fun open(path: Path, meta: SegmentMetadata, disk: Disk = LocalDisk): SegmentFileReader =
        open(path, meta, BlockCache(), disk)

    internal fun open(
        path: Path,
        meta: SegmentMetadata,
        cache: BlockCache,
        disk: Disk,
        vault: Vault? = null,
    ): SegmentFileReader {
        val mapped = MappedFile.openRead(path, disk)
        return try {
            open(path, meta, cache, mapped, vault)
        } catch (e: Throwable) {
            mapped.close()
            throw e
        }
    }

    private fun open(
        path: Path,
        meta: SegmentMetadata,
        cache: BlockCache,
        mapped: MappedFile,
        vault: Vault?,
    ): SegmentFileReader {
        val segment = mapped.segment
        val size = segment.byteSize()
        val footerAt = size - FOOTER_BYTES
        require(footerAt >= 0) { "$path is too short to be a segment." }
        val magic = segment.readBytes(footerAt + FOOTER_BYTES - 4, 4)
        require(magic.contentEquals(MAGIC)) {
            "$path is not a Tracel segment (starts ${String(magic, Charsets.ISO_8859_1)})."
        }

        val version = segment.i32(footerAt + FOOTER_BYTES - 8)
        if (version !in OLDEST_VERSION..VERSION) {
            throw UnknownFormat("$path is segment v$version, this build reads v$OLDEST_VERSION to v$VERSION.")
        }

        val checked = version >= TABLE_CHECKSUMS_SINCE
        val tablesEnd = size - footerBytes(version)
        require(tablesEnd >= 0) { "$path is too short to be a segment." }
        if (checked) {
            require(crc(segment, tablesEnd + 4, size) == segment.i32(tablesEnd)) { "$path is corrupt: footer checksum mismatch." }
        }

        val indexOffset = segment.i64(footerAt)
        val indexBytes = segment.i32(footerAt + 8)
        val bloomOffset = segment.i64(footerAt + 12)
        val bloomBytes = segment.i32(footerAt + 20)
        val flags = if (version >= FLAGS_SINCE) segment.i32(footerAt - 4) else 0
        if (flags and FLAG_SEALED.inv() != 0) throw UnknownFormat("$path has flags this build does not know: ${flags.toHexString()}.")
        val seal = if (flags and FLAG_SEALED == 0) null else checkNotNull(vault) {
            "$path is encrypted, and there is no key to read it with."
        }.of(Vault.Kind.SEGMENT, meta.id)
        val dataEnd = indexOffset
        require(dataEnd in 0..tablesEnd) { "$path is corrupt: index out of bounds." }
        if (checked) {
            require(crc(segment, dataEnd, tablesEnd) == segment.i32(tablesEnd + 4)) {
                "$path is corrupt: index or bloom filter checksum mismatch."
            }
        }

        val tables = if (seal == null) segment else {
            mapped.hold(seal.open(dataEnd, segment.readBytes(dataEnd, (tablesEnd - dataEnd).toInt())))
        }
        val shift = if (seal == null) 0L else dataEnd
        val tablesSize = if (seal == null) tablesEnd else tables.byteSize()
        val indexAt = indexOffset - shift
        val bloomAt = bloomOffset - shift
        val indexEnd = indexAt + indexBytes
        require(indexBytes >= 0 && indexEnd <= tablesSize) { "$path is corrupt: index out of bounds." }
        require(bloomAt >= 0 && bloomBytes >= 0 && bloomAt + bloomBytes <= tablesSize) {
            "$path is corrupt: bloom filter out of bounds."
        }
        var count = 0
        var at = indexAt
        while (at < indexEnd) {
            val keyLength = tables.i32(at)
            require(keyLength >= 0 && at + 4L + keyLength + 8L <= indexEnd) { "$path is corrupt: index entry at $at." }
            count++
            at += 4L + keyLength + 8L
        }

        val entries = IntArray(count)
        val search = LongArray(count shl 1)
        at = indexAt
        var i = 0
        while (at < indexEnd) {
            val keyLength = tables.i32(at)
            entries[i] = (at - indexAt).toInt()
            search[i shl 1] = SegmentCompare.prefixOf(tables, at + 4)
            search[(i shl 1) + 1] = tables.i64(at + 4 + keyLength)
            i++
            at += 4L + keyLength + 8L
        }

        return SegmentFileReader(
            mapped,
            meta,
            tables,
            indexAt,
            entries,
            search,
            dataEnd = dataEnd,
            bloom = if (bloomBytes > 0) BloomFilter(tables, bloomAt, bloomBytes) else null,
            cache = cache,
            restarts = version >= RESTARTS_SINCE,
            checksums = version >= CHECKSUMS_SINCE,
            seal = seal,
        )
    }

    private fun crc(segment: MemorySegment, from: Long, until: Long): Int {
        val crc = CRC32C()
        crc.update(segment.asSlice(from, until - from).asByteBuffer())
        return crc.value.toInt()
    }
}

/**
 * A segment another build of `Tracel` wrote. Nothing is wrong with the file.
 */
class UnknownFormat(message: String) : IllegalArgumentException(message)
