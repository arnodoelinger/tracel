package com.tracel.storage.lsm.seal

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM storage lock.
 *
 * ```
 * [16 salt][8 number][ciphertext][16 tag]
 * ```
 */
class Vault(master: ByteArray, val writes: Boolean = true) {
    private val root = SecretKeySpec(master.copyOf(), MAC)
    private val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
    private val current = derive(salt)
    private val number = AtomicLong()
    private val keys = ConcurrentHashMap<ByteBuffer, SecretKeySpec>()

    /**
     * What a sealed part belongs to. The codes are on disk.
     */
    enum class Kind(val code: Int) {
        LOG(1),
        SEGMENT(2),
        MANIFEST(3),
    }

    init {
        require(master.size == KEY_BYTES) { "A key is $KEY_BYTES bytes, this one is ${master.size}." }
    }

    /**
     * Seals and opens the parts of one file.
     *
     * A part only opens as the file and the place it was sealed for.
     */
    fun of(kind: Kind, id: Long = 0): Seal = Seal(this, kind, id)

    internal fun seal(kind: Kind, id: Long, at: Long, bytes: ByteArray, offset: Int, length: Int): ByteArray {
        val turn = number.incrementAndGet()
        val out = ByteArray(length + OVERHEAD)
        ByteBuffer.wrap(out).put(salt).putLong(turn)
        val cipher = ready(Cipher.ENCRYPT_MODE, current, turn, kind, id, at)
        check(cipher.doFinal(bytes, offset, length, out, HEAD_BYTES) == length + TAG_BYTES) { "Sealed to an odd size." }
        return out
    }

    internal fun open(kind: Kind, id: Long, at: Long, bytes: ByteArray, offset: Int, length: Int): ByteArray {
        if (length < OVERHEAD) throw DoesNotOpen("$length bytes are too few to be sealed.")
        val from = ByteBuffer.wrap(bytes, offset, HEAD_BYTES)
        val used = ByteArray(SALT_BYTES).also(from::get)
        val key = keys.computeIfAbsent(ByteBuffer.wrap(used)) { derive(used) }
        return try {
            ready(Cipher.DECRYPT_MODE, key, from.long, kind, id, at)
                .doFinal(bytes, offset + HEAD_BYTES, length - HEAD_BYTES)
        } catch (e: GeneralSecurityException) {
            throw DoesNotOpen("Sealed with another key, or changed since.", e)
        }
    }

    private fun ready(mode: Int, key: SecretKeySpec, turn: Long, kind: Kind, id: Long, at: Long): Cipher {
        val cipher = CIPHER.get()
        cipher.init(mode, key, GCMParameterSpec(TAG_BYTES * 8, ByteBuffer.allocate(NONCE_BYTES).putLong(turn).array()))
        cipher.updateAAD(ByteBuffer.allocate(20).putInt(kind.code).putLong(id).putLong(at).array())
        return cipher
    }

    private fun derive(salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance(MAC)
        mac.init(root)
        mac.update(PURPOSE)
        return SecretKeySpec(mac.doFinal(salt), "AES")
    }

    companion {
        private val PURPOSE = "tracel store v1".toByteArray()
        private val CIPHER = ThreadLocal.withInitial { Cipher.getInstance("AES/GCM/NoPadding") }

        private const val MAC = "HmacSHA256"
        private const val SALT_BYTES = 16
        private const val NONCE_BYTES = 12
        private const val TAG_BYTES = 16
        private const val HEAD_BYTES = SALT_BYTES + 8

        const val KEY_BYTES = 32
        const val OVERHEAD = HEAD_BYTES + TAG_BYTES
    }
}

/**
 * A [Vault] for one file.
 */
class Seal internal constructor(private val vault: Vault, private val kind: Vault.Kind, private val id: Long) {
    fun close(at: Long, bytes: ByteArray, length: Int = bytes.size): ByteArray =
        vault.seal(kind, id, at, bytes, 0, length)

    fun open(at: Long, bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): ByteArray =
        vault.open(kind, id, at, bytes, offset, length)
}

/**
 * The key does not fit, or what it should open is not what was sealed.
 */
class DoesNotOpen(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
