package com.tracel.platform.common.maintenance.setup

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.util.runtime.Tried
import java.nio.file.Files
import java.nio.file.Path

/**
 * Whether the welcome setup still waits to be run. It is a marker file, so a restart does not lose it.
 */
public class SetupState(dataFolder: Path) {
    private val marker = dataFolder.resolve(MARKER)

    public val pending: Boolean get() = Files.exists(marker)

    /**
     * Marks a fresh install as waiting for its setup.
     */
    public fun begin() {
        runCatching { Files.createFile(marker) }.orLog(Tried.FILE)
    }

    /**
     * The setup is done.
     */
    public fun finish() {
        runCatching { Files.deleteIfExists(marker) }.orLog(Tried.FILE)
    }

    companion {
        private const val MARKER = "setup.pending"
    }
}
