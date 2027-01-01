package com.music.bitchord.ui.lockscreen

import android.graphics.Path
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** A turn sharper than this between two pieces of an outline is a corner. */
private const val CORNER_TURN = 0.38f // radians, about 22 degrees

/**
 * [source] with its outward corners rounded: those that stick out of the ink.
 * Corners that cut into the ink stay sharp, and strokes keep their weight, as
 * nothing but the corner itself is trimmed. [maxTrim] is how far along each
 * edge a curve may start.
 */
internal fun roundConvexCorners(source: Path, maxTrim: Float): Path {
    val contours = contoursOf(source)
    if (maxTrim <= 0f || contours.isEmpty()) return source
    val rounded = Path().apply { fillType = source.fillType }
    for (contour in contours) {
        // Inside an odd number of others, it is a hole: ink is outside it.
        val hole = contours.count { it !== contour && it.surrounds(contour[0]) } % 2 == 1
        rounded.addRounded(contour, hole, maxTrim)
    }
    return rounded
}

/** The outline as closed polylines, one for each of its contours. */
private fun contoursOf(source: Path): List<List<PointF>> {
    // Triples of (fraction of the length, x, y); a jump keeps the fraction.
    val samples = source.approximate(0.1f)
    val contours = mutableListOf<MutableList<PointF>>()
    var fraction = -1f
    for (i in 0 until samples.size / 3) {
        val at = samples[i * 3]
        val point = PointF(samples[i * 3 + 1], samples[i * 3 + 2])
        val last = contours.lastOrNull()?.lastOrNull()
        val near = last != null && distance(last, point) <= 0.05f
        if (last == null || (at == fraction && !near)) {
            contours.add(mutableListOf(point))
        } else if (!near) {
            contours.last().add(point)
        }
        fraction = at
    }
    for (contour in contours) {
        if (contour.size > 2 && distance(contour.first(), contour.last()) <= 0.05f) {
            contour.removeAt(contour.lastIndex)
        }
    }
    return contours.filter { it.size > 2 }
}

private fun distance(a: PointF, b: PointF) = hypot(b.x - a.x, b.y - a.y)

private fun List<PointF>.surrounds(p: PointF): Boolean {
    var inside = false
    var previous = last()
    for (point in this) {
        if ((point.y > p.y) != (previous.y > p.y) &&
            p.x < (previous.x - point.x) * (p.y - point.y) / (previous.y - point.y) + point.x
        ) {
            inside = !inside
        }
        previous = point
    }
    return inside
}

private class Corner(val index: Int, val convex: Boolean)

private fun Path.addRounded(points: List<PointF>, hole: Boolean, maxTrim: Float) {
    val n = points.size
    // Distance round the contour to each point.
    val s = FloatArray(n + 1)
    var area = 0f
    for (i in 0 until n) {
        val a = points[i]
        val b = points[(i + 1) % n]
        s[i + 1] = s[i] + distance(a, b)
        area += a.x * b.y - b.x * a.y
    }
    val length = s[n]
    fun around(d: Float) = ((d % length) + length) % length
    fun pointAt(d: Float): PointF {
        val x = around(d)
        var i = 0
        while (i < n - 1 && s[i + 1] <= x) i++
        val a = points[i]
        val b = points[(i + 1) % n]
        val t = (x - s[i]) / (s[i + 1] - s[i])
        return PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    }

    val corners = mutableListOf<Corner>()
    for (i in 0 until n) {
        val a = points[(i + n - 1) % n]
        val v = points[i]
        val b = points[(i + 1) % n]
        val ux = v.x - a.x
        val uy = v.y - a.y
        val wx = b.x - v.x
        val wy = b.y - v.y
        val turn = atan2(ux * wy - uy * wx, ux * wx + uy * wy)
        if (abs(turn) > CORNER_TURN) corners.add(Corner(i, ((turn > 0f) == (area > 0f)) != hole))
    }

    if (corners.none { it.convex }) {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until n) lineTo(points[i].x, points[i].y)
        close()
        return
    }

    val m = corners.size
    // Two rounded corners share the edge between them; a sharp one leaves it all.
    val trim = FloatArray(m) { k ->
        val corner = corners[k]
        if (!corner.convex) {
            0f
        } else {
            val previous = corners[(k + m - 1) % m]
            val next = corners[(k + 1) % m]
            fun room(from: Int, to: Int, neighbour: Corner): Float {
                val gap = around(s[to] - s[from]).let { if (it == 0f) length else it }
                return gap * if (neighbour.convex) 0.5f else 1f
            }
            minOf(maxTrim, room(previous.index, corner.index, previous), room(corner.index, next.index, next))
        }
    }

    val start = pointAt(s[corners[0].index] + trim[0])
    moveTo(start.x, start.y)
    for (step in 1..m) {
        val k = step % m
        val previous = (k + m - 1) % m
        val from = s[corners[previous].index] + trim[previous]
        val to = s[corners[k].index] - trim[k]
        var span = around(to - from)
        if (span > length - 0.01f) span = 0f
        var first = 0
        while (first < n && s[first] <= around(from)) first++
        for (t in 0 until n) {
            val j = (first + t) % n
            val offset = around(s[j] - from)
            if (offset >= span) break
            if (offset > 0f) lineTo(points[j].x, points[j].y)
        }
        val end = pointAt(to)
        lineTo(end.x, end.y)
        if (trim[k] > 0f) {
            val vertex = points[corners[k].index]
            val after = pointAt(s[corners[k].index] + trim[k])
            quadTo(vertex.x, vertex.y, after.x, after.y)
        }
    }
    close()
}
