package dev.sid.klefki.vault

import dev.sid.klefki.cloud.CloudException
import dev.sid.klefki.cloud.CloudFormatTooNew
import dev.sid.klefki.cloud.CloudSyncError
import kotlinx.io.IOException

/**
 * What kind of thing went wrong, with no message: messages can carry names, paths or values, and a failure kind is all the
 * diagnostics may keep.
 */
enum class VaultFailure(val label: String) {
    Io("rede ou disco"),
    Corrupt("cofre ilegível"),
    TooNew("versão mais nova"),
    Locked("cofre fechado"),
    Invalid("dado inválido"),
    Server("servidor"),
    Unexpected("inesperado");

    companion object {
        fun of(e: Throwable): VaultFailure = when (e) {
            is VaultError.UnsupportedVersion, is CloudFormatTooNew -> TooNew
            is VaultError.Corrupt, is UnreadableVault -> Corrupt
            is IOException -> Io
            is CloudException, is CloudSyncError -> Server
            is IllegalStateException -> Locked
            is IllegalArgumentException, is NoSuchElementException -> Invalid
            else -> Unexpected
        }
    }
}
