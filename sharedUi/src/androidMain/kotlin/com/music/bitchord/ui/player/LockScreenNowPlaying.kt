package com.music.bitchord.ui.player

import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.model.artworkAt
import coil3.request.ImageRequest
import android.content.Context
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.PI
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import android.provider.Settings
import android.os.Looper
import android.os.Handler
import android.media.AudioManager
import android.database.ContentObserver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.music.bitchord.ui.haptics.rememberHaptics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.sharedui.resources.close_lyrics
import com.music.bitchord.sharedui.resources.open_lyrics
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.ic_player_next
import com.music.bitchord.sharedui.resources.ic_player_pause
import com.music.bitchord.sharedui.resources.ic_player_play
import com.music.bitchord.sharedui.resources.ic_player_previous
import com.music.bitchord.sharedui.resources.like
import com.music.bitchord.sharedui.resources.pause
import com.music.bitchord.sharedui.resources.play
import com.music.bitchord.sharedui.resources.remove_from_liked
import com.music.bitchord.sharedui.resources.widget_next
import com.music.bitchord.sharedui.resources.widget_previous
import com.music.bitchord.ui.components.ExplicitBadge
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.haptics.Haptic
import java.util.Locale
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource

/**
 * The lock screen card's contents, drawn with the main player's own parts so
 * the two read as one design: its title and artist marquee in its type, its
 * star, transport glyphs (press motion included) and output glyph, its
 * scrubber, and its blend — secondary ink colour-dodged into whatever is
 * behind, so the cover's colour comes through the glyphs and the times.
 *
 * Laid out as Apple's lock screen card: credits on top, the scrubber with the
 * times either side, then the star, the transport and the output in one row.
 */
@Composable
fun LockScreenNowPlaying(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    positionMs: () -> Long,
    durationMs: Long,
    liked: Boolean,
    canLike: Boolean,
    hasNext: Boolean,
    onToggleLike: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    /** The lyrics are up over the blurred screen above the card. */
    lyricsOpen: Boolean,
    onToggleLyrics: () -> Unit,
    /** The sideways skip, whose slide the credits follow; see [lockScreenTrackSwipe]. */
    swipe: LockScreenTrackSwipe,
    modifier: Modifier = Modifier,
    /** A volume slider under the transport. */
    volumeBar: Boolean = false,
) {
    CompositionLocalProvider(LocalPlayerChrome provides true) {
        Column(modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth()) {
                SlidingSongInfo(
                    song = song,
                    transition = swipe.transition,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 46.dp).additiveChrome(true),
                ) { infoSong -> LockCredits(infoSong) }
                LockWaveform(isPlaying, Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 24.dp))
            }
            // The slider takes more height than it draws; held to Apple's spacing.
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(22.dp), contentAlignment = Alignment.Center) {
                LockScrubber(positionMs = positionMs, durationMs = durationMs, onSeek = onSeek)
            }
            Spacer(Modifier.height(2.dp))
            LockTransport(
                isPlaying = isPlaying,
                isLoading = isLoading,
                liked = liked,
                canLike = canLike,
                hasNext = hasNext,
                onToggleLike = onToggleLike,
                onPrevious = onPrevious,
                onPlayPause = onPlayPause,
                onNext = onNext,
                lyricsOpen = lyricsOpen,
                onToggleLyrics = onToggleLyrics,
            )
            if (volumeBar) {
                Spacer(Modifier.height(3.dp))
                LockVolume(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(20.dp))
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

/** The little bars at the card's corner, moving while the song plays. */
@Composable
private fun LockWaveform(isPlaying: Boolean, modifier: Modifier = Modifier) {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val phase = if (isPlaying && !reduceAnimation) {
        rememberInfiniteTransition(label = "lockWave").animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "lockWavePhase",
        )
    } else {
        null
    }
    Canvas(modifier.size(20.dp, 14.dp)) {
        val heights = floatArrayOf(0.22f, 0.45f, 0.85f, 1f, 0.7f, 0.25f)
        val step = size.width / heights.size
        heights.forEachIndexed { i, rest ->
            val move = phase?.let { 0.65f + 0.35f * sin(it.value + i * 1.7f) } ?: 1f
            val h = (size.height * rest * move).coerceAtLeast(step * 0.55f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.45f),
                topLeft = Offset(i * step, (size.height - h) / 2f),
                size = Size(step * 0.55f, h),
                cornerRadius = CornerRadius(step * 0.3f),
            )
        }
    }
}

/** The phone's media volume, quiet speaker to loud, as Apple's card has it. */
@Composable
private fun LockVolume(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember(audio) { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    fun current() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    var level by remember { mutableStateOf(current()) }
    var drag by remember { mutableStateOf<Float?>(null) }
    // The volume keys move the bar too.
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                level = current()
            }
        }
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    val ink = sliderInk()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LockSpeaker(waves = false)
        ThinSlider(
            value = (drag ?: level).coerceIn(0f, 1f),
            onValueChange = {
                drag = it
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (it * max).roundToInt(), 0) }
            },
            onValueChangeFinished = {
                level = current()
                drag = null
            },
            idleHeight = 6.dp,
            activeHeight = 11.dp,
            vibrant = ink != null,
            activeColor = ink?.active ?: Color.White.copy(alpha = 0.92f),
            inactiveColor = ink?.inactive ?: Color.White.copy(alpha = 0.26f),
            markerColor = ink?.marker ?: Color.White.copy(alpha = 0.5f),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
        LockSpeaker(waves = true)
    }
}

@Composable
private fun LockSpeaker(waves: Boolean) {
    Canvas(Modifier.size(if (waves) 18.dp else 10.dp, 14.dp)) {
        val color = Color.White.copy(alpha = 0.55f)
        val u = 14.dp.toPx()
        val cone = Path().apply {
            moveTo(0f, u * 0.32f)
            lineTo(u * 0.24f, u * 0.32f)
            lineTo(u * 0.58f, u * 0.04f)
            lineTo(u * 0.58f, u * 0.96f)
            lineTo(u * 0.24f, u * 0.68f)
            lineTo(0f, u * 0.68f)
            close()
        }
        drawPath(cone, color)
        if (waves) {
            for (radius in listOf(u * 0.26f, u * 0.52f)) {
                drawArc(
                    color = color,
                    startAngle = -48f,
                    sweepAngle = 96f,
                    useCenter = false,
                    topLeft = Offset(u * 0.6f - radius, u / 2f - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = u * 0.1f, cap = StrokeCap.Round),
                )
            }
        }
    }
}

/**
 * Title over artist, centred as the lock screen card sets them, crawling when
 * too long as the main player's credits do: a line that fits wraps its text
 * and sits in the middle, one that doesn't fills the width and scrolls.
 */
@Composable
private fun LockCredits(song: Song) {
    var titleOverflowing by remember(song.videoId) { mutableStateOf(false) }
    val artistColor = chromeWhite(0.55f)
    // The blend is on the sliding box round both blocks: a layer per block
    // would add each onto the other mid-slide rather than onto the cover.
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MarqueeText(
            text = song.title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = LOCK_CREDIT_SIZE),
            color = Color.White,
            leading = if (song.isExplicit == true) {
                { ExplicitBadge(color = artistColor) }
            } else {
                null
            },
            onOverflowChange = { titleOverflowing = it },
        )
        MarqueeText(
            text = song.artist,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.W500, fontSize = LOCK_CREDIT_SIZE),
            color = artistColor,
            startDelayMillis = if (titleOverflowing) MARQUEE_ARTIST_STAGGER_MS else 0L,
        )
    }
}

/** A step under the main player's 20sp: the card is narrower than the player's column. */
private val LOCK_CREDIT_SIZE = 18.sp

/** Elapsed, the bar, and what is left; dragged, it scrubs and seeks on letting go. */
@Composable
private fun LockScrubber(positionMs: () -> Long, durationMs: Long, onSeek: (Long) -> Unit) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val duration = durationMs.coerceAtLeast(0L)
    val played = scrub?.let { (it * duration).toLong() } ?: positionMs().coerceIn(0L, duration)
    val fraction = scrub ?: if (duration > 0) played.toFloat() / duration else 0f
    val timeStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp)
    val timeColor = brightRowInk()
    val ink = sliderInk()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = lockTime(played),
            style = timeStyle,
            color = timeColor,
            modifier = Modifier.widthIn(min = 36.dp).brightRowChrome(true),
        )
        ThinSlider(
            value = fraction.coerceIn(0f, 1f),
            onValueChange = { scrub = it },
            onValueChangeFinished = {
                scrub?.takeIf { duration > 0 }?.let { onSeek((it * duration).toLong()) }
                scrub = null
            },
            idleHeight = 6.dp,
            activeHeight = 11.dp,
            vibrant = ink != null,
            activeColor = ink?.active ?: Color.White.copy(alpha = 0.92f),
            inactiveColor = ink?.inactive ?: Color.White.copy(alpha = 0.26f),
            markerColor = ink?.marker ?: Color.White.copy(alpha = 0.5f),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(
            text = "-" + lockTime((duration - played).coerceAtLeast(0L)),
            style = timeStyle.copy(textAlign = TextAlign.End),
            color = timeColor,
            modifier = Modifier.widthIn(min = 40.dp).brightRowChrome(true),
        )
    }
}

private fun lockTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(Locale.ROOT, total / 60, total % 60)
}

/** Star, previous, play/pause, next and output — the main player's glyphs, card-sized. */
@Composable
private fun LockTransport(
    isPlaying: Boolean,
    isLoading: Boolean,
    liked: Boolean,
    canLike: Boolean,
    hasNext: Boolean,
    onToggleLike: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    lyricsOpen: Boolean,
    onToggleLyrics: () -> Unit,
) {
    val reduceAnimation by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val previousMotion = rememberPlayerSkipMotion(active = true, reduceMotion = reduceAnimation)
    val nextMotion = rememberPlayerSkipMotion(active = true, reduceMotion = reduceAnimation)
    val playVector = vectorResource(Res.drawable.ic_player_play)
    val pauseVector = vectorResource(Res.drawable.ic_player_pause)
    val playPauseMotion = rememberExpandedPlayPauseMotion(
        isPlaying = isPlaying,
        active = !isLoading && playVector.root.size > 0 && pauseVector.root.size > 0,
        reduceMotion = reduceAnimation,
    )
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (canLike) {
                // Dodged into the cover as the lyrics glyph is, outlined or filled.
                BottomGlyph(
                    icon = if (liked) BitChordIcons.StarFilled else BitChordIcons.Star,
                    contentDescription = stringResource(if (liked) Res.string.remove_from_liked else Res.string.like),
                    onClick = onToggleLike,
                    haptic = if (liked) Haptic.ToggleOff else Haptic.ToggleOn,
                    iconSize = 25.dp,
                    vibrant = true,
                )
            } else {
                Spacer(Modifier.size(34.dp))
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            TransportGlyph(
                icon = Res.drawable.ic_player_previous,
                contentDescription = stringResource(Res.string.widget_previous),
                size = LOCK_SKIP_SIZE,
                touchSize = LOCK_TOUCH_SIZE,
                heightScale = PLAYER_SKIP_HEIGHT_SCALE,
                onClick = onPrevious,
                haptic = Haptic.SkipPrevious,
                skipMotion = previousMotion,
                skipPrevious = true,
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (isLoading && !isPlaying) {
                Box(Modifier.size(LOCK_TOUCH_SIZE), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
                }
            } else {
                TransportGlyph(
                    icon = if (isPlaying) Res.drawable.ic_player_pause else Res.drawable.ic_player_play,
                    contentDescription = stringResource(if (isPlaying) Res.string.pause else Res.string.play),
                    size = LOCK_PLAY_SIZE,
                    touchSize = LOCK_TOUCH_SIZE,
                    onClick = onPlayPause,
                    haptic = if (isPlaying) Haptic.Pause else Haptic.Resume,
                    playPauseMotion = playPauseMotion,
                )
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            TransportGlyph(
                icon = Res.drawable.ic_player_next,
                contentDescription = stringResource(Res.string.widget_next),
                size = LOCK_SKIP_SIZE,
                touchSize = LOCK_TOUCH_SIZE,
                heightScale = PLAYER_SKIP_HEIGHT_SCALE,
                onClick = onNext,
                enabled = hasNext,
                haptic = Haptic.SkipNext,
                skipMotion = nextMotion,
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            // The main player's own lyrics button: dodged into the cover, and lit
            // while the lyrics are up.
            BottomGlyph(
                icon = BitChordIcons.LyricsQuote,
                contentDescription = stringResource(if (lyricsOpen) Res.string.close_lyrics else Res.string.open_lyrics),
                onClick = onToggleLyrics,
                highlighted = lyricsOpen,
                vibrant = true,
            )
        }
    }
}

/**
 * The main player's sideways skip, for the lock screen: the credits slide with
 * the finger, the neighbouring track's sliding in behind them, and a drag past
 * the threshold settles the slide and changes the track.
 */
@Stable
class LockScreenTrackSwipe internal constructor(internal val transition: SongInfoTransition)

@Composable
fun rememberLockScreenTrackSwipe(song: Song): LockScreenTrackSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember(scope) { LockScreenTrackSwipe(SongInfoTransition(scope)) }
    SideEffect { swipe.transition.observe(song) }
    DisposableEffect(swipe) { onDispose { swipe.transition.clear() } }
    return swipe
}

/**
 * A sideways drag anywhere under this skips: left to the next track, right to
 * the one before, as on the main player. Anything under it that takes a
 * sideways drag first (the scrubber) keeps it.
 */
@Composable
fun Modifier.lockScreenTrackSwipe(
    swipe: LockScreenTrackSwipe,
    song: Song,
    queue: List<Song>,
    queueIndex: Int,
    hasPrevious: Boolean,
    hasNext: Boolean,
    currentSong: () -> Song?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
): Modifier {
    val haptics = rememberHaptics()
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val begin by rememberUpdatedState {
        swipe.transition.beginDrag(
            song = song,
            next = songInfoNeighbour(queue, queueIndex, next = true, available = hasNext),
            previous = songInfoNeighbour(queue, queueIndex, next = false, available = hasPrevious),
        )
    }
    val release by rememberUpdatedState { total: Float ->
        when {
            total <= -threshold && hasNext -> {
                haptics.play(Haptic.SkipNext)
                swipe.transition.finishDrag(next = true, currentSong = currentSong, canSlide = { true }, action = onNext)
            }
            total >= threshold && hasPrevious -> {
                haptics.play(Haptic.SkipPrevious)
                swipe.transition.finishDrag(next = false, currentSong = currentSong, canSlide = { true }, action = onPrevious)
            }
            else -> swipe.transition.cancelDrag()
        }
    }
    return pointerInput(swipe) {
        var total = 0f
        var accepted = false
        detectHorizontalDragGestures(
            onDragStart = {
                total = 0f
                accepted = begin()
            },
            onDragCancel = { if (accepted) swipe.transition.cancelDrag() },
            onDragEnd = { if (accepted) release(total) },
            onHorizontalDrag = { change, delta ->
                if (!accepted) return@detectHorizontalDragGestures
                change.consume()
                total += delta
                swipe.transition.dragBy(total)
            },
        )
    }
}

/**
 * The clip the main player would play for [this] in a window [windowWidth]
 * wide — the tall rendition where it runs full-window — so the lock screen
 * asks for the same file and the canvas cache serves it, rather than a second
 * rendition coming over the network.
 */
fun CanvasArtwork.lockScreenRendition(windowWidth: Dp): CanvasArtwork =
    nowPlayingRendition(playerFillsWindow(windowWidth))

/**
 * The main player's own cover request for [artworkUrl]: the same URL, size and
 * memory-cache key, so the lock screen draws the decode the player already
 * holds instead of decoding — or fetching — it again.
 */
fun lockScreenCoverRequest(context: Context, artworkUrl: String?): ImageRequest.Builder =
    playerCoverRequest(context, artworkUrl.artworkAt(ART_PX))

/**
 * The main player's lyrics panel, for the lock screen: the same lines, sweep,
 * glow and spacing, following [position] through the listener's lyric offset,
 * and a tap on a line seeks to it. Nothing to reveal by tapping here, so the
 * panel is told its controls are already open.
 */
@Composable
fun LockScreenLyrics(
    lines: List<LyricLine>?,
    trackKey: String,
    /** The lookup for this track is still running. */
    looking: Boolean,
    position: PlaybackPosition,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    /** Where the sung line sits from the panel's top: below whatever fade is laid over it. */
    focusTop: Dp,
    modifier: Modifier = Modifier,
) {
    val playhead = rememberLyricPlayhead(position)
    val offsetMs by PlayerSettings.lyricsOffsetMs.collectAsStateWithLifecycle()
    LyricsPanel(
        lines = lines.orEmpty(),
        trackKey = trackKey,
        playhead = playhead,
        looking = looking,
        isPlaying = isPlaying && position.advancing,
        onSeekToLine = { onSeek(adjustedLyricsSeekTarget(it, offsetMs)) },
        controlsOpen = true,
        onRevealControls = {},
        onHideControls = {},
        focusTop = focusTop,
        modifier = modifier,
    )
}

/**
 * The transport at card size, in the main player's proportions: play/pause
 * 74dp beside 53dp skips there, so 1.4 times the skips here too. The skips
 * are also drawn a little flatter than wide, which a play glyph at their size
 * would never make up for.
 */
private val LOCK_SKIP_SIZE = 37.dp
private val LOCK_PLAY_SIZE = 52.dp
private val LOCK_TOUCH_SIZE = 56.dp
