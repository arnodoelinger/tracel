package com.tracel.engine.rollback.result.outcome

import com.tracel.model.world.WorldId

/**
 * Nothing was changed: [world] is not loaded, so nothing in it can be touched.
 */
public data class WorldMissing(val world: WorldId) : Refused
