package com.music.bitchord.mixed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Job
import androidx.compose.material3.Icon
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.SCRIM_COLOR
import com.music.bitchord.ui.components.optimizedHazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import com.music.bitchord.ui.components.IosMenuPopover
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.data.model.openableArtists
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.R
import androidx.compose.ui.res.stringResource
import com.music.bitchord.ui.components.IosMenuRow
import com.music.bitchord.ui.components.IosMenuSeparator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.statusBarsPadding
import com.music.bitchord.ui.components.TopFadeBlur
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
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
    fraction: Float? = null,
    onHide: () -> Unit = {},
) {
    HostedAlert { MixedProgressCard(hazeState, title, line, detail, cancelLabel, onCancel, fraction, onHide) }
}

@Composable
private fun MixedProgressCard(
    hazeState: HazeState,
    title: String,
    line: String,
    detail: String,
    cancelLabel: String,
    onCancel: () -> Unit,
    fraction: Float?,
    onHide: () -> Unit,
) {
    AlertScaffold(hazeState = hazeState, onDismiss = onHide) {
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
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp).fillMaxWidth(),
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
    holdMs: Long = 3_000L,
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

// ---- the menu a long press on a song opens -----------------------------------------------------

/**
 * The app's own popover, the one every song's menu uses, hung off the row that was held. "Remove" is offered
 * only for a song of the playlist, not for a suggested one.
 */
@Composable
internal fun MixedSongMenu(
    hazeState: HazeState,
    anchor: Rect,
    song: Song,
    onOpenArtist: (Song) -> Unit,
    onOpenAlbum: (Song) -> Unit,
    onSongInfo: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
    /** Null where the speed cannot be changed: a song not measured yet, or one that is not in the playlist. */
    onSpeed: (() -> Unit)? = null,
) {
    HostedAlert {
        var open by remember { mutableStateOf(true) }
        val scope = rememberCoroutineScope()
        // A song added from a list of search results may not say which album or artist page it belongs to;
        // they are asked for as the menu opens, as the app's own song menu does.
        var linked by remember { mutableStateOf(song) }
        LaunchedEffect(song.videoId) {
            val lacking = song.albumId == null || song.openableArtists().isEmpty()
            if (!lacking || song.videoId.length != 11) return@LaunchedEffect
            val extra = YtMusicRepository.trackLinks(song.videoId).getOrNull() ?: return@LaunchedEffect
            linked = song.copy(
                artistId = song.artistId ?: extra.artistId,
                artists = if (song.artists.size >= extra.artists.size) song.artists else extra.artists,
                albumId = song.albumId ?: extra.albumId,
                albumName = song.albumName ?: extra.albumName,
            )
        }
        // The popover plays its way out when [open] goes false; the entry is let go once that has had time.
        fun close(then: () -> Unit) {
            if (!open) return
            open = false
            scope.launch {
                delay(240)
                onDismiss()
                then()
            }
        }
        Box(Modifier.fillMaxSize()) {
            IosMenuPopover(
                item = if (open) true else null,
                anchor = anchor,
                onDismiss = { close {} },
                hazeState = hazeState,
            ) {
                if (linked.albumId != null) {
                    IosMenuRow(label = stringResource(R.string.open_album), icon = SfIcons.Album, onClick = { close { onOpenAlbum(linked) } })
                }
                if (linked.openableArtists().isNotEmpty()) {
                    IosMenuRow(label = stringResource(R.string.open_artist), icon = SfIcons.Artist, onClick = { close { onOpenArtist(linked) } })
                }
                IosMenuRow(label = stringResource(R.string.song_info), icon = SfIcons.Info, onClick = { close { onSongInfo(linked) } })
                IosMenuRow(label = stringResource(R.string.add_to_playlist), icon = SfIcons.AddToPlaylist, onClick = { close { onAddToPlaylist(linked) } })
                if (onSpeed != null) {
                    IosMenuRow(label = "Change song speed", icon = Icons.Rounded.Speed, onClick = { close(onSpeed) })
                }
                if (onRemove != null) {
                    IosMenuSeparator()
                    IosMenuRow(label = "Remove from this playlist", icon = SfIcons.Trash, onClick = { close(onRemove) })
                }
            }
        }
    }
}

// ---- Change song speed -------------------------------------------------------------------------

internal data class SpeedNeighbour(val song: Song, val bpm: Double?)

private const val SPEED_LOWEST = 0.7
private const val SPEED_HIGHEST = 1.3

/**
 * A frosted sheet from the bottom of the screen: the song's tempo on a ruler to drag, quick steps of 10%, and
 * the songs on either side of it with the tempo they have, so the change can be judged against them.
 */
@Composable
internal fun MixedSpeedSheet(
    hazeState: HazeState,
    baseBpm: Double,
    song: Song,
    initial: SongSound,
    previous: SpeedNeighbour?,
    next: SpeedNeighbour?,
    onPreview: () -> Unit,
    onSave: (SongSound) -> Unit,
    onDismiss: () -> Unit,
) {
    HostedAlert { SpeedSheetCard(hazeState, baseBpm, song, initial, previous, next, onPreview, onSave, onDismiss) }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun SpeedSheetCard(
    hazeState: HazeState,
    baseBpm: Double,
    song: Song,
    initial: SongSound,
    previous: SpeedNeighbour?,
    next: SpeedNeighbour?,
    onPreview: () -> Unit,
    onSave: (SongSound) -> Unit,
    onDismiss: () -> Unit,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    var bpm by remember { mutableStateOf(baseBpm * initial.rate) }
    var pitchLock by remember { mutableStateOf(initial.pitchLock) }
    var reverb by remember { mutableStateOf(initial.reverb) }
    val sound = SongSound(MixedRenders.normalise(bpm / baseBpm), pitchLock, reverb)
    // Slides up as it opens and back down before it is let go.
    val rise = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(280)) }
    fun close(then: () -> Unit) {
        if (closing) return
        closing = true
        scope.launch {
            rise.animateTo(0f, tween(220))
            then()
        }
    }
    // A neighbour's tempo can lie outside the usual range: the ruler then reaches as far as it. The ends only
    // move when such a tempo is taken, never under the finger, where they would break the drag off.
    var low by remember { mutableStateOf(minOf(baseBpm * SPEED_LOWEST, bpm)) }
    var high by remember { mutableStateOf(maxOf(baseBpm * SPEED_HIGHEST, bpm)) }
    fun take(other: Double) {
        bpm = other.coerceIn(baseBpm * 0.5, baseBpm * 2.0)
        low = minOf(low, bpm)
        high = maxOf(high, bpm)
    }
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val percent = (bpm / baseBpm - 1.0) * 100.0

    Box(
        Modifier.fillMaxSize().background(SCRIM_COLOR.copy(alpha = SCRIM_COLOR.alpha * rise.value)).clickable(
            indication = null,
            interactionSource = remember { MutableInteractionSource() },
            onClick = { close(onDismiss) },
        ),
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { translationY = (1f - rise.value) * size.height }
                .clip(shape)
                .then(
                    if (reduceDynamicBlur) Modifier.background(MaterialTheme.colorScheme.surface)
                    else Modifier.optimizedHazeEffect(state = hazeState, style = HazeMaterials.regular(MaterialTheme.colorScheme.surface)),
                )
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {})
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Cancel", fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clickable { close(onDismiss) }.padding(vertical = 8.dp, horizontal = 4.dp),
                )
                Text(
                    "Song speed", fontSize = 19.sp, fontWeight = FontWeight.W600, color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                Text(
                    "Save", fontSize = 17.sp, color = MIXED_ACCENT, fontWeight = FontWeight.W600,
                    modifier = Modifier.clickable { close { onSave(sound) } }.padding(vertical = 8.dp, horizontal = 4.dp),
                )
            }
            Text(
                "${exactBpm(bpm)} bpm", fontSize = 52.sp, fontWeight = FontWeight.Bold, color = MIXED_ACCENT,
                modifier = Modifier.padding(top = 18.dp),
            )
            Text(
                "(${if (percent >= 0) "+" else ""}${"%.1f".format(Locale.ROOT, percent)}%)", fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SpeedRuler(bpm = bpm, low = low, high = high, onChange = { bpm = it })
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(-30, -20, -10, 0, 10, 20, 30).forEach { step ->
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable { bpm = baseBpm * (1.0 + step / 100.0) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (if (step > 0) "+" else "") + "$step%", fontSize = 13.sp, maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            SoundRow(
                song = song,
                sound = sound,
                onReverb = { reverb = !reverb },
                onPitchLock = { pitchLock = !pitchLock },
                onPreview = onPreview,
                closing = closing,
            )
            Column(Modifier.fillMaxWidth().padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                previous?.let { neighbour ->
                    NeighbourLine("Previous song", neighbour) { neighbour.bpm?.let(::take) }
                }
                next?.let { neighbour ->
                    NeighbourLine("Next song", neighbour) { neighbour.bpm?.let(::take) }
                }
            }
        }
    }
}

private enum class PreviewState { IDLE, LOADING, PLAYING, PAUSED }

/**
 * Reverb and pitch lock, and between them the button that plays half a minute of the song as it would be saved.
 * Changing anything drops what was made: the next press makes it again.
 */
@Composable
private fun SoundRow(
    song: Song,
    sound: SongSound,
    onReverb: () -> Unit,
    onPitchLock: () -> Unit,
    onPreview: () -> Unit,
    closing: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(PreviewState.IDLE) }
    var job by remember { mutableStateOf<Job?>(null) }
    // A player of its own, so the app's queue is left exactly as it was.
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(0L)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (state == PreviewState.PLAYING || state == PreviewState.PAUSED) {
                    state = if (playWhenReady) PreviewState.PLAYING else PreviewState.PAUSED
                }
            }
        }
        player.addListener(listener)
        onDispose {
            job?.cancel()
            player.removeListener(listener)
            player.release()
            MixedRenders.clearPreviews()
        }
    }
    fun stop() {
        job?.cancel()
        job = null
        state = PreviewState.IDLE
        player.stop()
        player.clearMediaItems()
    }
    LaunchedEffect(sound, closing) { stop() }

    fun press() {
        when (state) {
            PreviewState.IDLE -> {
                state = PreviewState.LOADING
                onPreview()
                job = scope.launch {
                    val uri = MixedRenders.preview(song, sound)
                    if (uri == null) {
                        state = PreviewState.IDLE
                        MixedBuilds.report("Couldn't make a preview of \u201c${song.title}\u201d.")
                    } else {
                        player.setMediaItem(MediaItem.fromUri(uri))
                        player.prepare()
                        state = PreviewState.PLAYING
                        player.play()
                    }
                }
            }
            PreviewState.LOADING -> stop()
            PreviewState.PLAYING -> player.pause()
            PreviewState.PAUSED -> {
                onPreview()
                player.play()
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SoundToggle("Reverb", sound.reverb, onReverb, Modifier.weight(1f))
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).clickable { press() },
            contentAlignment = Alignment.Center,
        ) {
            if (state == PreviewState.LOADING) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = MIXED_ACCENT)
            } else {
                Icon(
                    if (state == PreviewState.PLAYING) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state == PreviewState.PLAYING) "Pause preview" else "Play preview",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        SoundToggle("Pitch lock", sound.pitchLock, onPitchLock, Modifier.weight(1f))
    }
}

@Composable
private fun SoundToggle(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) MIXED_ACCENT else Color.White.copy(alpha = 0.10f))
            .toggleable(value = on, role = Role.Switch, onValueChange = { onClick() })
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, maxLines = 1, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun NeighbourLine(label: String, neighbour: SpeedNeighbour, onTempoClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AsyncImage(
            model = neighbour.song.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f)),
        )
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(neighbour.song.title, fontSize = 17.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
            Text(neighbour.song.artist, fontSize = 14.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        neighbour.bpm?.let {
            // Tapping the tempo gives this song that tempo.
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.10f))
                    .clickable(onClick = onTempoClick).padding(horizontal = 14.dp, vertical = 9.dp),
            ) { Text("${exactBpm(it)} bpm", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}

/** A ruler that slides under a fixed blue marker as the finger drags it. */
@Composable
private fun SpeedRuler(bpm: Double, low: Double, high: Double, onChange: (Double) -> Unit) {
    val measurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val latest by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(bpm)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(78.dp)
            .padding(top = 6.dp)
            .pointerInput(low, high) {
                val perBpm = 18.dp.toPx()
                detectHorizontalDragGestures { change, amount ->
                    change.consume()
                    latest((current - amount / perBpm).coerceIn(low, high))
                }
            },
    ) {
        val perBpm = 18.dp.toPx()
        val centre = size.width / 2f
        val top = 22.dp.toPx()
        val first = floor(bpm - centre / perBpm).toInt() - 1
        val last = ceil(bpm + centre / perBpm).toInt() + 1
        for (k in first..last) {
            val x = centre + ((k - bpm) * perBpm).toFloat()
            val major = k % 5 == 0
            val length = if (major) 26.dp.toPx() else 16.dp.toPx()
            drawLine(
                color = Color.White.copy(alpha = if (major) 0.75f else 0.35f),
                start = Offset(x, top), end = Offset(x, top + length), strokeWidth = 1.5.dp.toPx(),
            )
            if (major && k > 0) {
                val layout = measurer.measure(k.toString(), TextStyle(fontSize = 12.sp, color = labelColor))
                drawText(layout, topLeft = Offset(x - layout.size.width / 2f, top + length + 4.dp.toPx()))
            }
        }
        val marker = Path().apply {
            moveTo(centre - 8.dp.toPx(), 4.dp.toPx())
            lineTo(centre + 8.dp.toPx(), 4.dp.toPx())
            lineTo(centre, 17.dp.toPx())
            close()
        }
        drawPath(marker, MIXED_ACCENT)
        drawLine(MIXED_ACCENT, Offset(centre, top), Offset(centre, top + 26.dp.toPx()), strokeWidth = 2.dp.toPx())
    }
}

/** Lets whoever shows a [MixedSheet] send it back down before letting it go. */
internal class MixedSheetControl {
    var then by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun close(then: () -> Unit) {
        if (this.then == null) this.then = then
    }
}

/**
 * A frosted sheet from the bottom of the screen, no taller than [maxFraction] of it, so the top of the page it
 * covers stays in view. The glass is the one the speed sheet has.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun MixedSheet(
    hazeState: HazeState,
    maxFraction: Float,
    onDismiss: () -> Unit,
    control: MixedSheetControl = remember { MixedSheetControl() },
    content: @Composable ColumnScope.() -> Unit,
) {
    HostedAlert { SheetShell(hazeState, maxFraction, onDismiss, control, content) }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun SheetShell(
    hazeState: HazeState,
    maxFraction: Float,
    onDismiss: () -> Unit,
    control: MixedSheetControl,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val rise = remember { Animatable(0f) }
    LaunchedEffect(control.then) {
        val then: (() -> Unit)? = control.then
        rise.animateTo(if (then == null) 1f else 0f, tween(if (then == null) 260 else 220))
        then?.invoke()
    }
    Box(
        Modifier.fillMaxSize().background(SCRIM_COLOR.copy(alpha = SCRIM_COLOR.alpha * rise.value)).clickable(
            indication = null,
            interactionSource = remember { MutableInteractionSource() },
            onClick = { control.close(onDismiss) },
        ),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = (screenHeight * maxFraction).dp)
                    .graphicsLayer { translationY = (1f - rise.value) * size.height }
                    .clip(shape)
                    .then(
                        if (reduceDynamicBlur) Modifier.background(MaterialTheme.colorScheme.surface)
                        else Modifier.optimizedHazeEffect(state = hazeState, style = HazeMaterials.regular(MaterialTheme.colorScheme.surface)),
                    )
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {})
                    .navigationBarsPadding(),
                content = content,
            )
        }
    }
}

/** Where the mixer's top bar is drawn: outside the page that frosted glass is sampled from, so the blur has something to blur. */
internal object MixedChromeHost {
    val entries = mutableStateMapOf<Any, @Composable () -> Unit>()

    @Composable
    fun Render() {
        entries.entries.toList().forEach { (token, body) -> key(token) { body() } }
    }
}

/** Draws [content] in the host, at the top of the screen over the app's progressive blur, for as long as this is in the composition. */
@Composable
internal fun MixedTopChrome(hazeState: HazeState, content: @Composable () -> Unit) {
    val token = remember { Any() }
    DisposableEffect(token) { onDispose { MixedChromeHost.entries.remove(token) } }
    SideEffect {
        MixedChromeHost.entries[token] = {
            Box(Modifier.fillMaxWidth()) {
                TopFadeBlur(hazeState = hazeState, pageColor = MaterialTheme.colorScheme.background)
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    Box(Modifier.statusBarsPadding()) { content() }
                }
            }
        }
    }
}
