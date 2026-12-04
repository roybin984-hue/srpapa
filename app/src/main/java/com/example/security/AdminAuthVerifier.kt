package com.example.security

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Verifies hidden Admin triggers using constant-time PBKDF2-HMAC-SHA256 digests
 * so no plaintext Admin key appears in source code, resources, or APK DEX.
 */
object AdminAuthVerifier {

    private const val PBKDF2_ITERATIONS = 12_000
    private const val KEY_LENGTH_BYTES = 32

    private val SALT_TERMINAL = "sr_termhost_v2_salt_alpha_91".toByteArray(Charsets.UTF_8)
    private val DIGEST_TERMINAL = hexToBytes("62510714f800748601b42a0ab400625186b27e28bb57fae618b20977aa8e9d91")

    private val SALT_ACCESS_KEY = "sr_termhost_v2_salt_beta_47".toByteArray(Charsets.UTF_8)
    private val DIGEST_ACCESS_KEY = hexToBytes("c40883a5210ad4aab5fb57f4a210f1980f2cca3594bf5e9eefc088d72a2d2ff8")

    fun isAdminTerminalCode(rawInput: String): Boolean {
        val candidate = rawInput.trim()
        if (candidate.length !in 3..32) return false
        val derived = pbkdf2HmacSha256(
            password = candidate.toByteArray(Charsets.UTF_8),
            salt = SALT_TERMINAL,
            iterations = PBKDF2_ITERATIONS,
            dkLen = KEY_LENGTH_BYTES
        )
        return MessageDigest.isEqual(derived, DIGEST_TERMINAL)
    }

    fun isAdminAccessKey(rawInput: String): Boolean {
        val candidate = rawInput.trim().uppercase(Locale.US)
        if (candidate.length !in 4..40) return false
        val derived = pbkdf2HmacSha256(
            password = candidate.toByteArray(Charsets.UTF_8),
            salt = SALT_ACCESS_KEY,
            iterations = PBKDF2_ITERATIONS,
            dkLen = KEY_LENGTH_BYTES
        )
        return MessageDigest.isEqual(derived, DIGEST_ACCESS_KEY)
    }

    fun isAdminTerminalTrigger(rawInput: String): Boolean {
        return isAdminTerminalCode(rawInput) || isAdminAccessKey(rawInput)
    }

    /**
     * Pure RFC 8018 PBKDF2-HMAC-SHA256 using HmacSHA256 Mac (API 1+ compatible).
     */
    internal fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        dkLen: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val hLen = mac.macLength
        val blockCount = (dkLen + hLen - 1) / hLen
        val out = ByteArray(blockCount * hLen)

        for (blockIndex in 1..blockCount) {
            val blockPrefix = ByteBuffer.allocate(salt.size + 4)
                .put(salt)
                .putInt(blockIndex)
                .array()

            var u = mac.doFinal(blockPrefix)
            val t = u.copyOf()
            for (iter in 2..iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            System.arraycopy(t, 0, out, (blockIndex - 1) * hLen, hLen)
        }
        return out.copyOf(dkLen)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val out = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            val hi = Character.digit(hex[i], 16)
            val lo = Character.digit(hex[i + 1], 16)
            out[i / 2] = ((hi shl 4) + lo).toByte()
            i += 2
        }
        return out
    }
}

/**
 * Enforces mandatory SR-GAMER- prefix and alphanumeric suffix rules across
 * Admin creation, user key submission, local storage, and Firestore sync.
 */
object AccessKeyValidator {
    const val REQUIRED_PREFIX = "SR-GAMER-"
    val CODE_REGEX = Regex("^SR-GAMER-[A-Z0-9]{4,31}$")

    fun normalize(raw: String): String = raw.trim().uppercase(Locale.US)

    fun isValidCode(raw: String): Boolean = CODE_REGEX.matches(normalize(raw))

    fun validationErrorOrNull(raw: String): String? {
        val norm = normalize(raw)
        if (norm.isEmpty()) return "Access key cannot be empty."
        if (!norm.startsWith(REQUIRED_PREFIX)) {
            return "Rejected: Key must start with '$REQUIRED_PREFIX' (invalid prefix)."
        }
        val suffix = norm.removePrefix(REQUIRED_PREFIX)
        if (suffix.length < 4 || suffix.length > 31) {
            return "Rejected: Key must be '$REQUIRED_PREFIX' followed by 4–31 letters/digits."
        }
        if (!suffix.all { it in 'A'..'Z' || it in '0'..'9' }) {
            return "Rejected: Only A–Z and 0–9 are allowed after '$REQUIRED_PREFIX'."
        }
        return null
    }
}
