package pt.felipe.logbook.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A file the owner picked: its name and bytes. */
class Picked(val name: String, val bytes: ByteArray, val mime: String)

/** Opens the system file picker; the callback gets the file read into memory. */
@Composable
fun rememberFilePicker(onPicked: suspend (Picked) -> Unit): (String) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.act {
            val p = withContext(Dispatchers.IO) { read(ctx, uri) }
            onPicked(p)
        }
    }
    return { mime -> launcher.launch(mime) }
}

private fun read(ctx: Context, uri: Uri): Picked {
    var name = "file"
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) name = it.getString(0) ?: name
    }
    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    return Picked(name, bytes, ctx.contentResolver.getType(uri) ?: "application/octet-stream")
}

fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** Writes the bytes to the app's export folder and opens them in a viewer (or share sheet). */
suspend fun openFile(ctx: Context, name: String, bytes: ByteArray, share: Boolean = false) {
    val uri = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, name.replace('/', '_'))
        f.writeBytes(bytes)
        FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }
    val mime = mimeOf(name)
    val intent = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
    else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(Intent.createChooser(intent, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
