package com.tracel.platform.common.command.tree

import com.tracel.api.addon.QueryFlag
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.api.addon.Extensions
import net.kyori.adventure.audience.ForwardingAudience
import java.util.*

/**
 * What a command needs the right to, by its permission node. Unless someone decided otherwise,
 * operators have every one of them, and the rest only what is [free].
 */
public enum class Permission(public val node: String, public val free: Boolean = false) {
    LOOKUP("tracel.lookup"),
    INSPECT("tracel.inspect", true),
    NEAR("tracel.near"),
    INVENTORY("tracel.inventory"),
    PRESET("tracel.preset", true),
    PRESET_GLOBAL("tracel.preset.global"),
    ROLLBACK("tracel.rollback"),
    STATUS("tracel.status"),
    DATA("tracel.data"),
    DEVELOPER("tracel.developer"),
}

/**
 * Whoever ran the command: a player, or the console.
 */
public interface Caller : ForwardingAudience.Single {
    public val uuid: UUID? // null for console
    public val name: String
    public val locale: Locale
    public val place: BlockPlace? // null for console

    public fun may(permission: Permission): Boolean
}

/**
 * A region another plugin keeps, as a command sees it.
 */
public interface Region {
    public val id: String
    public val world: UUID
    public val area: LookupArea
    public val exact: Boolean
}

/**
 * A flag an addon registered, and the addon it came from.
 */
public class AddonFlag(public val flag: QueryFlag, public val addon: String)

/**
 * What commands ask the server they run on. One per platform.
 */
public interface GameServer {
    public val players: List<String>
    public val worlds: List<String>
    public val items: List<String>
    public val blocks: List<String>
    public val entities: List<String>
    public val flags: Collection<AddonFlag> get() = Extensions.live.addonFlags
    public val hasRegions: Boolean // Whether there is a plugin with regions at all

    public fun everyPlayer(): List<String>

    public fun player(name: String): UUID?

    public fun world(name: String): UUID?

    public fun worldName(world: UUID): String?

    public fun region(name: String, caller: Caller): Region?

    public fun regions(caller: Caller, typed: String): List<String>
}
