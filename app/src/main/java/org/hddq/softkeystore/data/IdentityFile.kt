package org.hddq.softkeystore.data

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Identity backup files. A plain file is the raw identity, exactly what
 * `softkeystore identity export` writes. A password-protected file is:
 *
 *     "SKSID" 0x01 | salt (16) | PBKDF2 iterations (u32 BE) | nonce (12) | AES-256-GCM(identity) + tag (16)
 *
 * with the key from PBKDF2-HMAC-SHA256(password, salt) and the header bytes as
 * associated data.
 */
object IdentityFile {
    const val IDENTITY_LEN = 96
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'S'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte(), 1)
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 600_000
    private const val HEADER_LEN = 6 + SALT_LEN + 4 + NONCE_LEN

    class WrongPasswordException : Exception()
    class NotAnIdentityException : Exception()

    fun isEncrypted(file: ByteArray): Boolean =
        file.size == HEADER_LEN + IDENTITY_LEN + TAG_BITS / 8 && file.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** Raw identity from a plain file; throws if [file] is neither format. */
    fun plain(file: ByteArray): ByteArray {
        if (file.size != IDENTITY_LEN) throw NotAnIdentityException()
        return file
    }

    fun encrypt(identity: ByteArray, password: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LEN).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_LEN)
            .put(MAGIC).put(salt).putInt(ITERATIONS).put(nonce)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header)
        return header + cipher.doFinal(identity)
    }

    fun decrypt(file: ByteArray, password: CharArray): ByteArray {
        if (!isEncrypted(file)) throw NotAnIdentityException()
        val buf = ByteBuffer.wrap(file)
        buf.position(MAGIC.size)
        val salt = ByteArray(SALT_LEN).also(buf::get)
        val iterations = buf.int
        val nonce = ByteArray(NONCE_LEN).also(buf::get)
        if (iterations !in 1..10_000_000) throw NotAnIdentityException()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(file, 0, HEADER_LEN)
        return try {
            cipher.doFinal(file, HEADER_LEN, file.size - HEADER_LEN)
        } catch (_: AEADBadTagException) {
            throw WrongPasswordException()
        }
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
