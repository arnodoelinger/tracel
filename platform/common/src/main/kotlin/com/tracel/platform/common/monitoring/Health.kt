package com.tracel.platform.common.monitoring

import com.tracel.platform.common.util.units.BYTES_PER_MIB

public const val LAG_PROBE_MILLIS: Long = 15_000L
private const val FATAL_DISK_BYTES = 256 * BYTES_PER_MIB
private const val CRITICAL_DISK_BYTES = 2_048 * BYTES_PER_MIB
private const val LOW_DISK_BYTES = 4_096 * BYTES_PER_MIB
internal const val LAG_MILLIS: Long = 5_000L
internal const val HIGH_MSPT: Double = 45.0

/**
 * How much room is left where the database lives.
 */
public enum class DiskLevel {
    OK,
    LOW,
    CRITICAL;

    companion {
        public fun fatal(free: Long, total: Long): Boolean = total > 0L && free < FATAL_DISK_BYTES

        public fun of(free: Long, total: Long): DiskLevel = when {
            total <= 0L -> OK
            free < CRITICAL_DISK_BYTES -> CRITICAL
            free < LOW_DISK_BYTES -> LOW
            else -> OK
        }
    }
}

/**
 * The one word `/tracel status` has for how the plugin is doing.
 *
 * Several may be `true`; the worst is shown.
 */
public enum class Health(public val key: String) {
    OK("ok"),
    FORWARD_COMPATIBLE("forward"),
    HIGH_LOAD("load"),
    DEGRADED("degraded"),
    LOW_DISK("low_disk"),
    CRITICAL_DISK("critical_disk"),
    WRITES_STOPPED("writes_stopped");

    companion {
        public fun of(
            forwardCompatible: Boolean,
            mspt: Double?,
            lagMillis: Long?,
            disk: DiskLevel,
            writesStopped: Boolean = false,
        ): Health = when {
            writesStopped -> WRITES_STOPPED
            disk == DiskLevel.CRITICAL -> CRITICAL_DISK
            lagMillis != null && lagMillis >= LAG_MILLIS -> DEGRADED
            disk == DiskLevel.LOW -> LOW_DISK
            mspt != null && mspt >= HIGH_MSPT -> HIGH_LOAD
            forwardCompatible -> FORWARD_COMPATIBLE
            else -> OK
        }
    }
}

/**
 * How big a rollback is, by how many records it takes back.
 */
public enum class RollbackSize(public val key: String, private val below: Long) {
    TINY("tiny", 1_024),
    SMALL("small", 10_240),
    MEDIUM("medium", 102_400),
    LARGE("large", 1_024_000),
    HUGE("huge", 8_192_000);

    companion {
        public fun of(records: Long): RollbackSize = entries.firstOrNull { records < it.below } ?: HUGE
    }
}
