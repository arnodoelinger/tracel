package com.tracel.platform.fabric.server

import com.tracel.api.fabric.game
import com.tracel.api.fabric.stack
import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.history.signText
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.server.Game
import com.tracel.platform.fabric.item.itemOf
import com.tracel.platform.fabric.item.material
import com.tracel.platform.fabric.item.stackOf
import com.tracel.platform.fabric.item.toItemKey
import com.tracel.platform.fabric.live.BlockStates
import com.tracel.platform.fabric.live.traits
import net.minecraft.core.Registry
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.SignText
import java.util.*

/**
 * [Game] of `Fabric`.
 */
internal class FabricGame(private val server: MinecraftServer) : Game {
    private val blocksByItem: Map<Item, Set<String>> by lazy {
        BuiltInRegistries.BLOCK.groupBy(Block::asItem).filterKeys { it !== Items.AIR }
            .mapValues { [_, blocks] -> blocks.mapTo(HashSet()) { BuiltInRegistries.BLOCK.getKey(it).toString() } }
    }

    override fun playerName(player: UUID): String? =
        server.playerList.getPlayer(player)?.gameProfile?.name
            ?: server.services().nameToIdCache().get(player).orElse(null)?.name

    override fun itemTranslation(id: String): String? =
        BuiltInRegistries.ITEM.at(id)?.descriptionId ?: BuiltInRegistries.BLOCK.at(id)?.descriptionId

    override fun entityTranslation(id: String): String? = BuiltInRegistries.ENTITY_TYPE.at(id)?.descriptionId

    override fun effectTranslation(id: String): String? = BuiltInRegistries.MOB_EFFECT.at(id)?.descriptionId

    override fun material(name: String): Pair<String, Set<String>>? {
        val id = name.lowercase()
        val block = BuiltInRegistries.BLOCK.at(id)
        val item = BuiltInRegistries.ITEM.at(id) ?: block?.asItem()?.takeUnless { it === Items.AIR }
        if (item == null && block == null) return null
        val itself = setOfNotNull(block?.let { BuiltInRegistries.BLOCK.getKey(it).toString() })
        val known = item?.material ?: id.substringAfter(':').uppercase()
        return known to blocksByItem[item].orEmpty() + itself
    }

    override fun item(form: ByteArray): GameItem? = readStack(form)?.game

    override fun itemName(form: ByteArray): String? = readStack(form)?.customName?.string

    override fun keyOf(item: GameItem): ItemKey = item.stack.toItemKey()

    override fun signText(form: ByteArray): String? = runCatching {
        val sign = readStack(form)?.get(DataComponents.BLOCK_ENTITY_DATA)?.copyTagWithoutId() ?: return null
        signText(sign.side("front_text"), sign.side("back_text"))
    }.getOrNull()

    override fun blockTraits(data: String): Set<BlockTrait>? = BlockStates.of(data)?.traits

    override fun hangs(type: EntityTypeKey): Boolean =
        BuiltInRegistries.ENTITY_TYPE.at(type.value)?.create(server.overworld(), EntitySpawnReason.LOAD) is HangingEntity

    override fun wears(item: ItemKey): Boolean = itemOf(item)?.components()?.has(DataComponents.MAX_DAMAGE) == true

    private fun readStack(form: ByteArray): ItemStack? = runCatching { stackOf(form) }.getOrNull()

    private fun CompoundTag.side(name: String): List<String> {
        val written = get(name) ?: return emptyList()
        val ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE)
        //? if >=26.3 {
        val text = SignText.CODEC.parse(ops, written).getOrThrow()
        //?} else {
        /*val text = SignText.DIRECT_CODEC.parse(ops, written).getOrThrow()
        *///?}
        return text.getMessages(false).map { it.string }
    }

    // Some of them answer with a default for what they do not know
    private fun <T : Any> Registry<T>.at(id: String): T? =
        Identifier.tryParse(id)?.let { getOptional(it).orElse(null) }
}
