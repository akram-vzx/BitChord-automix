package com.music.bitchord.ui.lockscreen

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * Apple's continuous ("squircle") corner: the curve eases into the straight
 * edge over about one and a half radii instead of starting on it at once. A
 * [CornerBasedShape], so the glass lens and highlight can read its radius.
 */
internal class AppleSquircleShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {

    constructor(corner: Dp) : this(CornerSize(corner), CornerSize(corner), CornerSize(corner), CornerSize(corner))

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ) = AppleSquircleShape(topStart, topEnd, bottomEnd, bottomStart)

    /** The four corners are alike here; [topStart] stands for all of them. */
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val w = size.width
        val h = size.height
        val r = minOf(topStart, minOf(w, h) / 2f / REACH)
        // Distances along an edge (a) and away from it (b), in radii.
        val a = floatArrayOf(REACH, 1.08849296f, 0.86840694f, 0.63149379f, 0.37282383f, 0.16905956f, 0.07491139f)
            .map { it * r }
        val (e0, e1, e2, e3, e4) = a
        val e5 = a[5]
        val e6 = a[6]
        val path = Path().apply {
            moveTo(e0, 0f)
            lineTo(w - e0, 0f)
            cubicTo(w - e1, 0f, w - e2, 0f, w - e3, e6)
            cubicTo(w - e4, e5, w - e5, e4, w - e6, e3)
            cubicTo(w, e2, w, e1, w, e0)
            lineTo(w, h - e0)
            cubicTo(w, h - e1, w, h - e2, w - e6, h - e3)
            cubicTo(w - e5, h - e4, w - e4, h - e5, w - e3, h - e6)
            cubicTo(w - e2, h, w - e1, h, w - e0, h)
            lineTo(e0, h)
            cubicTo(e1, h, e2, h, e3, h - e6)
            cubicTo(e4, h - e5, e5, h - e4, e6, h - e3)
            cubicTo(0f, h - e2, 0f, h - e1, 0f, h - e0)
            lineTo(0f, e0)
            cubicTo(0f, e1, 0f, e2, e6, e3)
            cubicTo(e5, e4, e4, e5, e3, e6)
            cubicTo(e2, 0f, e1, 0f, e0, 0f)
            close()
        }
        return Outline.Generic(path)
    }

    private companion object {
        /** How far along an edge the curve reaches, in radii. */
        const val REACH = 1.528665f
    }
}
