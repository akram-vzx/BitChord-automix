package com.music.bitchord.mixed

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.ui.components.AlertAction
import com.music.bitchord.ui.components.AlertRule
import com.music.bitchord.ui.components.AlertScaffold
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The mixed playlists' own two-action alert: the same frosted shell the addon editor and the other
 * confirmations use, with a title that can be given a modifier of its own.
 */
@Composable
internal fun MixedAlert(
    hazeState: HazeState,
    title: String,
    description: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelLabel: String = "Cancel",
    destructive: Boolean = false,
    titleModifier: Modifier = Modifier,
) {
    HostedAlert {
        MixedAlertCard(hazeState, title, description, confirmLabel, onConfirm, onDismiss, cancelLabel, destructive, titleModifier)
    }
}

@Composable
private fun MixedAlertCard(
    hazeState: HazeState,
    title: String,
    description: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelLabel: String,
    destructive: Boolean,
    titleModifier: Modifier,
) {
    AlertScaffold(hazeState = hazeState, onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 19.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                modifier = titleModifier,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = description,
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
        AlertRule()
        AlertAction(label = confirmLabel, emphasised = true, onClick = onConfirm, destructive = destructive)
        AlertRule()
        AlertAction(label = cancelLabel, emphasised = false, onClick = onDismiss)
    }
}

/** A frosted alert that waits for something: a spinner, two lines, and one way out. */
@Composable
internal fun MixedProgressAlert(
    hazeState: HazeState,
    title: String,
    line: String,
    detail: String,
    cancelLabel: String,
    onCancel: () -> Unit,
) {
    HostedAlert { MixedProgressCard(hazeState, title, line, detail, cancelLabel, onCancel) }
}

@Composable
private fun MixedProgressCard(
    hazeState: HazeState,
    title: String,
    line: String,
    detail: String,
    cancelLabel: String,
    onCancel: () -> Unit,
) {
    AlertScaffold(hazeState = hazeState, onDismiss = {}) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 19.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        AlertRule()
        AlertAction(label = cancelLabel, emphasised = false, onClick = onCancel)
    }
}

/**
 * Waits for a finger to stay down on this for [holdMs] without moving off it, then calls [onHold]; [onRelease]
 * follows when the finger lifts. A shorter touch is left alone, and so is what it does to the element. A hold
 * that did fire swallows its own lift, so the tap underneath does not go off as well.
 */
internal fun Modifier.easterEggHold(
    holdMs: Long = 4_000L,
    onRelease: () -> Unit = {},
    onHold: () -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var held = true
        withTimeoutOrNull(holdMs) {
            waitForUpOrCancellation()
            held = false
        }
        if (held) {
            onHold()
            waitForUpOrCancellation()?.consume()
            onRelease()
        }
    }
}

/**
 * Where the mixed playlists' alerts are drawn. The playlist screen sits inside the page that frosted glass is
 * sampled from, and a card cannot blur the layer it is part of, so the alert is handed to [Render], which
 * MainActivity calls beside the app's other alerts, outside that page.
 */
internal object MixedAlertHost {
    val entries = mutableStateMapOf<Any, @Composable () -> Unit>()

    @Composable
    fun Render() {
        entries.entries.toList().forEach { (token, body) -> key(token) { body() } }
    }
}

/** Shows [body] in the host for as long as this is in the composition. */
@Composable
private fun HostedAlert(body: @Composable () -> Unit) {
    val token = remember { Any() }
    DisposableEffect(token) { onDispose { MixedAlertHost.entries.remove(token) } }
    SideEffect { MixedAlertHost.entries[token] = body }
}

/** A frosted alert with one line of text to edit: the name of a playlist. */
@Composable
internal fun MixedInputAlert(
    hazeState: HazeState,
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    HostedAlert { MixedInputCard(hazeState, title, initial, confirmLabel, onConfirm, onDismiss) }
}

@Composable
private fun MixedInputCard(
    hazeState: HazeState,
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertScaffold(hazeState = hazeState, onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 19.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, fontWeight = FontWeight.W600),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.padding(top = 12.dp).fillMaxWidth().focusRequester(focus),
            )
        }
        AlertRule()
        AlertAction(label = confirmLabel, emphasised = true, onClick = { onConfirm(text.trim()) })
        AlertRule()
        AlertAction(label = "Cancel", emphasised = false, onClick = onDismiss)
    }
}
