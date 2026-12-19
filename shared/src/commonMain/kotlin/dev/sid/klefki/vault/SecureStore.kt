package dev.sid.klefki.vault

/**
 * [read] throws [UnreadableVault] when the stored bytes can never be decrypted (wrong key, damaged file); any other
 * exception is taken as a failure that may pass, and the vault shows as unavailable instead of corrupt.
 */
interface SecureStore {
    suspend fun read(): ByteArray?

    /** Must replace the stored bytes atomically (temp file + rename). */
    suspend fun write(bytes: ByteArray)

    /**
     * Copies the stored bytes, exactly as they are on disk, to a new file that no backup or device transfer takes,
     * keeping only the newest few copies. Does nothing when nothing is stored.
     */
    suspend fun quarantine()

    /** The newest [quarantine] copy that can still be decrypted, as the vault bytes [read] would give; null when there is none. */
    suspend fun readQuarantined(): ByteArray? = null
}

/** The stored bytes exist but can never be decrypted (wrong key, damaged file): retrying will not help. */
class UnreadableVault(cause: Throwable? = null) : Exception("O cofre não pode ser decifrado.", cause)

/** [VaultRepository.restore] could not keep a copy of the unreadable vault, so it wrote nothing (disk full, no access). */
class QuarantineFailed(cause: Throwable) : Exception("Não foi possível guardar uma cópia do cofre ilegível.", cause)
