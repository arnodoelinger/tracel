package com.tracel.engine.rollback.result.outcome

/**
 * Nothing was changed, and nothing was started: something the job needs is out of reach.
 *
 * The same refusal from preflight, apply and undo.
 */
public sealed interface Refused : PreflightResult, RollbackResult, UndoResult
