package com.tracel.api.history

import com.tracel.api.Unstable
import org.bukkit.World
import java.util.*

/**
 * What the admin has `Tracel` write down, so that an empty answer can be told from
 * something that was never logged.
 *
 * It is how things are now: history may be older than the setting.
 *
 * @since 1.0.x
 */
@Unstable
public interface LoggingRules {
    /**
     * Blocks kept out of history, as `minecraft:stone`.
     */
    public val ignoredBlocks: Set<String>

    /**
     * Items kept out of history, as `minecraft:stone`.
     */
    public val ignoredItems: Set<String>

    /**
     * Whether records of [kind] are written in this world.
     */
    public fun World.logs(kind: RecordKind): Boolean

    /**
     * Whether what [player] does is kept out of history.
     */
    public fun isIgnored(player: UUID): Boolean
}
