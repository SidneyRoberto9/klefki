package dev.sid.klefki.vault

import dev.sid.klefki.model.Vault
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

sealed class VaultError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Corrupt(cause: Throwable? = null) : VaultError("Não foi possível ler o cofre.", cause)

    class UnsupportedVersion(val version: Int) : VaultError("Não foi possível abrir um cofre de versão $version.")
}

object VaultCodec {
    /** Every new field raises this number (docs/compatibilidade.md); VaultCodecTest pins the keys of this version. */
    const val CURRENT_VERSION = 2

    private val json = Json {
        encodeDefaults = true
    }

    fun encode(v: Vault): ByteArray = json.encodeToString(Vault.serializer(), v).encodeToByteArray()

    /**
     * `version` is read before the strict decode: a newer vault may carry fields this app does not know, which would
     * otherwise fail as [VaultError.Corrupt] instead of [VaultError.UnsupportedVersion].
     */
    fun decode(b: ByteArray, supported: Int = CURRENT_VERSION): Result<Vault> {
        val text = b.decodeToString()
        val version = try {
            ((json.parseToJsonElement(text) as? JsonObject)?.get("version") as? JsonPrimitive)?.intOrNull
        } catch (e: IllegalArgumentException) {
            return Result.failure(VaultError.Corrupt(e))
        }
        if (version != null && version > supported) return Result.failure(VaultError.UnsupportedVersion(version))
        return try {
            // An older vault is promoted: rewriting it must not keep the old number (docs/compatibilidade.md).
            json.decodeFromString(Vault.serializer(), text).let { Result.success(it.copy(version = CURRENT_VERSION, settings = it.settings.normalized())) }
        } catch (e: IllegalArgumentException) {
            Result.failure(VaultError.Corrupt(e))
        }
    }
}
