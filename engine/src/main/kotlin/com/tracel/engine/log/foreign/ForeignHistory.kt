package com.tracel.engine.log.foreign

import com.tracel.model.world.entity.EntityTypeKey
import java.util.*

/**
 * How far into a source an import got: the last row read of each of its tables,
 * in the order the importer keeps them, and what came out of them so far.
 */
public data class ImportMark(public val rows: List<Long>, public val records: Long)

/**
 * What an import has to fit into.
 *
 * @property ownSince when this store's own history starts; a foreign record from
 * then on is not taken
 * @property mark where the last import of the same source stopped
 */
public data class ImportRoom(public val ownSince: Long?, public val mark: ImportMark?)

/**
 * The store numbered its own history from one, so there is nowhere older history could go.
 */
public class NoRoomForImport : IllegalStateException("This database numbers its own history from the start.")

/**
 * Handles history from other plugins, filed under this one's.
 */
public interface ForeignHistory {
    /**
     * Makes sure there is room below our own history, and says how much of [source] is already in.
     */
    public suspend fun room(source: Long): ImportRoom

    /**
     * Files [records] in the order given, and notes that [source] was read up to [rows].
     * Both land together.
     *
     * @return how many records were written
     */
    public suspend fun append(source: Long, rows: List<Long>, records: List<ForeignRecord>): Int

    /**
     * The sequence number below which everything imported sits.
     */
    public suspend fun importedBelow(): Long

    /**
     * Writes down what [entity] was, for an import that learned it.
     */
    public suspend fun noteKind(entity: UUID, kind: EntityTypeKey)
}
