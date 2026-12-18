package com.bluewink.android.security

import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingSettings
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BluewinkBackupPayload(
    val version: Int = 2,
    val config: AppConfig,
    val parkingSettings: ParkingSettings = ParkingSettings(),
    val watchdogSettings: WatchdogSettings = WatchdogSettings(),
    val maintenanceItems: List<MaintenanceItem> = emptyList(),
    val tripHistory: List<TripRecord> = emptyList(),
    val twelveVoltHistory: List<TwelveVoltSample> = emptyList(),
    val activeParkedSpot: ParkedSpot? = null,
    val parkingHistory: List<ParkedSpot> = emptyList(),
    val exportedAtMs: Long = 0L,
)

@Serializable
private data class EncryptedBackupEnvelope(
    val format: String = "bluewink-backup-v1",
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
)

/**
 * Passphrase-encrypted AES-256-GCM + PBKDF2-HMAC-SHA256 backup/restore for credentials & settings.
 * Safe to save in Downloads or Google Drive so fresh installs or new phones restore in 1 tap.
 */
object CredentialBackupCrypto {
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encrypt(payload: BluewinkBackupPayload, passphrase: String): String {
        require(passphrase.length >= 4) { "Passphrase must be at least 4 characters." }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }

        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)

        val envelope = EncryptedBackupEnvelope(
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            ivBase64 = Base64.getEncoder().encodeToString(iv),
            ciphertextBase64 = Base64.getEncoder().encodeToString(ciphertext),
        )
        return json.encodeToString(envelope)
    }

    fun decrypt(encodedEnvelope: String, passphrase: String): BluewinkBackupPayload {
        require(passphrase.length >= 4) { "Passphrase must be at least 4 characters." }
        val envelope = json.decodeFromString<EncryptedBackupEnvelope>(encodedEnvelope.trim())
        require(envelope.format == "bluewink-backup-v1") { "Unsupported backup file format." }
        val salt = Base64.getDecoder().decode(envelope.saltBase64)
        val iv = Base64.getDecoder().decode(envelope.ivBase64)
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES) { "Corrupted backup header." }
        val ciphertext = Base64.getDecoder().decode(envelope.ciphertextBase64)

        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))

        val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        return json.decodeFromString<BluewinkBackupPayload>(plaintext)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val bytes = factory.generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}
