package io.github.mdoodm.ytdlpgui.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.mdoodm.ytdlpgui.fileExists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

internal fun openFile(ctx: Context, u: String) {
    val uri = Uri.parse(u)
    if (!fileExists(ctx, uri)) { Toast.makeText(ctx, "The file was moved or deleted", Toast.LENGTH_SHORT).show(); return }
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, ctx.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(ctx, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

internal fun shareFile(ctx: Context, u: String, title: String?) {
    val uri = Uri.parse(u)
    if (!fileExists(ctx, uri)) { Toast.makeText(ctx, "The file was moved or deleted", Toast.LENGTH_SHORT).show(); return }
    val send = Intent(Intent.ACTION_SEND).setType(ctx.contentResolver.getType(uri) ?: "application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, title ?: "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private val thumbCache = android.util.LruCache<String, Bitmap>(40)

/** A download's thumbnail from the web, cached; null until loaded or when there is none. */
@Composable
internal fun thumbBitmap(url: String?): Bitmap? {
    val bmp by produceState<Bitmap?>(url?.let { thumbCache.get(it) }, url) {
        value = if (url == null) null else thumbCache.get(url) ?: withContext(Dispatchers.IO) {
            runCatching {
                URL(url).openStream().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }
            }.getOrNull()?.also { thumbCache.put(url, it) }
        }
    }
    return bmp
}

@Composable
internal fun Thumb(url: String?) {
    val bmp = thumbBitmap(url)
    Box(Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)).background(Term.PanelHigh)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
