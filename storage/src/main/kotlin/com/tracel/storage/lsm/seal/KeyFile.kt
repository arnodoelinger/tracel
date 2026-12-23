package com.tracel.storage.lsm.seal

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

/**
 * The key of the store as a text file: one line of hex, comments allowed.
 */
object KeyFile {
    private const val NOTE = "# The key of the Tracel database. Without this file the history cannot be read. Please keep a copy."

    fun read(path: Path): ByteArray {
        val hex = Files.readAllLines(path).map(String::trim).singleOrNull { it.isNotEmpty() && !it.startsWith("#") }
        val key = hex?.let { runCatching { it.hexToByteArray() }.getOrNull() }
        return checkNotNull(key?.takeIf { it.size == Vault.KEY_BYTES }) {
            "$path is not a Tracel key: it should have one line of ${Vault.KEY_BYTES * 2} hex digits."
        }
    }

    /**
     * Writes a new key to [path]. It is on the disk for good before anything is sealed with it.
     */
    fun create(path: Path): ByteArray {
        val key = ByteArray(Vault.KEY_BYTES).also(SecureRandom()::nextBytes)
        write(path, "$NOTE\n${key.toHexString()}\n".toByteArray())
        return key
    }

    /**
     * Copies the key at [from] to [to], unless it is there already.
     */
    fun copy(from: Path, to: Path) {
        val bytes = Files.readAllBytes(from)
        if (Files.exists(to) && Files.readAllBytes(to).contentEquals(bytes)) return
        write(to, bytes)
    }

    private fun write(path: Path, bytes: ByteArray) {
        path.toAbsolutePath().parent?.let(Files::createDirectories)
        val temp = path.resolveSibling("${path.fileName}.tmp")
        Files.deleteIfExists(temp)
        val _ = Files.createFile(temp)
        // Windows has no such thing, and a key somebody else may read is still better than none
        val _ = runCatching { Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------")) }
        FileChannel.open(temp, StandardOpenOption.WRITE).use { out ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) out.write(buffer)
            out.force(true)
        }
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        val _ = runCatching { FileChannel.open(path.toAbsolutePath().parent, StandardOpenOption.READ).use { it.force(true) } }
    }
}
