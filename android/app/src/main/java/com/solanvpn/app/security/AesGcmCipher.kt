package com.solanvpn.app.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

class AesGcmCipher(private val key: SecretKey) : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        return iv + body
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > 12) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return cipher.doFinal(blob, 12, blob.size - 12)
    }

    companion object {
        fun fromRaw(raw: ByteArray): AesGcmCipher = AesGcmCipher(SecretKeySpec(raw.copyOf(32), "AES"))

        fun randomKey(): ByteArray {
            val raw = ByteArray(32)
            SecureRandom().nextBytes(raw)
            return raw
        }
    }
}
