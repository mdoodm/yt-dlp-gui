package io.github.mdoodm.ytdlpgui

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

/** How a delete went. */
sealed interface Deletion {
    data object Done : Deletion
    data object Failed : Deletion

    /**
     * Android asks the person first (the file belongs to another app). Launch [sender]; when they allow it, call
     * [FileDelete.afterConsent] with [retry].
     */
    class Ask(val sender: IntentSender, val retry: Boolean) : Deletion
}

/** Pure decisions behind [FileDelete], covered by JVM tests. */
object DeleteRules {
    enum class Next { Done, AskSystem, AskThenRetry, Fail }

    /** After ContentResolver.delete returned [rows]: done when a row went or the file is gone anyway. */
    fun afterDelete(rows: Int, stillThere: Boolean, sdk: Int): Next = when {
        rows > 0 || !stillThere -> Next.Done
        sdk >= 30 -> Next.AskSystem
        else -> Next.Fail
    }

    /**
     * After the delete was refused. Android 11 and later: a system delete request (the system deletes the file).
     * Android 10: the exception's own consent dialog, then try again.
     */
    fun afterDenied(sdk: Int, recoverable: Boolean): Next = when {
        sdk >= 30 -> Next.AskSystem
        recoverable -> Next.AskThenRetry
        else -> Next.Fail
    }

    /** Positions in the player's queue holding [id], last first, so removing them one by one keeps the rest valid. */
    fun queueIndexes(mediaIds: List<String>, id: Long): List<Int> = mediaIds.indices.filter { mediaIds[it] == id.toString() }.reversed()

    /** What the player does: stop when the deleted file is playing and nothing comes after it, else drop it from the queue. */
    fun stopPlayer(playingId: Long?, id: Long, hasNext: Boolean) = playingId == id && !hasNext
}

/** Deletes downloaded files from shared storage. */
object FileDelete {
    /** Outlives the screen, so a delete that has started always finishes its clean-up. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Deletes [uri] off the main thread. [mayAsk] is false on the retry after consent, so it never asks twice. */
    suspend fun delete(ctx: Context, uri: Uri, mayAsk: Boolean = true): Deletion = withContext(Dispatchers.IO) {
        val sdk = Build.VERSION.SDK_INT
        var recoverable: RecoverableSecurityException? = null
        val next = try {
            val rows = ctx.contentResolver.delete(uri, null, null)
            DeleteRules.afterDelete(rows, rows == 0 && fileExists(ctx, uri), sdk)
        } catch (e: SecurityException) {
            recoverable = e as? RecoverableSecurityException
            DeleteRules.afterDenied(sdk, recoverable != null)
        } catch (e: Exception) {
            DeleteRules.Next.Fail
        }
        when (next) {
            DeleteRules.Next.Done -> Deletion.Done
            DeleteRules.Next.Fail -> Deletion.Failed
            DeleteRules.Next.AskThenRetry -> recoverable?.takeIf { mayAsk }?.let { Deletion.Ask(it.userAction.actionIntent.intentSender, retry = true) } ?: Deletion.Failed
            DeleteRules.Next.AskSystem -> if (mayAsk && Build.VERSION.SDK_INT >= 30) {
                runCatching { Deletion.Ask(MediaStore.createDeleteRequest(ctx.contentResolver, listOf(uri)).intentSender, retry = false) }
                    .getOrDefault(Deletion.Failed)
            } else Deletion.Failed
        }
    }

    /** After the person allowed it: Android 10 deletes again ([retry]); Android 11 and later already deleted it. */
    suspend fun afterConsent(ctx: Context, uri: Uri, retry: Boolean): Deletion =
        if (retry) delete(ctx, uri, mayAsk = false)
        else withContext(Dispatchers.IO) { if (fileExists(ctx, uri)) Deletion.Failed else Deletion.Done }

    /**
     * Everything that pointed at the deleted file [uri] of entry [id]: its row in the folder list, its resume position
     * and last-played mark, its history entry (no Undo, the file is gone; folder entries have none), and the player's
     * queue. Call on the main thread.
     */
    suspend fun forget(ctx: Context, id: Long, uri: String) {
        FolderMedia.drop(uri)
        dropFromPlayer(id)
        History.remove(id)
        // A tombstone: the playback service may still save a position or last-played mark for it while it catches up.
        withContext(Dispatchers.IO) { ResumePositions.forget(id) }
        FolderMedia.refresh(ctx)
    }

    private fun dropFromPlayer(id: Long) {
        val c = Playback.controller.value ?: return
        if (DeleteRules.stopPlayer(Playback.now.value.id, id, c.hasNextMediaItem())) { Playback.close(); return }
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        DeleteRules.queueIndexes(ids, id).forEach { c.removeMediaItem(it) }
    }
}
