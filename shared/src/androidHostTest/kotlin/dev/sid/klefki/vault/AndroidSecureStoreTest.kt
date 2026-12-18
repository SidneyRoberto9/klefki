package dev.sid.klefki.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// The Keystore does not exist in Robolectric: only the paths that never reach it are tested here.
@RunWith(AndroidJUnit4::class)
class AndroidSecureStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    // DATA-001: the copy goes to noBackupFilesDir, which neither cloud backup nor device transfer ever takes, and
    // only the three newest copies are kept.
    @Test
    fun quarantineCopiesTheFileOutsideAnyBackupAndKeepsTheThreeNewest() = runBlocking {
        val vault = File(context.filesDir, "vault.bin").apply { writeBytes(byteArrayOf(9, 8, 7)) }
        var now = 1_000L
        val store = AndroidSecureStore(context, now = { now++ })
        repeat(4) { store.quarantine() }

        val kept = context.noBackupFilesDir.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("vault.bin.unreadable-1001", "vault.bin.unreadable-1002", "vault.bin.unreadable-1003"), kept)
        kept.forEach { assertContentEquals(byteArrayOf(9, 8, 7), File(context.noBackupFilesDir, it).readBytes()) }
        assertContentEquals(byteArrayOf(9, 8, 7), vault.readBytes())
    }

    // Reading never creates a Keystore key: a key that is (maybe only for now) not found leaves the real one alone.
    @Test
    fun aMissingKeyMakesTheVaultUnreadable() = runBlocking {
        File(context.filesDir, "vault.bin").writeBytes(ByteArray(40))
        assertFailsWith<UnreadableVault> { AndroidSecureStore(context, findKey = { null }).read() }
        Unit
    }

    @Test
    fun aFileTooShortToHoldAVaultIsUnreadable() = runBlocking {
        File(context.filesDir, "vault.bin").writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<UnreadableVault> { AndroidSecureStore(context).read() }
        Unit
    }
}
