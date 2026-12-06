package com.github.devapro.pttdroid.data.settings

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

actual object FamilyPin {
    actual val supported = true
    private fun valid(pin: String) = pin.length == 4 && pin.all { it in '0'..'9' }
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
    }
    actual fun create(pin: String): String {
        require(valid(pin))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(derive(pin, salt))
    }
    actual fun verify(pin: String, verifier: String): Boolean {
        if (!valid(pin) || !verifier.matches(Regex("[0-9a-f]{32}:[0-9a-f]{64}"))) return false
        val (salt, expected) = verifier.split(":")
        return MessageDigest.isEqual(derive(pin, unhex(salt)), unhex(expected))
    }
}
