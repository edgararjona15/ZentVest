package com.skilio.invierte.data

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupCrypto {
    private const val PREFIX = "ZENVEST-ENC-V1:"
    private const val ITERATIONS = 120_000

    fun isEncrypted(content: String): Boolean = content.startsWith(PREFIX)

    fun encrypt(json: String, password: String): String {
        require(password.length >= 8) { "La contraseña debe tener al menos 8 caracteres" }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val payload = salt + iv + cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    fun decryptIfNeeded(content: String, password: String): String {
        if (!isEncrypted(content)) return content
        require(password.isNotEmpty()) { "Introduce la contraseña del backup" }
        val payload = Base64.decode(content.removePrefix(PREFIX), Base64.DEFAULT)
        require(payload.size > 28) { "Backup cifrado inválido" }
        val salt = payload.copyOfRange(0, 16)
        val iv = payload.copyOfRange(16, 28)
        val encrypted = payload.copyOfRange(28, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }
}
