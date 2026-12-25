package com.tracel.platform.paper.command

import com.tracel.api.paper.place
import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.AddonFlag
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Region
import com.tracel.platform.paper.bukkit.command.resolvePlayerUuid
import com.tracel.platform.paper.bukkit.names.VANILLA_BLOCK_NAMES
import com.tracel.platform.paper.bukkit.names.VANILLA_ENTITY_NAMES
import com.tracel.platform.paper.bukkit.names.VANILLA_ITEM_NAMES
import com.tracel.platform.paper.features.addon.Extensions
import com.tracel.platform.paper.integration.worldguard.Regions
import net.kyori.adventure.audience.Audience
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.permissions.Permissible
import java.util.*

/**
 * The player who ran the command, `null` for the console.
 */
internal val Caller.player: Player? get() = (this as PaperCaller).sender as? Player

private const val NEAR_REGIONS = 3
private const val MATCHING_REGIONS = 10

/**
 * Whoever ran a command on `Paper`.
 */
internal class PaperCaller(val sender: CommandSender) : Caller {
    override val uuid: UUID? get() = (sender as? Player)?.uniqueId
    override val name: String get() = sender.name
    override val locale: Locale get() = (sender as? Player)?.locale() ?: Locale.ENGLISH
    override val place: BlockPlace? get() = (sender as? Player)?.location?.place

    override fun may(permission: Permission): Boolean = sender.has(permission)

    override fun audience(): Audience = sender
}

/**
 * This server, as commands ask about it.
 */
internal object PaperServer : GameServer {
    override val players: List<String> get() = Bukkit.getOnlinePlayers().map { it.name }
    override val worlds: List<String> get() = Bukkit.getWorlds().map { it.name }
    override val items: List<String> get() = VANILLA_ITEM_NAMES
    override val blocks: List<String> get() = VANILLA_BLOCK_NAMES
    override val entities: List<String> get() = VANILLA_ENTITY_NAMES
    override val flags: Collection<AddonFlag>
        get() = Extensions.live.flags.values.map { [flag, addon] -> AddonFlag(flag, addon) }
    override val hasRegions: Boolean get() = Regions.available

    override fun everyPlayer(): List<String> = Bukkit.getOfflinePlayers().mapNotNull { it.name }

    override fun player(name: String): UUID? = resolvePlayerUuid(name)

    override fun world(name: String): UUID? = Bukkit.getWorld(name)?.uid

    override fun worldName(world: UUID): String? = Bukkit.getWorld(world)?.name

    override fun region(name: String, caller: Caller): Region? = Regions.find(name, caller.player?.world)

    override fun regions(caller: Caller, typed: String): List<String> {
        val player = caller.player ?: return emptyList()
        return Regions.nearby(player, typed, if (typed.isEmpty()) NEAR_REGIONS else MATCHING_REGIONS)
    }
}

/**
 * Whether [this] holds [permission].
 */
fun Permissible.has(permission: Permission): Boolean = hasPermission(permission.node)
