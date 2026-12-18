package com.tracel.engine.rollback.composer

import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.Box
import com.tracel.engine.rollback.structure.followWorld
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.structure.StructurePlanner
import com.tracel.engine.rollback.survey.NO_MATERIAL
import com.tracel.engine.rollback.survey.awayFromAirToAir
import com.tracel.engine.rollback.survey.awayFromEntitiesGone
import com.tracel.engine.rollback.survey.censusCandidates
import com.tracel.engine.rollback.survey.planMaterial
import com.tracel.engine.rollback.survey.partnerRows
import com.tracel.engine.rollback.survey.withStructuralPartners
import com.tracel.engine.rollback.survey.withTrails
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.CompositeRollbackPlan
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.placedHolder
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldChange
import com.tracel.model.world.WorldId
import com.tracel.model.world.packCell
import com.tracel.model.world.unpackCellX
import com.tracel.model.world.unpackCellY
import com.tracel.model.world.unpackCellZ
import com.tracel.platform.common.collection.LongHashSet
import com.tracel.platform.common.geometry.chunkKey
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

public const val FULL_FLUSH_SECONDS: Int = 60
private const val FLUSH_ROUND_PAUSE_MILLIS = 50L

/**
 * Compose a plan.
 *
 * Newest-first linkage, older overwrite: earliest in-window source is home.
 */
public suspend fun RollbackComposer.planRollback(
    filter: LookupFilter,
    structure: Boolean,
    material: Boolean,
): Planned = coroutineScope {
    val wide = filter.copy(
        limit = Int.MAX_VALUE,
        offset = 0,
        excludedCauses = buildSet {
            addAll(filter.excludedCauses)
            add(CauseKind.ROLLBACK)
            add(CauseKind.INVOLUTION)
        },
    )

    val flushed = flushedFully()

    // Imported history is read-only
    val importedBelow = host.foreign.importedBelow()

    val importedRows = AtomicInteger()
    val ends = if (!structure) null else host.worldLog.ends(wide) { seq, action ->
        val old = seq < importedBelow
        if (old) importedRows.incrementAndGet()
        old || action == ActionKind.BLOCK_CLICK
    }
    val between = LongHashSet()
    val [matchedChanges, matchedTxns] = when {
        !structure && !material -> emptyList<WorldChange>() to emptyList()
        ends != null -> ends.entities to host.worldLog.queryTogether(host.log, wide, includeWorld = false).second
        else -> host.worldLog.queryTogether(
            transactions = host.log,
            filter = wide,
            includeWorld = structure,
            structureEnds = structure,
        ) { seq, action -> if (action != ActionKind.BLOCK_CLICK) between += seq }
    }

    // Nothing imported is the usual case, and then there is nothing to cut out of a few million rows
    val [changes, txns, imported] = if (importedBelow <= 0L) Triple(matchedChanges, matchedTxns, 0) else {
        val keptChanges = matchedChanges.filter { it.seq.raw >= importedBelow }
        val keptTxns = matchedTxns.filter { it.seq.raw >= importedBelow }
        Triple(
            keptChanges, keptTxns,
            (matchedChanges.size - keptChanges.size) + (matchedTxns.size - keptTxns.size) + importedRows.get(),
        )
    }

    // The census is a region tick per entity's region. It needs only the transactions, so it runs while the structure
    // half is planned instead of after it.
    val census = if (!material || txns.isEmpty()) null else censusCandidates(txns).takeIf { it.isNotEmpty() }?.let {
        async { worldCensus.vanishedEntities(it) }
    }

    // Partner cells: double containers, beds, doors and the like, other shit are two coords; "scope:" can land between
    // them and plan left-half only. Same filter, one extra cell.
    val partnered = when {
        !structure -> changes
        ends != null -> changes + partnerRows(ends.blocks, wide)
        changes.isEmpty() -> changes
        else -> withStructuralPartners(changes, wide)
    }

    // Entity trails (snow golem layers outside the "scope:").
    // A click left the block as it was; planning it would put that block back over whatever stands there now.
    val paired = (if (!structure || partnered.isEmpty()) partnered else withTrails(partnered, wide))
        .filterNot { (val seq, val action) -> action == ActionKind.BLOCK_CLICK || seq.raw < importedBelow }

    // Structure first, then material
    val outcome = when {
        !structure -> null
        ends != null -> StructurePlanner(host.rules).planEnds(ends.blocks, paired)
        else -> StructurePlanner(host.rules).planAll(paired)
    }

    // A filter that leaves something out leaves out what the world did next, too
    val followed = if (outcome == null || filter.leavesNothingOut()) null else {
        val picked = LongHashSet()
        ends?.seqs?.forEach { picked += it }
        for ((seq) in paired) picked += seq.raw
        between.forEach { picked += it }
        val steps = (outcome.create + outcome.destroy).filterIsInstance<StructureStep.SetBlock>()
        host.rules.followWorld(steps, historyUnder(steps, filter.since, importedBelow)) { it in picked }
    }
    val [gone, back] = followed?.steps.orEmpty()
        .partition { host.rules.isEmpty((it as StructureStep.SetBlock).target) }
    val create = (if (followed == null) outcome?.create else back + outcome?.create.orEmpty().filterNot { it is StructureStep.SetBlock })
        ?.inPlaceOrder() ?: emptyList()
    val destroy = (if (followed == null) outcome?.destroy else gone + outcome?.destroy.orEmpty().filterNot { it is StructureStep.SetBlock })
        ?.inPlaceOrder() ?: emptyList()
    val keepCargoOn = create.mapNotNullTo(HashSet()) { (it as? StructureStep.SpawnEntity)?.entity }
    val covered = if (!structure) null else Covered(create, destroy, host.liveHolders())
    (val plan, val target1 = target, val roots, val vanished, val witness, val placedAndUnreachable) = if (!material) NO_MATERIAL else planMaterial(txns, keepCargoOn, structure, covered, census)
    val vanishedCells = outcome?.emptyToEmpty ?: emptySet()
    val bornAndGone = outcome?.bornAndGone ?: emptySet()
    val target = target1.awayFromAirToAir(vanishedCells).awayFromEntitiesGone(bornAndGone)
    val columns = ends?.seqs ?: LongArray(0)
    val absorbed = followed?.taken.orEmpty()
    val taken = LongArray(columns.size + paired.size + txns.size + between.size + absorbed.size)
    columns.copyInto(taken)
    var n = columns.size
    for ((seq) in paired) taken[n++] = seq.raw
    for (txn in txns) taken[n++] = txn.seq.raw
    between.forEach { if (it >= importedBelow) taken[n++] = it }
    for (seq in absorbed) taken[n++] = seq
    Planned(
        composite = CompositeRollbackPlan(create, plan, destroy),
        target = target,
        roots = roots,
        vanished = vanished,
        witness = witness,
        flushed = flushed,
        placedAndUnreachable = placedAndUnreachable,
        targetTimeMillis = filter.since,
        structural = structure,
        covered = covered,
        imported = imported,
        taken = if (n == taken.size) taken else taken.copyOf(n),
        asItStood = filter.region?.takeIf { structure && imported == 0 && filter.leavesNothingOut() },
    )
}

/**
 * Block steps in the order they sit in the world: world by world, chunk by chunk, bottom up;
 * the rest after them.
 *
 * The planner hands blocks over in that order already, so the usual call only looks.
 */
public fun List<StructureStep>.inPlaceOrder(): List<StructureStep> {
    if (size < 2) return this
    if (blocksInPlace()) {
        val firstOther = indexOfFirst { it !is StructureStep.SetBlock }
        if (firstOther < 0 || subList(firstOther, size).none { it is StructureStep.SetBlock }) return this
        return partition { it is StructureStep.SetBlock }.let { (val first, val second) -> first + second }
    }
    val byWorld = LinkedHashMap<WorldId, HashMap<Long, ArrayList<StructureStep.SetBlock>>>()
    val others = ArrayList<StructureStep>()
    for (step in this) {
        if (step !is StructureStep.SetBlock) {
            others += step
            continue
        }
        byWorld.getOrPut(step.at.world) { HashMap() }.getOrPut(chunkOrder(step.at.x, step.at.z)) { ArrayList() } += step
    }
    val out = ArrayList<StructureStep>(size)
    for (chunks in byWorld.values) {
        val keys = chunks.keys.toLongArray().also { it.sort() }
        for (key in keys) {
            val inChunk = chunks.getValue(key)
            inChunk.sortBy { inChunkOrder(it.at.x, it.at.y, it.at.z) }
            out += inChunk
        }
    }
    out += others
    return out
}

private class Covered(
    private val create: List<StructureStep>,
    private val destroy: List<StructureStep>,
    private val live: Set<HolderId>,
) : AbstractSet<HolderId>() {
    private val cells by lazy {
        val byWorld = HashMap<WorldId, LongHashSet>()
        for (steps in arrayOf(create, destroy)) for (step in steps) {
            val at = (step as? StructureStep.SetBlock)?.at ?: continue
            val key = packCell(at.x, at.y, at.z)
            if (exact(key, at)) byWorld.getOrPut(at.world) { LongHashSet() } += key
        }
        byWorld
    }

    private val rest by lazy {
        val holders = HashSet<HolderId>()
        for (steps in arrayOf(create, destroy)) for (step in steps) {
            val at = (step as? StructureStep.SetBlock)?.at
            if (at == null || !exact(packCell(at.x, at.y, at.z), at)) holders += step.placedHolder()
        }
        holders
    }

    private val all by lazy { (create.asSequence() + destroy.asSequence()).mapTo(HashSet()) { it.placedHolder() } + live }

    override val size: Int get() = all.size

    override fun iterator(): Iterator<HolderId> = all.iterator()

    override fun contains(element: HolderId): Boolean {
        if (element in live || element in rest) return true
        val at = (element as? HolderId.PlacedBlock)?.pos ?: return false
        val key = packCell(at.x, at.y, at.z)
        return exact(key, at) && cells[at.world]?.contains(key) == true
    }

    private fun exact(key: Long, at: BlockPos): Boolean =
        unpackCellX(key) == at.x && unpackCellY(key) == at.y && unpackCellZ(key) == at.z
}

private suspend fun RollbackComposer.historyUnder(
    steps: List<StructureStep.SetBlock>,
    since: Long?,
    importedBelow: Long,
): List<WorldChange> = steps.groupBy { it.at.world }.flatMap { [world, inWorld] ->
    val box = Box(
        minX = inWorld.minOf { it.at.x },
        maxX = inWorld.maxOf { it.at.x },
        minY = inWorld.minOf { it.at.y } - 1,
        maxY = inWorld.maxOf { it.at.y },
        minZ = inWorld.minOf { it.at.z },
        maxZ = inWorld.maxOf { it.at.z },
    )
    val region = LookupRegion(
        world = world,
        minTileX = box.minX shr TILE_SHIFT,
        maxTileX = box.maxX shr TILE_SHIFT,
        minTileZ = box.minZ shr TILE_SHIFT,
        maxTileZ = box.maxZ shr TILE_SHIFT,
        box = box,
    )
    host.worldLog.query(LookupFilter(since = since, region = region, limit = Int.MAX_VALUE))
        .filter { it.seq.raw >= importedBelow }
}

private fun List<StructureStep>.blocksInPlace(): Boolean {
    val seen = ArrayList<WorldId>(2)
    var chunk = Long.MIN_VALUE
    var cell = Int.MIN_VALUE
    for (step in this) {
        if (step !is StructureStep.SetBlock) continue
        (val world, val x, val y, val z) = step.at
        if (seen.lastOrNull() != world) {
            if (world in seen) return false
            seen += world
            chunk = Long.MIN_VALUE
            cell = Int.MIN_VALUE
        }
        val nextChunk = chunkOrder(x, z)
        val nextCell = inChunkOrder(x, y, z)
        if (nextChunk < chunk || nextChunk == chunk && nextCell < cell) return false
        chunk = nextChunk
        cell = nextCell
    }
    return true
}

private fun chunkOrder(x: Int, z: Int): Long = chunkKey(x, z) xor 0x80000000L

private fun inChunkOrder(x: Int, y: Int, z: Int): Int = (y shl 8) or ((z and 15) shl 4) or (x and 15)

private fun LookupFilter.leavesNothingOut(): Boolean =
    holders.isEmpty() && excludedHolders.isEmpty() && materials.isEmpty() && blockMaterials.isEmpty() && match == null &&
            causes.isEmpty() && worldCauses.isNullOrEmpty() && excludedCauses.isEmpty() && actions.isEmpty() &&
            entityTypes.isEmpty() && excludedEntityTypes.isEmpty() && excludedActions.isEmpty() &&
            excludedMaterials.isEmpty() && excludedBlockMaterials.isEmpty() && excludedItemKeys.isEmpty() &&
            until == null && (world == null || world == region?.world)

private suspend fun RollbackComposer.flushedFully(): Boolean {
    val deadline = System.currentTimeMillis() + FULL_FLUSH_SECONDS * 1_000L
    while (!host.flushCapture()) {
        if (System.currentTimeMillis() >= deadline) return false
        delay(FLUSH_ROUND_PAUSE_MILLIS.milliseconds)
    }
    return true
}
