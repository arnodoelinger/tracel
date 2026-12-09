package com.tracel.annotations

/**
 * Mirrors `Bukkit`'s event priority without depending on `Bukkit`.
 */
public enum class Priority {
    /** Lowest priority. */
    LOWEST,

    /** Low priority. */
    LOW,

    /** Normal priority. */
    NORMAL,

    /** High priority. */
    HIGH,

    /** Highest priority. */
    HIGHEST,

    /** Monitor, higher than the highest priority. */
    MONITOR
}
