package com.tracel.engine.rollback.plan

/**
 * A plan the caller has already worked out.
 */
public data class PreparedPlan(public val plan: RollbackPlan, public val witness: Long)
