package com.tracel.platform.common.command.rollback

/**
 * How much a rollback may bring back before whoever asked has to say yes.
 */
public class RollbackLimits(@Volatile public var entities: Int, public val blocks: Int)
