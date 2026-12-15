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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Must be created in `Activity.onCreate`: it registers ActivityResult launchers. */
class AndroidFiles(private val activity: FragmentActivity) : Files {
    private var pending: CompletableDeferred<Uri?>? = null

    private val createLauncher = activity.registerForActivityResult(CreateDocumentOfType()) { pending?.complete(it) }
    private val openLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { pending?.complete(it) }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        val uri = pick { createLauncher.launch(mime to suggestedName) } ?: return false
        write(uri, bytes)
        return true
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

    /** Throws [IOException] when the file has no stream or is over [MAX_OPEN_BYTES]: that is not the same as the user canceling. */
    internal suspend fun read(uri: Uri): PickedFile = withContext(Dispatchers.IO) {
        val stream = activity.contentResolver.openInputStream(uri) ?: throw IOException("No input stream for the chosen file.")
        val bytes = stream.use { it.readCapped(MAX_OPEN_BYTES) } ?: throw IOException("The chosen file is too large.")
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
    internal suspend fun pick(launch: () -> Unit): Uri? {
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
        return done?.await()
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
