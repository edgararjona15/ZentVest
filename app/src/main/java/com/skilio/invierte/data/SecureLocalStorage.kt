package com.skilio.invierte.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object SecureLocalStorage {
    private const val ALIAS = "zenvest_local_data_v1"
    private val magic = byteArrayOf(0x5A, 0x56, 0x34, 0x01)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
    }

    fun encrypt(plainText: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return magic + byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + encrypted
    }

    fun decryptOrReadLegacy(bytes: ByteArray): String {
        if (bytes.size < magic.size || !bytes.take(magic.size).toByteArray().contentEquals(magic)) {
            return bytes.toString(Charsets.UTF_8)
        }
        val ivSize = bytes[magic.size].toInt() and 0xff
        require(ivSize in 12..16 && bytes.size > magic.size + 1 + ivSize) { "Encrypted data is malformed" }
        val ivStart = magic.size + 1
        val iv = bytes.copyOfRange(ivStart, ivStart + ivSize)
        val encrypted = bytes.copyOfRange(ivStart + ivSize, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }
}
