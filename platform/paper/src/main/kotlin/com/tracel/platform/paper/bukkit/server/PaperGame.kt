package com.tracel.platform.paper.bukkit.server

import com.tracel.api.item.GameItem
import com.tracel.api.paper.game
import com.tracel.api.paper.stack
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.history.signText
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.server.Game
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.cartridges.cargo.containerBlockNamed
import com.tracel.platform.paper.cartridges.fluid.bubbleDrag
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import com.tracel.platform.paper.cartridges.nature.growsWithTrees
import com.tracel.platform.paper.cartridges.nature.isHugeMushroom
import com.tracel.platform.paper.cartridges.nature.isLog
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Registry
import org.bukkit.Tag
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.Sign
import org.bukkit.block.data.Ageable
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.AmethystCluster
import org.bukkit.block.data.type.BubbleColumn
import org.bukkit.block.data.type.Leaves
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.SculkVein
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.block.sign.Side
import org.bukkit.entity.Hanging
import org.bukkit.entity.LeashHitch
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import java.util.*

/**
 * [Game] of `Paper`.
 */
internal object PaperGame : Game {
    private val blocksByItem: Map<Material, Set<String>> by lazy {
        val out = HashMap<Material, MutableSet<String>>()
        for (block in Material.entries) {
            if (block.isLegacy || !block.isBlock) continue
            val item = runCatching { block.createBlockData().placementMaterial }.getOrNull() ?: continue
            out.getOrPut(item) { HashSet() } += block.key.toString()
        }
        out
    }

    override fun playerName(player: UUID): String? = Bukkit.getOfflinePlayer(player).name

    override fun itemTranslation(id: String): String? = keyOf(id)?.let { Registry.MATERIAL.get(it)?.translationKey() }

    override fun entityTranslation(id: String): String? = keyOf(id)?.let { Registry.ENTITY_TYPE.get(it)?.translationKey() }

    override fun effectTranslation(id: String): String? = keyOf(id)?.let { Registry.MOB_EFFECT.get(it)?.translationKey() }

    override fun material(name: String): Pair<String, Set<String>>? {
        val material = Material.matchMaterial(name.lowercase()) ?: return null
        val item = when {
            material.isItem -> material
            else -> runCatching { material.createBlockData().placementMaterial }.getOrNull()?.takeIf { it.isItem }
                ?: material
        }
        val itself = if (material.isBlock) setOf(material.key.toString()) else emptySet()
        return item.name to blocksByItem[item].orEmpty() + itself
    }

    override fun item(form: ByteArray): GameItem? = stackOf(form)?.game

    override fun itemName(form: ByteArray): String? = stackOf(form)?.itemMeta?.displayName()?.let(::plain)

    override fun keyOf(item: GameItem): ItemKey = item.stack.toItemKey()

    override fun signText(form: ByteArray): String? = runCatching {
        val sign = (stackOf(form)?.itemMeta as? BlockStateMeta)?.blockState as? Sign ?: return null
        signText(sign.lines(Side.FRONT), sign.lines(Side.BACK))
    }.getOrNull()

    override fun blockTraits(data: String): Set<BlockTrait>? {
        val state = BlockDataCache.of(data) ?: return null
        val block = state.material
        val breaks = state.pistonMoveReaction == PistonMoveReaction.BREAK
        val wet = state as? Waterlogged
        val fluid = block == Material.WATER || block == Material.LAVA
        val has = mapOf(
            BlockTrait.AIR to block.isAir,
            BlockTrait.SOLID to block.isSolid,
            BlockTrait.FALLS to block.hasGravity(),
            BlockTrait.REPLACEABLE to state.isReplaceable,
            BlockTrait.WATER to (block == Material.WATER),
            BlockTrait.LAVA to (block == Material.LAVA),
            BlockTrait.BUBBLES to (state is BubbleColumn),
            BlockTrait.WATERED to (wet != null),
            BlockTrait.WATERLOGGED to (wet?.isWaterlogged == true),
            BlockTrait.FLOWING to (fluid && (state as Levelled).level != 0),
            BlockTrait.PUSHES_BUBBLES to (block.bubbleDrag() == false),
            BlockTrait.PULLS_BUBBLES to (block.bubbleDrag() == true),
            BlockTrait.FIRE to block.isFireBlock(),
            BlockTrait.SNOW to Tag.SNOW.isTagged(block),
            BlockTrait.LOG to block.isLog(),
            BlockTrait.LEAVES to (state is Leaves),
            BlockTrait.TREE to block.growsWithTrees(),
            BlockTrait.MUSHROOM to block.isHugeMushroom(),
            BlockTrait.EARTH to Tag.SUBSTRATE_OVERWORLD.isTagged(block),
            BlockTrait.YIELDS to Tag.REPLACEABLE_BY_TREES.isTagged(block),
            BlockTrait.GROWS to (state.grows || breaks && (state.isRandomlyTicked || !block.isItem)),
            BlockTrait.SOIL to (Tag.SUPPORTS_VEGETATION.isTagged(block) || Tag.NYLIUM.isTagged(block) ||
                    block == Material.DIRT_PATH || block == Material.NETHERRACK),
            BlockTrait.HOLDS_ITEMS to containerBlockNamed(data),
            BlockTrait.PUSHED to (state is TechnicalPiston && state !is PistonHead),
        )
        return has.filterValues { it }.keys
    }

    // A leash knot sits in the fence itself
    override fun hangs(type: EntityTypeKey): Boolean =
        keyOf(type.value)?.let { Registry.ENTITY_TYPE.get(it)?.entityClass }
            ?.let { Hanging::class.java.isAssignableFrom(it) && !LeashHitch::class.java.isAssignableFrom(it) } == true

    override fun wears(item: ItemKey): Boolean = (Material.getMaterial(item.material)?.maxDurability ?: 0) > 0

    // Buds, spikes and melons have an item and never tick, and ice does not break when pushed
    private val BlockData.grows: Boolean
        get() = this is Ageable || this is AmethystCluster || this is SculkVein || material == Material.SCULK ||
                "vertical_direction=" in asString || isRandomlyTicked && material.asBlockType()?.slipperiness ?: 0f > 0.9f ||
                isOccluding && this !is Directional && pistonMoveReaction == PistonMoveReaction.BREAK

    private fun stackOf(form: ByteArray): ItemStack? = runCatching { ItemStack.deserializeBytes(form) }.getOrNull()

    private fun keyOf(id: String): NamespacedKey? = NamespacedKey.fromString(id)

    private fun plain(text: Component): String = PlainTextComponentSerializer.plainText().serialize(text)

    private fun Sign.lines(side: Side): List<String> = getSide(side).lines().map(::plain)
}
