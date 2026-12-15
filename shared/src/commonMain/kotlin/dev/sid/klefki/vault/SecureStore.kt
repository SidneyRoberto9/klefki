package dev.sid.klefki.vault

interface SecureStore {
    suspend fun read(): ByteArray?

    /** Must replace the stored bytes atomically (temp file + rename). */
    suspend fun write(bytes: ByteArray)
}
