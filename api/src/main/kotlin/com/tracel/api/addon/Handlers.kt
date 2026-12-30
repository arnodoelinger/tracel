package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.history.RecordKind

/**
 * A record was written. The method takes `(HistoryRecord)`.
 *
 * Fed from the same place as `watch`, so it arrives a second or two late,
 * off the main thread.
 *
 * The world's own doings are left out.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
@MustBeDocumented
public annotation class OnRecord(
    /**
     * Kinds of record to hear about; every kind but events when left empty.
     */
    val only: Array<RecordKind> = [],
)

/**
 * A rollback is about to write. The method takes `(RollbackJob)`.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
@MustBeDocumented
public annotation class OnRollbackStarted

/**
 * A rollback is over, done or not. The method takes `(RollbackJob, RollbackOutcome)`;
 * the job is the one `@OnRollbackStarted` got.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
@MustBeDocumented
public annotation class OnRollbackFinished

/**
 * A rollback was taken back. The method takes `(RollbackUndone)`, which names the job.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
@MustBeDocumented
public annotation class OnUndo

/**
 * Someone clicked a block with the [inspector](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#222-inspect).
 * The method takes `(BlockPlace, InspectLines)`; what it adds to the lines is shown under the block's history.
 *
 * Runs on the region thread that owns the block, so the block may be read right there.
 *
 * The click waits for it, so keep it quick: over a second, and the addon is just disabled
 * because it's too slow.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
@MustBeDocumented
public annotation class OnInspect
