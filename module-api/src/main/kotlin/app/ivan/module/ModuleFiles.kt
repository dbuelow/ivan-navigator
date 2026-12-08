package app.ivan.module

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shares a module's file with another app (read-only, only this file). [authority]: the module's own
 * FileProvider. Ivan itself is not offered as a target.
 */
fun shareFile(context: Context, file: File, authority: String, mime: String, title: String) {
    val uri = FileProvider.getUriForFile(context, authority, file)
    val send = Intent(Intent.ACTION_SEND).setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, file.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(send, title)
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.let {
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(it))
    }
    runCatching { context.startActivity(chooser) }
}

/** "Save as …" via the system file picker; returns the function to call with the file to save. */
@Composable
fun rememberSaveAs(mime: String): (File) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The source survives a recreate of the screen behind the picker
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        val src = source?.let(::File) ?: return@rememberLauncherForActivityResult
        source = null
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out) } } }.isSuccess
            }
            Toast.makeText(context, if (ok) "Saved" else "Could not save the file", Toast.LENGTH_SHORT).show()
        }
    }
    return { f -> source = f.absolutePath; launcher.launch(f.name) }
}
