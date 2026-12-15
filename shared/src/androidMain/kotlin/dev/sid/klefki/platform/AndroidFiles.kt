package dev.sid.klefki.platform

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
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
        withContext(Dispatchers.IO) {
            val out = try {
                activity.contentResolver.openOutputStream(uri, "wt")
            } catch (e: Exception) {
                // Some providers reject the truncate mode.
                activity.contentResolver.openOutputStream(uri, "w")
            }
            (out ?: throw IOException("No output stream for the chosen file.")).use { it.write(bytes) }
        }
        return true
    }

    override suspend fun open(mimes: List<String>): PickedFile? {
        val uri = pick { openLauncher.launch(mimes.toTypedArray()) } ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val bytes = activity.contentResolver.openInputStream(uri)?.use { it.readCapped(MAX_OPEN_BYTES) }
                bytes?.let { PickedFile(displayName(uri), it) }
            } catch (e: Exception) {
                null
            }
        }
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
