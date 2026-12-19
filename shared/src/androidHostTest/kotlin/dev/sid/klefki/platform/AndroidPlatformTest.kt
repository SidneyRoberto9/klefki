package dev.sid.klefki.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AndroidPlatformTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    @Config(sdk = [32])
    fun networkTimeIsNullBelowAndroid13() {
        assertNull(AndroidNetworkTime().offsetSeconds())
    }

    @Test
    fun blockScreenshotsIsOnByDefaultAndToggles() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val security = AndroidScreenSecurity(activity)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

        security.setBlockScreenshots(false)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        security.setBlockScreenshots(true)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)

        security.setBlockScreenshots(false)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test
    fun cameraIsDeniedForeverOnlyAfterAskingWithoutRationale() {
        assertEquals(CameraStatus.Granted, resolveCameraStatus(granted = true, askedBefore = true, showRationale = false))
        assertEquals(CameraStatus.Denied, resolveCameraStatus(granted = false, askedBefore = false, showRationale = false))
        assertEquals(CameraStatus.Denied, resolveCameraStatus(granted = false, askedBefore = true, showRationale = true))
        assertEquals(CameraStatus.DeniedForever, resolveCameraStatus(granted = false, askedBefore = true, showRationale = false))
    }

    @Test
    fun authenticateIsCanceledWhenTheActivityIsNotStarted() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()

        assertEquals(AuthResult.Canceled, runBlocking { AndroidBiometric(activity).authenticate("t", "s") })
    }

    @Test
    fun pickReturnsNullWhenNoPickerAppExists() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).create().get()

        assertNull(runBlocking { AndroidFiles(activity).pick { throw ActivityNotFoundException() } })
    }

    private val activity get() = Robolectric.buildActivity(FragmentActivity::class.java).create().get()

    @Test
    fun readReturnsTheBytesAndTheNameOfThePickedFile() {
        val uri = Uri.parse("content://probe.docs/document/backup.totp")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        val file = runBlocking { AndroidFiles(activity).read(uri) }

        assertContentEquals(byteArrayOf(1, 2, 3), file.bytes)
        assertEquals("backup.totp", file.name)
    }

    @Test
    fun readFailsLoudlyForAFileOverFiveMegabytesOrOneTheProviderCannotOpen() {
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val files = AndroidFiles(activity)
        val big = Uri.parse("content://probe.docs/document/big")
        shadowOf(context.contentResolver).registerInputStream(big, ByteArrayInputStream(ByteArray(5 * 1024 * 1024 + 1)))

        assertFailsWith<FileTooLargeException> { runBlocking { files.read(big) } }
        assertFailsWith<IOException> { runBlocking { files.read(Uri.parse("content://probe.docs/document/unreadable")) } }
    }

    @Test
    fun aFailureWhileWritingDeletesThePartialDocumentAndRethrows() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val uri = Uri.parse("content://probe.docs/document/partial.totp")
        val broken = object : OutputStream() {
            override fun write(b: Int) = throw IOException("sem espaço")
        }
        shadowOf(context.contentResolver).registerOutputStream(uri, broken)

        assertFailsWith<IOException> { runBlocking { AndroidFiles(activity).write(uri, byteArrayOf(1)) } }

        assertEquals(listOf(uri), ProbeProvider.deleted)
    }

    @Test
    fun aProviderThatRefusesToOpenTheFileLeavesTheOldBackupAlone() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val uri = Uri.parse("content://probe.docs/document/denied.totp")

        assertFailsWith<SecurityException> { runBlocking { AndroidFiles(activity).write(uri, byteArrayOf(1)) } }

        assertEquals(emptyList(), ProbeProvider.deleted)
    }

    @Test
    fun aProviderThatReturnsNoStreamLeavesTheOldBackupAlone() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val uri = Uri.parse("content://probe.docs/document/nostream.totp")

        assertFailsWith<IOException> { runBlocking { AndroidFiles(activity).write(uri, byteArrayOf(1)) } }

        assertEquals(emptyList(), ProbeProvider.deleted)
    }

    // The save picker already created the document when the Uri came back; a write that never starts leaves it empty.
    @Test
    fun aSaveThatFailsBeforeTheStreamOpensDeletesTheEmptyDocument() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val uri = Uri.parse("content://probe.docs/document/empty.totp")

        assertFailsWith<IOException> { runBlocking { AndroidFiles(activity).saveTo(uri, byteArrayOf(1)) } }

        assertEquals(listOf(uri), ProbeProvider.deleted)
    }

    @Test
    fun aFailedSaveNeverDeletesADocumentThatMayStillHoldAnOlderBackup() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val files = AndroidFiles(activity)

        // Not truncated yet and non-empty, or a provider that does not report the size: could be the user's own file.
        listOf("full.totp", "unknown.totp").forEach {
            val uri = Uri.parse("content://probe.docs/document/$it")
            assertFailsWith<IOException> { runBlocking { files.saveTo(uri, byteArrayOf(1)) } }
        }

        assertEquals(emptyList(), ProbeProvider.deleted)
    }

    @Test
    fun aPickerResultThatArrivesAfterCancellingDeletesTheEmptyDocumentButNeverAnOpenedFile() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val files = AndroidFiles(activity)
        val created = Uri.parse("content://probe.docs/document/empty.totp")
        val chosen = Uri.parse("content://probe.docs/document/empty-too.totp")

        runBlocking {
            val picking = launch(Dispatchers.Unconfined) { files.pick { } }
            picking.cancelAndJoin()
            files.deliver(chosen, created = false)
            files.deliver(created, created = true)?.join()
        }

        assertEquals(listOf(created), ProbeProvider.deleted)
    }

    @Test
    fun aDocumentCreatedAtTheSameMomentTheCallerIsCancelledIsDeleted() {
        ProbeProvider.deleted.clear()
        Robolectric.setupContentProvider(ProbeProvider::class.java, "probe.docs")
        val files = AndroidFiles(activity)
        val created = Uri.parse("content://probe.docs/document/empty.totp")

        runBlocking {
            val picking = launch { files.pick(created = true) { } }
            yield()
            // The answer lands, and the caller is cancelled before it resumes: the Uri would be lost.
            files.deliver(created, created = true)
            picking.cancelAndJoin()
            delay(200)
        }

        assertEquals(listOf(created), ProbeProvider.deleted)
    }

    @Test
    fun deduperSuppressesRepeatsUntilTheCodeLeavesView() {
        var now = 0L
        val deduper = ScanDeduper(windowMs = 2_000) { now }

        assertTrue(deduper.accept("a"))
        now = 1_000
        assertFalse(deduper.accept("a"))
        now = 2_500
        assertFalse(deduper.accept("a"))
        now = 5_000
        assertTrue(deduper.accept("a"))
        assertTrue(deduper.accept("b"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [27, 32, 36])
class AndroidClipboardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    @Test
    fun copySensitiveMarksTheClipAsSensitive() {
        AndroidClipboard(context).copySensitive("123456")

        val clip = manager.primaryClip!!
        assertEquals("123456", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test
    fun clearIfStillClearsOnlyTheCopiedText() {
        val clipboard = AndroidClipboard(context)

        clipboard.copySensitive("123")
        clipboard.clearIfStill("123")
        assertTrue(manager.primaryClip == null || manager.primaryClip!!.itemCount == 0 || manager.primaryClip!!.getItemAt(0).text.isNullOrEmpty())

        clipboard.copySensitive("123")
        manager.setPrimaryClip(ClipData.newPlainText("", "outra coisa"))
        clipboard.clearIfStill("123")
        assertEquals("outra coisa", manager.primaryClip!!.getItemAt(0).text.toString())
    }

    // A Activity (e o AndroidClipboard dela) pode morrer com a limpeza ainda devida: a próxima a encontra.
    @Test
    fun aPendingClearOutlivesTheClipboardObject() {
        AndroidClipboard(context).pendingClear = PendingClear("123", 99L)

        val next = AndroidClipboard(context).pendingClear
        AndroidClipboard(context).pendingClear = null

        assertEquals(99L, next?.deadline)
    }

    @Test
    fun clearIfStillIgnoresAForeignClipWithTheSameText() {
        manager.setPrimaryClip(ClipData.newPlainText("outro-app", "123"))

        AndroidClipboard(context).clearIfStill("123")

        assertEquals("123", manager.primaryClip!!.getItemAt(0).text.toString())
    }
}

// Um provedor de documentos que nunca deixa abrir o arquivo para escrita e anota os pedidos de exclusão.
class ProbeProvider : ContentProvider() {
    companion object {
        val deleted = mutableListOf<Uri?>()
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? =
        if (uri.lastPathSegment == "denied.totp") throw SecurityException("sem permissão") else throw FileNotFoundException("sem espaço")

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "android:deleteDocument") deleted += extras?.getParcelable("uri", Uri::class.java)
        return Bundle()
    }

    // A provider that reports sizes for some documents: "empty*" holds nothing, "full*" an older backup, the rest do not say.
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val name = uri.lastPathSegment.orEmpty()
        val size = when {
            name.startsWith("empty") -> 0L
            name.startsWith("full") -> 42L
            else -> return null
        }
        return MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(size)) }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}
