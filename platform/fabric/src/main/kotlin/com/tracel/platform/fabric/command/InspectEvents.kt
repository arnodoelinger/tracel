package com.tracel.platform.fabric.command

import com.tracel.api.fabric.place
import com.tracel.platform.common.lookup.Inspector
import com.tracel.platform.common.lookup.InspectorState
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.EntityHitResult

/**
 * Turns the clicks of who has the inspector on into lookups. Nothing else happens then.
 *
 * Events cannot be taken back here, so they are registered once and ask [now] for what runs.
 */
internal class InspectEvents(private val now: () -> Inspecting?) {
    /**
     * Who has the inspector on, and what it shows them.
     */
    class Inspecting(val state: InspectorState, val inspector: Inspector)

    fun register() {
        AttackBlockCallback.EVENT.register { player, _, hand, at, _ -> clicked(player, hand, at) }
        UseBlockCallback.EVENT.register { player, _, hand, hit -> clicked(player, hand, hit.blockPos) }
        AttackEntityCallback.EVENT.register { player, _, _, entity, _: EntityHitResult? -> clicked(player, InteractionHand.MAIN_HAND, entity.blockPosition(), entity) }
        UseEntityCallback.EVENT.register { player, _, hand, entity, _: EntityHitResult? -> clicked(player, hand, entity.blockPosition(), entity) }
        UseItemCallback.EVENT.register { player, _, _ -> if (of(player) == null) InteractionResult.PASS else refused(player) }
        PlayerBlockBreakEvents.BEFORE.register { _, player, _, _, _ -> of(player) == null }
        ServerPlayConnectionEvents.DISCONNECT.register { gone, _ ->
            val inspecting = now() ?: return@register
            inspecting.state.clear(gone.player.uuid)
            inspecting.inspector.forget(gone.player.uuid)
        }
    }

    private fun of(player: Player): Inspecting? = now()?.takeIf { it.state.isActive(player.uuid) }

    private fun clicked(player: Player, hand: InteractionHand, at: BlockPos, entity: Entity? = null): InteractionResult {
        val inspecting = of(player) ?: return InteractionResult.PASS
        if (hand == InteractionHand.MAIN_HAND && player is ServerPlayer) {
            inspecting.inspector.inspect(FabricCaller(player.createCommandSourceStack()), player.level().place(at), entity?.uuid)
        }
        return refused(player)
    }

    // The client has already taken the item off its hand
    private fun refused(player: Player): InteractionResult {
        player.containerMenu.sendAllDataToRemote()
        return InteractionResult.FAIL
    }
}
