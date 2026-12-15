package dev.sid.klefki.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Must be created in `Activity.onCreate`: it registers ActivityResult launchers. */
class AndroidFiles(private val activity: FragmentActivity) : Files {
    private var pending: CompletableDeferred<Uri?>? = null

    private val createLauncher = activity.registerForActivityResult(CreateDocumentOfType()) { pending?.complete(it) }
    private val openLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { pending?.complete(it) }

    override suspend fun save(suggestedName: String, mime: String, bytes: ByteArray): Boolean {
        val uri = pick { createLauncher.launch(mime to suggestedName) } ?: return false
        return withContext(Dispatchers.IO) {
            try {
                activity.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
            } catch (e: IOException) {
                false
            }
        }
    }

    override suspend fun open(mimes: List<String>): ByteArray? {
        val uri = pick { openLauncher.launch(mimes.toTypedArray()) } ?: return null
        return withContext(Dispatchers.IO) {
            try {
                activity.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: IOException) {
                null
            }
        }
    }

    private suspend fun pick(launch: () -> Unit): Uri? {
        pending?.complete(null)
        val done = CompletableDeferred<Uri?>().also { pending = it }
        launch()
        return done.await()
    }

    /** Input: mime to suggested file name. `CreateDocument` only takes its MIME type at construction. */
    private class CreateDocumentOfType : ActivityResultContract<Pair<String, String>, Uri?>() {
        override fun createIntent(context: Context, input: Pair<String, String>) =
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(input.first)
                .putExtra(Intent.EXTRA_TITLE, input.second)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
    }
}
