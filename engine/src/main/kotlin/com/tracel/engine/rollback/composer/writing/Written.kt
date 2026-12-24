package com.tracel.engine.rollback.composer.writing

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.LookupRegion

/**
 * What a job wrote into the world, for whoever has to wake it.
 */
internal class Written {
    val steps = ArrayList<List<StructureStep>>()

    internal var asItStood: LookupRegion? = null

    operator fun plusAssign(steps: List<StructureStep>) {
        this.steps += steps
    }
}
