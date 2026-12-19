package dev.sid.klefki.vault

import android.content.Context
import android.util.AtomicFile
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "klefki_vault"

private fun keystoreKey(): SecretKey? =
    KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.getKey(ALIAS, null) as? SecretKey

/**
 * Vault file layout since v0.5.0: HEADER(5) || IV(12) || AES-256-GCM(json), with HEADER ("KLFV" + format 1) as the AAD.
 * v0.3.1 and v0.4.0 wrote IV(12) || AES-256-GCM(json) with no AAD; both are read. The AES key never leaves the Android
 * Keystore. [findKey] looks the key up without ever creating it; only [write] creates one.
 */
class AndroidSecureStore(
    private val context: Context,
    private val now: () -> Long = System::currentTimeMillis,
    private val findKey: () -> SecretKey? = ::keystoreKey,
) : SecureStore {
    private val file = File(context.filesDir, "vault.bin")
    private val atomicFile = AtomicFile(file)

    override suspend fun read(): ByteArray? = withContext(Dispatchers.IO) {
        val data = try {
            atomicFile.readFully()
        } catch (e: FileNotFoundException) {
            return@withContext null
        }
        open(data)
    }

    private fun open(data: ByteArray): ByteArray {
        if (data.size < IV_SIZE + TAG_BITS / 8) throw UnreadableVault()
        // A key that is not found is never replaced here: if the miss is only for now, the real key still opens the file
        // on "Tentar de novo" and the quarantined copy stays readable.
        val key = findKey() ?: throw UnreadableVault()
        val headed = data.size >= HEADER.size + IV_SIZE + TAG_BITS / 8 &&
            data.copyOfRange(0, HEADER.size).contentEquals(HEADER)
        if (headed) {
            try {
                return decrypt(key, data, HEADER)
            } catch (_: AEADBadTagException) {
                // One legacy IV in 2^40 starts like the header: it still opens below.
            }
        }
        return try {
            decrypt(key, data, null)
        } catch (e: AEADBadTagException) {
            // Wrong key or damaged bytes (a header changed or cut off included): never readable again.
            throw UnreadableVault(e)
        }
    }

    override suspend fun readQuarantined(): ByteArray? = withContext(Dispatchers.IO) {
        context.noBackupFilesDir.listFiles { f -> f.name.startsWith(QUARANTINE_PREFIX) }.orEmpty()
            .sortedByDescending { it.name.removePrefix(QUARANTINE_PREFIX).toLongOrNull() ?: 0 }
            .firstNotNullOfOrNull { f ->
                try {
                    open(AtomicFile(f).readFully())
                } catch (e: Exception) {
                    null
                }
            }
    }

    private fun decrypt(key: SecretKey, data: ByteArray, aad: ByteArray?): ByteArray {
        val at = aad?.size ?: 0
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, at, IV_SIZE))
        aad?.let(cipher::updateAAD)
        return cipher.doFinal(data, at + IV_SIZE, data.size - at - IV_SIZE)
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(HEADER)
        val data = HEADER + cipher.iv + cipher.doFinal(bytes)
        val out = atomicFile.startWrite()
        try {
            out.write(data)
            atomicFile.finishWrite(out)
        } catch (e: Throwable) {
            atomicFile.failWrite(out)
            throw e
        }
    }

    // no_backup: Android never puts it in cloud backup nor in device transfer, whatever data_extraction_rules says.
    override suspend fun quarantine() = withContext(Dispatchers.IO) {
        val data = try {
            atomicFile.readFully()
        } catch (e: FileNotFoundException) {
            return@withContext
        }
        val dir = context.noBackupFilesDir
        var stamp = now()
        while (File(dir, "$QUARANTINE_PREFIX$stamp").exists()) stamp++
        val copy = File(dir, "$QUARANTINE_PREFIX$stamp")
        // AtomicFile syncs before the rename, so the copy is on disk before the restore overwrites vault.bin.
        val target = AtomicFile(copy)
        val out = target.startWrite()
        try {
            out.write(data)
            target.finishWrite(out)
        } catch (e: Throwable) {
            target.failWrite(out)
            throw e
        }
        // The copy just made is never pruned, even when a clock gone back gives it the lowest number.
        dir.listFiles { f -> f.name.startsWith(QUARANTINE_PREFIX) && f != copy }.orEmpty()
            .sortedByDescending { it.name.removePrefix(QUARANTINE_PREFIX).toLongOrNull() ?: 0 }
            .drop(QUARANTINE_KEEP - 1)
            .forEach { it.delete() }
    }

    // ponytail: chave sem setUserAuthenticationRequired; trocar por chave presa à biometria se o modelo de ameaça pedir.
    private fun key(): SecretKey {
        findKey()?.let { return it }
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
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val HEADER = "KLFV".encodeToByteArray() + 1
        const val IV_SIZE = 12
        const val TAG_BITS = 128
        const val QUARANTINE_PREFIX = "vault.bin.unreadable-"
        const val QUARANTINE_KEEP = 3
    }
}
