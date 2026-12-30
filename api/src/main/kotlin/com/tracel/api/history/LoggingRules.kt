package com.tracel.api.history

import java.util.*

/**
 * What the admin has `Tracel` write down, so that an empty answer can be told from
 * something that was never logged.
 *
 * It is how things are now: history may be older than the setting.
 *
 * The admin sets it in [`[logging]`](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#311-logging)
 * of the config.
 *
 * @since 1.0.x
 */
public interface LoggingRules {
    /**
     * Blocks kept out of history, as e.g., `minecraft:stone`.
     *
     * `ignored-blocks` in `config.toml`.
     */
    public val ignoredBlocks: Set<String>

    /**
     * Items kept out of history, as e.g., `minecraft:stone`.
     *
     * `ignored-items` in `config.toml`.
     */
    public val ignoredItems: Set<String>

    /**
     * Whether records of [kind] are written in [world].
     *
     * @param world ID of the world.
     * @param kind the kind of record.
     */
    public fun logs(world: UUID, kind: RecordKind): Boolean

    /**
     * Whether what [player] does is kept out of history.
     *
     * `ignored-players` in `config.toml`.
     *
     * @param player ID of the player.
     */
    public fun isIgnored(player: UUID): Boolean
}
