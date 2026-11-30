package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedEnvelope(
    val ciphertextBase64: String,
    val ivBase64: String,
    val sha256Hex: String
)

class CryptoVaultManager(context: Context) {

    private val appContext = context.applicationContext
    private val vaultDir = File(appContext.filesDir, "vault_sealed").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }
    private val prefs = appContext.getSharedPreferences("sr_vault_prefs", Context.MODE_PRIVATE)

    fun getPinHash(): String? = prefs.getString(KEY_PIN_HASH, null)

    fun hasCustomPin(): Boolean = prefs.getBoolean(KEY_HAS_CUSTOM_PIN, false)

    fun verifyLockPin(pin: String): Boolean {
        val stored = prefs.getString(KEY_PIN_HASH, null) ?: return pin == DEFAULT_PIN || pin.isEmpty()
        return sha256Hex(pin.toByteArray(Charsets.UTF_8)) == stored
    }

    fun setLockPin(newPin: String) {
        require(newPin.length in 4..12) { "PIN must be 4 to 12 characters" }
        prefs.edit()
            .putString(KEY_PIN_HASH, sha256Hex(newPin.toByteArray(Charsets.UTF_8)))
            .putBoolean(KEY_HAS_CUSTOM_PIN, true)
            .apply()
    }

    fun clearCustomPin() {
        prefs.edit()
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_HAS_CUSTOM_PIN, false)
            .apply()
    }

    /**
     * Encrypts plaintext bytes with a user-bound AES-256-GCM key for Firebase sync
     * AND stores a hardware Keystore-sealed copy strictly in private app filesDir.
     */
    fun sealAndEncrypt(uid: String, fileId: String, plainBytes: ByteArray): EncryptedEnvelope {
        val sha256 = sha256Hex(plainBytes)

        // 1. Encrypt for private device sandbox using Android Keystore AES-256-GCM
        val localKey = getOrCreateKeystoreKey()
        val localCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        localCipher.init(Cipher.ENCRYPT_MODE, localKey)
        val localIv = localCipher.iv
        val localEncrypted = localCipher.doFinal(plainBytes)
        val sealedFile = File(vaultDir, "$fileId.enc")
        sealedFile.writeBytes(byteArrayOf(localIv.size.toByte()) + localIv + localEncrypted)

        // 2. Encrypt for Firebase cloud persistence using UID-bound AES-256-GCM key
        val cloudKey = deriveCloudKey(uid)
        val cloudIv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cloudCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cloudCipher.init(Cipher.ENCRYPT_MODE, cloudKey, GCMParameterSpec(128, cloudIv))
        val cloudEncrypted = cloudCipher.doFinal(plainBytes)

        return EncryptedEnvelope(
            ciphertextBase64 = Base64.encodeToString(cloudEncrypted, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(cloudIv, Base64.NO_WRAP),
            sha256Hex = sha256
        )
    }

    /**
     * Seals an admin-uploaded shared payload (ZIP/script) with an app-bound AES-256-GCM key
     * so any signed-in user receives and runs the same protected payload without raw disk exposure.
     */
    fun sealSharedAndEncrypt(fileId: String, plainBytes: ByteArray): EncryptedEnvelope {
        val sha256 = sha256Hex(plainBytes)
        reSealLocally(fileId, plainBytes)

        val sharedKey = deriveSharedCloudKey()
        val cloudIv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cloudCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cloudCipher.init(Cipher.ENCRYPT_MODE, sharedKey, GCMParameterSpec(128, cloudIv))
        val cloudEncrypted = cloudCipher.doFinal(plainBytes)

        return EncryptedEnvelope(
            ciphertextBase64 = Base64.encodeToString(cloudEncrypted, Base64.NO_WRAP),
            ivBase64 = Base64.encodeToString(cloudIv, Base64.NO_WRAP),
            sha256Hex = sha256
        )
    }

    /**
     * Decrypts strictly into an in-memory ByteArray (never writes plaintext to storage).
     * Prefers the hardware Keystore-sealed local vault, falling back to the Firebase encrypted blob.
     */
    fun openInMemory(
        uid: String,
        fileId: String,
        cloudCipherBase64: String,
        cloudIvBase64: String
    ): ByteArray {
        val sealedFile = File(vaultDir, "$fileId.enc")
        if (sealedFile.exists()) {
            try {
                val raw = sealedFile.readBytes()
                if (raw.size > 14) {
                    val ivLen = raw[0].toInt() and 0xFF
                    if (raw.size > 1 + ivLen) {
                        val iv = raw.copyOfRange(1, 1 + ivLen)
                        val cipherBytes = raw.copyOfRange(1 + ivLen, raw.size)
                        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, iv))
                        return cipher.doFinal(cipherBytes)
                    }
                }
            } catch (_: Exception) {
                // Fallback to cloud encrypted envelope and re-seal locally
            }
        }

        if (cloudCipherBase64.isBlank() || cloudIvBase64.isBlank()) {
            throw IllegalStateException("Encrypted vault file missing from private sandbox.")
        }

        val cloudIv = Base64.decode(cloudIvBase64, Base64.NO_WRAP)
        val cloudCipherBytes = Base64.decode(cloudCipherBase64, Base64.NO_WRAP)
        val cloudKey = if (fileId.startsWith(SHARED_FILE_PREFIX)) {
            deriveSharedCloudKey()
        } else {
            deriveCloudKey(uid)
        }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, cloudKey, GCMParameterSpec(128, cloudIv))
        val plain = cipher.doFinal(cloudCipherBytes)

        // Re-seal into private Keystore-encrypted sandbox
        reSealLocally(fileId, plain)
        return plain
    }

    private fun reSealLocally(fileId: String, plainBytes: ByteArray) {
        val localKey = getOrCreateKeystoreKey()
        val localCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        localCipher.init(Cipher.ENCRYPT_MODE, localKey)
        val localIv = localCipher.iv
        val localEncrypted = localCipher.doFinal(plainBytes)
        File(vaultDir, "$fileId.enc").writeBytes(
            byteArrayOf(localIv.size.toByte()) + localIv + localEncrypted
        )
    }

    fun deleteLocalSealedFile(fileId: String) {
        File(vaultDir, "$fileId.enc").takeIf { it.exists() }?.delete()
    }

    fun listSealedFileCount(): Int =
        vaultDir.listFiles { _, name -> name.endsWith(".enc") }?.size ?: 0

    fun getPrivateVaultPathDisplay(): String = "/data/user/0/${appContext.packageName}/files/vault_sealed (AES-256-GCM)"

    fun wipeSensitiveMemory(buffer: ByteArray?) {
        buffer?.fill(0)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun deriveCloudKey(uid: String): SecretKey {
        val material = "$uid::$CLOUD_KEY_PEPPER::${appContext.packageName}".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(material)
        return SecretKeySpec(hash, "AES")
    }

    private fun deriveSharedCloudKey(): SecretKey {
        val material = "$SHARED_VAULT_SCOPE::$CLOUD_KEY_PEPPER::${appContext.packageName}".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(material)
        return SecretKeySpec(hash, "AES")
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "sr_termhost_vault_key_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val CLOUD_KEY_PEPPER = "SR_TERMHOST_SEALED_VAULT_2026"
        private const val SHARED_VAULT_SCOPE = "SR_SHARED_ADMIN_PAYLOAD"
        const val SHARED_FILE_PREFIX = "shared_"
        private const val KEY_PIN_HASH = "vault_pin_hash"
        private const val KEY_HAS_CUSTOM_PIN = "vault_has_custom_pin"
        const val DEFAULT_PIN = "0000"
    }
}
