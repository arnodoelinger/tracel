package com.tracel.engine.rollback.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.rollback.material.deltas.Deltas
import java.util.*

/**
 * What is certain to be missing, [deltas], and who cannot be told about: [unsure].
 */
public class Owed(public val deltas: Deltas, public val unsure: Set<HolderId>)
