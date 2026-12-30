package com.tracel.storage.util

private val OS = System.getProperty("os.name")

/**
 * @return `true` if the OS is `Windows`.
 */
internal val WINDOWS = OS.startsWith("Windows", ignoreCase = true)

/**
 * @return `true` if the OS is `macOS`.
 */
internal val MAC = OS.startsWith("Mac", ignoreCase = true)
