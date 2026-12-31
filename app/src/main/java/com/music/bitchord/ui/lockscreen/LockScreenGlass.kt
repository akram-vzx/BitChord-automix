package com.music.bitchord.ui.lockscreen

import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.backdrop.asAndroidRuntimeShader
import com.music.bitchord.ui.components.backdrop.backdrops.LayerBackdrop
import com.music.bitchord.ui.components.backdrop.drawBackdrop
import com.music.bitchord.ui.components.backdrop.drawPlainBackdrop
import com.music.bitchord.ui.components.backdrop.effects.blur
import com.music.bitchord.ui.components.backdrop.effects.colorControls
import com.music.bitchord.ui.components.backdrop.effects.lens
import com.music.bitchord.ui.components.backdrop.effects.runtimeShaderEffect
import com.music.bitchord.ui.components.backdrop.highlight.Highlight
import com.music.bitchord.ui.components.backdrop.highlight.HighlightStyle
import com.music.bitchord.ui.components.backdrop.shadow.Shadow
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.player.VibrantChromeInk
import com.music.bitchord.ui.player.vibrantChrome
import kotlin.math.ceil

/**
 * Whether the lock screen draws liquid glass: its own switch under Liquid
 * Glass, apart from the app's, on a phone that can.
 */
@Composable
internal fun rememberLockGlass(): Boolean {
    val enabled by AppSettings.lockScreenLiquidGlass.collectAsStateWithLifecycle()
    return enabled && isGlassSupported()
}

/** The sleeve is recorded over black, so the glass never samples nothing. */
internal val lockBackdropDraw: ContentDrawScope.() -> Unit = {
    drawRect(Color.Black)
    drawContent()
}

private const val GLASS_LIGHT = 0.09f

/** How tightly the top light is held to edges that face straight up or down. */
private const val HIGHLIGHT_FALLOFF = 3.5f
private val HIGHLIGHT_WIDTH = 0.8.dp

/** Light from straight above, rather than the library's slanted 45 degrees. */
private val TopHighlight = Highlight(
    width = HIGHLIGHT_WIDTH,
    style = HighlightStyle.Default(angle = 90f, falloff = HIGHLIGHT_FALLOFF),
)

/** A pane of liquid glass over the sleeve: blur, refraction at the rim, top light. */
internal fun Modifier.lockLiquidGlass(
    backdrop: LayerBackdrop,
    shape: CornerBasedShape,
    blurRadius: Dp,
    lensHeight: Dp,
    lensAmount: Dp,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        // No saturation boost: the colours behind come through as they are.
        blur(blurRadius.toPx())
        // Sample past the edges, so the blur does not smear them.
        padding = blurRadius.toPx()
        lens(lensHeight.toPx(), lensAmount.toPx(), depthEffect = true)
    },
    highlight = { TopHighlight },
    shadow = { Shadow.Default },
    // A little white added to what is behind, so the pane reads as lit.
    onDrawSurface = { drawRect(Color.White.copy(alpha = GLASS_LIGHT), blendMode = BlendMode.Plus) },
)

/** A line of text as an outline, the box round it, and where its baseline lies in the box. */
internal class LockGlyphs(
    val outline: android.graphics.Path,
    val path: Path,
    val size: IntSize,
    val baseline: Float,
)

/** Every outline is taken at this size and scaled, so all sizes of a text are one shape. */
private const val OUTLINE_SIZE = 320f

/** The furthest a rounded corner reaches along an edge, at full smoothing, in ems. */
private const val MAX_CORNER_TRIM = 0.06f

/**
 * The outlines of [text] as [style] sets it. [tight] sizes the box to the ink;
 * otherwise to the font's line. [smoothing], from 0 to 1, rounds the outward
 * corners.
 */
@Composable
internal fun rememberLockGlyphs(text: String, style: TextStyle, tight: Boolean, smoothing: Float = 0f): LockGlyphs {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val typeface = remember(style.fontFamily, style.fontWeight, fonts) {
        fonts.resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal).value as? Typeface
    }
    return remember(text, style, typeface, density, tight, smoothing) {
        val paint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or
                android.graphics.Paint.LINEAR_TEXT_FLAG or
                android.graphics.Paint.SUBPIXEL_TEXT_FLAG,
        ).apply {
            this.typeface = typeface
            textSize = OUTLINE_SIZE
            if (style.letterSpacing.isSp) letterSpacing = style.letterSpacing.value / style.fontSize.value
            fontFeatureSettings = style.fontFeatureSettings
        }
        val raw = android.graphics.Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, raw)
        val outline = if (smoothing > 0f) {
            roundConvexCorners(raw, smoothing * MAX_CORNER_TRIM * OUTLINE_SIZE)
        } else {
            raw
        }
        val scale = with(density) { style.fontSize.toPx() } / OUTLINE_SIZE
        outline.transform(android.graphics.Matrix().apply { setScale(scale, scale) })
        val width: Float
        val height: Float
        val baseline: Float
        if (tight) {
            val ink = RectF()
            outline.computeBounds(ink, true)
            outline.offset(-ink.left, -ink.top)
            width = ink.width()
            height = ink.height()
            baseline = -ink.top
        } else {
            val metrics = paint.fontMetrics
            baseline = -metrics.ascent * scale
            outline.offset(0f, baseline)
            width = paint.measureText(text) * scale
            height = (metrics.descent - metrics.ascent) * scale
        }
        LockGlyphs(
            outline,
            outline.asComposePath(),
            IntSize(ceil(width).toInt().coerceAtLeast(1), ceil(height).toInt().coerceAtLeast(1)),
            baseline,
        )
    }
}

private fun Density.dpSize(size: IntSize) = DpSize(size.width.toDp(), size.height.toDp())

/**
 * Text in three layers, from the bottom up: the sleeve blurred in the shape of
 * the glyphs (no inner glow), the glyphs dodged into it, and with [veil] the
 * same glyphs again with no blend, at half strength.
 */
@Composable
internal fun BlendedGlassText(
    glyphs: LockGlyphs,
    backdrop: LayerBackdrop,
    veil: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = remember(glyphs) { GenericShape { _, _ -> addPath(glyphs.path) } }
    val size = with(LocalDensity.current) { dpSize(glyphs.size) }
    Box(modifier.size(size)) {
        Box(
            Modifier
                .matchParentSize()
                .drawPlainBackdrop(backdrop, shape = { shape }, effects = { blur(14.dp.toPx()) }),
        )
        Canvas(Modifier.matchParentSize().vibrantChrome(true)) { drawPath(glyphs.path, VibrantChromeInk) }
        if (veil) {
            Canvas(Modifier.matchParentSize()) { drawPath(glyphs.path, Color.White.copy(alpha = 0.5f)) }
        }
    }
}

/** Glyphs in one flat colour, for when there is no sleeve to blend with. */
@Composable
internal fun PlainGlyphs(glyphs: LockGlyphs, color: Color) {
    val size = with(LocalDensity.current) { dpSize(glyphs.size) }
    Canvas(Modifier.size(size)) { drawPath(glyphs.path, color) }
}

/**
 * Refraction for glyphs, which the library's lens (rounded rectangles only)
 * cannot do. The slope of a blurred copy of the glyphs stands for the bevel of
 * the glass: the backdrop bends along it and the light from above catches it.
 */
private const val GLYPH_GLASS_SHADER = """
uniform shader content;
uniform shader sharp;
uniform shader bevel;
uniform float refraction;
uniform float reach;
uniform float pad;
uniform float margin;
uniform float rim;
uniform float falloff;

float4 main(float2 p) {
    // The blur pads the layer: the glyphs sit [pad] in from its corner, and
    // [margin] in from the masks'.
    float2 m = p - float2(pad, pad) + float2(margin, margin);
    float mask = sharp.eval(m).a;
    if (mask <= 0.0) return float4(0.0);
    float2 slope = float2(
        bevel.eval(m + float2(reach, 0.0)).a - bevel.eval(m - float2(reach, 0.0)).a,
        bevel.eval(m + float2(0.0, reach)).a - bevel.eval(m - float2(0.0, reach)).a
    );
    float edge = clamp((1.0 - bevel.eval(m).a) * 2.0, 0.0, 1.0);
    float2 shift = slope * refraction * edge;
    float4 colour = content.eval(p + shift);
    colour.r = content.eval(p + shift * 1.12).r;
    colour.b = content.eval(p + shift * 0.88).b;
    colour.rgb = mix(colour.rgb, float3(1.0), 0.24);
    float len = length(slope);
    // Out of the glyph; the blurred copy grows towards its middle.
    float2 normal = len > 0.0001 ? -slope / len : float2(0.0);
    // The same hairline of light as the card's: a thin band inside the edge,
    // lit by how squarely the edge faces up or down.
    float band = 1.0 - 0.5 * (sharp.eval(m + normal * rim).a + sharp.eval(m + normal * rim * 0.5).a);
    colour.rgb += float3(0.5 * band * pow(abs(normal.y), falloff));
    colour.rgb = min(colour.rgb, float3(1.0));
    return colour * mask;
}
"""

/** The glyphs drawn white, softened by [blurPx] when it is above zero. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun glyphMask(glyphs: LockGlyphs, blurPx: Float, margin: Int): BitmapShader {
    val bitmap = android.graphics.Bitmap.createBitmap(
        glyphs.size.width + margin * 2,
        glyphs.size.height + margin * 2,
        android.graphics.Bitmap.Config.ARGB_8888,
    )
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        if (blurPx > 0f) maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
    }
    android.graphics.Canvas(bitmap).apply {
        translate(margin.toFloat(), margin.toFloat())
        drawPath(glyphs.outline, paint)
    }
    return BitmapShader(bitmap, Shader.TileMode.DECAL, Shader.TileMode.DECAL)
}

/** The large clock's pane of liquid glass, in the outline of [glyphs]. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun LiquidGlyphPane(glyphs: LockGlyphs, backdrop: LayerBackdrop, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val margin = with(density) { 12.dp.roundToPx() }
    val sharp = remember(glyphs, margin) { glyphMask(glyphs, 0f, margin) }
    val bevel = remember(glyphs, density) { glyphMask(glyphs, with(density) { 6.dp.toPx() }, margin) }
    Box(
        modifier.drawPlainBackdrop(
            backdrop = backdrop,
            shape = { RectangleShape },
            effects = {
                colorControls(saturation = 1.5f)
                blur(5.dp.toPx())
                val pad = padding
                runtimeShaderEffect("LockGlyphGlass", GLYPH_GLASS_SHADER, "content") {
                    asAndroidRuntimeShader().setInputShader("sharp", sharp)
                    asAndroidRuntimeShader().setInputShader("bevel", bevel)
                    setFloatUniform("refraction", 38.dp.toPx())
                    setFloatUniform("reach", 2.dp.toPx())
                    setFloatUniform("pad", pad)
                    setFloatUniform("margin", margin.toFloat())
                    setFloatUniform("rim", ceil(HIGHLIGHT_WIDTH.toPx()))
                    setFloatUniform("falloff", HIGHLIGHT_FALLOFF)
                }
            },
        ),
    )
}
