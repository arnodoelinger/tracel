package com.tracel.platform.common.integration.coreprotect.source

import java.nio.file.Path

/**
 * Where a `CoreProtect` database is kept.
 */
public sealed interface CoreProtectLocation {
    public val prefix: String

    /**
     * The `SQLite` file `CoreProtect` writes by default.
     */
    public data class File(val path: Path, override val prefix: String = DEFAULT_PREFIX) : CoreProtectLocation {
        override fun toString(): String = path.fileName.toString()
    }

    /**
     * A `MySQL` server. [toString] leaves the password out: it ends up in chat.
     */
    public data class Server(
        val host: String,
        val port: Int,
        val database: String,
        val user: String,
        val password: String,
        override val prefix: String = DEFAULT_PREFIX,
    ) : CoreProtectLocation {
        override fun toString(): String = "mysql://$host:$port/$database"
    }

    companion {
        public const val DEFAULT_PREFIX: String = "co_"
    }
}
