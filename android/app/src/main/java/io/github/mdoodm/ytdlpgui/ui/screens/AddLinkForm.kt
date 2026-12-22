package io.github.mdoodm.ytdlpgui.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.mdoodm.ytdlpgui.AudioFormat
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.PlayWhenDone
import io.github.mdoodm.ytdlpgui.Quality
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.FieldLabel
import io.github.mdoodm.ytdlpgui.ui.KeyButton
import io.github.mdoodm.ytdlpgui.ui.Note
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.SwitchRow

/*
 * The add-link controls shared by the Queue composer and the share sheet (ShareActivity): quality chips, then a
 * secondary action and the one primary button that names the outcome ("Download 1080p", "Download 3 links").
 * The link field itself stays with the caller, so the Queue can keep the same field while the composer expands.
 */

/** The primary button's label for [count] links at [choice]. Pure. */
internal fun downloadLabel(choice: Choice, count: Int): String = when {
    count > 1 -> "Download $count links"
    count == 1 -> "Download ${choice.label}"
    else -> "Download"
}

/** Quality chips, plus audio format chips when "Audio only" is picked. Also used by Settings for the default. */
@Composable
internal fun ChoicePicker(choice: Choice, onChange: (Choice) -> Unit) {
    Actions {
        Quality.entries.forEach { q -> OptionChip(q.label, choice.quality == q, { onChange(choice.copy(quality = q)) }) }
    }
    if (choice.quality == Quality.AUDIO) {
        FieldLabel("Audio format", Modifier.padding(top = Space.S))
        Actions(Modifier.padding(top = Space.XS)) {
            AudioFormat.entries.forEach { a -> OptionChip(a.label, choice.audio == a, { onChange(choice.copy(audio = a)) }) }
        }
    }
}

/**
 * "Quality" chips and the action row. [secondary] sits on the left (Paste, Open app) and the filled primary on the
 * right; the row wraps at large font sizes instead of clipping. [enabled] gates the primary. A non-null [playWhenDone]
 * adds the "Play when it's done" switch above the buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddLinkForm(
    choice: Choice,
    onChoice: (Choice) -> Unit,
    linkCount: Int,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = linkCount > 0,
    secondary: (@Composable () -> Unit)? = null,
    playWhenDone: Boolean? = null,
    onPlayWhenDone: (Boolean) -> Unit = {},
) = Column(modifier.fillMaxWidth()) {
    FieldLabel("Quality", Modifier.padding(top = Space.M, bottom = Space.XS))
    ChoicePicker(choice, onChoice)
    if (playWhenDone != null) Column(Modifier.padding(top = Space.S)) {
        PlayWhenDoneSwitch(playWhenDone, onPlayWhenDone)
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(top = Space.M),
        horizontalArrangement = Arrangement.spacedBy(Space.S, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        secondary?.invoke()
        KeyButton(downloadLabel(choice, linkCount), onDownload, enabled = enabled)
    }
}

/** The note under the switch when it is on but no "Ready to play" notification could be shown. */
internal const val NOTIFICATIONS_OFF_NOTE = "Notifications are off, so it only plays if the app is open."

/**
 * "Play when it's done". Turning it on while notifications can't be shown asks for the permission (API 33+); when
 * that can't help (refused for good, or notifications switched off for the app) a note says it only plays while the
 * app is open.
 */
@Composable
private fun PlayWhenDoneSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var notificationsOn by remember { mutableStateOf(PlayWhenDone.notificationsOn(ctx)) }
    // Asked once per form; a second "no" from a permanently refused prompt would come back at once anyway.
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsOn = PlayWhenDone.notificationsOn(ctx) }
    // Notifications may have been turned on or off in system settings while the app was away.
    LifecycleResumeEffect(Unit) {
        notificationsOn = PlayWhenDone.notificationsOn(ctx)
        onPauseOrDispose { }
    }
    SwitchRow("Play when it's done", on, { turnedOn ->
        onChange(turnedOn)
        val need = PlayWhenDone.switchNeed(turnedOn, notificationsOn, Build.VERSION.SDK_INT, PlayWhenDone.permissionGranted(ctx), askable = !asked)
        if (need == PlayWhenDone.SwitchNeed.AskPermission && Build.VERSION.SDK_INT >= 33) {
            asked = true
            Downloads.prefs.notifyAsked = true   // the share sheet doesn't ask a second time after Download
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }, "Opens the player once it's saved, or notifies you if the app isn't open.")
    if (on && !notificationsOn) Note(NOTIFICATIONS_OFF_NOTE, Modifier.padding(top = Space.XS))
}
