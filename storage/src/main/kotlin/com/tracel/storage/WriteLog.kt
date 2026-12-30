package com.tracel.storage

import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.storage.chrono.Cell
import com.tracel.storage.chrono.ChronoKinds
import com.tracel.storage.chrono.ItemRows
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.codec.*
import java.io.IOException
import java.lang.foreign.MemorySegment
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Writes every commit to `debug/writes-<date>.log` beside the database, decoded and with its raw bytes,
 * for working out what happened on a server.
 *
 * Off unless the server runs with `-Dtracel.writeLog=true`.
 */
internal object WriteLog {
    @Volatile
    var enabled: Boolean = System.getProperty("tracel.writeLog") == "true"

    @Volatile
    var directory: Path? = null

    private val log = Logger.getLogger("com.tracel.WriteLog")
    private val commits = AtomicLong()
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    @Volatile
    private var announced = false

    private const val HEX_PER_LINE = 32
    private const val PAD = "     "

    fun dump(unit: StorageUnit, interning: Interning) {
        if (!enabled || unit.batch.isEmpty()) return
        val into = directory ?: return
        try {
            val file = into.resolve("writes-${LocalDate.now()}.log")
            if (!announced) {
                announced = true
                log.warning("Write log is on: every commit, chat and commands in clear text, goes to $file.")
            }
            Files.createDirectories(into)
            Files.writeString(file, Commit(unit, interning).text(), CREATE, APPEND)
        } catch (e: IOException) {
            log.log(Level.WARNING, "Write log could not be written", e)
        } catch (e: RuntimeException) {
            log.log(Level.WARNING, "Write log could not describe a commit", e)
        }
    }

    private class Write(val key: ByteArray, val value: ByteArray?) {
        val tag: Tag? = if (key.isEmpty()) null else Tag.of(key[0])
    }

    private class Commit(private val unit: StorageUnit, private val interning: Interning) {
        private val out = StringBuilder()
        private val writes = ArrayList<Write>(unit.batch.size)
        private val indexes = LinkedHashMap<List<Any>, MutableList<Write>>()

        fun text(): String {
            unit.batch.forEach { key, value -> writes += Write(key, value) }
            val bytes = writes.sumOf { it.key.size + (it.value?.size ?: 0) }
            val millis = (System.nanoTime() - unit.openedAt) / 1_000_000.0
            out.append("Commit #${commits.incrementAndGet()} | ${LocalTime.now().format(time)} | ")
            out.append("${writes.size} ${if (writes.size == 1) "write" else "writes"}, $bytes B, ${"%.1f".format(Locale.ROOT, millis)} ms.\n\n")

            val rest = ArrayList<Write>()
            for (write in writes) {
                val at = indexed(write)
                if (at == null) rest += write else indexes.getOrPut(at) { ArrayList() } += write
            }
            for (write in rest) block(write)
            // An index with no capsule written beside it is worth seeing on its own
            for (orphans in indexes.values) for (write in orphans) plain(write)
            return out.toString()
        }

        private fun indexed(write: Write): List<Any>? {
            if (write.value == null) return null
            return runCatching {
                when (write.tag) {
                    Tag.CHRONO_TIME -> write.tag.values(write.key).let { listOf(it[1], it[2], it[3], it[4], it[0]) }
                    Tag.CHRONO_TRACK -> write.tag.values(write.key).let { listOf(it[2], it[3], it[4], it[5], it[1]) }
                    else -> null
                }
            }.getOrNull()
        }

        private fun block(write: Write) {
            val capsule = write.tag == Tag.CHRONO_CAPSULE || write.tag == Tag.CHRONO_FRAGMENT
            if (!capsule || write.value == null) return plain(write)
            val start = out.length
            try {
                capsule(write)
            } catch (e: Exception) {
                out.setLength(start)
                out.append("UNREADABLE | ${title(write.tag)}\n$PAD$e\n")
                raw(write)
            }
            out.append('\n')
        }

        private fun capsule(write: Write) {
            val tag = write.tag!!
            val key = tag.values(write.key)
            val lane = Lane.of(key[3] as Int)
            val tile = Tile.of(key[0] as Int, key[1] as Int, key[2] as Int)
            val rows = lane.open(MemorySegment.ofArray(write.value!!)).rows()
            for (i in 0 until rows.size) {
                if (i > 0) out.append('\n')
                row(lane, tile, rows, i)
            }
            out.append("$PAD${title(tag)} ${lane.name.lowercase()} ${tile.x},${tile.z} | Rows ${rows.size}, last seq ${key[4]}\n")
            raw(write)
            for (index in indexes.remove(key).orEmpty()) {
                out.append("${PAD}Index: ${title(index.tag!!)}\n")
                raw(index)
            }
        }

        private fun row(lane: Lane, tile: Tile, rows: Rows, i: Int) {
            val seq = rows.seq[i]
            val who = holder(rows.actor[i])
            val at = LocalTime.ofInstant(Instant.ofEpochMilli(rows.millis[i]), ZoneId.systemDefault()).format(time)
            val cell = Cell(rows.cell[i])
            val where = "World#${tile.world} ${tile.originX + cell.x} ${cell.y} ${tile.originZ + cell.z}"
            val place = "${title(lane)}, tile ${tile.x},${tile.z}"
            when (lane) {
                Lane.BLOCKS -> {
                    line("${action(rows.kind[i])} | $who | $where")
                    line("$PAD${block(rows.before[i])} -> ${block(rows.after[i])}${extras(rows, i)}")
                    line("${PAD}Seq $seq | $at | $place | ${ChronoKinds.cause(rows.kind[i])}")
                }

                Lane.ENTITIES -> {
                    line("${action(rows.kind[i])} | $who | $where")
                    line("$PAD${entityType(rows.before[i])} ${uuid(rows, i)}${extras(rows, i)}")
                    line("${PAD}Seq $seq | $at | $place | ${ChronoKinds.cause(rows.kind[i])}")
                }

                Lane.EVENTS -> {
                    line("${EventKind.entries[rows.kind[i]]} | $who | $where")
                    rows.beforeExtrasAt(i)?.let { line("$PAD\"${it.toString(Charsets.UTF_8)}\"") }
                    if (rows.uuidHigh?.get(i) != 0L || rows.uuidLow?.get(i) != 0L) line("${PAD}About ${uuid(rows, i)}")
                    line("${PAD}Seq $seq | $at | $place")
                }

                Lane.ITEMS -> {
                    val kind = ItemRows.flowKindOf(rows.kind[i])
                    val destination = rows.aux!![0][i]
                    line("$kind | $who | ${rows.uuidHigh!![i]} ${item(rows.before[i])}")
                    line("$PAD${holder(rows.after[i])} -> ${holder(destination)}")
                    line("${PAD}Txn ${rows.uuidLow!![i]} | Seq $seq | $at | ${ItemRows.causeOf(rows.kind[i])} | $place")
                }

                else -> {
                    line("${lane.name} | $who | Kind ${rows.kind[i]}, value ${rows.before[i]}")
                    line("${PAD}Seq $seq | $at | $place${extras(rows, i)}")
                }
            }
        }

        private fun plain(write: Write) {
            val tag = write.tag
            val verb = if (write.value == null) "DELETED" else "PUT"
            if (tag == null) {
                line("UNKNOWN | $verb | Tag 0x${"%02x".format(write.key.firstOrNull() ?: 0)}")
                line("${PAD}No decoder for this tag")
            } else {
                line("$verb | ${title(tag)}")
                runCatching { line("$PAD${key(tag, write.key)}") }.onFailure { line("${PAD}Key could not be read: $it") }
                val value = write.value
                if (value != null) {
                    runCatching { value(tag, write.key, MemorySegment.ofArray(value)) }
                        .onSuccess { if (it != null) line("$PAD$it") }
                        .onFailure { line("${PAD}Value could not be read: $it") }
                }
            }
            raw(write)
            out.append('\n')
        }

        private fun key(tag: Tag, key: ByteArray): String {
            val v = tag.values(key)
            fun number(i: Int) = (v[i] as Number).toInt()
            return when (tag) {
                Tag.COUNTER -> "Counter ${counter(number(0))}"
                Tag.INTERN_FORWARD -> "${namespace(number(0))} #${v[1]}"
                Tag.TOTAL -> "${holder(number(0))} | ${item(number(1))}"
                Tag.PACK_AT -> "${holder(number(0))} | ${item(number(1))} | Tail ${v[2]}"
                Tag.PACK_ITEM -> "${item(number(0))} | ${holder(number(1))} | Tail ${v[2]}"
                Tag.ACTOR_KIND -> holder(number(0))
                else -> "Id " + v.joinToString(" | ")
            }
        }

        private fun value(tag: Tag, key: ByteArray, v: MemorySegment): String? = when (tag) {
            Tag.COUNTER -> "= ${Scalar.asLong(v)}"
            Tag.INTERN_FORWARD -> when (tag.values(key)[0] as Int) {
                Keys.NS_ITEM_KEY.toInt() -> Packed.decodeItemKey(v).toString()
                Keys.NS_HOLDER.toInt() -> Packed.decodeHolder(v).toString()
                Keys.NS_WORLD.toInt() -> Packed.decodeWorld(v).toString()
                Keys.NS_BLOCK_DATA.toInt() -> Packed.decodeBlockData(v).value
                Keys.NS_ENTITY_TYPE.toInt() -> Packed.decodeEntityType(v).value
                else -> null
            }

            Tag.LOT -> "Item ${item(LotRecord.itemKeyId[v])} | Quantity ${LotRecord.quantity[v]} | Made by txn ${LotRecord.createdBy[v]}"
            Tag.LOT_PACK -> "Pack ${Scalar.asLong(v)}"
            Tag.PACK -> "${holder(PackLocation.holderId[v])} | ${item(PackLocation.itemKeyId[v])} | Tail ${PackLocation.tail[v]}"
            Tag.PACK_ITEM -> "Pack ${PackSum.packId[v]} | Sum ${PackSum.sum[v]}"
            Tag.TOTAL -> "Total ${AccountRecord.total[v]}"
            Tag.WEAR -> "Wear ${Wear.before[v]} -> ${Wear.after[v]}"
            Tag.LEASE, Tag.BLOCK_LEASE -> "Job ${Lease.jobId[v]} | Since ${Lease.acquiredAt[v]}"
            Tag.PENDING -> "${Pending.delta[v]} ${item(Pending.itemKeyId[v])} | Job ${Pending.jobId[v]}" +
                    if (Pending.enderChest(v)) " | Ender chest" else ""

            Tag.ACTOR_KIND -> entityType(Scalar.asInt(v))
            else -> null
        }

        private fun holder(id: Int): String {
            if (id == 0) return "Nobody"
            val holder = runCatching { interning.resolveHolder(unit, id) }.getOrNull() ?: return "Holder#$id ?"
            return when (holder) {
                is HolderId.Player -> "Player#$id ${short(holder.uuid)}"
                is HolderId.PlayerStash -> "Player#$id ${short(holder.uuid)} Ender chest"
                is HolderId.Block -> "Container ${holder.x} ${holder.y} ${holder.z}"
                is HolderId.PlacedBlock -> "Placed block ${holder.x} ${holder.y} ${holder.z}"
                is HolderId.Entity -> "Entity ${short(holder.uuid)} inventory"
                is HolderId.ItemEntity -> "Dropped ${short(holder.uuid)}"
                else -> "$holder"
            }
        }

        private fun item(id: Int) = runCatching { name(interning.resolveItemKey(unit, id).material) }.getOrDefault("Item#$id ?")

        private fun block(id: Int) = runCatching { name(interning.resolveBlockData(unit, id).value) }.getOrDefault("Block#$id ?")

        private fun entityType(id: Int) =
            runCatching { name(interning.resolveEntityType(unit, id).value) }.getOrDefault("Type#$id ?")

        private fun name(key: String) = key.removePrefix("minecraft:").replaceFirstChar(Char::uppercase)

        private fun short(uuid: UUID) = uuid.toString().take(8)

        private fun uuid(rows: Rows, i: Int) = UUID(rows.uuidHigh?.get(i) ?: 0L, rows.uuidLow?.get(i) ?: 0L).toString()

        private fun extras(rows: Rows, i: Int): String {
            val size = (rows.beforeExtrasAt(i)?.size ?: 0) + (rows.afterExtrasAt(i)?.size ?: 0)
            return if (size == 0) "" else " (+$size B extras)"
        }

        private fun action(kind: Int) = ChronoKinds.action(kind).name.removePrefix("BLOCK_")

        private fun counter(id: Int) = if (id >= COUNTER_BASE) "${namespace(id - COUNTER_BASE)} IDs" else when (id) {
            1 -> "Lot"
            2 -> "Placement"
            3 -> "Txn"
            4 -> "Seq"
            5 -> "Rollback job"
            6 -> "Pending delivery"
            7 -> "Pack"
            8 -> "Import seq"
            else -> "#$id"
        }

        private fun namespace(id: Int) = when (id) {
            Keys.NS_ITEM_KEY.toInt() -> "Item"
            Keys.NS_HOLDER.toInt() -> "Holder"
            Keys.NS_WORLD.toInt() -> "World"
            Keys.NS_BLOCK_DATA.toInt() -> "Block"
            Keys.NS_ENTITY_TYPE.toInt() -> "Entity type"
            else -> "Namespace $id"
        }

        private fun title(value: Enum<*>) = value.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)

        private fun line(text: String) {
            out.append(text).append('\n')
        }

        private fun raw(write: Write) {
            hex("Key", write.key)
            write.value?.let { hex("Val", it) }
        }

        private fun hex(label: String, bytes: ByteArray) {
            if (bytes.isEmpty()) return line("$PAD$label (empty)")
            bytes.asList().chunked(HEX_PER_LINE).forEachIndexed { n, part ->
                val head = if (n == 0) label else "   "
                line("$PAD$head ${part.joinToString(" ") { "%02x".format(it) }}")
            }
        }
    }
}
