package io.github.mdoodm.ytdlpgui.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * In-app feedback through one shared snackbar host, replacing Toasts (which cannot carry an action and which
 * TalkBack may not read). Keep Toast only where there is no window, such as the notification's Stop all.
 *
 * Wiring (the shell does this once):
 *   AppTheme { ProvideFeedback { Scaffold(snackbarHost = { FeedbackHost() }) { ... } } }
 * Use (any screen):
 *   val notifier = rememberNotifier()
 *   notifier.message("That text has no link in it.")
 *   notifier.undo("Removed.") { Downloads.restore(copy) }
 * Outside the shell (previews, ShareActivity) nothing provides [LocalFeedback], and [rememberNotifier] falls back to
 * a Toast.
 */

/** Shows snackbars from click handlers without each screen managing a coroutine scope. */
@Stable
class Feedback(val host: SnackbarHostState, private val scope: CoroutineScope) {
    /** A short message, optionally with one action ("Already in the queue." + Show). A new message replaces the current one. */
    fun message(text: String, actionLabel: String? = null, long: Boolean = false, onAction: (() -> Unit)? = null) {
        scope.launch {
            if (host.showMessage(text, actionLabel, long) == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    /** "Removed. Undo": runs [onUndo] if the person taps Undo before it times out. */
    fun undo(text: String = "Removed.", actionLabel: String = "Undo", onUndo: () -> Unit) {
        scope.launch { host.showUndo(text, actionLabel, onUndo) }
    }
}

/** The shared feedback channel, provided by [ProvideFeedback]; null outside one. Screens use [rememberNotifier]. */
val LocalFeedback = staticCompositionLocalOf<Feedback?> { null }

/**
 * Feedback for a screen: snackbars through [LocalFeedback] when the shell provides it, otherwise a Toast (an action
 * or Undo can't be offered on a Toast, so it becomes a plain message).
 */
@Stable
class Notifier(private val feedback: Feedback?, private val ctx: Context) {
    fun message(text: String, actionLabel: String? = null, long: Boolean = false, onAction: (() -> Unit)? = null) {
        if (feedback != null) feedback.message(text, actionLabel, long, onAction)
        else Toast.makeText(ctx, text, if (long || actionLabel != null) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun undo(text: String = "Removed.", actionLabel: String = "Undo", onUndo: () -> Unit) {
        if (feedback != null) feedback.undo(text, actionLabel, onUndo) else Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    }
}

/** The [Notifier] for the current composition. */
@Composable
fun rememberNotifier(): Notifier {
    val feedback = LocalFeedback.current
    val ctx = LocalContext.current
    return remember(feedback, ctx) { Notifier(feedback, ctx) }
}

/** Provides one [SnackbarHostState] and [Feedback] to everything inside. */
@Composable
fun ProvideFeedback(host: SnackbarHostState = remember { SnackbarHostState() }, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val feedback = remember(host, scope) { Feedback(host, scope) }
    CompositionLocalProvider(LocalFeedback provides feedback, content = content)
}

/** The snackbar host, styled for the app: Raised2 with a Line edge, Ink text (13.91:1), Signal action (6.79:1). */
@Composable
fun FeedbackHost(modifier: Modifier = Modifier, host: SnackbarHostState = checkNotNull(LocalFeedback.current) { "FeedbackHost needs ProvideFeedback" }.host) =
    SnackbarHost(host, modifier) { data ->
        Snackbar(
            data,
            modifier = Modifier.border(1.dp, Palette.Line, MaterialTheme.shapes.medium),
            shape = MaterialTheme.shapes.medium,
            containerColor = Palette.Raised2, contentColor = Palette.Ink,
            actionColor = Palette.Signal, actionContentColor = Palette.Signal, dismissActionContentColor = Palette.Ink2,
        )
    }

/** Shows [text], replacing whatever is showing, and returns whether the action was tapped. */
suspend fun SnackbarHostState.showMessage(text: String, actionLabel: String? = null, long: Boolean = false): SnackbarResult {
    currentSnackbarData?.dismiss()
    return showSnackbar(
        message = text, actionLabel = actionLabel, withDismissAction = false,
        // An action needs time to reach: never auto-dismiss it as fast as a plain message.
        duration = when { long || actionLabel != null -> SnackbarDuration.Long; else -> SnackbarDuration.Short },
    )
}

/** "Removed. Undo" (Short, no dismiss button); calls [onUndo] when Undo is tapped. */
suspend fun SnackbarHostState.showUndo(text: String = "Removed.", actionLabel: String = "Undo", onUndo: () -> Unit) {
    currentSnackbarData?.dismiss()
    if (showSnackbar(text, actionLabel, withDismissAction = false, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onUndo()
}
