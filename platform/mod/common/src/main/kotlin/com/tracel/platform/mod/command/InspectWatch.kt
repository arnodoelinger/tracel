package com.tracel.platform.mod.command

import com.tracel.api.mod.place
import com.tracel.platform.common.lookup.Inspector
import com.tracel.platform.common.lookup.InspectorState
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity

/**
 * Turns the clicks of who has the inspector on into lookups.
 */
internal object InspectWatch {
    @Volatile
    var live: Inspecting? = null

    /**
     * Who has the inspector on, and what it shows them.
     */
    class Inspecting(val state: InspectorState, val inspector: Inspector)

    /**
     * Whether [player] has it on, so that whatever they do does not happen.
     */
    @JvmStatic
    fun refuses(player: ServerPlayer): Boolean {
        if (live?.state?.isActive(player.uuid) != true) return false
        // The client has already taken the item off its hand
        player.containerMenu.sendAllDataToRemote()
        return true
    }

    /**
     * Whether a click on the block [at] only asks about it.
     */
    @JvmStatic
    fun refuses(player: ServerPlayer, hand: InteractionHand, at: BlockPos): Boolean = asks(player, hand, at, null)

    /**
     * Whether a click on [entity] only asks about it.
     */
    @JvmStatic
    fun refuses(player: ServerPlayer, hand: InteractionHand, entity: Entity): Boolean =
        asks(player, hand, entity.blockPosition(), entity)

    /**
     * Whether a hit at the block [at] only asks about it.
     *
     * The client may have broken it already.
     */
    @JvmStatic
    fun refusesHit(player: ServerPlayer, at: BlockPos): Boolean {
        if (!refuses(player, InteractionHand.MAIN_HAND, at)) return false
        val level = player.level()
        player.connection.send(ClientboundBlockUpdatePacket(level, at))
        level.getBlockEntity(at)?.updatePacket?.let(player.connection::send)
        return true
    }

    fun left(player: ServerPlayer) {
        val now = live ?: return
        now.state.clear(player.uuid)
        now.inspector.forget(player.uuid)
    }

    private fun asks(player: ServerPlayer, hand: InteractionHand, at: BlockPos, entity: Entity?): Boolean {
        if (!refuses(player)) return false
        if (hand == InteractionHand.MAIN_HAND) {
            live?.inspector?.inspect(ModCaller(player.createCommandSourceStack()), player.level().place(at), entity?.uuid)
        }
        return true
    }
}
