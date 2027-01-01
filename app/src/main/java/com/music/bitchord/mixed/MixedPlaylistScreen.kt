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
import com.music.bitchord.ui.screens.SuggestedSongRow
import com.music.bitchord.ui.screens.SectionHeading
import com.music.bitchord.ui.components.SongInfoDialog
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.PlaylistSuggestions
import com.music.bitchord.R
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.key
import com.music.bitchord.data.model.Song
import com.music.bitchord.download.DownloadState
import com.music.bitchord.download.Downloads
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.ui.components.MixedGoldLabel
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.player.rememberSkeletonSweep
import com.music.bitchord.ui.player.skeletonBrush
import com.music.bitchord.ui.screens.ActionPill
import com.music.bitchord.ui.theme.ArtworkPalette
import com.music.bitchord.ui.theme.rememberArtworkPalette
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A song held down: it, the row on screen, and whether the playlist has it (a suggested one is not). */
private data class HeldSong(val song: Song, val bounds: Rect, val own: Boolean)

private val SONG_H = 72.dp
private val PILL_H = 52.dp

/**
 * A mixed playlist's page: the songs in Spotify's edit layout — artwork, title,
 * tempo and key, a handle to drag by — with a pill between each pair that says
 * whether (and how) they are mixed.
 *
 * Automix analyses each pair by itself: the pill shines while it does, and a
 * tap on it then shows how far it has got. Tapping an Auto or Manual pill
 * opens the editor on it.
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
    onOpenAlbum: (Song) -> Unit,
    onOpenArtist: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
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
    val progress by MixedAnalysis.progress.collectAsStateWithLifecycle()
    // Songs remembered at an address the downloads have moved on from are brought up to date when the page opens.
    LaunchedEffect(playlist.id) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MixedPlaylists.refreshUris() } }
    val downloads by Downloads.active.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    /** The pair whose analysis window is open. */
    var watching by remember { mutableStateOf<Pair<String, String>?>(null) }
    var sortPending by remember { mutableStateOf<List<Song>?>(null) }

    val songs = playlist.songs
    // The same songs as they are played: one whose speed was changed names its rendered file.
    val renderRevision by MixedRenders.revision.collectAsStateWithLifecycle()
    val played = remember(playlist, renderRevision) { songs.map(playlist::played) }
    val rendering by MixedRenders.progress.collectAsStateWithLifecycle()
    var speeding by remember { mutableStateOf<String?>(null) }
    var speedJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var speedHidden by remember { mutableStateOf(false) }
    val ids = songs.map { it.videoId to it.localUri }
    LaunchedEffect(ids) { MixedAnalysis.warm(songs) }
    LaunchedEffect(Unit) {
        MixedBuilds.problems.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }

    val editorPair = editing?.let { (from, to) ->
        val a = played.firstOrNull { it.videoId == from }
        val b = played.firstOrNull { it.videoId == to }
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

    val readySongs = played.filter { it.localUri != null }
    val minutes = readySongs.sumOf { MixedAnalysis.listedSeconds(it) }.div(60.0).roundToInt()
    val pending = songs.count { it.localUri == null }
    val status = when {
        pending > 0 -> "Downloading $pending song${if (pending == 1) "" else "s"}…"
        else -> "On this device"
    }
    val retryModel: (() -> Unit)? = null

    // The page takes its colours from the cover, as every other playlist page does.
    val palette = rememberArtworkPalette(imageUrl = playlist.coverUrl)
    var removing by remember { mutableStateOf<Int?>(null) }
    // The song whose menu is open, the row it hangs off, and whether it is one of the playlist's own.
    var held by remember { mutableStateOf<HeldSong?>(null) }
    var info by remember { mutableStateOf<Song?>(null) }

    // "Suggested", as on the app's other playlist pages: a few songs off the radio of the playlist's own.
    var picks by remember(playlist.id) { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(playlist.id, songs.isNotEmpty()) {
        if (picks.isNotEmpty() || songs.isEmpty()) return@LaunchedEffect
        // Every song here is a file on the device; the station is asked for by the song it was downloaded from.
        picks = PlaylistSuggestions.pick(songs.map { it.copy(localUri = null) }) { YtMusicRepository.radio(it).getOrNull() }
    }
    val inPlaylist = songs.mapTo(HashSet()) { it.videoId }
    val suggested = picks.filterNot { it.videoId in inPlaylist }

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
            MixWaveCache.warm(context, playlist.played(first), playlist.played(second), mix)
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
                        "No songs yet. Open the ⋮ menu of any song, choose Add to playlist and tick this playlist. Each song is downloaded and analyzed first; then tap No mix between two songs to mix them.",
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
                        song = played[index],
                        // The tempo the song is played at: its own, times the speed it was given in this playlist.
                        tempo = MixedAnalysis.tempoOf(played[index]),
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
                        onLongClick = { bounds -> held = HeldSong(song, bounds, own = true) },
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
                        val mix = transition.mix
                        // An "Auto" made from the other engine's measurements is analysed again like a pair with no mix.
                        val open = transition.state == MixState.NONE ||
                            (transition.state == MixState.AUTO && mix?.autoStyle != MixedAnalysis.engine())
                        val analysing = open && MixedPlaylists.pairKey(song, next) !in playlist.declined &&
                            (song.videoId in working || next.videoId in working)
                        JoinPill(
                            palette = palette,
                            state = if (analysing) MixState.MIXING else transition.state,
                            composite = mix?.composite,
                            ready = song.localUri != null && next.localUri != null,
                            onClick = {
                                when {
                                    analysing -> watching = song.videoId to next.videoId
                                    transition.state == MixState.NONE -> MixedBuilds.request(playlist.id, song, next)
                                    else -> editing = song.videoId to next.videoId
                                }
                            },
                        )
                    } else {
                        Spacer(Modifier.height(PILL_H))
                    }
                }
            }
            if (suggested.isNotEmpty()) {
                item(key = "suggested-heading") { SectionHeading(stringResource(R.string.suggested), palette) }
                itemsIndexed(suggested, key = { _, song -> "suggested-${song.videoId}" }) { index, song ->
                    var bounds by remember { mutableStateOf(Rect.Zero) }
                    Box(Modifier.onGloballyPositioned { bounds = Rect(it.positionInWindow(), it.size.toSize()) }) {
                        SuggestedSongRow(
                            song = song,
                            palette = palette,
                            onClick = {
                                // A suggestion is not part of the mix: it plays as any song does.
                                MixedPlayback.activate(null)
                                onPlay(suggested, index)
                            },
                            onLongPress = { held = HeldSong(song, bounds, own = false) },
                            onAdd = { MixedPlaylists.addSongs(playlist.id, listOf(song)) },
                            isCurrent = song.videoId == currentVideoId,
                            isPlaying = song.videoId == currentVideoId && isPlaying,
                        )
                    }
                }
            }
        }
    }

    held?.let { at ->
        key(at) {
            MixedSongMenu(
                hazeState = hazeState,
                anchor = at.bounds,
                song = at.song,
                onOpenArtist = onOpenArtist,
                onOpenAlbum = onOpenAlbum,
                onSongInfo = { info = it },
                onAddToPlaylist = onAddToPlaylist,
                onRemove = if (at.own) {
                    { songs.indexOfFirst { it.videoId == at.song.videoId }.takeIf { it >= 0 }?.let { removing = it } }
                } else {
                    null
                },
                onDismiss = { held = null },
                onSpeed = if (at.own && at.song.localUri != null && MixedAnalysis.analysisOf(at.song.videoId) != null) {
                    { speeding = at.song.videoId }
                } else {
                    null
                },
            )
        }
    }

    speeding?.let { id ->
        val index = songs.indexOfFirst { it.videoId == id }
        val song = songs.getOrNull(index)
        val own = MixedAnalysis.analysisOf(id)
        if (song == null || own == null) {
            speeding = null
        } else {
            fun neighbour(other: Song) =
                SpeedNeighbour(other, MixedAnalysis.analysisAt(other.videoId, playlist.rateOf(other))?.bpm)
            MixedSpeedSheet(
                hazeState = hazeState,
                baseBpm = own.bpm,
                song = song,
                initial = playlist.soundOf(song),
                previous = songs.getOrNull(index - 1)?.let(::neighbour),
                next = songs.getOrNull(index + 1)?.let(::neighbour),
                // Only one thing is heard at a time while a preview plays.
                onPreview = { host.pause() },
                onSave = { sound ->
                    speeding = null
                    val before = playlist.soundOf(song)
                    val wanted = sound.copy(rate = MixedRenders.normalise(sound.rate))
                        .let { if (it.rate == 1.0) it.copy(pitchLock = true) else it }
                    if (wanted != before && speedJob?.isActive != true) {
                        speedHidden = false
                        speedJob = MixedRenders.apply(playlist.id, song, wanted) { done ->
                            speedJob = null
                            // What is queued for this playlist moves to the new file.
                            val now = MixedPlaylists.get(playlist.id)
                            if (done && now != null && MixedPlayback.activeId() == playlist.id) {
                                host.retune(now.played(song), before.rate / wanted.rate)
                            }
                        }
                    }
                },
                onDismiss = { speeding = null },
            )
        }
    }
    rendering?.let { progress ->
        if (speedJob != null && !speedHidden) {
            MixedProgressAlert(
                hazeState = hazeState,
                title = "Applying changes",
                line = "Making the new file ${(progress.fraction * 100).roundToInt()}%",
                detail = "\u201c${progress.title}\u201d",
                cancelLabel = "Cancel",
                onCancel = {
                    speedJob?.cancel()
                    speedJob = null
                },
                fraction = progress.fraction,
                onHide = { speedHidden = true },
            )
        }
    }
    info?.let { SongInfoDialog(it, onDismiss = { info = null }) }

    watching?.let { (from, to) ->
        val a = songs.firstOrNull { it.videoId == from }
        val b = songs.firstOrNull { it.videoId == to }
        val neighbours = a != null && b != null && songs.indexOf(b) == songs.indexOf(a) + 1
        // The window closes by itself once there is nothing left to wait for.
        if (a == null || b == null || !neighbours || (from !in working && to !in working)) {
            LaunchedEffect(from, to) { watching = null }
        } else {
            fun done(song: Song): Float =
                if (MixedAnalysis.analysisOf(song.videoId) != null) 1f else progress[song.videoId] ?: 0f
            val fraction = (done(a) + done(b)) / 2f
            MixedProgressAlert(
                hazeState = hazeState,
                title = "Analyzing",
                line = "Analyzing both songs ${(fraction * 100).roundToInt()}%",
                detail = "\u201c${a.title}\u201d \u2192 \u201c${b.title}\u201d",
                cancelLabel = "Cancel",
                onCancel = {
                    MixedBuilds.cancel(playlist.id, a, b)
                    watching = null
                },
                fraction = fraction,
                // A tap outside only hides it: the analysis carries on, and the pill keeps shining.
                onHide = { watching = null },
            )
        }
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
            MixedAnalysis.prioritise(listOf(a, b))
            onDispose { }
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
    download: DownloadState?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongClick: (bounds: Rect) -> Unit,
    handle: Modifier,
) {
    val pending = song.localUri == null
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(SONG_H)
            .onGloballyPositioned { bounds = Rect(it.positionInWindow(), it.size.toSize()) }
            .combinedClickable(onClick = onClick, onLongClick = { onLongClick(bounds) })
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val rate = MixedRenders.rateOf(song.localUri)
                        Text(MixOrdering.bpmLabel(tempo.bpm), fontSize = 14.sp, color = palette.onBackground)
                        if (rate != 1.0) Spacer(Modifier.width(5.dp))
                        SpeedBadge(rate)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        tempo.key?.let {
                            CamelotBadge(it.transposed(MixedRenders.soundOf(song.localUri).semitones))
                            Spacer(Modifier.width(6.dp))
                        }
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
    // [MixState.MIXING] is a pair Automix is analysing: the pill shines the way the mix view's placeholders do.
    val analysing = ready && state == MixState.MIXING
    val sweep = rememberSkeletonSweep(analysing)
    val label = when {
        !ready -> "Waiting for download"
        state == MixState.NONE -> "No mix"
        state == MixState.MIXING -> "Analyzing"
        isAuto -> "Auto"
        composite == null || composite == PresetCatalog.CUSTOM -> "Custom"
        else -> PresetCatalog.composites.firstOrNull { it.id == composite }?.label ?: "Custom"
    }
    val clickable = ready
    Row(
        Modifier
            .fillMaxWidth()
            .height(PILL_H)
            .drawBehind {
                // The link between the artworks is the pill's own colour.
                // Under the middle of the artwork: the row's start padding and half the cover.
                val x = 16.dp.toPx() + 28.dp.toPx()
                drawLine(pillColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(20.dp))
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(pillColor)
                .drawBehind { if (analysing) drawRect(skeletonBrush(size.width, sweep.value)) }
                .clickable(enabled = clickable, onClick = onClick)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                isAuto || state == MixState.NONE || state == MixState.MIXING || !ready ->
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
