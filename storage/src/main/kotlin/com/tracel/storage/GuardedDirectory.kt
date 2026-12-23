package com.tracel.storage

import com.tracel.engine.store.StoreLocks
import com.tracel.storage.lsm.LsmEngine
import com.tracel.storage.lsm.LsmOptions
import com.tracel.storage.lsm.io.LocalDisk
import com.tracel.storage.lsm.seal.DoesNotOpen
import com.tracel.storage.lsm.seal.KeyFile
import com.tracel.storage.lsm.seal.Vault
import com.tracel.storage.lsm.version.Manifest
import com.tracel.storage.spi.KeyValueEngine
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

/**
 * A database directory with its key.
 */
internal class GuardedDirectory(directory: Path, private val locks: StoreLocks) {
    private val logger = Logger.getLogger(GuardedDirectory::class.java.name)
    private val directory = directory.toAbsolutePath().normalize()
    private val home = this.directory.parent
    private val keyFile = home.resolve(locks.keyFile ?: KEY_NAME).normalize()

    fun open(options: LsmOptions): KeyValueEngine {
        try {
            return LsmEngine(directory, options.copy(vault = vault()))
        } catch (e: DoesNotOpen) {
            throw IllegalStateException("The key in $keyFile does not open the database. Put back the original one. A new key won't fix this shit.", e)
        }
    }

    private fun vault(): Vault? {
        if (!Files.exists(keyFile)) {
            check(!Manifest.isSealed(directory, LocalDisk)) {
                "The database is encrypted, and its key is missing from $keyFile. Put it back. Without it, your history is fucked."
            }
            if (!locks.encrypted) return null
            val _ = KeyFile.create(keyFile)
            logger.warning("The database is encrypted from now on. Its key is $keyFile. Keep a copy, because without it the history cannot be read.")
        }
        return Vault(KeyFile.read(keyFile), locks.encrypted)
    }

    companion {
        private const val KEY_NAME = "tracel.key"
    }
}
