package com.tracel.platform.mod.server

import com.tracel.platform.game.server.ServerLog
import java.util.logging.Logger

/**
 * The log of `Tracel` itself.
 */
internal val LOG: Logger = Logger.getLogger("com.tracel").also { ServerLog.open() }
