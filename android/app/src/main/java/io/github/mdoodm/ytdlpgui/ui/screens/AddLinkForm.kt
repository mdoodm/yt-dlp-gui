package io.github.mdoodm.ytdlpgui.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.mdoodm.ytdlpgui.AudioFormat
import io.github.mdoodm.ytdlpgui.Choice
import io.github.mdoodm.ytdlpgui.Quality
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.FieldLabel
import io.github.mdoodm.ytdlpgui.ui.KeyButton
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
        SwitchRow("Play when it's done", playWhenDone, onPlayWhenDone, "Opens the player once it's saved, or notifies you if the app isn't open.")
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
