package com.solanvpn.app.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

object KeyVault {
    private const val ALIAS = "solanvpn-cache"

    fun cipher(context: Context): SecretCipher {
        return try {
            AesGcmCipher(androidKey())
        } catch (_: Throwable) {
            AesGcmCipher.fromRaw(fileKey(context))
        }
    }

    private fun androidKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
        return store.getKey(ALIAS, null) as SecretKey
    }

    private fun fileKey(context: Context): ByteArray {
        val file = File(context.noBackupFilesDir, "cache.key")
        if (file.exists() && file.length() == 32L) return file.readBytes()
        val raw = AesGcmCipher.randomKey()
        file.writeBytes(raw)
        return raw
    }
}
