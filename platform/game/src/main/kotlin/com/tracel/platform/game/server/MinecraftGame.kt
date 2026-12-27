package com.tracel.platform.game.server

import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.server.Game
import com.tracel.platform.common.server.signText
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.block.traits
import com.tracel.platform.game.host
import com.tracel.platform.game.item.itemOf
import com.tracel.platform.game.item.material
import com.tracel.platform.game.item.stackOf
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.game.lines
import com.tracel.platform.game.signCodec
import net.minecraft.core.Registry
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.ai.attributes.DefaultAttributes
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import java.util.*

/**
 * What the game itself says.
 */
public open class MinecraftGame(private val server: MinecraftServer) : Game {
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

    override fun item(form: ByteArray): GameItem? = readStack(form)?.let(host::itemOf)

    override fun itemName(form: ByteArray): String? = readStack(form)?.customName?.string

    override fun keyOf(item: GameItem): ItemKey = host.stackOf(item).toItemKey()

    override fun signText(form: ByteArray): String? = runCatching {
        val sign = readStack(form)?.get(DataComponents.BLOCK_ENTITY_DATA)?.copyTagWithoutId() ?: return null
        signText(sign.side("front_text"), sign.side("back_text"))
    }.getOrNull()

    override fun blockTraits(data: String): Set<BlockTrait>? = BlockStates.of(data)?.traits

    override fun hangs(type: EntityTypeKey): Boolean =
        BuiltInRegistries.ENTITY_TYPE.at(type.value)?.create(server.overworld(), EntitySpawnReason.LOAD) is HangingEntity

    override fun lives(type: String): Boolean {
        val kind = BuiltInRegistries.ENTITY_TYPE.at(type) ?: return false
        return DefaultAttributes.hasSupplier(kind) && kind !== BuiltInRegistries.ENTITY_TYPE.at("armor_stand")
    }

    override fun wears(item: ItemKey): Boolean = itemOf(item)?.components()?.has(DataComponents.MAX_DAMAGE) == true

    private fun readStack(form: ByteArray): ItemStack? = runCatching { stackOf(form) }.getOrNull()

    private fun CompoundTag.side(name: String): List<String> {
        val written = get(name) ?: return emptyList()
        val ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE)
        val text = signCodec.parse(ops, written).getOrThrow()
        return text.lines.map { it.string }
    }

    // Some of them answer with a default for what they do not know
    private fun <T : Any> Registry<T>.at(id: String): T? =
        Identifier.tryParse(id)?.let { getOptional(it).orElse(null) }
}
