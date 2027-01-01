package com.music.bitchord.mixed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The mixed playlists' accent: the blue of iOS, for what can be tapped and what is switched on. */
internal val MIXED_ACCENT = Color(0xFF0A84FF)

/** Beside the tempo of a song whose speed was changed: two arrows, up for faster and down for slower. */
@Composable
internal fun SpeedBadge(rate: Double, modifier: Modifier = Modifier) {
    if (rate == 1.0) return
    Box(
        modifier = modifier
            .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
            .padding(1.dp),
    ) {
        Icon(
            if (rate > 1.0) Icons.Rounded.KeyboardDoubleArrowUp else Icons.Rounded.KeyboardDoubleArrowDown,
            contentDescription = if (rate > 1.0) "Sped up" else "Slowed down",
            tint = Color.White.copy(alpha = 0.75f),
            modifier = Modifier.size(12.dp),
        )
    }
}

/** A tempo to the hundredth, without the zeros a round one would trail. */
internal fun exactBpm(bpm: Double): String =
    "%.2f".format(java.util.Locale.ROOT, bpm).trimEnd('0').trimEnd('.')

/** The key badge of the playlist rows: a Camelot code on a colour that moves round the wheel with it. */
@Composable
fun CamelotBadge(key: CamelotKey, modifier: Modifier = Modifier) {
    val color = CamelotColors.of(key)
    Box(
        modifier = modifier
            .background(color, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(
            text = key.label,
            color = CamelotColors.textOn(color),
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

internal fun formatDuration(text: String?): String = text?.takeIf { it.isNotBlank() } ?: "--:--"

internal fun Double.asClock(): String {
    val total = this.coerceAtLeast(0.0).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

/** The Camelot wheel's own colours, read off the wheel: one for each number, in the minor (A) ring and the major (B) ring. */
internal object CamelotColors {
    private val MINOR = longArrayOf(
        0xFF0DBABE,
        0xFF1F7DCB,
        0xFF2D29C1,
        0xFF7B22BA,
        0xFFCE1EB8,
        0xFFD41E76,
        0xFFD31E25,
        0xFFD96F17,
        0xFFCEBA03,
        0xFF70C512,
        0xFF0DC124,
        0xFF0BC273,
    )
    private val MAJOR = longArrayOf(
        0xFF07BFC0,
        0xFF1878C9,
        0xFF2E2AC1,
        0xFF7F24C2,
        0xFFCC20BD,
        0xFFD31C76,
        0xFFD31D24,
        0xFFD87115,
        0xFFCBBC01,
        0xFF6BC50D,
        0xFF09C31E,
        0xFF07C271,
    )

    fun of(key: CamelotKey): Color = Color((if (key.minor) MINOR else MAJOR)[(key.number - 1).coerceIn(0, 11)])

    /** Dark text on the light colours of the wheel, white on the dark ones, as the wheel itself does. */
    fun textOn(color: Color): Color =
        if (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue > 0.62f) Color(0xFF101010) else Color.White
}
