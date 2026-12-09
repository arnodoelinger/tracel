package com.tracel.storage

import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/**
 * The claim on a database directory.
 */
internal class DirectoryLock private constructor(private val channel: FileChannel) : AutoCloseable {
    override fun close() = channel.close()

    companion {
        private const val NAME = "LOCK"

        /**
         * Takes the claim on [directory], or says what is in the way.
         */
        fun take(directory: Path): DirectoryLock {
            Files.createDirectories(directory)
            val channel = FileChannel.open(directory.resolve(NAME), CREATE, WRITE)
            val held = try {
                channel.tryLock() != null
            } catch (_: OverlappingFileLockException) {
                false
            } catch (failure: Throwable) {
                channel.close()
                throw failure
            }
            if (!held) {
                channel.close()
                error("The database at $directory is already open: another Tracel is using it.")
            }
            return DirectoryLock(channel)
        }
    }
}
