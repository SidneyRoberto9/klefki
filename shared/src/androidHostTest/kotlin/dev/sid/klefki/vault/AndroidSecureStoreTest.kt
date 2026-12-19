package dev.sid.klefki.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import javax.crypto.spec.SecretKeySpec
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

    // A clock that went back (RTC reset, manual date) gives the new copy the lowest number: it must still be kept.
    @Test
    fun aCopyMadeWithTheClockGoneBackIsKept() = runBlocking {
        File(context.filesDir, "vault.bin").writeBytes(byteArrayOf(9, 8, 7))
        val times = ArrayDeque(listOf(5_000L, 5_001L, 5_002L, 1_000L))
        val store = AndroidSecureStore(context, now = { times.removeFirst() })
        repeat(4) { store.quarantine() }

        val kept = context.noBackupFilesDir.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("vault.bin.unreadable-1000", "vault.bin.unreadable-5001", "vault.bin.unreadable-5002"), kept)
    }

    @Test
    fun twoCopiesInTheSameMillisecondAreBothKept() = runBlocking {
        val vault = File(context.filesDir, "vault.bin")
        val store = AndroidSecureStore(context, now = { 7L })
        vault.writeBytes(byteArrayOf(1))
        store.quarantine()
        vault.writeBytes(byteArrayOf(2))
        store.quarantine()

        val copies = context.noBackupFilesDir.listFiles()!!.sortedBy { it.name }.map { it.readBytes().toList() }
        assertEquals(listOf(listOf<Byte>(1), listOf<Byte>(2)), copies)
    }

    // The newest copy may be one the current key cannot open (the key was replaced meanwhile): an older one still can.
    @Test
    fun theNewestQuarantinedCopyThatOpensIsReadBack() = runBlocking {
        context.noBackupFilesDir.apply {
            File(this, "vault.bin.unreadable-5").writeBytes(V040_VAULT.hexToByteArray())
            File(this, "vault.bin.unreadable-9").writeBytes(ByteArray(60))
        }
        val store = AndroidSecureStore(context, findKey = { testKey })
        assertEquals(V040_PLAIN, store.readQuarantined()!!.decodeToString())
        assertEquals(null, AndroidSecureStore(context, findKey = { null }).readQuarantined())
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

    // CRYPTO-001: a vault.bin written by v0.4.0 (and v0.3.1, same layout IV || AES-GCM), produced by the real v0.4.0
    // AndroidSecureStore.write with this test key in place of the Keystore one.
    @Test
    fun aVaultWrittenByV040StillOpens() = runBlocking {
        File(context.filesDir, "vault.bin").writeBytes(V040_VAULT.hexToByteArray())
        assertEquals(V040_PLAIN, AndroidSecureStore(context, findKey = { testKey }).read()!!.decodeToString())
    }

    @Test
    fun aNewVaultStartsWithTheVersionedHeaderAndOpens() = runBlocking {
        val store = AndroidSecureStore(context, findKey = { testKey })
        store.write(V040_PLAIN.encodeToByteArray())
        val data = File(context.filesDir, "vault.bin").readBytes()
        assertContentEquals("KLFV".encodeToByteArray() + 1, data.copyOfRange(0, 5))
        assertEquals(V040_PLAIN, store.read()!!.decodeToString())
    }

    // The header is the AES-GCM AAD: changing the magic or the version, or cutting the header off, fails authentication.
    @Test
    fun aTamperedOrStrippedHeaderFailsAuthentication() = runBlocking {
        val store = AndroidSecureStore(context, findKey = { testKey })
        store.write(V040_PLAIN.encodeToByteArray())
        val file = File(context.filesDir, "vault.bin")
        val good = file.readBytes()
        for (bad in listOf(good.copyOf().also { it[4] = 2 }, good.copyOf().also { it[0] = 'X'.code.toByte() }, good.copyOfRange(5, good.size))) {
            file.writeBytes(bad)
            assertFailsWith<UnreadableVault> { store.read() }
        }
        Unit
    }

    private val testKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

    private companion object {
        const val V040_PLAIN = "{\"version\":1,\"accounts\":[{\"id\":\"a1\",\"issuer\":\"GitHub\",\"label\":\"sid\",\"nickname\":null,\"secretBase32\":\"JBSWY3DPEHPK3PXP\",\"algorithm\":\"SHA1\",\"digits\":6,\"periodSeconds\":30,\"groupId\":null,\"createdAt\":1000,\"sites\":[],\"updatedAt\":1000}],\"groups\":[],\"settings\":{\"clipboardClearSeconds\":30,\"blockScreenshots\":true,\"groupSuggestionDismissed\":false,\"lockAfterSeconds\":30,\"lastBackupAt\":null,\"lastBackupAccounts\":null,\"cloudAskDismissed\":false},\"computers\":[],\"siteChoices\":{},\"deleted\":{},\"orderUpdatedAt\":0,\"settingsUpdatedAt\":0,\"cloud\":null}"
        val V040_VAULT =
            "62b1b3b9e20421364026d37981ac660babb73f41397b8f0106abd71f18a798442e5067d1e8709067848ce9c13c7caca9b40a" +
            "704893e0124ee314d43ffbf4a61ddfd6bfb8443323b731b36ee571dae1ee533db2ce3059d4a5efb898299ba83d517ce99c1d" +
            "1153a719f53613424a4bb1065b9b9def0300b7318449e642540299d6afd5913cbf86af4510668c41a8aefd12800c9217d0c9" +
            "8a5e425d5922b390b6ee867d7966caa894099855f9dc177c1aae1919a452b6aef9e01b057f5ae50544f5f6a85b564ac5d73d" +
            "510ff6b1aa56d5ceccb84ddcae83da0b5b17c06a5079547d1deaae2787c88ec89077642e9f95ac447dd8a213572bfcd8257c" +
            "98b0b9f5c31bfce4bab37171600aacab793f2f4bc32f7e870657b6818f316ebc3f1b61b5a736ffe92b4e67d0b68c6adb4b4b" +
            "a8ba41e97cd662383aa7809dd1458387fb489899434347339e61a37ae6e9e1e4b2a6d59a9bd5cf5e288757be3ac78f5bf020" +
            "850998e36ec6c99458cf4f455b70841da2e51694855a0bea9a8f802600a35377050ec9d65bd95f4cd6ba9e8bf9df24a5a5fd" +
            "03e6e3751c451011d2e5be820d7e6dcff88215a2c7917ab61619fbb20201802d58407f42b638fe35a8124a688cd552890b2c" +
            "c02b44bfb61b6288fd0826b0de1fcdb8c8183c953619e96f358d4bed9e6e0885e40c49587a98781ac9a0809f8d4d9f8b0423" +
            "86552baead0b5e9a6273bfe6bfdad6de5a4b0e47bee9fd983a50ecf638dce1dc4914bf431f0807e6b7a6ec403e1a8ee8cd98" +
            "72f7732d51fac352cc"
    }
}
