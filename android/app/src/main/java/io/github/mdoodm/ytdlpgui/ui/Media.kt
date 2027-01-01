package io.github.mdoodm.ytdlpgui.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.FileState
import io.github.mdoodm.ytdlpgui.fileState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

/**
 * Flags for activities the app opens itself. NO_USER_ACTION: this isn't the person leaving the app, so Android 10 and
 * 11 don't call onUserLeaveHint and push playing video into picture-in-picture.
 */
internal const val APP_LAUNCH = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION

/** Said when a downloaded file was moved or deleted in a file manager. */
internal const val FILE_GONE = "That file was moved or deleted."
/** Said when the file is there but Android refuses to let this app read it. */
internal const val FILE_DENIED = "Android won't let this app read that file."

/** True when [uri] can be read; otherwise says why not. */
private fun readable(ctx: Context, uri: Uri, onMessage: (String) -> Unit): Boolean = when (fileState(ctx, uri)) {
    FileState.Ok -> true
    FileState.Denied -> { onMessage(FILE_DENIED); false }
    FileState.Gone -> { onMessage(FILE_GONE); false }
}

/** "Open with…": the system chooser for a downloaded file. Problems go to [onMessage] (a snackbar). */
internal fun openFile(ctx: Context, u: String, onMessage: (String) -> Unit) {
    val uri = Uri.parse(u)
    if (!readable(ctx, uri, onMessage)) return
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, ctx.contentResolver.getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(Intent.createChooser(view, "Open with").addFlags(APP_LAUNCH)) }
        .onFailure { onMessage("No app can open this file.") }
}

/** Shares a downloaded file through the system share sheet. Problems go to [onMessage]. */
internal fun shareFile(ctx: Context, u: String, title: String?, onMessage: (String) -> Unit) {
    val uri = Uri.parse(u)
    if (!readable(ctx, uri, onMessage)) return
    val send = Intent(Intent.ACTION_SEND).setType(ctx.contentResolver.getType(uri) ?: "application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(Intent.createChooser(send, title ?: "Share").addFlags(APP_LAUNCH)) }
        .onFailure { onMessage("No app can share this file.") }
}

private val thumbCache = android.util.LruCache<String, Bitmap>(40)

/**
 * A thumbnail, cached; null until loaded or when there is none. [url] is a web address (a download's thumbnail) or a
 * content:// file, whose frame or cover art MediaStore makes.
 */
@Composable
internal fun thumbBitmap(url: String?): Bitmap? {
    val ctx = LocalContext.current.applicationContext
    val bmp by produceState<Bitmap?>(url?.let { thumbCache.get(it) }, url) {
        value = if (url == null) null else thumbCache.get(url) ?: withContext(Dispatchers.IO) {
            runCatching {
                if (url.startsWith("content:")) ctx.contentResolver.loadThumbnail(Uri.parse(url), Size(176, 100), null)
                else URL(url).openStream().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }
            }.getOrNull()?.also { thumbCache.put(url, it) }
        }
    }
    return bmp
}

@Composable
internal fun Thumb(url: String?) {
    val bmp = thumbBitmap(url)
    Box(Modifier.size(width = 88.dp, height = 50.dp).clip(Corners.Small).background(Palette.Raised2)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
