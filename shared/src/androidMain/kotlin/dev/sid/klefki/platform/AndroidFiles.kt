package dev.sid.klefki.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Must be created in `Activity.onCreate`: it registers ActivityResult launchers. */
class AndroidFiles(private val activity: FragmentActivity) : Files, AutoCloseable {
    private var pending: CompletableDeferred<Uri?>? = null

    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Cancels the helper scope; called when the Activity is really finishing. */
    override fun close() = cleanup.cancel()

    private val createLauncher = activity.registerForActivityResult(CreateDocumentOfType()) { deliver(it, created = true) }
    private val openLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(it, created = false) }

    /**
     * The picker's answer goes to whoever still waits for it. A save picker that is answered after its caller gave up
     * (cancelled while the picker was open) has already created an empty document that nobody will write: delete it.
     * Returns that cleanup, for tests.
     */
    internal fun deliver(uri: Uri?, created: Boolean): Job? {
        val waiting = pending
        if (waiting != null && waiting.isActive) {
            waiting.complete(uri)
            return null
        }
        if (!created || uri == null) return null
        return cleanup.launch { deleteIfEmpty(uri) }
    }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        val uri = pick(created = true) { createLauncher.launch(mime to suggestedName) } ?: return false
        saveTo(uri, bytes)
        lastSaved = uri
        return true
    }

    private var lastSaved: Uri? = null

    override suspend fun readSaved(): ByteArray {
        val uri = lastSaved ?: throw IOException("Nothing was saved.")
        return read(uri).bytes
    }

    override suspend fun deleteSaved() {
        val uri = lastSaved ?: return
        withContext(Dispatchers.IO) {
            if (!DocumentsContract.deleteDocument(activity.contentResolver, uri)) throw IOException("The provider did not delete the file.")
        }
        lastSaved = null
    }

    // The picker created the document before this runs; if the write never happens (cancelled first) or fails before
    // the stream opens, it would stay behind empty. [write] already deletes what it opened.
    internal suspend fun saveTo(uri: Uri, bytes: ByteArray) {
        try {
            write(uri, bytes)
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { deleteIfEmpty(uri) }
            throw e
        }
    }

    // Only a document the provider says is empty goes: a size that is non-zero or unknown may be the user's own file
    // (a provider that reuses the name) that was never truncated.
    private fun deleteIfEmpty(uri: Uri) {
        try {
            val size = activity.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
            }
            if (size == 0L) DocumentsContract.deleteDocument(activity.contentResolver, uri)
        } catch (e: Exception) {
            // Best effort: a provider that refuses leaves the empty file, which is all it was.
        }
    }

    // Uma falha no meio deixaria um .totp pela metade na pasta escolhida: some com ele (se o provedor deixar) e repassa o erro.
    // Só depois de abrir o stream: antes disso o arquivo ainda é o backup anterior que o usuário mandou sobrescrever.
    internal suspend fun write(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        var opened = false
        try {
            val out = try {
                activity.contentResolver.openOutputStream(uri, "wt")
            } catch (e: Exception) {
                // Some providers reject the truncate mode.
                activity.contentResolver.openOutputStream(uri, "w")
            }
            (out ?: throw IOException("No output stream for the chosen file.")).use {
                opened = true
                it.write(bytes)
            }
        } catch (e: Exception) {
            if (opened) runCatching { DocumentsContract.deleteDocument(activity.contentResolver, uri) }
            throw e
        }
    }

    override suspend fun open(mimes: List<String>): PickedFile? {
        val uri = pick { openLauncher.launch(mimes.toTypedArray()) } ?: return null
        return read(uri)
    }

    /** Throws [IOException] when the file has no stream and [FileTooLargeException] when it is over [MAX_OPEN_BYTES]: neither is the user canceling. */
    internal suspend fun read(uri: Uri): PickedFile = withContext(Dispatchers.IO) {
        val stream = activity.contentResolver.openInputStream(uri) ?: throw IOException("No input stream for the chosen file.")
        val bytes = stream.use { it.readCapped(MAX_OPEN_BYTES) } ?: throw FileTooLargeException(MAX_OPEN_BYTES)
        PickedFile(displayName(uri), bytes)
    }

    private fun displayName(uri: Uri): String = try {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) {
        null
    } ?: uri.lastPathSegment ?: "arquivo"

    /** Launches on the main thread and waits for the picked Uri; null on cancel or when no picker app exists. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal suspend fun pick(created: Boolean = false, launch: () -> Unit): Uri? {
        val done = withContext(Dispatchers.Main.immediate) {
            pending?.complete(null)
            val deferred = CompletableDeferred<Uri?>().also { pending = it }
            try {
                launch()
                deferred
            } catch (e: ActivityNotFoundException) {
                pending = null
                null
            }
        }
        return try {
            done?.await()
        } catch (e: CancellationException) {
            // The answer may have landed in the instant before the cancellation was seen; a created document is then lost.
            val lost = if (created && done?.isCompleted == true && !done.isCancelled) done.getCompleted() else null
            // A picker still open will answer into the void: [deliver] must know nobody waits.
            done?.cancel()
            if (lost != null) cleanup.launch { deleteIfEmpty(lost) }
            throw e
        }
    }

    // Backups and JSON exports are tiny; the cap also covers providers that report no size.
    private fun InputStream.readCapped(max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
    }

    /** Input: mime to suggested file name. `CreateDocument` only takes its MIME type at construction. */
    private class CreateDocumentOfType : ActivityResultContract<Pair<String, String>, Uri?>() {
        override fun createIntent(context: Context, input: Pair<String, String>) =
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(input.first)
                .putExtra(Intent.EXTRA_TITLE, input.second)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            if (resultCode == Activity.RESULT_OK) intent?.data else null
    }

    private companion object {
        const val MAX_OPEN_BYTES = 5 * 1024 * 1024
    }
}
