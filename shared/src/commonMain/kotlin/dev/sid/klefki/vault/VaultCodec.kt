package dev.sid.klefki.vault

import dev.sid.klefki.model.Vault
import kotlinx.serialization.json.Json

sealed class VaultError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Corrupt(cause: Throwable? = null) : VaultError("Não foi possível ler o cofre.", cause)

    class UnsupportedVersion(val version: Int) : VaultError("Não foi possível abrir um cofre de versão $version.")
}

object VaultCodec {
    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(v: Vault): ByteArray = json.encodeToString(Vault.serializer(), v).encodeToByteArray()

    fun decode(b: ByteArray): Result<Vault> {
        val vault = try {
            json.decodeFromString(Vault.serializer(), b.decodeToString())
        } catch (e: IllegalArgumentException) {
            return Result.failure(VaultError.Corrupt(e))
        }
        if (vault.version > CURRENT_VERSION) return Result.failure(VaultError.UnsupportedVersion(vault.version))
        return Result.success(vault)
    }
}
