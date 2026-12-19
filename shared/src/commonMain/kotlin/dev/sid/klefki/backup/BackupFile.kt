package dev.sid.klefki.backup

import dev.sid.klefki.model.Vault
import dev.sid.klefki.model.syncable
import dev.sid.klefki.vault.VaultCodec
import dev.sid.klefki.vault.VaultError
import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

sealed class BackupError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class WrongPassword(cause: Throwable? = null) : BackupError("Senha incorreta. Use a mesma senha do backup.", cause)

    class NotBackup(cause: Throwable? = null) :
        BackupError("Não foi possível ler o arquivo. Formatos aceitos: .totp e .json.", cause)

    class UnsupportedVersion : BackupError("Este backup foi feito por uma versão mais nova do Klefki. Atualize o app para abri-lo.")
}

@Serializable
private class Envelope(
    val format: String,
    val v: Int,
    val kdf: String = KDF,
    val iter: Int = ITERATIONS,
    val salt: String = "",
    val iv: String = "",
    val ct: String = "",
)

private const val FORMAT = "klefki-backup"
private const val KDF = "PBKDF2-SHA256"
private const val ITERATIONS = 600_000
private const val SALT_BYTES = 16
private const val IV_BYTES = 12

@OptIn(DelicateCryptographyApi::class)
object BackupFile {
    /** v1: v0.3.1 and v0.4.0, no AAD. v2: v0.5.0, the header [aad] is the AES-GCM AAD. Both are read. */
    private const val VERSION = 2

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val provider get() = CryptographyProvider.Default

    /** O backup não leva computadores pareados, escolhas por site nem a nuvem: depois de restaurar, é preciso parear de novo. */
    suspend fun write(vault: Vault, password: String): ByteArray = writeUnfiltered(VaultCodec.encode(vault.syncable()), password)

    // Só para o teste fabricar um arquivo de fora; [write] é o único caminho do app.
    internal suspend fun writeUnfiltered(plain: ByteArray, password: String): ByteArray {
        val salt = CryptographyRandom.nextBytes(SALT_BYTES)
        val iv = CryptographyRandom.nextBytes(IV_BYTES)
        val ct = key(nfc(password), salt).cipher().encryptWithIv(iv, plain, aad(VERSION, salt))
        val envelope = Envelope(
            format = FORMAT,
            v = VERSION,
            salt = Base64.encode(salt),
            iv = Base64.encode(iv),
            ct = Base64.encode(ct),
        )
        return json.encodeToString(Envelope.serializer(), envelope).encodeToByteArray()
    }

    private class Parsed(val v: Int, val salt: ByteArray, val iv: ByteArray, val ct: ByteArray)

    // CRYPTO-001: what the envelope says about how to open it is authenticated, so a v2 file relabelled v1 never opens.
    private fun aad(v: Int, salt: ByteArray): ByteArray? =
        if (v < 2) null else "$FORMAT|$v|$KDF|$ITERATIONS|${Base64.encode(salt)}".encodeToByteArray()

    // Tudo o que dá para saber sobre o arquivo antes de gastar o PBKDF2: formato, versão e campos.
    private fun parse(bytes: ByteArray): Result<Parsed> {
        val envelope = try {
            json.decodeFromString(Envelope.serializer(), bytes.decodeToString())
        } catch (e: Exception) {
            return Result.failure(BackupError.NotBackup(e))
        }
        if (envelope.format != FORMAT) return Result.failure(BackupError.NotBackup())
        if (envelope.v > VERSION) return Result.failure(BackupError.UnsupportedVersion())
        if (envelope.v < 1 || envelope.kdf != KDF || envelope.iter != ITERATIONS) {
            return Result.failure(BackupError.NotBackup())
        }
        val salt: ByteArray
        val iv: ByteArray
        val ct: ByteArray
        try {
            salt = Base64.decode(envelope.salt)
            iv = Base64.decode(envelope.iv)
            ct = Base64.decode(envelope.ct)
        } catch (e: IllegalArgumentException) {
            return Result.failure(BackupError.NotBackup(e))
        }
        if (salt.isEmpty() || iv.size != IV_BYTES) return Result.failure(BackupError.NotBackup())
        return Result.success(Parsed(envelope.v, salt, iv, ct))
    }

    /** O arquivo é um backup do Klefki que este app abre? Não precisa da senha e não gasta o PBKDF2. */
    fun check(bytes: ByteArray): Result<Unit> = parse(bytes).map { }

    suspend fun read(bytes: ByteArray, password: String): Result<Vault> = read(bytes, passwordForms(password))

    /**
     * CRYPTO-002: v0.5.0 writes the password in NFC; files from before were written with the bytes as typed, which some
     * keyboards send decomposed. Reading tries NFC, then as typed, then NFD; an ASCII password is a single try.
     */
    internal fun passwordForms(password: String): List<String> = listOf(nfc(password), password, nfd(password)).distinct()

    internal suspend fun read(bytes: ByteArray, passwords: List<String>): Result<Vault> {
        val parsed = parse(bytes).getOrElse { return Result.failure(it) }
        var failure: Exception? = null
        val plain = passwords.firstNotNullOfOrNull { password ->
            val key = try {
                key(password, parsed.salt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Result.failure(BackupError.NotBackup(e))
            }
            try {
                key.cipher().decryptWithIv(parsed.iv, parsed.ct, aad(parsed.v, parsed.salt))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
                null
            }
        } ?: return Result.failure(BackupError.WrongPassword(failure))
        val vault = VaultCodec.decode(plain).getOrElse {
            return Result.failure(if (it is VaultError.UnsupportedVersion) BackupError.UnsupportedVersion() else BackupError.NotBackup(it))
        }
        return Result.success(vault.syncable())
    }

    fun suggestedName(epochSeconds: Long): String {
        val (y, m, d) = civilFromDays(epochSeconds.floorDiv(86_400L))
        return "klefki-${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}.totp"
    }

    /** "dd/MM/yyyy" do dia [epochDay] (dias desde a época). */
    fun civilDate(epochDay: Long): String {
        val (y, m, d) = civilFromDays(epochDay)
        return "${d.toString().padStart(2, '0')}/${m.toString().padStart(2, '0')}/${y.toString().padStart(4, '0')}"
    }

    private suspend fun key(password: String, salt: ByteArray): AES.GCM.Key = withContext(Dispatchers.Default) {
        val raw = provider.get(PBKDF2).secretDerivation(
            digest = SHA256,
            iterations = ITERATIONS,
            outputSize = 256.bits,
            salt = salt,
        ).deriveSecretToByteArray(password.encodeToByteArray())
        provider.get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, raw)
    }

    // Howard Hinnant's civil_from_days.
    private fun civilFromDays(epochDays: Long): Triple<Long, Long, Long> {
        val z = epochDays + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return Triple(yoe + era * 400 + if (m <= 2) 1 else 0, m, d)
    }
}
