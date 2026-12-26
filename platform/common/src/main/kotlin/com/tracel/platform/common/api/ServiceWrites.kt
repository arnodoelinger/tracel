package com.tracel.platform.common.api

import com.tracel.api.actor.Actor
import com.tracel.api.addon.AddonRecorder
import com.tracel.api.addon.BlockBatch
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.WriteError
import com.tracel.engine.capture.Deed
import com.tracel.engine.common.io.failed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.foreign.ForeignSteps
import com.tracel.engine.rollback.foreign.apply.ForeignReconciler
import com.tracel.engine.rollback.job.RolledRecords
import com.tracel.platform.common.addon.AddonWrites
import com.tracel.platform.common.addon.BoundHolder
import com.tracel.platform.common.addon.Extensions
import com.tracel.platform.common.addon.Owned
import com.tracel.platform.common.api.Capabilities
import com.tracel.platform.common.capture.EditBuffer
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.history.ActorHolders
import com.tracel.platform.common.history.ApiConversions
import com.tracel.platform.common.rollback.ForeignRestorer
import com.tracel.platform.common.rollback.items.totals
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.util.runtime.Warnings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.*
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("TracelAddons")

private const val MAX_BATCH = 4_000

/**
 * [AddonWrites] over the running plugin's capture.
 */
public class ServiceWrites(
    private val server: LiveServer,
    private val scope: CoroutineScope,
    private val rolledRecords: RolledRecords,
    private val foreignSteps: ForeignSteps,
    private val pending: PendingCaptures,
    private val blocks: BlockWriting,
    private val material: MaterialCapture,
    private val pockets: (UUID) -> Pockets?,
    private val foreignRestorer: ForeignRestorer,
    private val capabilities: Capabilities,
    private val extensions: Extensions,
    private val running: () -> Boolean,
) : AddonWrites {
    override fun recorder(addon: String, owned: Owned): AddonRecorder = Recorder(owned)

    private val reconciler = ForeignReconciler(
        rolledRecords::of, foreignSteps::ofKind, foreignSteps::told, scope,
        foreignRestorer::tell,
    )

    override fun reconcile(kind: String) {
        scope.launch { reconciler.reconcileKind(kind) }
    }

    override suspend fun record(
        addon: String,
        name: NamespacedName,
        text: String,
        by: Actor?,
        at: BlockPlace?,
    ): Res<Unit, WriteError> = with(capabilities.attribution(addon, running)) { record(name, by, at, text) }

    private fun BoundHolder.inside(): Map<ItemKey, Long>? = read()?.mapNotNull { it?.let(server::stack) }?.totals()

    private inline fun booking(what: String, work: () -> Unit) {
        try {
            work()
        } catch (failure: Throwable) {
            Warnings.once(logger, "addon-book:$what") { "Could not $what ($failure)." }
            logger.failed("Could not $what", failure, level = Level.FINE)
        }
    }

    private inner class Recorder(private val owned: Owned) : AddonRecorder {
        override fun <T> watching(holder: ItemHolder.Custom, player: UUID?, action: () -> T): T {
            val id = HolderId.Custom(holder.kind.toString(), holder.id)
            val bound = checkNotNull(extensions.holder(id)) {
                "${holder.kind} ${holder.id} is not a holder anyone registered, or its ID no longer decodes."
            }
            val online = player?.let { checkNotNull(pockets(it)) { "Player $it is not online." } }
            val at = online?.at ?: bound.place?.let(ApiConversions::pos)
            booking("read ${holder.kind} before a move.") {
                bound.inside()?.let { material.opened(Deed(CauseKind.NATURAL, at = at), id, it, true) }
            }
            val result = action()
            booking("write down a move in ${holder.kind}") {
                val after = bound.inside().orEmpty()
                if (online != null) {
                    material.reads.reconcile(online, listOf(Watched(id, after)))
                } else {
                    material.reads.reconcile(Deed(CauseKind.PLUGIN, at = at), id, after)
                }
            }
            return result
        }

        override fun batch(by: Actor): BlockBatch {
            val signer = ActorHolders.writer(by, signer = null).getOrElse { error(it.toString()) }
            return owned.own(Batch(signer))
        }
    }

    private inner class Batch(private val by: HolderId) : BlockBatch {
        private val buffers = LinkedHashMap<UUID, EditBuffer>()
        private var noted = 0
        private var ticket: Long? = null
        private var since = 0L
        private var closed = false

        override fun block(place: BlockPlace, before: String, after: String) {
            val full = synchronized(this) {
                if (closed) return
                if (ticket == null) {
                    ticket = pending.owed()
                    since = System.currentTimeMillis()
                }
                buffers.getOrPut(place.world) { EditBuffer(WorldId(place.world)) }
                    .note(place.x, place.y, place.z, shape(before), shape(after))
                ++noted >= MAX_BATCH
            }
            if (full) flush()
        }

        override fun flush() {
            val drained: List<Pair<WorldId, Map<ActionKind, List<BlockEdit>>>>
            val owed: Long
            val at: Long
            synchronized(this) {
                owed = ticket ?: return
                drained = buffers.map { [world, buffer] -> WorldId(world) to buffer.drain() }
                at = since
                ticket = null
                noted = 0
            }
            try {
                for ([world, batch] in drained) {
                    for ([action, edits] in batch) blocks(action, CauseKind.PLUGIN, by, world, edits, at)
                }
            } catch (failure: Throwable) {
                logger.failed("Addon block batch could not be written", failure)
            } finally {
                pending.done(owed)
            }
        }

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
            }
            flush()
        }

        private fun shape(state: String) = BlockShape(BlockDataKey(state))
    }
}

private class Watched(override val holder: HolderId, private val totals: Map<ItemKey, Long>) : Stock {
    override fun totals() = totals
}
