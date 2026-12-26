package com.tracel.platform.common.server

import java.nio.file.Path
import java.util.logging.Logger

/**
 * The server `Tracel` runs on, as shared code sees it. One per platform.
 */
public interface Platform {
    public val version: String // Of Tracel
    public val authors: List<String>
    public val minecraft: String
    public val logger: Logger
    public val folder: Path // Config, texts and presets
    public val database: Path
    public val ticks: Ticks
    public val game: Game
    public val mspt: Double? // null if the server has no one tick
    public val isStopping: Boolean

    /**
     * Stops the whole server. It must not run without a ledger.
     */
    public fun stop()
}
