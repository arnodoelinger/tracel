package com.tracel.engine.rollback.result.outcome

/**
 * Reachability before the ledger mutates.
 *
 * Not [Ok] means [Unreachable].
 */
public sealed interface PreflightResult {
    public data object Ok : PreflightResult
}
