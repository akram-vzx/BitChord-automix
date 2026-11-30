package com.music.bitchord.mixed

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.Song
import com.music.bitchord.download.DownloadState
import com.music.bitchord.download.Downloads
import com.music.bitchord.playback.smart.AutomixModels
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.ui.components.MixedGoldLabel
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.ActionPill
import com.music.bitchord.ui.theme.ArtworkPalette
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SONG_H = 72.dp
private val PILL_H = 52.dp
private val GREEN = Color(0xFF1ED760)

/**
 * A mixed playlist's page: the songs in Spotify's edit layout — artwork, title,
 * tempo and key, a handle to drag by — with a pill between each pair that says
 * whether (and how) they are mixed.
 *
 * Tapping the pill of a pair with no mix builds one; tapping an Auto or Manual
 * pill opens the editor on it.
 */
@Composable
fun MixedPlaylistScreen(
    browseId: String,
    currentVideoId: String?,
    isPlaying: Boolean,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onPlay: (songs: List<Song>, index: Int) -> Unit,
    host: MixedPreviewHost,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by MixedPlaylists.playlists.collectAsStateWithLifecycle()
    val playlist = playlists.firstOrNull { it.id == MixedPlaylists.idOf(browseId) }
    if (playlist == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    @Suppress("UNUSED_VARIABLE") val revision by MixedAnalysis.revision.collectAsStateWithLifecycle()
    val working by MixedAnalysis.working.collectAsStateWithLifecycle()
    val building by MixedBuilds.inProgress.collectAsStateWithLifecycle()
    val downloads by Downloads.active.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var sortPending by remember { mutableStateOf<List<Song>?>(null) }

    val songs = playlist.songs
    val ids = songs.map { it.videoId to it.localUri }
    LaunchedEffect(ids) {
        MixedAnalysis.warm(songs)
        MixedAnalysis.enqueue(songs.filter { it.localUri != null })
    }
    LaunchedEffect(Unit) {
        MixedBuilds.problems.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }

    val editorPair = editing?.let { (from, to) ->
        val a = songs.firstOrNull { it.videoId == from }
        val b = songs.firstOrNull { it.videoId == to }
        if (a != null && b != null) a to b else null
    }
    BackHandler(enabled = editorPair == null) { onBack() }
    // The app's own page controls (search, sort, more) float above every page; they would sit on the editor's buttons.
    // Opening the editor pauses the app's music; closing it puts the player back as it was.
    val editorOpen = editorPair != null
    DisposableEffect(editorOpen) {
        MixedUiState.setEditorOpen(editorOpen)
        val before = MixedPlayback.activeId()
        if (editorOpen) host.enter()
        onDispose {
            MixedUiState.setEditorOpen(false)
            if (editorOpen) {
                host.exit()
                MixedPlayback.setPreview(null, null, null)
                MixedPlayback.activate(before)
            }
        }
    }

    val songCount by rememberUpdatedState(songs.size)
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val itemPx = with(density) { (SONG_H + PILL_H).toPx() }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragDelta by remember { mutableFloatStateOf(0f) }
    val dragTarget = if (dragFrom >= 0) (dragFrom + (dragDelta / itemPx).roundToInt()).coerceIn(0, (songs.size - 1).coerceAtLeast(0)) else -1

    val readySongs = songs.filter { it.localUri != null }
    val minutes = readySongs.sumOf { MixedAnalysis.listedSeconds(it) }.div(60.0).roundToInt()
    val pending = songs.count { it.localUri == null }
    val models by AutomixModels.state.collectAsStateWithLifecycle()
    val modelNow = models
    val unmeasured = readySongs.count { MixedAnalysis.tempoOf(it) == null }
    val status = when {
        modelNow is AutomixModels.State.Downloading ->
            "Downloading the Automix model… ${(modelNow.fraction * 100).toInt()}%"
        modelNow is AutomixModels.State.Failed && unmeasured > 0 -> "Couldn't download the Automix model. Tap to retry."
        pending > 0 -> "Downloading $pending song${if (pending == 1) "" else "s"}…"
        else -> "On this device"
    }
    val retryModel: (() -> Unit)? = if (modelNow is AutomixModels.State.Failed && unmeasured > 0) {
        { AutomixModels.download(); MixedAnalysis.enqueue(readySongs) }
    } else null

    // The page takes its colours from the cover, as every other playlist page does.
    val palette = rememberArtworkPalette(imageUrl = playlist.coverUrl)
    var removing by remember { mutableStateOf<Int?>(null) }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.wash, palette.background)))) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp),
        ) {
            item(key = "header") {
                Header(
                    palette = palette,
                    playlist = playlist,
                    minutes = minutes,
                    pending = pending,
                    status = status,
                    onStatusClick = retryModel,
                    onBack = onBack,
                    onMenu = { menuOpen = true },
                    menuOpen = menuOpen,
                    onDismissMenu = { menuOpen = false },
                    onRename = { menuOpen = false; renaming = true },
                    onDelete = { menuOpen = false; deleting = true },
                    onRetry = { menuOpen = false; MixedPlaylists.retryPending(playlist.id) },
                    canPlay = readySongs.isNotEmpty(),
                    onPlay = {
                        if (readySongs.isNotEmpty()) {
                            MixedPlayback.activate(playlist.id)
                            onPlay(readySongs, 0)
                        }
                    },
                    canSort = songs.size >= 3,
                    onSort = {
                        scope.launch { sortPending = MixedPlaylists.orderByMixing(playlist.id) }
                    },
                )
            }
            if (songs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No songs yet. Open the ⋮ menu of any song, choose Add to playlist and tick this playlist. Each song is downloaded first, then measured for tempo and key.",
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                        color = palette.onBackgroundVariant,
                        fontSize = 15.sp,
                    )
                }
            }
            itemsIndexed(songs, key = { _, song -> song.videoId }) { index, song ->
                val next = songs.getOrNull(index + 1)
                val shift = when {
                    dragFrom < 0 -> 0f
                    index == dragFrom -> dragDelta
                    dragFrom < dragTarget && index in (dragFrom + 1)..dragTarget -> -itemPx
                    dragTarget < dragFrom && index in dragTarget until dragFrom -> itemPx
                    else -> 0f
                }
                val currentIndex = rememberUpdatedState(index)
                Column(
                    Modifier
                        .zIndex(if (index == dragFrom) 1f else 0f)
                        .graphicsLayer { translationY = shift }
                        .cadence { RowTouch.pulse(context) }
                        .then(
                            if (index == dragFrom) Modifier.shadow(8.dp, RoundedCornerShape(12.dp))
                                .background(palette.elevated, RoundedCornerShape(12.dp))
                            else Modifier,
                        ),
                ) {
                    SongRow(
                        palette = palette,
                        song = song,
                        tempo = MixedAnalysis.tempoOf(song),
                        analysing = song.videoId in working && MixedAnalysis.tempoOf(song) == null,
                        download = downloads[song.videoId],
                        isCurrent = song.videoId == currentVideoId,
                        isPlaying = isPlaying,
                        onClick = {
                            if (song.localUri != null) {
                                val at = readySongs.indexOfFirst { it.videoId == song.videoId }
                                if (at >= 0) {
                                    MixedPlayback.activate(playlist.id)
                                    onPlay(readySongs, at)
                                }
                            }
                        },
                        onRemove = { removing = currentIndex.value },
                        handle = Modifier.pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = {
                                    dragFrom = currentIndex.value
                                    dragDelta = 0f
                                },
                                onDragEnd = {
                                    // Worked out here from the live state: the target the rows were drawn with
                                    // was captured when this gesture began, and is long out of date by its end.
                                    val from = dragFrom
                                    val to = if (from >= 0) (from + (dragDelta / itemPx).roundToInt()).coerceIn(0, (songCount - 1).coerceAtLeast(0)) else -1
                                    dragFrom = -1
                                    dragDelta = 0f
                                    if (from >= 0 && to >= 0 && from != to) MixedPlaylists.move(playlist.id, from, to)
                                },
                                onDragCancel = {
                                    dragFrom = -1
                                    dragDelta = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragDelta += amount.y
                                    // Near the edge of the screen the list scrolls under the finger.
                                    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == currentIndex.value + 1 }
                                    if (info != null) {
                                        val centre = info.offset + dragDelta + info.size / 2f
                                        val edge = 140f
                                        val step = 18f
                                        if (centre > listState.layoutInfo.viewportEndOffset - edge) {
                                            listState.dispatchRawDelta(step); dragDelta += step
                                        } else if (centre < listState.layoutInfo.viewportStartOffset + edge) {
                                            listState.dispatchRawDelta(-step); dragDelta -= step
                                        }
                                    }
                                },
                            )
                        },
                    )
                    if (next != null) {
                        val transition = playlist.transitionBetween(song, next)
                        val buildingNow = MixedBuilds.key(playlist.id, song, next) in building
                        val state = if (buildingNow) MixState.MIXING else transition.state
                        JoinPill(
                            palette = palette,
                            state = state,
                            composite = transition.mix?.composite,
                            ready = song.localUri != null && next.localUri != null,
                            onClick = {
                                when (state) {
                                    MixState.NONE -> MixedBuilds.start(playlist.id, song, next)
                                    MixState.AUTO, MixState.MANUAL -> editing = song.videoId to next.videoId
                                    MixState.MIXING -> Unit
                                }
                            },
                        )
                    } else {
                        Spacer(Modifier.height(PILL_H))
                    }
                }
            }
        }
    }

    // "No mix" between songs not measured yet: say so, and that the measuring is at full power.
    val waitingFor = songs.zipWithNext().firstOrNull { (a, b) ->
        MixedBuilds.key(playlist.id, a, b) in building && (MixedAnalysis.tempoOf(a) == null || MixedAnalysis.tempoOf(b) == null)
    }
    waitingFor?.let { (a, b) ->
        val count = listOf(a, b).count { MixedAnalysis.tempoOf(it) == null }
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Analyzing", style = MaterialTheme.typography.titleLarge) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Analyzing $count song${if (count == 1) "" else "s"}, please wait", style = MaterialTheme.typography.bodyMedium)
                        Text("Working in full power", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { MixedBuilds.cancel(MixedBuilds.key(playlist.id, a, b)) }) { Text("Cancel") } },
        )
    }

    removing?.let { index ->
        val song = songs.getOrNull(index)
        if (song == null) removing = null else AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove from playlist?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("“${song.title}” and the transitions around it are removed from this playlist.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { MixedPlaylists.removeSong(playlist.id, index); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }

    editorPair?.let { (a, b) ->
        DisposableEffect(a.videoId, b.videoId) {
            val release = AutomixEffort.boost()
            MixedAnalysis.prioritise(listOf(a, b))
            onDispose { release() }
        }
        MixEditorScreen(
            playlistId = playlist.id,
            from = a,
            to = b,
            onClose = { editing = null },
            startPreview = { positionMs, mix ->
                MixedPlayback.activate(playlist.id)
                MixedPlayback.setPreview(a.videoId, b.videoId, mix)
                host.start(listOf(a, b), positionMs)
            },
            pausePreview = { host.pause() },
            resumePreview = { host.resume() },
            playhead = { host.playhead() },
        )
    }

    if (renaming) {
        var text by remember { mutableStateOf(playlist.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename playlist", style = MaterialTheme.typography.titleLarge) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { MixedPlaylists.rename(playlist.id, text); renaming = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete “${playlist.title}”?", style = MaterialTheme.typography.titleLarge) },
            text = { Text("The playlist and its transitions are removed. The downloaded songs stay in your downloads.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    MixedPlaylists.delete(playlist.id)
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
    sortPending?.let { order ->
        val lost = MixedPlaylists.manualLostBy(playlist.id, order)
        val unmeasured = songs.count { MixedAnalysis.tempoOf(it) == null }
        AlertDialog(
            onDismissRequest = { sortPending = null },
            title = { Text("Sort by transitions", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The songs are put in the order that gives each one the closest tempo and key to the one before it.")
                    Text(
                        "All manual transitions will be deleted, except those between songs that stay next to each other." +
                            if (lost > 0) " $lost of yours would be lost." else "",
                    )
                    if (unmeasured > 0) Text("$unmeasured song(s) have not been measured yet and are placed on a best guess.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    MixedPlaylists.applyOrder(playlist.id, order)
                    sortPending = null
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { sortPending = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(
    palette: ArtworkPalette,
    playlist: MixedPlaylist,
    minutes: Int,
    pending: Int,
    status: String,
    onStatusClick: (() -> Unit)?,
    onBack: () -> Unit,
    onMenu: () -> Unit,
    menuOpen: Boolean,
    onDismissMenu: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    canPlay: Boolean,
    onPlay: () -> Unit,
    canSort: Boolean,
    onSort: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            com.music.bitchord.ui.screens.CircleIconButton(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
            )
            Spacer(Modifier.weight(1f))
            Box {
                com.music.bitchord.ui.screens.CircleIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = "More",
                    onClick = onMenu,
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = onRename)
                    if (pending > 0) DropdownMenuItem(text = { Text("Retry downloads") }, onClick = onRetry)
                    DropdownMenuItem(text = { Text("Delete playlist") }, onClick = onDelete)
                }
            }
        }
        // The cover as a playlist's own page shows it: the same sleeve, its edge drawn, read at the header's resolution.
        Box(
            Modifier
                .size(232.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.elevated)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (playlist.coverUrl != null) {
                AsyncImage(
                    model = playlist.coverUrl.artworkAt(HEADER_ART_PX),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, modifier = Modifier.size(64.dp), tint = palette.onBackgroundVariant)
            }
            MixedGoldLabel(Modifier.align(Alignment.BottomStart), fontSize = 15.sp)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            playlist.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = palette.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Text(
            "Mixed playlist · ${playlist.songs.size} tracks${if (minutes > 0) " · $minutes min" else ""}",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.onBackgroundVariant,
        )
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = if (onStatusClick != null) MaterialTheme.colorScheme.error else palette.onBackgroundVariant,
            modifier = if (onStatusClick != null) Modifier.clickable(onClick = onStatusClick).padding(8.dp) else Modifier,
        )
        Spacer(Modifier.height(16.dp))
        // The page's own two pills — Play filled, the other outlined — so a glass setting restyles them with the rest.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionPill(
                icon = BitChordIcons.Play,
                label = "Play",
                onClick = { if (canPlay) onPlay() },
                filled = true,
                modifier = Modifier.weight(1f),
            )
            ActionPill(
                icon = Icons.Rounded.AutoAwesome,
                label = "Sort by mix",
                onClick = { if (canSort) onSort() },
                filled = false,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SongRow(
    palette: ArtworkPalette,
    song: Song,
    tempo: SongTempo?,
    analysing: Boolean,
    download: DownloadState?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    handle: Modifier,
) {
    val pending = song.localUri == null
    Row(
        Modifier.fillMaxWidth().height(SONG_H).clickable(onClick = onClick).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onRemove) {
            Icon(Icons.Rounded.RemoveCircleOutline, contentDescription = "Remove", tint = palette.onBackgroundVariant)
        }
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(palette.elevated),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                color = if (isCurrent) palette.accent else palette.onBackground,
                fontSize = 17.sp,
            )
            Text(
                song.artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = palette.onBackgroundVariant,
                fontSize = 14.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            when {
                pending && download is DownloadState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Failed", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
                pending -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Downloading", fontSize = 13.sp, color = palette.onBackgroundVariant)
                }
                tempo != null -> {
                    Text(MixOrdering.bpmLabel(tempo.bpm), fontSize = 14.sp, color = palette.onBackground)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        tempo.key?.let { CamelotBadge(it); Spacer(Modifier.width(6.dp)) }
                        Text(formatDuration(song.durationText), fontSize = 14.sp, color = palette.onBackgroundVariant)
                    }
                }
                else -> {
                    Text(if (analysing) "Analysing…" else "—", fontSize = 13.sp, color = palette.onBackgroundVariant)
                    Text(formatDuration(song.durationText), fontSize = 14.sp, color = palette.onBackgroundVariant)
                }
            }
        }
        Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.DragHandle, contentDescription = "Reorder", tint = palette.onBackgroundVariant)
        }
    }
}

/**
 * The pill between two songs, on the thin line that links their artwork, and — as between the songs of the
 * app's own lists — the rule that runs from the pill to the right edge. Auto says Auto; a chosen preset says
 * its name, and a hand-made mix says Custom, each with the waveform mark.
 */
@Composable
private fun JoinPill(palette: ArtworkPalette, state: MixState, composite: String?, ready: Boolean, onClick: () -> Unit) {
    val pillColor = palette.elevated
    val isAuto = (state == MixState.AUTO || state == MixState.MANUAL) && (composite == null || composite == "auto")
    val label = when {
        !ready -> "Waiting for download"
        state == MixState.NONE -> "No mix"
        state == MixState.MIXING -> "Mixing…"
        isAuto -> "Auto"
        composite == null || composite == PresetCatalog.CUSTOM -> "Custom"
        else -> PresetCatalog.composites.firstOrNull { it.id == composite }?.label ?: "Custom"
    }
    val clickable = ready && state != MixState.MIXING
    Row(
        Modifier
            .fillMaxWidth()
            .height(PILL_H)
            .drawBehind {
                // The link between the artworks is the pill's own colour.
                val x = 4.dp.toPx() + 48.dp.toPx() + 28.dp.toPx()
                drawLine(pillColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(56.dp))
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(pillColor)
                .clickable(enabled = clickable, onClick = onClick)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                state == MixState.MIXING -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.onBackground)
                isAuto || state == MixState.NONE || !ready ->
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = if (isAuto) Color.White else palette.onBackgroundVariant, modifier = Modifier.size(20.dp))
                else -> Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(label, fontSize = 16.sp, color = palette.onBackground)
            if (clickable && state != MixState.NONE) {
                Spacer(Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.onBackgroundVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f).height(1.dp).background(palette.divider))
    }
}
