package com.tracel.plugin.bukkit.world

import com.tracel.engine.rollback.result.outcome.PreflightResult
import com.tracel.engine.rollback.result.outcome.WorldMissing
import com.tracel.model.world.WorldId

/**
 * The first of [worlds] that is not loaded, as a refusal, or [PreflightResult.Ok].
 *
 * A map read, and nothing the global region needs to hop for.
 */
internal fun preflightWorlds(worlds: Sequence<WorldId>): PreflightResult {
    val missing = worlds.distinct().firstOrNull { worldOf(it) == null } ?: return PreflightResult.Ok
    return WorldMissing(missing)
}
