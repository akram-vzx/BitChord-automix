@file:OptIn(ExperimentalFoundationApi::class)

package com.music.bitchord.mixed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import com.music.bitchord.playback.smart.MixWaveform
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.LocalLiquidGlassEnabled
import com.music.bitchord.ui.components.artworkPageSurface
import com.music.bitchord.ui.components.glassContentColor
import com.music.bitchord.ui.components.isGlassSupported
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.unit.Velocity
import com.music.bitchord.ui.components.liquidGlassRim
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.HazeState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.os.SystemClock
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.screens.ActionPill
import com.music.bitchord.ui.screens.CircleIconButton
import com.music.bitchord.ui.player.WaveColors
import com.music.bitchord.ui.player.rememberWaveColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val WINDOW = Color(0xFF26262B)
private val GRAPH_HEIGHT = 318.dp
private val BAR_OPTIONS = listOf(1, 2, 4, 8, 16, 32)
private val CONTROL_WIDTH = 71.dp
private val CONTROL_HEIGHT = 32.dp
private val BARS_WIDTH = 90.dp
private val BARS_HEIGHT = 29.dp
private val NUDGE_WIDTH = 34.dp

private fun lanesOf(tool: MixTool): List<Lane> = Lane.values().filter { it.tool == tool }

private enum class Transport { STOPPED, PLAYING, PAUSED }


/**
 * The editor for one join: the two songs' waveforms with the blend drawn over
 * them, the presets, and — under Custom — the five tools.
 *
 * Dragging the top strip slides the outgoing song under the blend window (where
 * on it the blend starts); dragging the bottom strip slides the incoming song
 * (which part of it comes in). Both pull onto the beat grid when Beatmatching is
 * on, and onto bar lines when the bar magnet is. A tap or drag in the gap
 * between the decks moves the cursor.
 *
 * The play button auditions the blend over what the waveforms show: from their
 * left edge, to their right. Tapping it again pauses and resumes; holding it
 * starts over.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixEditorScreen(
    playlistId: String,
    from: Song,
    to: Song,
    hazeState: HazeState,
    onClose: () -> Unit,
    startPreview: (positionMs: Long, mix: ManualMix) -> Unit,
    pausePreview: () -> Unit,
    resumePreview: () -> Unit,
    /** The song now playing, its position in ms, and whether it is running — for the moving cursor. */
    playhead: () -> Triple<String?, Long, Boolean>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val playlists by MixedPlaylists.playlists.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val revision by MixedAnalysis.revision.collectAsStateWithLifecycle()
    val loopNote by MixedPlayback.loopNote.collectAsStateWithLifecycle()

    val stored = playlists.firstOrNull { it.id == playlistId }?.transitionBetween(from, to)
    val analysisA = MixedAnalysis.analysisOf(from)
    val analysisB = MixedAnalysis.analysisOf(to)
    val durationA = remember(from.videoId, analysisA) { analysisA?.duration?.takeIf { it > 1.0 } ?: MixedAnalysis.listedSeconds(from) }
    val durationB = remember(to.videoId, analysisB) { analysisB?.duration?.takeIf { it > 1.0 } ?: MixedAnalysis.listedSeconds(to) }
    // Each song's beat as one steady pattern, from the side it is mixed on.
    val gridA = remember(analysisA) { analysisA?.let { BeatGrid.of(it, outgoing = true) } }
    val gridB = remember(analysisB) { analysisB?.let { BeatGrid.of(it, outgoing = false) } }
    val colorsA = rememberWaveColors(from.thumbnailUrl)
    val colorsB = rememberWaveColors(to.thumbnailUrl)

    var mix by remember { mutableStateOf(stored?.mix) }
    var dirty by remember { mutableStateOf(false) }
    var barsMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var sheetTool by remember { mutableStateOf<MixTool?>(null) }
    // A new one for each tool opened: the sheet goes down before it is let go.
    val sheetControl = remember(sheetTool) { MixedSheetControl() }
    var customTool by remember { mutableStateOf<MixTool?>(null) }
    var editingLane by remember { mutableStateOf<Lane?>(null) }
    // The nudge buttons move the second song by a beat, or — turned on from the menu, and red — by 20 ms.
    var nudgeStep by remember { mutableStateOf(NudgeStep.BEAT) }
    // Which song the nudge arrows move: the one above (the song going out) or the one below (the song coming in).
    var nudgeIncoming by remember { mutableStateOf(true) }
    var blinkKey by remember { mutableStateOf(0) }
    val blinkAnim = remember { Animatable(0f) }
    LaunchedEffect(blinkKey) {
        if (blinkKey > 0) {
            blinkAnim.snapTo(1f)
            blinkAnim.animateTo(0f, tween(1000))
        }
    }
    var easterEggNames by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    // An edit since the last time the blend was played: Play then goes back to the start of the blend and arms it again.
    var editedSincePlay by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    // Nothing stored (should not happen from the page, but a backup edited by hand might do it): build one.
    LaunchedEffect(analysisA != null && analysisB != null) {
        if (mix == null && analysisA != null && analysisB != null) mix = MixedBuilder.build(from, to)
    }

    fun change(next: ManualMix) {
        val before = mix
        var fixed = next.copy(edited = true)
        if (gridA != null && gridB != null) fixed = MixedBuilder.withTempo(fixed, gridA.bpm, gridB.bpm)
        if (durationA > 0) fixed = MixedBuilder.clamp(fixed, durationA)
        // A blend never starts in the first quarter of the song going out, nor ends in the last quarter of the song
        // coming in, whenever the songs are long enough for that to be possible. Only a change of place or length is
        // held to it, so editing a line never moves the songs. A magnet's beat is kept: the next one inside.
        val resized = before == null || before.lengthSec != fixed.lengthSec
        if (durationA > 0 && (resized || before?.outStartSec != fixed.outStartSec) &&
            fixed.outStartSec < durationA * 0.25 && durationA * 0.75 > durationA * 0.25 + fixed.lengthSec
        ) {
            val least = durationA * 0.25
            val at = gridA?.let { snapWithin(it, least, least, durationA, fixed.beatMagnet, fixed.barMagnet) } ?: least
            fixed = fixed.copy(outStartSec = at)
        }
        if (durationB > 0 && (resized || before?.inCueSec != fixed.inCueSec)) {
            val intoSong = fixed.lengthSec * fixed.incomingRate
            val most = durationB * 0.75 - intoSong
            if (fixed.inCueSec > most && most > 0.0) {
                val at = gridB?.let { snapWithin(it, most, 0.0, most, fixed.beatMagnet, fixed.barMagnet) } ?: most
                fixed = fixed.copy(inCueSec = at)
            }
        }
        mix = fixed
        dirty = true
        editedSincePlay = true
    }

    // ---- the waveforms ---------------------------------------------------------------------------
    // Decoded once, kept in MixWaveCache for as long as the app lives, and decoded again only when the
    // blend is moved far enough along its song that what is on screen is no longer in the slice.
    var waveA by remember { mutableStateOf<WaveSlice?>(null) }
    var waveB by remember { mutableStateOf<WaveSlice?>(null) }
    var triedA by remember { mutableStateOf(false) }
    var triedB by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableIntStateOf(0) }
    val outKey = ((mix?.outStartSec ?: 0.0) / 10).toInt()
    val inKey = ((mix?.inCueSec ?: 0.0) / 10).toInt()
    val barsKey = mix?.lengthSec?.toInt() ?: 0
    LaunchedEffect(analysisA != null, durationA, outKey, barsKey, mix != null) {
        val m = mix ?: return@LaunchedEffect
        if (analysisA == null || durationA <= 0.0) return@LaunchedEffect
        val lead = m.lengthSec * VIEW_LEAD_FRACTION
        val needFrom = m.outStartSec - lead - 4.0
        val needTo = m.outStartSec + m.lengthSec + lead + 4.0
        if (!MixWaveCache.covers(waveA, needFrom, needTo, durationA)) {
            val cached = MixWaveCache.peek(from, needFrom, needTo)
            if (cached != null) {
                waveA = cached
            } else {
                // Somewhere not decoded yet: the same loading as the first time, until it is.
                loadingMore++
                try {
                    MixWaveCache.load(context, from, durationA, needFrom, needTo)?.let { waveA = it }
                } finally {
                    loadingMore--
                }
            }
        }
        triedA = true
    }
    LaunchedEffect(analysisB != null, durationB, inKey, barsKey, mix != null) {
        val m = mix ?: return@LaunchedEffect
        if (analysisB == null || durationB <= 0.0) return@LaunchedEffect
        val lead = m.lengthSec * VIEW_LEAD_FRACTION * m.incomingRate
        val needFrom = m.inCueSec - lead - 4.0
        val needTo = m.inCueSec + m.lengthSec * m.incomingRate + lead + 4.0
        if (!MixWaveCache.covers(waveB, needFrom, needTo, durationB)) {
            val cached = MixWaveCache.peek(to, needFrom, needTo)
            if (cached != null) {
                waveB = cached
            } else {
                loadingMore++
                try {
                    MixWaveCache.load(context, to, durationB, needFrom, needTo)?.let { waveB = it }
                } finally {
                    loadingMore--
                }
            }
        }
        triedB = true
    }
    val loading = mix != null && analysisA != null && analysisB != null && (!(triedA && triedB) || loadingMore > 0)

    // ---- the audition ------------------------------------------------------------------------------
    // Seconds from the start of the blend; NaN is "at the start of what the waveforms show".
    var transport by remember { mutableStateOf(Transport.STOPPED) }
    var cursorT by remember { mutableStateOf(Double.NaN) }
    var resumeT by remember { mutableStateOf<Double?>(null) }
    var startedAtMs by remember { mutableStateOf(0L) }
    var settled by remember { mutableStateOf(true) }
    val mixNow by rememberUpdatedState(mix)

    fun leadOf(m: ManualMix) = m.lengthSec * VIEW_LEAD_FRACTION

    /** Puts the mix back to Automix's own, whole: its place, its length and its style. */
    fun resetToAuto() {
        scope.launch {
            val auto = MixedBuilder.build(from, to) ?: return@launch
            mix = auto.copy(beatMagnet = mix?.beatMagnet ?: true, barMagnet = mix?.barMagnet ?: false)
            dirty = true
            editedSincePlay = true
        }
    }

    fun startFrom(requestedT: Double) {
        val m = mix ?: return
        // The song can only be started before the blend: the engine arms it from there. A loop has to be built
        // first, so it is started further back — the cursor waits at the left edge until the song gets there.
        val wanted = if (m.usesLoops) min(requestedT, -LOOP_PREVIEW_LEAD_SECONDS) else requestedT
        // (A very short blend's view is shorter than the least the engine needs, so the floor is never above it.)
        val earliest = -max(max(leadOf(m), MIN_PRE_BLEND_SECONDS), if (m.usesLoops) LOOP_PREVIEW_LEAD_SECONDS else 0.0)
        val t = wanted.coerceIn(earliest, -MIN_PRE_BLEND_SECONDS)
        val positionSec = max(0.0, m.outStartSec + t)
        cursorT = positionSec - m.outStartSec
        resumeT = null
        editedSincePlay = false
        startedAtMs = (positionSec * 1000).toLong()
        settled = false
        transport = Transport.PLAYING
        startPreview(startedAtMs, m)
    }

    fun togglePlay() {
        val m = mix ?: return
        when (transport) {
            Transport.STOPPED -> if (editedSincePlay) startFrom(0.0) else startFrom(resumeT ?: -leadOf(m))
            Transport.PLAYING -> { pausePreview(); transport = Transport.PAUSED }
            Transport.PAUSED -> if (editedSincePlay) { pausePreview(); startFrom(0.0) } else { resumePreview(); transport = Transport.PLAYING }
        }
    }

    fun restart() {
        val m = mix ?: return
        resumeT = null
        startFrom(-leadOf(m))
    }

    fun scrub(t: Double) {
        val m = mix ?: return
        val clamped = t.coerceIn(-leadOf(m), m.lengthSec + leadOf(m))
        if (transport == Transport.PLAYING) {
            startFrom(clamped)
        } else {
            if (transport == Transport.PAUSED) pausePreview()
            transport = Transport.STOPPED
            cursorT = clamped
            resumeT = clamped
        }
    }

    // While auditioning, edits are what the engine arms next.
    LaunchedEffect(mix) {
        val m = mix
        if (transport != Transport.STOPPED && m != null) MixedPlayback.setPreview(from.videoId, to.videoId, m)
    }

    // The cursor follows the playing song. A loop mix is rendered apart from the player, whose own position
    // no longer says where the blend is, so once the blend has begun the cursor runs on the clock instead.
    LaunchedEffect(transport) {
        if (transport != Transport.PLAYING) return@LaunchedEffect
        var wallRef = 0L
        var haveRef = false
        val began = SystemClock.elapsedRealtime()
        var lastNow = began
        var shown = if (cursorT.isNaN()) 0.0 else cursorT
        while (true) {
            val m = mixNow ?: break
            val (id, position, playing) = playhead()
            val now = SystemClock.elapsedRealtime()
            if (!settled) {
                // Until the player reports the new queue, the old one's position is not the cursor's business.
                val arrived = (id == from.videoId && abs(position - startedAtMs) < 2500L) || id == to.videoId
                if (arrived || now - began > 3000L) settled = true else { delay(16); continue }
            }
            when (id) {
                from.videoId -> {
                    val into = position / 1000.0 - m.outStartSec
                    if (m.usesLoops && into >= 0.0) {
                        if (!haveRef) {
                            wallRef = now - (into * 1000).toLong()
                            haveRef = true
                        }
                        if (!playing) wallRef += now - lastNow
                        cursorT = (now - wallRef) / 1000.0
                    } else {
                        haveRef = false
                        shown = glide(shown, into, playing, (now - lastNow) / 1000.0)
                        cursorT = shown
                    }
                }
                to.videoId -> {
                    shown = glide(shown, (position / 1000.0 - m.inCueSec) / m.incomingRate.coerceAtLeast(0.1), playing, (now - lastNow) / 1000.0)
                    cursorT = shown
                }
                else -> { transport = Transport.STOPPED; cursorT = Double.NaN; break }
            }
            // The right edge of what the waveforms show: the audition is over.
            if (cursorT >= m.lengthSec + leadOf(m)) {
                pausePreview()
                transport = Transport.STOPPED
                cursorT = Double.NaN
                resumeT = null
                break
            }
            lastNow = now
            delay(16)
        }
    }

    BackHandler {
        when {
            sheetTool != null -> sheetControl.close { sheetTool = null }
            editingLane != null -> { editingLane = null; customTool = null }
            dirty -> discard = true
            else -> onClose()
        }
    }

    // The songs' headers fold away as the tools list is scrolled up, and come back as it is scrolled down again.
    val density = LocalDensity.current
    val headerPx = with(density) { HEADER_HEIGHT.toPx() }
    var folded by remember { mutableStateOf(0f) }
    // Two headers fold, so a finger's travel is shared between them: one header's height each way would move the page twice as far.
    val foldRange = headerPx * 2f
    // Let go half way and the headers do not stay half way: they settle open or shut, the way a switch does.
    // Only once the finger and the fling are both done, on the side: nothing of the scroll waits for it.
    val settle = remember { object { var job: kotlinx.coroutines.Job? = null; var flung = 0f } }
    val foldConnection = remember(foldRange) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // A finger back on the list takes the headers back from whatever they were settling into.
                if (source == NestedScrollSource.UserInput) settle.job?.cancel()
                if (available.y < 0f && folded < 1f) {
                    val next = (folded - available.y / foldRange).coerceAtMost(1f)
                    val used = -(next - folded) * foldRange
                    folded = next
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && folded > 0f) {
                    val next = (folded - available.y / foldRange).coerceAtLeast(0f)
                    val used = (folded - next) * foldRange
                    folded = next
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                settle.flung = available.y
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (folded > 0f && folded < 1f) {
                    val target = when {
                        settle.flung < -400f -> 1f
                        settle.flung > 400f -> 0f
                        folded >= 0.5f -> 1f
                        else -> 0f
                    }
                    settle.job?.cancel()
                    settle.job = scope.launch {
                        androidx.compose.animation.core.animate(
                            initialValue = folded,
                            targetValue = target,
                            animationSpec = androidx.compose.animation.core.tween(180),
                        ) { value, _ -> folded = value }
                    }
                }
                return Velocity.Zero
            }
        }
    }
    // While a waveform is being dragged the headers give way to the whole songs, to see where in them the blend is.
    var draggingWave by remember { mutableStateOf(false) }
    val stripAlpha by animateFloatAsState(
        targetValue = if (draggingWave) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(180, delayMillis = if (draggingWave) 0 else 700),
        label = "strip",
    )
    val wavesReady = waveA != null && waveB != null
    val overviewA by produceState<MixWaveform.Bands?>(null, from.videoId, durationA, wavesReady) {
        if (wavesReady) value = MixWaveCache.overview(context, from, durationA)
    }
    val overviewB by produceState<MixWaveform.Bands?>(null, to.videoId, durationB, wavesReady) {
        if (wavesReady) value = MixWaveCache.overview(context, to, durationB)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // The page takes every touch that nothing in it does: without this, a tap on an empty part of it fell
            // through to the song list under it, and played a song.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .navigationBarsPadding(),
    ) {
        // ---- top bar: the page's own round button and pill, so a glass setting changes them with the rest -----------
        MixedTopChrome(hazeState) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassTopButton(hazeState = hazeState, onClick = { if (dirty) discard = true else onClose() }) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = topControlColor())
            }
            Spacer(Modifier.weight(1f))
            GlassTopButton(
                hazeState = hazeState,
                onClick = {
                    nudgeIncoming = !nudgeIncoming
                    blinkKey++
                },
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (nudgeIncoming) "Moving the song below" else "Moving the song above",
                    tint = if (nudgeIncoming) MIXED_ACCENT else OUT_ORANGE,
                    modifier = Modifier.size(28.dp).rotate(if (nudgeIncoming) 0f else 180f),
                )
            }
            Spacer(Modifier.width(10.dp))
            Box {
                GlassTopButton(hazeState = hazeState, onClick = { moreMenu = true }) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = topControlColor())
                }
                DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                    NudgeStep.values().forEach { step ->
                        DropdownMenuItem(
                            text = { Text((if (step == nudgeStep) "✓  " else "") + "Adjust by ${step.label}") },
                            onClick = {
                                moreMenu = false
                                nudgeStep = step
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Reset to Auto") },
                        onClick = {
                            moreMenu = false
                            confirmReset = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Remove this transition") },
                        onClick = {
                            moreMenu = false
                            confirmRemove = true
                        },
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            GlassTopPill(
                hazeState = hazeState,
                label = "Save mix",
                onClick = {
                    mix?.let {
                        // Left as Automix made it, or put back to that, it stays an Auto mix.
                        val state = if (it.edited) MixState.MANUAL else MixState.AUTO
                        MixedPlaylists.setTransition(playlistId, from, to, MixTransition(state, it))
                        onClose()
                    }
                },
            )
        }
        }
        val current = mix
        if (current == null || analysisA == null || analysisB == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("Analyzing the songs…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Column
        }

        // ---- everything below the graph scrolls ----------------------------------------
        Box(Modifier.weight(1f).nestedScroll(foldConnection)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // The bar is drawn by the host, over a blur of what is under it: the page scrolls beneath it, and
                // this is the room it takes at rest (the status bar, the buttons, and a little air).
                Spacer(Modifier.statusBarsPadding().height(74.dp))
        // ---- the graph ------------------------------------------------------------
        HeaderSlot(fold = { folded }) {
            Box {
                MixSongHeader(from, analysisA, durationA, Modifier.graphicsLayer { alpha = 1f - stripAlpha }.align(Alignment.Center))
                MixOverviewStrip(
                    overviewA, durationA, current.outStartSec, current.outStartSec + current.lengthSec, dimFirstQuarter = true,
                    modifier = Modifier.graphicsLayer { alpha = stripAlpha }.align(Alignment.Center),
                )
            }
        }
        MixGraph(
            mix = current,
            gridA = gridA,
            gridB = gridB,
            durationA = durationA,
            durationB = durationB,
            waveA = waveA,
            waveB = waveB,
            colorsA = colorsA,
            colorsB = colorsB,
            editingLane = editingLane,
            playing = transport == Transport.PLAYING,
            loading = loading,
            cursorSeconds = { (if (cursorT.isNaN()) -leadOf(current) else cursorT).toFloat() },
            nudgeStep = nudgeStep,
            nudgeIncoming = nudgeIncoming,
            blink = { blinkAnim.value },
            onNudge = { direction ->
                // A beat is the beat of the song being moved, in its own seconds; 20 ms is 20 ms of the blend.
                val step = when (nudgeStep) {
                    NudgeStep.BEAT -> (if (nudgeIncoming) gridB?.beatSec?.div(current.incomingRate) else gridA?.beatSec) ?: current.beatSec
                    NudgeStep.MS5 -> 0.005
                    NudgeStep.MS1 -> 0.001
                }
                if (nudgeIncoming) {
                    val moved = current.inCueSec - direction * step * current.incomingRate
                    change(current.copy(inCueSec = moved.coerceIn(1.0 - current.lengthSec * current.incomingRate, max(0.0, durationB - current.lengthSec * current.incomingRate - 1.0))))
                } else {
                    val moved = current.outStartSec - direction * step
                    change(current.copy(outStartSec = moved.coerceIn(0.0, max(0.0, durationA - 1.0))))
                }
            },
            onChange = { change(it) },
            onSnap = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onPickLane = { lane, x ->
                customTool = lane.tool
                editingLane = lane
                // The point lands on the line where it was tapped; the line itself does not change shape.
                change(current.withCurve(lane, current.curve(lane).inserted(x).first))
            },
            onTogglePlay = { togglePlay() },
            onRestart = { restart() },
            onScrub = { scrub(it) },
            barsMenu = barsMenu,
            onBarsMenu = { barsMenu = it },
            onDragging = { draggingWave = it },
        )
        HeaderSlot(fold = { folded }) {
            Box {
                MixSongHeader(to, analysisB, durationB, Modifier.graphicsLayer { alpha = 1f - stripAlpha }.align(Alignment.Center))
                MixOverviewStrip(
                    overviewB, durationB, current.inCueSec, current.inCueSec + current.lengthSec * current.incomingRate, dimFirstQuarter = false,
                    modifier = Modifier.graphicsLayer { alpha = stripAlpha }.align(Alignment.Center),
                )
            }
        }

            val tool = customTool
            if (tool != null && editingLane != null) {
                LaneEditorBar(
                    tool = tool,
                    lane = editingLane!!,
                    mix = current,
                    onLane = { editingLane = it },
                    onEchoBeats = { change(current.copy(echoBeats = it, effectId = PresetCatalog.CUSTOM, composite = PresetCatalog.CUSTOM)) },
                    onDone = { editingLane = null; customTool = null },
                )
            } else {
                PresetsDivider()
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        PresetChip("Custom", selected = current.composite == PresetCatalog.CUSTOM) {
                            change(current.copy(composite = PresetCatalog.CUSTOM))
                        }
                    }
                    item {
                        PresetChip("Auto", selected = current.composite == ManualMix.AUTO && !current.edited, sparkle = true) {
                            resetToAuto()
                        }
                    }
                    items(PresetCatalog.composites, key = { it.id }) { comp ->
                        PresetChip(
                            comp.label,
                            selected = current.composite == comp.id,
                            modifier = if (comp.id == "rise") {
                                Modifier.easterEggHold(onRelease = { easterEggNames = false }) { easterEggNames = true }
                            } else Modifier,
                        ) {
                            change(PresetCatalog.applyComposite(comp.id, current))
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))

                if (current.composite == PresetCatalog.CUSTOM) {
                    MixTool.values().forEach { tool ->
                        ToolRow(tool, toolName(tool, easterEggNames), PresetCatalog.labelOf(tool, current)) { sheetTool = tool }
                        if (tool == MixTool.LOOPING && current.usesLoops && loopNote != null) {
                            Text(
                                "The loop can't play here: $loopNote. This blend plays without it.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp),
                            )
                        }
                    }
                }
                BeatmatchRow(
                    mix = current,
                    outBpm = gridA?.bpm ?: analysisA.bpm,
                    inBpm = gridB?.bpm ?: analysisB.bpm,
                    onBeatmatch = { change(current.copy(tempoMatch = it)) },
                    // The two magnets exclude each other, and either one needs the tempo matched.
                    // Switching a magnet on puts both songs on their beat (or bar) there and then.
                    onBeatMagnet = { on ->
                        val next = current.copy(beatMagnet = on, barMagnet = if (on) false else current.barMagnet, tempoMatch = current.tempoMatch || on)
                        change(if (on) onGrid(next, gridA, gridB) else next)
                    },
                    onBarMagnet = { on ->
                        val next = current.copy(barMagnet = on, beatMagnet = if (on) false else current.beatMagnet, tempoMatch = current.tempoMatch || on)
                        change(if (on) onGrid(next, gridA, gridB) else next)
                    },
                )
                Spacer(Modifier.height((androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp / 8).dp))
            }
            }
            // Until the waveforms are drawn there is nothing to edit.
            if (loading) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        },
                )
            }
        }
    }

    // ---- the tool sheet -----------------------------------------------------------------
    sheetTool?.let { tool ->
        val current = mix
        if (current != null) {
            MixedSheet(hazeState = hazeState, maxFraction = 0.66f, onDismiss = { sheetTool = null }, control = sheetControl) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(4.dp).height(26.dp).background(Color(tool.argb), RoundedCornerShape(2.dp)))
                    Spacer(Modifier.width(12.dp))
                    Text(tool.label, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Spacer(Modifier.weight(1f))
                    if (tool != MixTool.LOOPING) {
                        TextButton(onClick = {
                            sheetControl.close {
                                sheetTool = null
                                customTool = tool
                                editingLane = lanesOf(tool).first()
                            }
                        }) { Text("Customize", color = MIXED_ACCENT, fontWeight = FontWeight.SemiBold) }
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp))
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    val selectedId = PresetCatalog.idOf(tool, current)
                    PresetCatalog.list(tool).forEach { preset ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                change(PresetCatalog.applyTool(tool, preset.id, current))
                                sheetControl.close { sheetTool = null }
                            }.padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(preset.label, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            if (preset.id == selectedId) Icon(Icons.Rounded.Check, contentDescription = null, tint = MIXED_ACCENT)
                        }
                    }
                    if (tool == MixTool.LOOPING) {
                        Text(
                            "The first 1, 2, 4 or 8 beats of the blend on the outgoing song repeat all the way through it, so the song is that much longer in the mix. A loop locks the two songs to one tempo, and the renderer has no low pass or echo, so those two lines are silent while one plays.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    if (discard) {
        MixedAlert(
            hazeState = hazeState,
            title = "Discard changes?",
            description = "The changes to this transition haven't been saved.",
            confirmLabel = "Discard",
            destructive = true,
            cancelLabel = "Keep editing",
            onConfirm = { discard = false; onClose() },
            onDismiss = { discard = false },
        )
    }
    if (confirmReset) {
        MixedAlert(
            hazeState = hazeState,
            title = "Reset to Auto?",
            description = "The transition goes back to the Auto mix for these two songs. Your changes to it are lost.",
            confirmLabel = "Reset",
            destructive = true,
            onConfirm = {
                confirmReset = false
                resetToAuto()
            },
            onDismiss = { confirmReset = false },
        )
    }
    if (confirmRemove) {
        MixedAlert(
            hazeState = hazeState,
            title = "Remove this transition?",
            description = "The two songs play one after the other again, without a mix between them.",
            confirmLabel = "Remove",
            destructive = true,
            onConfirm = {
                confirmRemove = false
                MixedPlaylists.setTransition(playlistId, from, to, MixTransition.NONE)
                onClose()
            },
            onDismiss = { confirmRemove = false },
        )
    }
}


// ---------------------------------------------------------------------------------------------
// graph
// ---------------------------------------------------------------------------------------------

@Composable
private fun MixGraph(
    mix: ManualMix,
    gridA: BeatGrid?,
    gridB: BeatGrid?,
    durationA: Double,
    durationB: Double,
    waveA: WaveSlice?,
    waveB: WaveSlice?,
    colorsA: WaveColors,
    colorsB: WaveColors,
    editingLane: Lane?,
    playing: Boolean,
    loading: Boolean,
    cursorSeconds: () -> Float,
    nudgeStep: NudgeStep,
    nudgeIncoming: Boolean,
    blink: () -> Float,
    onNudge: (Int) -> Unit,
    onChange: (ManualMix) -> Unit,
    onSnap: () -> Unit,
    onPickLane: (Lane, Float) -> Unit,
    onTogglePlay: () -> Unit,
    onRestart: () -> Unit,
    onScrub: (Double) -> Unit,
    barsMenu: Boolean,
    onBarsMenu: (Boolean) -> Unit,
    onDragging: (Boolean) -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val currentMix by rememberUpdatedState(mix)
    val currentLane by rememberUpdatedState(editingLane)
    val onChangeNow by rememberUpdatedState(onChange)
    val onSnapNow by rememberUpdatedState(onSnap)
    val onPickLaneNow by rememberUpdatedState(onPickLane)
    val onDraggingNow by rememberUpdatedState(onDragging)
    val onScrubNow by rememberUpdatedState(onScrub)
    var dragNode by remember { mutableIntStateOf(-1) }

    // Raw positions while a deck is being dragged; the snapped value is what the mix gets.
    var rawOut by remember { mutableStateOf(0.0) }
    var rawIn by remember { mutableStateOf(0.0) }
    var lastSnapped by remember { mutableStateOf(Double.NaN) }
    val density = LocalDensity.current

    Box(
        Modifier
            .fillMaxWidth()
            .height(GRAPH_HEIGHT)
            // A layer of its own: while the headers fold, the graph is only moved, not drawn again.
            .graphicsLayer {}
            .onSizeChanged { size = it },
    ) {
        val geometry = GraphGeometry(size.width.toFloat(), size.height.toFloat(), mix)

        // The gap between the decks moves the cursor, whatever else is going on.
        val scrubbing = Modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { pos ->
                        val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                        if (g.inGap(pos.y)) onScrubNow(((pos.x - g.left) / g.pxPerSec).toDouble())
                    },
                )
            }
            .pointerInput(Unit) {
                var active = false
                detectDragGestures(
                    onDragStart = { pos ->
                        val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                        active = g.inGap(pos.y)
                    },
                    onDragEnd = { active = false },
                    onDragCancel = { active = false },
                    onDrag = { change, _ ->
                        if (!active) return@detectDragGestures
                        change.consume()
                        val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                        if (g.pxPerSec > 0f) onScrubNow(((change.position.x - g.left) / g.pxPerSec).toDouble())
                    },
                )
            }

        val gestures = if (editingLane != null) {
            Modifier
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { pos ->
                            val lane = currentLane ?: return@detectTapGestures
                            val m = currentMix
                            val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), m)
                            val curve = m.curve(lane)
                            if (g.hitNode(lane, curve, pos, 26.dp.toPx()) >= 0) return@detectTapGestures
                            // Only the line being edited reacts: a tap near it, or anywhere in its half of the
                            // graph, puts a new point where it was tapped. Other lines are left alone.
                            val near = nearestLane(g, m, pos, 32.dp.toPx())
                            if (near == lane || g.inLaneBand(lane, pos)) {
                                val (next, _) = curve.inserted(g.xToCurve(pos.x), if (near == lane) null else g.yToValue(lane, pos.y))
                                onChangeNow(m.withCurve(lane, next))
                            }
                        },
                        onLongPress = { pos ->
                            val lane = currentLane ?: return@detectTapGestures
                            val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                            val curve = currentMix.curve(lane)
                            val hit = g.hitNode(lane, curve, pos, 26.dp.toPx())
                            if (hit > 0 && hit < curve.points.lastIndex) onChangeNow(currentMix.withCurve(lane, curve.removed(hit)))
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val lane = currentLane ?: return@detectDragGestures
                            val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                            dragNode = g.hitNode(lane, currentMix.curve(lane), pos, 30.dp.toPx())
                        },
                        onDragEnd = { dragNode = -1 },
                        onDragCancel = { dragNode = -1 },
                        onDrag = { change, _ ->
                            val lane = currentLane ?: return@detectDragGestures
                            if (dragNode < 0) return@detectDragGestures
                            change.consume()
                            val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                            val next = currentMix.curve(lane).moved(dragNode, g.xToCurve(change.position.x), g.yToValue(lane, change.position.y))
                            onChangeNow(currentMix.withCurve(lane, next))
                        },
                    )
                }
        } else {
            // A tap on a line does nothing here: lines are only edited from the tools list, so a slip of the finger
            // on the volume line while working on the EQ does not open it.
            Modifier.pointerInput(durationA, durationB) {
                var deck = -1
                // How far off its line each song already stood when the drag took hold: what was set by
                // the nudge buttons. The magnet moves in whole beats from there and never takes it back.
                var offA = 0.0
                var offB = 0.0
                detectDragGestures(
                    onDragStart = { pos ->
                        val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), currentMix)
                        deck = when {
                            g.inGap(pos.y) -> -1
                            pos.y < size.height / 2f -> 0
                            else -> 1
                        }
                        rawOut = currentMix.outStartSec
                        rawIn = currentMix.inCueSec
                        offA = gridA?.let { rawOut - snapTime(it, rawOut, currentMix.beatMagnet, currentMix.barMagnet) } ?: 0.0
                        offB = gridB?.let { rawIn - snapTime(it, rawIn, currentMix.beatMagnet, currentMix.barMagnet) } ?: 0.0
                        lastSnapped = Double.NaN
                        if (deck >= 0) onDraggingNow(true)
                    },
                    onDragEnd = {
                        deck = -1
                        onDraggingNow(false)
                    },
                    onDragCancel = {
                        deck = -1
                        onDraggingNow(false)
                    },
                    onDrag = { change, amount ->
                        if (deck < 0) return@detectDragGestures
                        change.consume()
                        val m = currentMix
                        val g = GraphGeometry(size.width.toFloat(), size.height.toFloat(), m)
                        if (g.pxPerSec <= 0f) return@detectDragGestures
                        if (deck == 0) {
                            rawOut -= amount.x / g.pxPerSec
                            val most = max(0.0, durationA - 1.0)
                            val snapped = gridA?.let { snapTime(it, rawOut - offA, m.beatMagnet, m.barMagnet) + offA } ?: rawOut
                            val clamped = gridA?.let { snapWithin(it, rawOut - offA, -offA, most - offA, m.beatMagnet, m.barMagnet) + offA }
                                ?: rawOut.coerceIn(0.0, most)
                            if (abs(clamped - m.outStartSec) > 1e-6) {
                                if (clamped != lastSnapped && snapped != rawOut) onSnapNow()
                                lastSnapped = clamped
                                onChangeNow(m.copy(outStartSec = clamped))
                            }
                        } else {
                            rawIn -= amount.x / g.pxPerSec * m.incomingRate
                            val least = 1.0 - m.lengthSec * m.incomingRate
                            val most = max(0.0, durationB - m.lengthSec * m.incomingRate - 1.0)
                            val snapped = gridB?.let { snapTime(it, rawIn - offB, m.beatMagnet, m.barMagnet) + offB } ?: rawIn
                            val clamped = gridB?.let { snapWithin(it, rawIn - offB, least - offB, most - offB, m.beatMagnet, m.barMagnet) + offB }
                                ?: rawIn.coerceIn(least, most)
                            if (abs(clamped - m.inCueSec) > 1e-6) {
                                if (clamped != lastSnapped && snapped != rawIn) onSnapNow()
                                lastSnapped = clamped
                                onChangeNow(m.copy(inCueSec = clamped))
                            }
                        }
                    },
                )
            }
        }

        Canvas(Modifier.fillMaxSize().then(scrubbing).then(gestures)) {
            drawGraph(geometry, mix, gridA, gridB, waveA, waveB, colorsA, colorsB, editingLane)
            val blinking = blink()
            if (blinking > 0.01f) {
                val corner = CornerRadius(18.dp.toPx())
                val deckTop = if (nudgeIncoming) geometry.bottomDeckTop else geometry.topDeckTop
                // The outer corners only: the top ones of the upper song, the bottom ones of the lower.
                val flash = RoundRect(
                    left = geometry.left, top = deckTop, right = geometry.right, bottom = deckTop + geometry.deckHeight,
                    topLeftCornerRadius = if (nudgeIncoming) CornerRadius.Zero else corner,
                    topRightCornerRadius = if (nudgeIncoming) CornerRadius.Zero else corner,
                    bottomLeftCornerRadius = if (nudgeIncoming) corner else CornerRadius.Zero,
                    bottomRightCornerRadius = if (nudgeIncoming) corner else CornerRadius.Zero,
                )
                drawPath(Path().apply { addRoundRect(flash) }, (if (nudgeIncoming) MIXED_ACCENT else OUT_ORANGE).copy(alpha = 0.30f * blinking))
            }
            if (loading) drawRect(Color.Black.copy(alpha = 0.55f))
        }
        // The cursor is its own layer: it moves every frame, and the waveforms under it do not.
        Canvas(Modifier.fillMaxSize()) { drawCursor(geometry, cursorSeconds()) }

        // The audition button: in the gap between the decks, or — while a line is being edited, so it is
        // not in the way of the line — down where the bars label is. It turns while the waveforms load.
        val nudge: @Composable (String, Int) -> Unit = { _, direction ->
            GlassCircle(
                size = CONTROL_HEIGHT,
                strokeColor = { lerp(STROKE, if (nudgeIncoming) MIXED_ACCENT else OUT_ORANGE, blink().coerceIn(0f, 1f)) },
                onClick = if (loading) null else ({ onNudge(direction) }),
            ) {
                // The same chevron the tools list ends its rows with, turned to point either way.
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (direction < 0) "Earlier" else "Later",
                    tint = nudgeStep.color,
                    modifier = Modifier.size(24.dp).rotate(if (direction < 0) 90f else -90f),
                )
            }
        }
        val playButton: @Composable (Modifier) -> Unit = { modifier ->
            Box(
                modifier
                    .then(if (editingLane != null) Modifier else Modifier.size(width = CONTROL_WIDTH, height = CONTROL_HEIGHT))
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF3A3A40))
                    .border(1.dp, STROKE, RoundedCornerShape(14.dp))
                    .combinedClickable(enabled = !loading, onClick = onTogglePlay, onLongClick = onRestart),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Icon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
            }
        }
        if (editingLane == null) {
            val gapCentreDp = with(density) { geometry.gapCentre.toDp() }
            Row(
                Modifier.align(Alignment.TopCenter).offset(y = gapCentreDp - CONTROL_HEIGHT / 2),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                nudge("‹", -1)
                playButton(Modifier)
                nudge("›", 1)
            }
        }

        // "8 bars", attached to the bottom of the window — or the play button, in its place, while a line is edited.
        val centreDp = with(density) { ((geometry.left + geometry.right) / 2f).toDp() }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                // Raised, so a quarter of it overlaps the window it is the length of; while a line is edited the
                // play button takes this place, lower, clear of the window and of the line.
                .offset(y = if (editingLane != null) (-2).dp else (-11).dp)
                .padding(start = (centreDp - BARS_WIDTH / 2).coerceAtLeast(0.dp)),
        ) {
            if (editingLane != null) {
                // Wider than at rest, so it does not touch the waveform's edge down here.
                playButton(Modifier.size(width = BARS_WIDTH, height = CONTROL_HEIGHT))
            } else {
                Row(
                    Modifier
                        .size(width = BARS_WIDTH, height = BARS_HEIGHT)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Color(0xFF2E2E33))
                        .border(1.dp, STROKE, RoundedCornerShape(21.dp))
                        .clickable { onBarsMenu(true) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // Some of Automix's blends are timed in seconds rather than bars.
                        if (mix.seconds > 0.0) "%.1f s".format(mix.seconds) else "${mix.bars} bars",
                        fontSize = 15.sp, color = Color.White,
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = barsMenu, onDismissRequest = { onBarsMenu(false) }) {
                    BAR_OPTIONS.forEach { bars ->
                        DropdownMenuItem(
                            text = { Text("$bars bars") },
                            onClick = {
                                onBarsMenu(false)
                                onChangeNow(currentMix.copy(bars = bars, seconds = 0.0))
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Where everything sits in the graph, for drawing it and for finding what a finger touched. */
private class GraphGeometry(val width: Float, val height: Float, val mix: ManualMix) {
    val left = width * 0.17f
    val right = width * 0.83f
    val pxPerSec: Float = if (mix.lengthSec > 0) (right - left) / mix.lengthSec.toFloat() else 0f
    val gap = height * 0.09f
    val deckHeight = (height - gap - height * 0.1f) / 2f
    val topDeckTop = 0f
    val bottomDeckTop = deckHeight + gap

    /** The middle of the gap between the decks, where the play button sits. */
    val gapCentre = deckHeight + gap / 2f

    fun bandTop(lane: Lane) = if (lane.outgoing) topDeckTop else bottomDeckTop
    /** Lines never run right up to the box: the top and bottom of their range are a little inside it. */
    val pad = deckHeight * 0.12f

    /** Where on its band a lane's value sits, 0 at the bottom and 1 at the top. The EQ rests in the middle, the top of its range, and only goes down from there. */
    private fun shown(lane: Lane, value: Float): Float = if (lane.tool == MixTool.EQ) 0.5f * value else value
    private fun stored(lane: Lane, t: Float): Float = if (lane.tool == MixTool.EQ) (t * 2f).coerceIn(0f, 1f) else t
    fun laneY(lane: Lane, value: Float): Float = bandTop(lane) + pad + (1f - shown(lane, value)) * (deckHeight - 2 * pad)
    fun curveX(x: Float): Float = left + x * (right - left)
    fun xToCurve(px: Float): Float = ((px - left) / (right - left)).coerceIn(0f, 1f)
    fun yToValue(lane: Lane, py: Float): Float = stored(lane, (1f - (py - bandTop(lane) - pad) / (deckHeight - 2 * pad)).coerceIn(0f, 1f))
    fun inGap(y: Float): Boolean = y in (deckHeight - 6f)..(bottomDeckTop + 6f)
    fun inLaneBand(lane: Lane, pos: Offset): Boolean = pos.y in bandTop(lane)..(bandTop(lane) + deckHeight) && pos.x in left..right

    fun hitNode(lane: Lane, curve: Curve, pos: Offset, radius: Float): Int {
        var best = -1
        var bestDistance = radius
        curve.points.forEachIndexed { i, p ->
            val d = (Offset(curveX(p.x), laneY(lane, p.y)) - pos).getDistance()
            if (d < bestDistance) { bestDistance = d; best = i }
        }
        return best
    }
}

/** Whether a lane is at rest, and so not drawn: bass and filters fully open, the echo send at nothing. */
private fun isAtRest(lane: Lane, curve: Curve): Boolean = when (lane) {
    Lane.ECHO_OUT -> curve.points.all { it.y <= 0.05f }
    Lane.VOLUME_OUT, Lane.VOLUME_IN -> false
    Lane.FILTER_OUT, Lane.FILTER_IN -> curve.points.all { abs(it.y - 0.5f) < 0.03f }
    else -> curve.points.all { it.y >= 0.95f }
}

/** The drawn lane whose line passes closest to [pos], when one passes within [radius]. */
private fun nearestLane(g: GraphGeometry, mix: ManualMix, pos: Offset, radius: Float): Lane? {
    if (pos.x < g.left - radius || pos.x > g.right + radius) return null
    val fraction = g.xToCurve(pos.x)
    var best: Lane? = null
    var bestDistance = radius
    for (lane in Lane.values()) {
        val curve = mix.curve(lane)
        if (isAtRest(lane, curve)) continue
        val distance = abs(g.laneY(lane, curve.at(fraction)) - pos.y)
        if (distance < bestDistance) {
            bestDistance = distance
            best = lane
        }
    }
    return best
}

/**
 * Where a dragged position lands: on the nearest bar line when the bar magnet is on, else on the nearest beat when
 * Beatmatching is — always, never merely near. Dragged on, it jumps to the next one as soon as it is nearer to it.
 */
private fun snapTime(grid: BeatGrid, seconds: Double, beatMagnet: Boolean, barMagnet: Boolean): Double = when {
    barMagnet -> grid.snapToBar(seconds)
    beatMagnet -> grid.snap(seconds)
    else -> seconds
}

/** [snapTime] kept inside [least]..[most]: at a limit the magnet takes the last beat inside it, not the limit itself. */
private fun snapWithin(grid: BeatGrid, seconds: Double, least: Double, most: Double, beatMagnet: Boolean, barMagnet: Boolean): Double {
    val snapped = snapTime(grid, seconds, beatMagnet, barMagnet)
    if (snapped >= least && snapped <= most) return snapped
    val limit = snapped.coerceIn(least, most)
    if (!beatMagnet && !barMagnet) return limit
    val step = if (barMagnet) grid.barSec else grid.beatSec
    var on = snapTime(grid, limit, beatMagnet, barMagnet)
    if (on < least) on += step else if (on > most) on -= step
    return if (on >= least && on <= most) on else limit
}

/** Both songs moved onto their own beat (or bar) line, whichever magnet is on. */
private fun onGrid(mix: ManualMix, gridA: BeatGrid?, gridB: BeatGrid?): ManualMix = mix.copy(
    outStartSec = gridA?.let { snapTime(it, mix.outStartSec, mix.beatMagnet, mix.barMagnet) }?.coerceAtLeast(0.0) ?: mix.outStartSec,
    inCueSec = gridB?.let { snapTime(it, mix.inCueSec, mix.beatMagnet, mix.barMagnet) } ?: mix.inCueSec,
)

/** One step of the cursor: carried on by the clock while the song plays, and drawn gently toward what the player says. */
private fun glide(shown: Double, measured: Double, playing: Boolean, dtSeconds: Double): Double {
    val carried = if (playing) shown + dtSeconds else shown
    val error = measured - carried
    return if (abs(error) > 0.5) measured else carried + error * 0.12
}

private fun DrawScope.drawGraph(
    g: GraphGeometry,
    mix: ManualMix,
    gridA: BeatGrid?,
    gridB: BeatGrid?,
    waveA: WaveSlice?,
    waveB: WaveSlice?,
    colorsA: WaveColors,
    colorsB: WaveColors,
    editingLane: Lane?,
) {
    if (g.width <= 0f) return
    val columnStep = 1.dp.toPx()
    val rate = mix.incomingRate
    val loopLen = mix.loopBeats * mix.beatSec

    // The window itself, behind the waveforms' bright part.
    drawRoundRect(
        WINDOW,
        topLeft = Offset(g.left, 0f),
        size = Size(g.right - g.left, g.height - g.height * 0.1f),
        cornerRadius = CornerRadius(18.dp.toPx()),
    )

    // A deck's waveform, one bar per column of the screen: each bar is the loudest of the bins under it, so
    // a long blend packs more waveform into the same width instead of drawing thicker, jumping bars.
    fun deck(
        top: Float,
        wave: WaveSlice?,
        colors: WaveColors,
        grid: BeatGrid?,
        timeAt: (Float) -> Double,
        secondsPerColumn: Double,
        windowStartSec: Double,
        windowEndSec: Double,
        toWall: (Double) -> Float,
    ) {
        val cy = top + g.deckHeight / 2f
        val half = g.deckHeight / 2f - g.pad
        if (wave != null) {
            var x = 0f
            while (x < g.width) {
                val t0 = timeAt(x)
                val t1 = t0 + secondsPerColumn
                val alpha = if (x in g.left..g.right) 1f else 0.4f
                val low = wave.low(t0, t1) * half
                val mid = wave.mid(t0, t1) * half
                val high = wave.high(t0, t1) * half
                val w = columnStep + 0.6f
                if (low > 0f) drawRect(colors.low.copy(alpha = alpha), Offset(x, cy - low), Size(w, low * 2f))
                if (mid > 0f) drawRect(colors.mid.copy(alpha = alpha), Offset(x, cy - mid), Size(w, mid * 2f))
                if (high > 0f) drawRect(colors.high.copy(alpha = alpha), Offset(x, cy - high), Size(w, high * 2f))
                x += columnStep
            }
        } else {
            drawLine(colors.mid.copy(alpha = 0.35f), Offset(0f, cy), Offset(g.width, cy), strokeWidth = 1.dp.toPx())
        }
        // The beat and bar lines inside the window, at the beats and bars of the song itself.
        if (grid != null) {
            for ((time, bar) in grid.lines(windowStartSec, windowEndSec)) {
                val x = toWall(time)
                drawLine(
                    Color.White.copy(alpha = if (bar) 0.22f else 0.08f),
                    Offset(x, top + g.deckHeight * 0.1f),
                    Offset(x, top + g.deckHeight * 0.9f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
    }

    deck(
        top = g.topDeckTop,
        wave = waveA,
        colors = colorsA,
        grid = gridA,
        // With a loop, the blend shows the looped beats copied one after another: the outgoing song is that much longer.
        timeAt = { x ->
            val into = ((x - g.left) / g.pxPerSec).toDouble()
            if (loopLen > 0.0 && into >= 0.0) mix.outStartSec + into % loopLen else mix.outStartSec + into
        },
        secondsPerColumn = columnStep / g.pxPerSec.toDouble(),
        windowStartSec = mix.outStartSec,
        windowEndSec = mix.outStartSec + mix.lengthSec,
        toWall = { t -> g.left + ((t - mix.outStartSec) * g.pxPerSec).toFloat() },
    )
    deck(
        top = g.bottomDeckTop,
        wave = waveB,
        colors = colorsB,
        grid = gridB,
        timeAt = { x -> mix.inCueSec + ((x - g.left) / g.pxPerSec).toDouble() * rate },
        secondsPerColumn = columnStep / g.pxPerSec.toDouble() * rate,
        windowStartSec = mix.inCueSec,
        windowEndSec = mix.inCueSec + mix.lengthSec * rate,
        toWall = { t -> g.left + ((t - mix.inCueSec) / rate * g.pxPerSec).toFloat() },
    )

    // Where each copy of the loop begins.
    if (loopLen > 0.0) {
        var k = 0
        while (k < 256) {
            val x = g.left + (k * loopLen * g.pxPerSec).toFloat()
            if (x >= g.right) break
            drawLine(
                Color(0xFFFF9F0A),
                Offset(x, g.topDeckTop + g.deckHeight * 0.1f),
                Offset(x, g.topDeckTop + g.deckHeight * 0.9f),
                strokeWidth = if (k == 0) 3.dp.toPx() else 1.5.dp.toPx(),
            )
            k++
        }
    }

    // Lanes. The volume lanes are always there; the others only when they do something.
    Lane.values().forEach { lane ->
        val curve = mix.curve(lane)
        val editing = lane == editingLane
        if (isAtRest(lane, curve) && !editing) return@forEach
        val color = Color(lane.tool.argb)
        val path = Path()
        curve.points.forEachIndexed { i, p ->
            val x = g.curveX(p.x)
            val y = g.laneY(lane, p.y)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path,
            color.copy(alpha = if (editingLane == null || editing) 1f else 0.3f),
            style = Stroke(width = if (editing) 3.5.dp.toPx() else 2.5.dp.toPx()),
        )
        if (editing) {
            curve.points.forEach { p ->
                val c = Offset(g.curveX(p.x), g.laneY(lane, p.y))
                drawCircle(Color.Black, radius = 9.dp.toPx(), center = c)
                drawCircle(color, radius = 9.dp.toPx(), center = c, style = Stroke(width = 2.5.dp.toPx()))
            }
        }
    }
}

/** The white line that moves over the waveforms as the blend plays; [seconds] is from the start of the blend. */
private fun DrawScope.drawCursor(g: GraphGeometry, seconds: Float) {
    if (g.pxPerSec <= 0f) return
    val x = (g.left + seconds * g.pxPerSec).coerceIn(0f, g.width)
    drawLine(
        Color.White,
        Offset(x, 0f),
        Offset(x, g.bottomDeckTop + g.deckHeight),
        strokeWidth = 2.5.dp.toPx(),
    )
}

// ---------------------------------------------------------------------------------------------
// controls
// ---------------------------------------------------------------------------------------------

@Composable
private fun PresetsDivider() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f))
        Text("Presets", Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp)
        HorizontalDivider(Modifier.weight(1f))
    }
}

@Composable
private fun PresetChip(label: String, selected: Boolean, sparkle: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        Modifier
            .height(54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color.White else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .then(modifier)
            .padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sparkle) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp), tint = if (selected) Color.Black else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 18.sp, color = if (selected) Color.Black else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ToolRow(tool: MixTool, name: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(24.dp).background(Color(tool.argb), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(14.dp))
        Text(name, fontSize = 19.sp, color = MaterialTheme.colorScheme.onSurface)
        // The names run to the right edge, so every arrow stands in one column.
        Text(
            value,
            fontSize = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BeatmatchRow(
    mix: ManualMix,
    outBpm: Double,
    inBpm: Double,
    onBeatmatch: (Boolean) -> Unit,
    onBeatMagnet: (Boolean) -> Unit,
    onBarMagnet: (Boolean) -> Unit,
) {
    val rate = mix.incomingRate
    val switchColors = SwitchDefaults.colors(checkedTrackColor = MIXED_ACCENT, checkedThumbColor = Color.White)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        val note = when {
            abs(outBpm - inBpm) < 0.01 -> "Already matched: both songs are at ${exactBpm(outBpm)} BPM."
            !mix.tempoMatch -> "Off: the next song plays at its own tempo."
            abs(rate - 1.0) < 0.001 && MixTempo.match(outBpm, inBpm).matched ->
                "Already matched (${exactBpm(outBpm)} and ${exactBpm(inBpm)} BPM), so nothing is stretched."
            abs(rate - 1.0) < 0.001 ->
                "The tempos are too far apart to match (${outBpm.roundToInt()} → ${inBpm.roundToInt()} BPM), so the next song plays at its own."
            else -> {
                val percent = (rate - 1.0) * 100.0
                "The next song is ${if (percent >= 0) "sped up" else "slowed down"} ${"%.1f".format(abs(percent))}% to ${outBpm.roundToInt()} BPM."
            }
        }
        SwitchLine("BPM match", note, mix.tempoMatch, onBeatmatch, switchColors)
        Spacer(Modifier.height(14.dp))
        SwitchLine(
            "Beat magnet",
            if (mix.beatMagnet) "Dragging snaps from beat to beat." else "Off: dragging doesn't snap to the beat.",
            mix.beatMagnet,
            onBeatMagnet,
            switchColors,
        )
        Spacer(Modifier.height(14.dp))
        SwitchLine(
            "Bar magnet",
            if (mix.barMagnet) "Dragging snaps from bar line to bar line." else "Off: dragging doesn't snap to bar lines.",
            mix.barMagnet,
            onBarMagnet,
            switchColors,
        )
    }
}

/** A switch with its name, and what it does right under the name. */
@Composable
private fun SwitchLine(label: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit, colors: SwitchColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, fontSize = 19.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(note, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = colors)
    }
}

/** How far one tap of an arrow moves the song, and the colour of the arrow that says so. */
private enum class NudgeStep(val label: String, val color: Color) {
    BEAT("beat", Color.White),
    MS5("5 ms", Color(0xFFFFC21A)),
    MS1("1 ms", Color(0xFFE070F0)),
}

private val OUT_ORANGE = Color(0xFFFF9F0A)
private val STROKE = Color.White.copy(alpha = 0.10f)

private const val EASTER_EGG_FIRST_NAME = "Akram"
private const val EASTER_EGG_SECOND_NAME = "AHED"

private fun toolName(tool: MixTool, easterEggOn: Boolean): String = when {
    !easterEggOn -> tool.label
    tool == MixTool.VOLUME -> EASTER_EGG_FIRST_NAME
    tool == MixTool.EQ -> EASTER_EGG_SECOND_NAME
    else -> tool.label
}

/** A round glass button. Its stroke sits inside the edge, so the circle keeps its size. */
@Composable
private fun GlassCircle(
    size: Dp,
    strokeColor: () -> Color = { STROKE },
    onClick: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF3A3A40))
            .drawBehind {
                val width = 1.dp.toPx()
                drawCircle(strokeColor(), radius = this.size.minDimension / 2f - width / 2f, style = Stroke(width))
            }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun LaneEditorBar(
    tool: MixTool,
    lane: Lane,
    mix: ManualMix,
    onLane: (Lane) -> Unit,
    onEchoBeats: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(24.dp).background(Color(tool.argb), RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(12.dp))
            Text("Customize ${tool.label}", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone) { Text("Done", color = MIXED_ACCENT, fontWeight = FontWeight.Bold) }
        }
        val lanes = lanesOf(tool)
        if (lanes.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lanes, key = { it.name }) { l ->
                    PresetChip(l.label, selected = l == lane) { onLane(l) }
                }
            }
        }
        if (tool == MixTool.EFFECTS) {
            Text("Echo length", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(0.5f, 1f, 2f, 4f), key = { it }) { beats ->
                    PresetChip("${if (beats < 1f) "½" else beats.toInt().toString()} beat", selected = mix.echoBeats == beats) { onEchoBeats(beats) }
                }
            }
        }
        Text(
            "Tap the line to add a point, drag a point to move it, press and hold a point to remove it.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


/** How much of the blend's length the waveform shows to the left of the window: where playback starts. */
internal const val VIEW_LEAD_FRACTION = 0.17 / (0.83 - 0.17)

/** The audition is started at least this long before the blend, so the engine has time to arm it. */
private const val MIN_PRE_BLEND_SECONDS = 0.75

/** A loop is built before it plays; the audition starts this long before the blend so that it can be. */
private const val LOOP_PREVIEW_LEAD_SECONDS = 9.0
/**
 * A song's header, folding away as [fold] goes from 0 to 1: it gets shorter and fainter, and what is under it
 * moves up. Read inside layout and drawing only, so folding does not recompose the page.
 */
@Composable
private fun HeaderSlot(fold: () -> Float, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val full = HEADER_HEIGHT.roundToPx()
                val placeable = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                val height = (full * (1f - fold())).roundToInt()
                layout(placeable.width, height) { placeable.placeRelative(0, 0) }
            }
            .clipToBounds()
            .graphicsLayer {
                alpha = 1f - fold()
                // Faded as it is drawn, not through a picture of its own made again for every step of the fold.
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            },
    ) { content() }
}

/** A round button in the page's liquid glass, as the round buttons beside it are drawn. */
@Composable
private fun LiquidCircleButton(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.07f), CircleShape)
            .liquidGlassRim(CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** What a control on the page's floating glass is drawn in: the glass's own colour, or the theme's when the glass is off. */
@Composable
private fun topControlColor(): Color {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    return if (LocalLiquidGlassEnabled.current && isGlassSupported() && !reduceDynamicBlur) glassContentColor() else MaterialTheme.colorScheme.onSurface
}

/** A round button on the same surface as the app's top bar buttons: the blur, the lens and the hairline. */
@Composable
private fun GlassTopButton(hazeState: HazeState, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(50.dp).then(artworkPageSurface(CircleShape, hazeState)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The same surface as a pill, with a check and a word. */
@Composable
private fun GlassTopPill(hazeState: HazeState, label: String, onClick: () -> Unit) {
    val color = topControlColor()
    Row(
        Modifier.height(50.dp).then(artworkPageSurface(CircleShape, hazeState)).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(label, fontSize = 17.sp, color = color)
    }
}
