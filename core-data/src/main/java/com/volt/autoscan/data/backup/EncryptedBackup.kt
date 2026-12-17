package com.volt.autoscan.data.backup

import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional password-encrypted wrapper for VOLT AutoScan backups.
 *
 * The plaintext remains the versioned [BackupCodec] JSON document, so old plaintext backups keep
 * working through [decode] and new encrypted backups can always be decrypted back into the same
 * document format. Encryption uses PBKDF2-HMAC-SHA256 with a fresh random salt and AES-256-GCM
 * with a fresh random nonce. The envelope header is authenticated as GCM additional data, so
 * changing the KDF parameters, iteration count, salt or IV invalidates the tag just like changing
 * the ciphertext.
 *
 * Envelope (JSON, version 1):
 * ```
 * {
 *   "format": "volt-autoscan-backup-encrypted",
 *   "version": 1,
 *   "kdf": "PBKDF2WithHmacSHA256",
 *   "iterations": 210000,
 *   "cipher": "AES-256-GCM",
 *   "salt": "<base64 16 bytes>",
 *   "iv": "<base64 12 bytes>",
 *   "ciphertext": "<base64 ciphertext + 16-byte GCM tag>"
 * }
 * ```
 */
object EncryptedBackup {
    const val FORMAT = "volt-autoscan-backup-encrypted"
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 2_000_000
    const val MIN_PASSWORD_LENGTH = 8

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES-256-GCM"
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    private val random = SecureRandom()

    /** True when the text looks like an encrypted envelope rather than a plaintext backup document. */
    fun isEncrypted(text: String): Boolean {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("{")) return false
        return try {
            JSONObject(trimmed).optString("format", "") == FORMAT
        } catch (_: JSONException) {
            false
        }
    }

    /** Encrypts an already-encoded [BackupCodec] JSON document into a versioned envelope. */
    @Throws(BackupException::class)
    fun encrypt(json: String, password: String, iterations: Int = DEFAULT_ITERATIONS): String {
        validateNewPassword(password)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw BackupException("Encrypted backup iteration count is out of range")
        }
        if (json.isBlank()) throw BackupException("Cannot encrypt an empty backup")
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val saltText = Base64.getEncoder().encodeToString(salt)
        val ivText = Base64.getEncoder().encodeToString(iv)
        val aad = additionalData(VERSION, iterations, saltText, ivText)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            val sealed = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
            val envelope = JSONObject()
            envelope.put("format", FORMAT)
            envelope.put("version", VERSION)
            envelope.put("kdf", KDF)
            envelope.put("iterations", iterations)
            envelope.put("cipher", CIPHER)
            envelope.put("salt", saltText)
            envelope.put("iv", ivText)
            envelope.put("ciphertext", Base64.getEncoder().encodeToString(sealed))
            return envelope.toString(2)
        } catch (e: GeneralSecurityException) {
            throw BackupException("Could not encrypt the backup on this device", e)
        }
    }

    /** Encodes and encrypts a [BackupDocument] in one step. */
    @Throws(BackupException::class)
    fun encode(document: BackupDocument, password: String, iterations: Int = DEFAULT_ITERATIONS): String =
        encrypt(BackupCodec.encode(document), password, iterations)

    /** Decrypts an envelope back to the plaintext [BackupCodec] JSON document. */
    @Throws(BackupException::class)
    fun decrypt(envelopeText: String, password: String): String {
        if (password.isEmpty()) throw BackupException("This backup is encrypted. Enter its password to restore.")
        val root = try {
            JSONObject(envelopeText.trim())
        } catch (e: JSONException) {
            throw BackupException("The selected file is not a valid encrypted backup", e)
        }
        if (root.optString("format", "") != FORMAT) {
            throw BackupException("This file is not an encrypted VOLT AutoScan backup")
        }
        val version = root.optInt("version", -1)
        if (version <= 0) throw BackupException("Encrypted backup is missing a valid version")
        if (version > VERSION) {
            throw BackupException("Encrypted backup version $version is newer than this app supports (max $VERSION). Update the app and try again.")
        }
        if (root.optString("kdf", "") != KDF || root.optString("cipher", "") != CIPHER) {
            throw BackupException("Encrypted backup uses an unsupported cryptographic format")
        }
        val iterations = root.optInt("iterations", -1)
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw BackupException("Encrypted backup has an invalid or unsafe iteration count")
        }
        val saltText = root.optString("salt", "")
        val ivText = root.optString("iv", "")
        val cipherText = root.optString("ciphertext", "")
        if (saltText.isEmpty() || ivText.isEmpty() || cipherText.isEmpty()) {
            throw BackupException("Encrypted backup header is incomplete")
        }
        val salt: ByteArray
        val iv: ByteArray
        val sealed: ByteArray
        try {
            salt = Base64.getDecoder().decode(saltText)
            iv = Base64.getDecoder().decode(ivText)
            sealed = Base64.getDecoder().decode(cipherText)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Encrypted backup header is malformed", e)
        }
        if (salt.size != SALT_BYTES || iv.size != IV_BYTES || sealed.size < TAG_BITS / 8) {
            throw BackupException("Encrypted backup header is malformed")
        }
        val aad = additionalData(version, iterations, saltText, ivText)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            val plain = cipher.doFinal(sealed)
            return String(plain, Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw BackupException("Incorrect password, or the encrypted backup file is corrupted or was modified.")
        } catch (e: GeneralSecurityException) {
            throw BackupException("Could not decrypt the backup on this device", e)
        }
    }

    /**
     * Decodes either a plaintext JSON backup (backward compatible, password ignored) or an
     * encrypted envelope (password required). Throws [BackupException] with a user-safe message.
     */
    @Throws(BackupException::class)
    fun decode(text: String, password: String? = null): BackupDocument {
        if (isEncrypted(text)) {
            if (password.isNullOrEmpty()) {
                throw BackupException("This backup is encrypted. A password is required to restore it.")
            }
            return BackupCodec.decode(decrypt(text, password))
        }
        return BackupCodec.decode(text)
    }

    /** Validates a password chosen by the user for a new encrypted backup. */
    @Throws(BackupException::class)
    fun validateNewPassword(password: String) {
        if (password.length < MIN_PASSWORD_LENGTH) {
            throw BackupException("Use a password of at least $MIN_PASSWORD_LENGTH characters for encrypted backups")
        }
        if (password.length > 256) {
            throw BackupException("Password is too long (maximum 256 characters)")
        }
    }

    private fun additionalData(version: Int, iterations: Int, saltText: String, ivText: String): ByteArray =
        "$FORMAT|v=$version|kdf=$KDF|iterations=$iterations|cipher=$CIPHER|salt=$saltText|iv=$ivText"
            .toByteArray(Charsets.UTF_8)

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(KDF)
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
