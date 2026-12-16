package com.music.bitchord.mixed

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import dev.chrisbanes.haze.HazeState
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
    hazeState: HazeState,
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
    val essentiaProgress by EssentiaAnalyzer.progress.collectAsStateWithLifecycle()
    // Songs remembered at an address the downloads have moved on from are brought up to date when the page opens.
    LaunchedEffect(playlist.id) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MixedPlaylists.refreshUris() } }
    val building by MixedBuilds.inProgress.collectAsStateWithLifecycle()
    val downloads by Downloads.active.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var menuAnchor by remember { mutableStateOf(Rect.Zero) }
    var startPending by remember { mutableStateOf<Song?>(null) }
    var speedSong by remember { mutableStateOf<Song?>(null) }
    var reanalysingId by remember { mutableStateOf<String?>(null) }
    var reanalysisSeen by remember { mutableStateOf(false) }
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
    val unmeasured = readySongs.count { MixedAnalysis.tempoOf(it) == null }
    // Songs essentia could not make anything of and that nothing is working on now.
    val stuck = readySongs.count { MixedAnalysis.tempoOf(it) == null && it.videoId !in working }
    val status = when {
        pending > 0 -> "Downloading $pending song${if (pending == 1) "" else "s"}…"
        stuck > 0 -> "$stuck song${if (stuck == 1) "" else "s"} not measured. Hold one to re-analyze it."
        else -> "On this device"
    }
    val retryModel: (() -> Unit)? = null

    // The page takes its colours from the cover, as every other playlist page does.
    val palette = rememberArtworkPalette(imageUrl = playlist.coverUrl)
    var removing by remember { mutableStateOf<Int?>(null) }

    // The page's actions live in the three dots of the host's top bar.
    androidx.compose.runtime.SideEffect {
        MixedUiState.setPageActions(
            MixedPageActions(
                pending = pending,
                onRename = { renaming = true },
                onRetry = { MixedPlaylists.retryPending(playlist.id) },
                onDelete = { deleting = true },
            ),
        )
    }
    DisposableEffect(playlist.id) { onDispose { MixedUiState.setPageActions(null) } }

    // Decode the stretches of the songs that the editor will want, ahead of it: one join at a time, out of the way.
    LaunchedEffect(playlist.id, playlist.transitions.size, songs.size) {
        kotlinx.coroutines.delay(1_500)
        var warmed = 0
        for (i in 0 until songs.size - 1) {
            if (warmed >= 8) break
            val first = songs[i]
            val second = songs[i + 1]
            val mix = playlist.transitionBetween(first, second).mix ?: continue
            MixWaveCache.warm(context, first, second, mix)
            warmed++
        }
    }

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
                    topInset = contentPadding.calculateTopPadding(),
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
                        .then(
                            if (index == dragFrom) Modifier.shadow(8.dp, RoundedCornerShape(12.dp))
                                .background(palette.elevated, RoundedCornerShape(12.dp))
                            else Modifier,
                        ),
                ) {
                    SongRow(
                        palette = palette,
                        song = song,
                        // The tempo the song is played at: its own, times the speed it was given in this playlist.
                        tempo = MixedAnalysis.tempoOf(song)?.let { it.copy(bpm = it.bpm * playlist.rateOf(song)) },
                        analysing = song.videoId in working && MixedAnalysis.tempoOf(song) == null,
                        progress = essentiaProgress[song.videoId],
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
                        onLongClick = { anchor ->
                            menuAnchor = anchor
                            menuSong = song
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
        MixedProgressAlert(
            hazeState = hazeState,
            title = "Analyzing",
            line = "Analyzing $count song${if (count == 1) "" else "s"}, please wait",
            detail = "Working in full power",
            cancelLabel = "Cancel",
            onCancel = { MixedBuilds.cancel(MixedBuilds.key(playlist.id, a, b)) },
        )
    }

    removing?.let { index ->
        val song = songs.getOrNull(index)
        if (song == null) removing = null else MixedAlert(
            hazeState = hazeState,
            title = "Remove from playlist?",
            description = "“${song.title}” and the transitions around it are removed from this playlist.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = { MixedPlaylists.removeSong(playlist.id, index); removing = null },
            onDismiss = { removing = null },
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
            hazeState = hazeState,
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

    // The waiting alert of a re-analysis closes by itself once the song is no longer being measured.
    LaunchedEffect(reanalysingId, working) {
        val id = reanalysingId ?: return@LaunchedEffect
        if (id in working) reanalysisSeen = true
        else if (reanalysisSeen) {
            reanalysingId = null
            reanalysisSeen = false
        }
    }
    fun startReanalysis(song: Song, interrupt: Boolean) {
        reanalysisSeen = false
        MixedAnalysis.reanalyze(song, interrupt)
        reanalysingId = song.videoId
    }
    menuSong?.let { song ->
        MixedSongMenu(
            hazeState = hazeState,
            anchor = menuAnchor,
            onReanalyze = {
                menuSong = null
                val running = MixedAnalysis.runningId()
                // One song is measured at a time: asked for while another is, the listener chooses.
                if (running != null && running != song.videoId) startPending = song else startReanalysis(song, false)
            },
            onChangeSpeed = {
                menuSong = null
                speedSong = song
            },
            onDismiss = { menuSong = null },
        )
    }
    startPending?.let { song ->
        val runningTitle = songs.firstOrNull { it.videoId == MixedAnalysis.runningId() }?.title
        MixedAlert(
            hazeState = hazeState,
            title = "Another song is being analyzed",
            description = (runningTitle?.let { "“$it” is being analyzed now. " } ?: "") +
                "Start “${song.title}” first? The other one waits its turn.",
            confirmLabel = "Start",
            onConfirm = {
                startPending = null
                startReanalysis(song, true)
            },
            onDismiss = { startPending = null },
        )
    }
    speedSong?.let { song ->
        val at = songs.indexOfFirst { it.videoId == song.videoId }
        val baseBpm = MixedAnalysis.analysisOf(song.videoId)?.bpm
        if (at < 0 || baseBpm == null) {
            speedSong = null
        } else {
            fun neighbour(other: Song?): SpeedNeighbour? =
                other?.let { SpeedNeighbour(it, MixedAnalysis.tempoOf(it)?.bpm?.times(playlist.rateOf(it))) }
            MixedSpeedSheet(
                hazeState = hazeState,
                baseBpm = baseBpm,
                initialRate = playlist.rateOf(song),
                previous = neighbour(songs.getOrNull(at - 1)),
                next = neighbour(songs.getOrNull(at + 1)),
                onSave = { rate ->
                    MixedPlaylists.setSpeed(playlist.id, song.videoId, rate)
                    speedSong = null
                },
                onDismiss = { speedSong = null },
            )
        }
    }
    reanalysingId?.let { id ->
        val song = songs.firstOrNull { it.videoId == id }
        if (song == null) {
            reanalysingId = null
        } else {
            val shown = essentiaProgress[id]
            MixedProgressAlert(
                hazeState = hazeState,
                title = "Analyzing",
                line = "“${song.title}”" + (shown?.let { " ${(it * 100).roundToInt()}%" } ?: ""),
                detail = "Measured again with essentia",
                cancelLabel = "Cancel",
                onCancel = {
                    MixedAnalysis.cancel(id)
                    reanalysingId = null
                },
                fraction = shown,
                // A tap outside only hides it: the song keeps being measured, its row shows how far it is.
                onHide = {
                    reanalysingId = null
                    reanalysisSeen = false
                },
            )
        }
    }
    val unreadable by MixedAnalysis.unreadable.collectAsStateWithLifecycle()
    LaunchedEffect(unreadable) {
        if (unreadable != null) {
            reanalysingId = null
            reanalysisSeen = false
        }
    }
    unreadable?.takeIf { bad -> songs.any { it.videoId == bad.videoId } }?.let { bad ->
        MixedAlert(
            hazeState = hazeState,
            title = "This song can't be read",
            description = "\u201c${bad.title}\u201d plays, but its file can't be opened to be analyzed. " +
                "It will be removed from the app, with everything saved for it, and the app will restart. Add it again after that.",
            confirmLabel = "Remove and restart",
            onConfirm = {
                MixedAnalysis.clearUnreadable()
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    MixedPlaylists.purgeSong(bad)
                    // Time for what was just saved to reach the disk before the process goes.
                    kotlinx.coroutines.delay(900)
                    restartApp(context)
                }
            },
            onDismiss = { MixedAnalysis.clearUnreadable() },
        )
    }
    if (renaming) {
        MixedInputAlert(
            hazeState = hazeState,
            title = "Rename playlist",
            initial = playlist.title,
            confirmLabel = "Save",
            onConfirm = { name ->
                if (name.isNotBlank()) MixedPlaylists.rename(playlist.id, name)
                renaming = false
            },
            onDismiss = { renaming = false },
        )
    }
    if (deleting) {
        MixedAlert(
            hazeState = hazeState,
            title = "Delete “${playlist.title}”?",
            description = "The playlist and its transitions are removed. The downloaded songs stay in your downloads.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = {
                deleting = false
                MixedPlaylists.delete(playlist.id)
                onBack()
            },
            onDismiss = { deleting = false },
        )
    }
    sortPending?.let { order ->
        val unmeasured = songs.count { MixedAnalysis.tempoOf(it) == null }
        MixedAlert(
            hazeState = hazeState,
            title = "Sort by transitions",
            titleModifier = Modifier.easterEggHold { Toast.makeText(context, EASTER_EGG_TEXT, Toast.LENGTH_LONG).show() },
            description = "The songs are put in the order that gives each one the closest tempo and key to the one before it." +
                "\n\nSongs joined by a custom transition stay together, in their order, and move as one. Only songs with no mix or an Auto mix change place." +
                "\n\nYou won't lose any of your custom mixes." +
                if (unmeasured > 0) "\n\n$unmeasured song(s) have not been measured yet and are placed on a best guess." else "",
            confirmLabel = "Continue",
            onConfirm = {
                MixedPlaylists.applyOrder(playlist.id, order)
                sortPending = null
            },
            onDismiss = { sortPending = null },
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
    topInset: androidx.compose.ui.unit.Dp,
    canSort: Boolean,
    onSort: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = topInset), horizontalAlignment = Alignment.CenterHorizontally) {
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SongRow(
    palette: ArtworkPalette,
    song: Song,
    tempo: SongTempo?,
    analysing: Boolean,
    progress: Float?,
    download: DownloadState?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongClick: (Rect) -> Unit,
    onRemove: () -> Unit,
    handle: Modifier,
) {
    val pending = song.localUri == null
    // Where the finger went down, in the window: the menu a long press opens grows from there.
    var origin by remember { mutableStateOf(Offset.Zero) }
    var lastDown by remember { mutableStateOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(SONG_H)
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    lastDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    val point = origin + lastDown
                    onLongClick(Rect(point.x, point.y, point.x + 1f, point.y + 1f))
                },
            )
            .padding(start = 4.dp, end = 4.dp),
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
            // Being measured: the same line the waiting alert has, with how far along it is.
            if (progress != null) {
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("${(progress * 100).roundToInt()}%", fontSize = 12.sp, color = palette.onBackgroundVariant)
                }
            }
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

/** Shown by holding the title of the sort alert. */
private const val EASTER_EGG_TEXT = "By Ak-ram AH-ED !! Bingo"
