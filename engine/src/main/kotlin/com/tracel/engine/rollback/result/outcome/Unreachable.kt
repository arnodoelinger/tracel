package com.tracel.engine.rollback.result.outcome

import com.tracel.model.holder.HolderId

/**
 * Nothing was changed: [holder] is out of reach.
 */
public data class Unreachable(val holder: HolderId, val reason: String) : Refused
