package com.music.bitchord.mixed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.MixWaveform
import com.music.bitchord.playback.smart.TrackAnalysis
import kotlin.math.max
import kotlin.math.roundToInt

/** How tall a song's header is, the strip that takes its place while the waveform is dragged included. */
internal val HEADER_HEIGHT = 68.dp

/** A song of the blend: its cover, its name, and its tempo, key and length. */
@Composable
internal fun MixSongHeader(song: Song, analysis: TrackAnalysis?, durationSec: Double, modifier: Modifier = Modifier) {
    val key = Camelot.parse(analysis?.key)?.transposed(MixedRenders.soundOf(song.localUri).semitones)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(45.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f)),
        )
        Column(Modifier.weight(1f)) {
            Text(song.title, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
            Text(song.artist, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    if (analysis != null) "${analysis.bpm.roundToInt()} bpm" else "\u2026",
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SpeedBadge(MixedRenders.rateOf(song.localUri))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (key != null) {
                    val keyColor = CamelotColors.of(key)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(keyColor)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) { Text(key.label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CamelotColors.textOn(keyColor)) }
                }
                Text(clockText(durationSec), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun clockText(seconds: Double): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    return "%d:%02d".format(java.util.Locale.ROOT, total / 60, total % 60)
}

/**
 * The whole song, coarse, in the place of its header while the waveform is being dragged: where in the song the
 * blend is (the white lines), and the part of it no blend may use (a quarter, dimmed): the first quarter of the
 * song going out, the last of the one coming in.
 */
@Composable
internal fun MixOverviewStrip(
    bands: MixWaveform.Bands?,
    durationSec: Double,
    windowFrom: Double,
    windowTo: Double,
    dimFirstQuarter: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxWidth().padding(horizontal = 16.dp).height(46.dp)) {
        val w = size.width
        val h = size.height
        if (bands != null && durationSec > 0.0) {
            val n = minOf(bands.low.size, bands.mid.size, bands.high.size)
            if (n > 0) {
                val step = max(1, (n / (w / 2f)).toInt())
                val barWidth = max(1f, w / n * step)
                var i = 0
                while (i < n) {
                    var level = 0f
                    for (k in i until minOf(n, i + step)) level = max(level, max(bands.low[k], max(bands.mid[k], bands.high[k])))
                    val barHeight = max(2f, level.coerceIn(0f, 1f) * h)
                    drawRect(
                        Color(0xFFD9A066),
                        topLeft = Offset(i.toFloat() / n * w, (h - barHeight) / 2f),
                        size = Size(barWidth, barHeight),
                    )
                    i += step
                }
            }
        }
        val dim = w * 0.25f
        drawRect(Color.Black.copy(alpha = 0.5f), Offset(if (dimFirstQuarter) 0f else w - dim, 0f), Size(dim, h))
        if (durationSec > 0.0) {
            val x0 = (windowFrom / durationSec * w).toFloat().coerceIn(0f, w)
            val x1 = (windowTo / durationSec * w).toFloat().coerceIn(x0, w)
            drawRect(Color.White.copy(alpha = 0.14f), Offset(x0, 0f), Size(x1 - x0, h))
            drawLine(Color.White, Offset(x0, 0f), Offset(x0, h), strokeWidth = 2.dp.toPx())
            drawLine(Color.White, Offset(x1, 0f), Offset(x1, h), strokeWidth = 2.dp.toPx())
        }
    }
}
