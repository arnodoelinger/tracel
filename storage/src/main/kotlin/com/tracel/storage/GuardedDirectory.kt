package com.tracel.storage

import com.tracel.engine.store.admin.HistoryLocked
import com.tracel.engine.store.admin.StoreLocks
import com.tracel.storage.lsm.LsmEngine
import com.tracel.storage.lsm.LsmOptions
import com.tracel.storage.lsm.io.LocalDisk
import com.tracel.storage.lsm.io.MirrorDisk
import com.tracel.storage.lsm.seal.DoesNotOpen
import com.tracel.storage.lsm.seal.KeyFile
import com.tracel.storage.lsm.seal.Vault
import com.tracel.storage.lsm.version.Manifest
import com.tracel.storage.spi.KeyValueEngine
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

/**
 * A database directory with its key and its copy.
 */
internal class GuardedDirectory(directory: Path, private val locks: StoreLocks) {
    private val logger = Logger.getLogger(GuardedDirectory::class.java.name)
    private val directory = directory.toAbsolutePath().normalize()
    private val home = this.directory.parent
    private val mirror = locks.mirror?.let { home.resolve(it).normalize() }
    private val keyFile = home.resolve(locks.keyFile ?: KEY_NAME).normalize()

    init {
        if (mirror != null) require(!mirror.startsWith(this.directory) && !this.directory.startsWith(mirror)) {
            "The copy of the database cannot be inside the database, or around it: $mirror."
        }
    }

    fun open(options: LsmOptions): KeyValueEngine {
        val vault = vault()
        val config = options.copy(vault = vault)
        try {
            if (mirror == null) return LsmEngine(directory, config)
            keepKeyWithCopy()

            val lock = DirectoryLock.take(mirror)
            try {
                val disk = MirrorDisk(directory, mirror, vault)
                if (disk.restoreIfLost()) logger.warning("The database was gone. It is back from the copy in $mirror.")
                val engine = LsmEngine(directory, config, disk)
                disk.start()
                return Mirrored(engine, disk, lock)
            } catch (e: Throwable) {
                lock.close()
                throw e
            }
        } catch (e: DoesNotOpen) {
            throw HistoryLocked("The key in $keyFile does not open the database. Put back the original one. A new key won't fix this shit.", e)
        }
    }

    private fun vault(): Vault? {
        val sealed = Manifest.isSealed(directory, LocalDisk) || lost() && mirror != null && Manifest.isSealed(mirror, LocalDisk)
        if (!Files.exists(keyFile)) {
            val spare = mirror?.resolve(KEY_NAME)
            if (sealed) {
                if (spare == null || !Files.exists(spare)) throw HistoryLocked(
                    "The database is encrypted, and its key is missing from $keyFile. Put it back. Without it, your history is fucked.",
                )
                KeyFile.copy(spare, keyFile)
                logger.warning("The key of the database was gone. It is back from the copy in $mirror.")
            } else {
                if (!locks.encrypted) return null
                val _ = KeyFile.create(keyFile)
                logger.warning("The database is encrypted from now on. Its key is $keyFile. Keep a copy, because without it the history cannot be read.")
            }
        }
        return Vault(KeyFile.read(keyFile), locks.encrypted)
    }

    private fun lost(): Boolean = !Files.exists(directory.resolve(Manifest.NAME))

    private fun keepKeyWithCopy() {
        if (mirror == null || locks.keyFile != null || !Files.exists(keyFile)) return
        val spare = mirror.resolve(KEY_NAME)
        if (!Files.exists(spare)) KeyFile.copy(keyFile, spare)
    }

    private class Mirrored(
        private val engine: LsmEngine,
        private val disk: MirrorDisk,
        private val lock: AutoCloseable,
    ) : KeyValueEngine by engine {
        override fun close() {
            engine.close()
            disk.close()
            lock.close()
        }
    }

    companion {
        private const val KEY_NAME = "tracel.key"
    }
}
