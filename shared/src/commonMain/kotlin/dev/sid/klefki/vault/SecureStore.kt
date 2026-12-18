package dev.sid.klefki.vault

/**
 * [read] throws [UnreadableVault] when the stored bytes can never be decrypted (wrong key, damaged file); any other
 * exception is taken as a failure that may pass, and the vault shows as unavailable instead of corrupt.
 */
interface SecureStore {
    suspend fun read(): ByteArray?

    /** Must replace the stored bytes atomically (temp file + rename). */
    suspend fun write(bytes: ByteArray)
}

/** The stored bytes exist but can never be decrypted (wrong key, damaged file): retrying will not help. */
class UnreadableVault(cause: Throwable? = null) : Exception("O cofre não pode ser decifrado.", cause)
