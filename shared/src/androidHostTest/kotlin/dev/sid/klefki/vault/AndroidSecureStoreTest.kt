package dev.sid.klefki.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertFailsWith

// The Keystore does not exist in Robolectric: only the paths that never reach it are tested here.
@RunWith(AndroidJUnit4::class)
class AndroidSecureStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun aFileTooShortToHoldAVaultIsUnreadable() = runBlocking {
        File(context.filesDir, "vault.bin").writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<UnreadableVault> { AndroidSecureStore(context).read() }
        Unit
    }
}
