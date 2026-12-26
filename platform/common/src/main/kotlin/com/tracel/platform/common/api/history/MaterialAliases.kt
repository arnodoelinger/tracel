package com.tracel.platform.common.api.history

import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.server.game

/**
 * One name for both logs. The ledger knows items (`redstone`, `carrot`, `torch`), the world log knows the
 * blocks they stand as (`redstone_wire`, `carrots`, `wall_torch`); a filter naming either has to reach both,
 * or a rollback takes the item back and leaves the block standing.
 */
public object MaterialAliases {
    /**
     * @return the item name for the ledger and every block id it stands as, for the world log;
     * for a custom block a lens knows, the one full state it is made of.
     */
    public fun resolve(name: String): Pair<String, Set<String>> =
        game.material(name) ?: (name to setOfNotNull(Extensions.live.names.blockData(name)))
}
