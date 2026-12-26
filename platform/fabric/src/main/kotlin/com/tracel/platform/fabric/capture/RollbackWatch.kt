package com.tracel.platform.fabric.capture

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.lookup.InspectorState
import com.tracel.platform.common.rollback.items.MaterialRestorer
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.scrub.Scrubs
import com.tracel.platform.fabric.capture.items.holder
import com.tracel.platform.fabric.capture.items.holderAt
import com.tracel.platform.fabric.server.FabricTicks
import com.tracel.platform.fabric.server.worldId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.block.BaseFireBlock
import java.util.UUID

private val POCKETS = setOf(Action.SWAP_ITEM_WITH_OFFHAND, Action.DROP_ITEM, Action.DROP_ALL_ITEMS)

private const val JOIN_SETTLE_TICKS = 20L
private const val RESPAWN_SETTLE_TICKS = 2L

/**
 * Where the mixins ask whether a running rollback, or a scrub, lets something happen.
 */
internal object RollbackWatch {
    @Volatile
    var live: Watching? = null

    /**
     * What a rollback holds still, and who has to hear of the world.
     */
    class Watching(
        val scope: CoroutineScope,
        val frozen: FreezeGuard,
        val fluids: FluidFreeze,
        val world: SelfManagedWorldGuard,
        val scrubs: Scrubs,
        val inspectors: InspectorState,
        val restorer: MaterialRestorer,
        val structure: StructureRestorer,
        val rollbacks: RollbackFeature,
    )

    fun register() {
        ServerPlayConnectionEvents.JOIN.register { connection, _, _ ->
            val player = connection.player.uuid
            deliver(player)
            FabricTicks.after(JOIN_SETTLE_TICKS) { live?.run { val _ = scope.launch { structure.rescueJoined(player) } } }
        }
        ServerPlayConnectionEvents.DISCONNECT.register { gone, _ -> live?.scrubs?.drop(gone.player.uuid) }
        ServerPlayerEvents.AFTER_RESPAWN.register { before, player, _ ->
            FabricTicks.after(RESPAWN_SETTLE_TICKS) { deliver(player.uuid) }
            if (before.level() !== player.level()) live?.scrubs?.drop(player.uuid)
        }
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, _, _ -> live?.scrubs?.drop(player.uuid) }
    }

    /**
     * Whether a rollback is moving what [holder] has.
     */
    fun frozen(holder: HolderId?): Boolean = holder != null && live?.frozen?.isFrozen(holder) == true

    @JvmStatic
    fun frozen(level: Level, at: BlockPos): Boolean = level is ServerLevel && live != null && frozen(level.holderAt(at))

    /**
     * Whether the block [at] is one a rollback puts back right now.
     */
    @JvmStatic
    fun held(level: LevelAccessor, at: BlockPos): Boolean {
        val fluids = live?.fluids ?: return false
        return level is ServerLevel && fluids.holds(level.worldId, at.x, at.y, at.z)
    }

    /**
     * Whether the fluid [from] here must not move [to] there yet. It is woken once it may.
     */
    @JvmStatic
    fun dams(level: LevelAccessor, from: BlockPos, to: BlockPos): Boolean {
        if (!held(level, from) && !held(level, to)) return false
        stir(level as ServerLevel, from)
        return true
    }

    /**
     * Whether the world must leave the block [at] alone: nothing flows, melts, burns
     * or dries up there.
     */
    @JvmStatic
    fun keeps(level: Level, at: BlockPos): Boolean {
        if (!held(level, at) || live?.world?.isRestoring == true) return false
        if (Acting.acts.firstOrNull() === Act.Drinking) return true
        val own = when (val act = Acting.main) {
            is Act.FluidTurn -> act.at
            is Act.BlockTurn if (act.state.isRandomlyTicking || act.state.block is BaseFireBlock) -> act.at
            Act.Weather -> null
            else -> return false
        }
        if (own == at) stir(level as ServerLevel, at)
        return true
    }

    /**
     * The world was saved, and with it what rollbacks did.
     */
    @JvmStatic
    fun saved(level: ServerLevel) {
        if (level !== level.server.overworld()) return
        live?.run { val _ = scope.launch { rollbacks.recovery.worldSaved() } }
    }

    /**
     * Whether [player] may not click in their menu now.
     */
    @JvmStatic
    fun refusesClick(player: ServerPlayer): Boolean {
        if (live == null || !player.level().server.isSameThread) return false
        val menu = player.containerMenu
        val stuck = frozen(HolderId.Player(player.uuid)) ||
                menu.slots.any { it.container !== player.inventory && frozen(it.container.holder(player.uuid)) }
        if (stuck) menu.sendAllDataToRemote()
        return stuck
    }

    /**
     * Whether the key [player] pressed is not for the game: it is one of a scrub,
     * or their pockets are frozen. The inspector still answers while they scrub.
     */
    @JvmStatic
    fun refusesKey(player: ServerPlayer, key: Action, sequence: Int): Boolean {
        val now = live ?: return false
        if (!player.level().server.isSameThread) return false
        val scrub = now.scrubs.of(player.uuid)
        val pockets = key in POCKETS
        if (scrub == null && !(pockets && frozen(HolderId.Player(player.uuid)))) return false
        when {
            scrub == null -> Unit
            key == Action.SWAP_ITEM_WITH_OFFHAND -> scrub.toggle()
            pockets -> now.scrubs.end(player.uuid)
            else -> scrub.touched()
        }
        if (!pockets && now.inspectors.isActive(player.uuid)) return false
        if (pockets) player.inventoryMenu.sendAllDataToRemote() else player.connection.ackBlockChangesUpTo(sequence)
        return true
    }

    /**
     * Whether [player] scrubs, and their click with [sequence] goes nowhere.
     */
    @JvmStatic
    fun refusesTouch(player: ServerPlayer, sequence: Int): Boolean {
        val scrub = scrubOf(player) ?: return false
        scrub.touched()
        if (live?.inspectors?.isActive(player.uuid) == true) return false
        if (sequence > 0) player.connection.ackBlockChangesUpTo(sequence)
        player.inventoryMenu.sendAllDataToRemote()
        return true
    }

    /**
     * Whether [player] scrubs, and so did not turn the wheel to [slot].
     */
    @JvmStatic
    fun refusesWheel(player: ServerPlayer, slot: Int): Boolean {
        val scrub = scrubOf(player) ?: return false
        scrub.scroll(slot, player.isShiftKeyDown)
        player.connection.send(ClientboundSetHeldSlotPacket(player.inventory.selectedSlot))
        return true
    }

    /**
     * [player] was sent the chunk ([x], [z]).
     */
    @JvmStatic
    fun sent(player: ServerPlayer, x: Int, z: Int) {
        live?.scrubs?.of(player.uuid)?.sent(x, z)
    }

    private fun scrubOf(player: ServerPlayer) =
        live?.takeIf { player.level().server.isSameThread }?.scrubs?.of(player.uuid)

    private fun stir(level: ServerLevel, at: BlockPos) {
        live?.fluids?.stir(level.worldId, at.x, at.y, at.z)
    }

    private fun deliver(player: UUID) {
        live?.run { val _ = scope.launch { restorer.deliver(player) } }
    }
}
