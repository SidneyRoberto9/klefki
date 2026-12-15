package dev.sid.klefki.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Vault file layout: IV(12) || AES-256-GCM(json). The AES key never leaves the Android Keystore. */
class AndroidSecureStore(context: Context) : SecureStore {
    private val file = File(context.filesDir, "vault.bin")
    private val tmp = File(context.filesDir, "vault.bin.tmp")

    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val data = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, data, 0, IV_SIZE))
        cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        tmp.writeBytes(cipher.iv + cipher.doFinal(bytes))
        if (!tmp.renameTo(file)) throw IOException("Não foi possível gravar o cofre.")
    }

    // ponytail: chave sem setUserAuthenticationRequired; trocar por chave presa à biometria se o modelo de ameaça pedir.
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "klefki_vault"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
