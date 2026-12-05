package net.hanggok.dgbus.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import net.hanggok.dgbus.Region
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Web-identical map markers (PARITY.md §1), drawn with android.graphics.Canvas.
 * Specs are plain data so the cache key (and the geometry) can be unit-tested on the JVM.
 * All lengths below are "web px" == dp; the renderer multiplies by the display density.
 */

/** Fixed marker palette. Only [sign] and [accent] flip with the theme, everything else is theme independent. */
data class MarkerPalette(
    val sign: Int,
    val accent: Int,
    val accentSoft: Int,
    val onAccent: Int,
) {
    companion object {
        val Light = MarkerPalette(
            sign = 0xFF34373C.toInt(),
            accent = 0xFF2D64C8.toInt(),
            accentSoft = 0x1C2D64C8,
            onAccent = 0xFFFFFFFF.toInt(),
        )
        val Dark = MarkerPalette(
            sign = 0xFF4A4E55.toInt(),
            accent = 0xFF7AA7F0.toInt(),
            accentSoft = 0x297AA7F0,
            onAccent = 0xFF0D1626.toInt(),
        )
    }
}

object MarkerColors {
    const val GS = 0xFF7DBC2F.toInt()
    const val EXPRESS = 0xFFC8323A.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val INK = 0xFF1D1E20.toInt()
    const val STOP_OUTLINE = 0xFF34373C.toInt()
    const val CAT_BORDER = 0xFF6B6E73.toInt()
    const val LABEL_BG = 0xD91C1E21.toInt() // rgba(28,30,33,.85)
    const val ME = 0xFF2D64C8.toInt()
}

/** Marker look of a bus. [headingBucket] is the heading rounded to [HEADING_STEP] degrees (cache friendly). */
data class BusMarkerSpec(
    val label: String,
    val gyeongsan: Boolean = false,
    val express: Boolean = false,
    val stopLevel: Boolean = false,
    val highlighted: Boolean = false,
    val headingBucket: Int = 0,
    val showLabel: Boolean = true,
    val pill: Boolean = false,
    val ambient: Boolean = false,
    val dark: Boolean = false,
)

const val HEADING_STEP = 15

fun headingBucket(headingDeg: Double?): Int {
    val h = headingDeg ?: return 0
    val n = ((h % 360.0) + 360.0) % 360.0
    return ((n / HEADING_STEP).roundToInt() * HEADING_STEP) % 360
}

/** Bearing (0 = north, clockwise) from a to b in degrees. */
fun bearingDeg(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val dl = Math.toRadians(lng2 - lng1)
    val y = sin(dl) * cos(p2)
    val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

fun approxMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val dLat = (lat2 - lat1) * 111_320.0
    val dLng = (lng2 - lng1) * 111_320.0 * cos(Math.toRadians((lat1 + lat2) / 2))
    return sqrt(dLat * dLat + dLng * dLng)
}

/** Rendered bitmap plus where the position anchor sits inside it (fractions of width/height). */
class RenderedMarker(val bitmap: Bitmap, val anchorX: Float, val anchorY: Float)

private fun Paint.fill(argb: Int) = apply { style = Paint.Style.FILL; color = argb }

private fun newPaint() = Paint(Paint.ANTI_ALIAS_FLAG)

object MarkerRenderer {
    private const val DISC = 30f
    private const val PAD = 8f // room for halo (6) and shadow

    fun labelFontPaint(density: Float, bold: Int = 600): Paint = newPaint().apply {
        typeface = if (bold >= 700) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 12f * density
    }

    fun bus(spec: BusMarkerSpec, palette: MarkerPalette, density: Float): RenderedMarker =
        if (spec.pill) busPill(spec, palette, density) else busDisc(spec, palette, density)

    private fun discFill(spec: BusMarkerSpec, p: MarkerPalette): Int = when {
        spec.highlighted -> p.accent
        spec.gyeongsan -> MarkerColors.GS
        else -> p.sign
    }

    private fun busDisc(spec: BusMarkerSpec, p: MarkerPalette, d: Float): RenderedMarker {
        val fill = discFill(spec, p)
        val showLabel = spec.showLabel && spec.label.isNotBlank()
        val textPaint = labelFontPaint(d)
        val textW = if (showLabel) textPaint.measureText(spec.label) else 0f
        val labelW = if (showLabel) textW + 10f * d + (if (spec.express) 4f * d else 0f) else 0f
        val labelH = 18f * d
        val discPx = DISC * d
        val padPx = PAD * d
        val w = ceil(max(discPx, labelW) + 2 * padPx).toInt()
        val h = ceil(padPx + 34f * d + (if (showLabel) labelH else 0f) + padPx * 0.5f).toInt().coerceAtLeast(ceil(padPx * 2 + discPx).toInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w / 2f
        val cy = padPx + discPx / 2f

        // Halo and shadow (followed / selected get the 6 px soft ring).
        if (spec.highlighted) {
            c.drawCircle(cx, cy, 15f * d + 6f * d, newPaint().fill(p.accentSoft))
        }
        val shadow = newPaint().fill(0x00000000).apply { setShadowLayer(4f * d, 0f, 1f * d, 0x66000000) }
        c.drawCircle(cx, cy, 15f * d, shadow.apply { color = 0xFF000000.toInt() })

        c.save()
        c.rotate(spec.headingBucket.toFloat(), cx, cy)
        val ring = when {
            spec.stopLevel -> if (spec.highlighted) p.accent else if (spec.gyeongsan) MarkerColors.GS else MarkerColors.STOP_OUTLINE
            spec.express -> MarkerColors.EXPRESS
            else -> MarkerColors.WHITE
        }
        if (spec.stopLevel) {
            c.drawCircle(cx, cy, 14f * d, newPaint().fill(if (spec.highlighted) p.accent else MarkerColors.WHITE))
            val dash = newPaint().apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f * d
                color = ring
                pathEffect = DashPathEffect(floatArrayOf(4f * d, 3f * d), 0f)
            }
            c.drawCircle(cx, cy, 14f * d, dash)
        } else {
            c.drawCircle(cx, cy, 14f * d, newPaint().fill(fill))
            c.drawCircle(cx, cy, 14f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = ring })
            val tri = Path().apply {
                moveTo(cx, cy - 14f * d)
                lineTo(cx + 6f * d, cy - 6f * d)
                lineTo(cx - 6f * d, cy - 6f * d)
                close()
            }
            c.drawPath(tri, newPaint().fill(fill))
        }
        c.restore()

        if (showLabel) {
            val left = cx - labelW / 2f
            val top = padPx + 34f * d
            val rect = RectF(left, top, left + labelW, top + labelH)
            val stopLabel = spec.stopLevel && !spec.highlighted
            val bg = when {
                spec.highlighted -> p.accent
                stopLabel -> MarkerColors.WHITE
                spec.gyeongsan -> MarkerColors.GS
                else -> MarkerColors.LABEL_BG
            }
            val fg = when {
                spec.highlighted -> p.onAccent
                stopLabel || spec.gyeongsan -> MarkerColors.INK
                else -> MarkerColors.WHITE
            }
            c.drawRoundRect(rect, 4f * d, 4f * d, newPaint().fill(bg))
            if (stopLabel) {
                c.drawRoundRect(
                    RectF(rect.left + 0.5f * d, rect.top + 0.5f * d, rect.right - 0.5f * d, rect.bottom - 0.5f * d),
                    4f * d, 4f * d,
                    newPaint().apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1f * d
                        color = if (spec.gyeongsan) MarkerColors.GS else MarkerColors.STOP_OUTLINE
                        pathEffect = DashPathEffect(floatArrayOf(3f * d, 2f * d), 0f)
                    },
                )
            }
            if (spec.express) {
                val clip = Path().apply { addRoundRect(rect, 4f * d, 4f * d, Path.Direction.CW) }
                c.save()
                c.clipPath(clip)
                c.drawRect(rect.left, rect.top, rect.left + 3f * d, rect.bottom, newPaint().fill(MarkerColors.EXPRESS))
                c.restore()
            }
            textPaint.color = fg
            val textX = rect.left + (if (spec.express) 7f else 5f) * d
            val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
            c.drawText(spec.label, textX, baseline, textPaint)
        }
        return RenderedMarker(bmp, 0.5f, cy / h)
    }

    private fun busPill(spec: BusMarkerSpec, p: MarkerPalette, d: Float): RenderedMarker {
        val amb = spec.ambient
        val fill = when {
            spec.highlighted -> p.accent
            spec.stopLevel -> MarkerColors.WHITE
            spec.gyeongsan -> MarkerColors.GS
            else -> p.sign
        }
        val fg = when {
            spec.highlighted -> p.onAccent
            spec.stopLevel || spec.gyeongsan -> MarkerColors.INK
            else -> MarkerColors.WHITE
        }
        val textPaint = labelFontPaint(d, 700).apply {
            textSize = 12f * d
            color = fg
        }
        val textW = textPaint.measureText(spec.label)
        val padL = (if (spec.express) 7f else if (amb) 6f else 7f) * d
        val padR = (if (amb) 8f else 9f) * d
        val padV = (if (amb) 3f else 4f) * d
        val arrow = 8f * d
        val gap = 4f * d
        val border = 2f * d
        val contentH = max(12f * d, arrow)
        val pillH = contentH + 2 * padV + 2 * border
        val pillW = border * 2 + padL + arrow + gap + textW + padR
        val margin = 10f * d
        val w = ceil(pillW + 2 * margin).toInt()
        val h = ceil(pillH + 2 * margin).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(margin, margin, margin + pillW, margin + pillH)
        val r = pillH / 2f
        if (spec.highlighted) {
            val halo = RectF(rect).apply { inset(-6f * d, -6f * d) }
            c.drawRoundRect(halo, r + 6f * d, r + 6f * d, newPaint().fill(p.accentSoft))
        }
        val sh = newPaint().fill(fill).apply {
            setShadowLayer((if (amb) 2f else 3f) * d, 0f, 1f * d, if (amb) 0x33000000 else 0x47000000)
        }
        c.drawRoundRect(rect, r, r, sh)
        if (spec.stopLevel && !spec.highlighted) {
            val line = if (spec.gyeongsan) MarkerColors.GS else MarkerColors.INK
            c.drawRoundRect(
                RectF(rect.left + 0.75f * d, rect.top + 0.75f * d, rect.right - 0.75f * d, rect.bottom - 0.75f * d),
                r, r,
                newPaint().apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f * d
                    color = line
                    pathEffect = DashPathEffect(floatArrayOf(3f * d, 2f * d), 0f)
                },
            )
        } else if (spec.express) {
            c.drawRoundRect(
                RectF(rect.left + border / 2, rect.top + border / 2, rect.right - border / 2, rect.bottom - border / 2),
                r, r,
                newPaint().apply { style = Paint.Style.STROKE; strokeWidth = border; color = MarkerColors.EXPRESS },
            )
        }
        // Heading triangle M4 0 L8 8 H0 Z, rotated about its centre.
        val tx = rect.left + border + padL
        val ty = rect.centerY() - arrow / 2f
        c.save()
        c.rotate(spec.headingBucket.toFloat(), tx + arrow / 2f, ty + arrow / 2f)
        val tri = Path().apply {
            moveTo(tx + arrow / 2f, ty)
            lineTo(tx + arrow, ty + arrow)
            lineTo(tx, ty + arrow)
            close()
        }
        c.drawPath(tri, newPaint().fill(fg))
        c.restore()
        val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        c.drawText(spec.label, tx + arrow + gap, baseline, textPaint)
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }

    /** Route stop dots by zoom tier, catalog dots, selected / picked stops. */
    fun stop(spec: StopDotSpec, palette: MarkerPalette, density: Float): RenderedMarker {
        val d = density
        val dia = spec.diameterDp
        val ringW = spec.ringDp
        val margin = (ringW + 3f) * d
        val size = ceil(dia * d + 2 * margin).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val r = dia * d / 2f
        if (spec.kind == StopDotKind.Selected) {
            val ringP = newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = MarkerColors.INK }
            c.drawCircle(cx, cx, r + 0.75f * d, ringP.apply { setShadowLayer(3f * d, 0f, 1f * d, 0x59000000) })
            c.drawCircle(cx, cx, r, newPaint().fill(MarkerColors.ME))
            c.drawCircle(cx, cx, r - 1.5f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = MarkerColors.WHITE })
            return RenderedMarker(bmp, 0.5f, 0.5f)
        }
        if (spec.kind == StopDotKind.Express) {
            c.drawCircle(cx, cx, r + spec.ringDp * d / 2f, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = spec.ringDp * d; color = MarkerColors.ME })
            c.drawCircle(cx, cx, r, newPaint().fill(MarkerColors.ME))
            c.drawCircle(cx, cx, r - spec.borderDp * d / 2f, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = spec.borderDp * d; color = MarkerColors.WHITE })
            return RenderedMarker(bmp, 0.5f, 0.5f)
        }
        // plain route / catalog dot
        val outer = newPaint().apply { style = Paint.Style.STROKE; strokeWidth = ringW * d; color = 0xE6FFFFFF.toInt() }
        if (spec.kind == StopDotKind.Route && spec.routeOpen) {
            outer.setShadowLayer(3f * d, 0f, 1f * d, 0x59000000)
            outer.strokeWidth = 2f * d
        }
        c.drawCircle(cx, cx, r + outer.strokeWidth / 2f, outer)
        val border = spec.borderDp * d
        val borderColor = if (spec.kind == StopDotKind.Catalog) MarkerColors.CAT_BORDER else MarkerColors.STOP_OUTLINE
        c.drawCircle(cx, cx, r, newPaint().fill(if (spec.filled) MarkerColors.STOP_OUTLINE else MarkerColors.WHITE))
        c.drawCircle(cx, cx, r - border / 2f, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = border; color = borderColor })
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }

    /** Me dot: ⌀18 #2d64c8, 3 px white border, soft 8 px halo. */
    fun me(density: Float): RenderedMarker {
        val d = density
        val size = ceil((18f + 2 * 9f) * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        c.drawCircle(cx, cx, 9f * d + 8f * d, newPaint().fill(0x382D64C8))
        c.drawCircle(cx, cx, 9f * d + 1f * d, newPaint().fill(0x33000000))
        c.drawCircle(cx, cx, 9f * d, newPaint().fill(MarkerColors.ME))
        c.drawCircle(cx, cx, 9f * d - 1.5f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = MarkerColors.WHITE })
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }

    /** Favourite stop on the home map (web `.fav-dot`): 24 dp accent disc, 2 dp white border, filled star. */
    fun star(palette: MarkerPalette, density: Float): RenderedMarker {
        val d = density
        val margin = 4f * d
        val size = ceil(24f * d + 2 * margin).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val r = 12f * d
        c.drawCircle(cx, cx, r, newPaint().fill(0xFF000000.toInt()).apply { setShadowLayer(3f * d, 0f, 1f * d, 0x59000000) })
        c.drawCircle(cx, cx, r, newPaint().fill(MarkerColors.WHITE))
        c.drawCircle(cx, cx, r - 2f * d, newPaint().fill(palette.accent))
        val star = Path()
        val outer = 6.6f * d
        val inner = outer * 0.42f
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) outer else inner
            val a = Math.toRadians(-90.0 + i * 36.0)
            val x = cx + (rad * cos(a)).toFloat()
            val y = cx + 0.5f * d + (rad * sin(a)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        c.drawPath(star, newPaint().fill(palette.onAccent))
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }

    /**
     * Cluster badge "외 N" (web `.cluster-badge`): min 36 x 24, 2 dp white border, accent fill, white 700 12 text.
     * The bitmap is symmetric around the pill centre ([offsetDp] = half pill width + gap), so its anchor stays 0.5/0.5
     * and the badge lands on the right ([left] = false) or on the left of the pill.
     */
    fun badge(count: Int, offsetDp: Int, left: Boolean, density: Float): RenderedMarker {
        val d = density
        val text = "외 $count"
        val textPaint = labelFontPaint(d, 700).apply { color = MarkerColors.WHITE; textSize = 12f * d }
        val badgeW = max(36f * d, textPaint.measureText(text) + 16f * d)
        val badgeH = 24f * d
        val margin = 4f * d
        val half = offsetDp * d + badgeW + margin
        val w = ceil(half * 2).toInt()
        val h = ceil(badgeH + 2 * margin).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cy = h / 2f
        val l = if (left) half - offsetDp * d - badgeW else half + offsetDp * d
        val rect = RectF(l, cy - badgeH / 2f, l + badgeW, cy + badgeH / 2f)
        c.drawRoundRect(rect, badgeH / 2f, badgeH / 2f, newPaint().fill(MarkerColors.ME).apply { setShadowLayer(3f * d, 0f, 1f * d, 0x59000000) })
        c.drawRoundRect(
            RectF(rect.left + d, rect.top + d, rect.right - d, rect.bottom - d),
            badgeH / 2f, badgeH / 2f,
            newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = MarkerColors.WHITE },
        )
        val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        c.drawText(text, rect.centerX() - textPaint.measureText(text) / 2f, baseline, textPaint)
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }

    /**
     * Stop where a bus stands (web `.stopped-ring` + `.stopped-name`): 20 dp ring, border 3 accent, 2 dp white outside,
     * name chip 23 dp to the right. The ring centre is the anchor.
     */
    fun stoppedRing(name: String, density: Float): RenderedMarker {
        val d = density
        val margin = 6f * d
        val ringD = 20f * d
        val textPaint = labelFontPaint(d, 700).apply { color = MarkerColors.ME; textSize = 12f * d }
        val textW = textPaint.measureText(name)
        val chipW = textW + 12f * d + 2f * d
        val chipH = 12f * d * 1.3f + 6f * d + 2f * d
        val chipLeft = margin + ringD / 2f + 23f * d
        val w = ceil(chipLeft + chipW + margin).toInt()
        val h = ceil(max(ringD + 2 * margin, chipH + 2 * margin)).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = margin + ringD / 2f
        val cy = h / 2f
        c.drawCircle(cx, cy, ringD / 2f + 1f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = MarkerColors.WHITE })
        c.drawCircle(cx, cy, ringD / 2f - 1.5f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = MarkerColors.ME })
        val rect = RectF(chipLeft, cy - chipH / 2f, chipLeft + chipW, cy + chipH / 2f)
        c.drawRoundRect(rect, 5f * d, 5f * d, newPaint().fill(MarkerColors.WHITE))
        c.drawRoundRect(
            RectF(rect.left + 0.5f * d, rect.top + 0.5f * d, rect.right - 0.5f * d, rect.bottom - 0.5f * d),
            5f * d, 5f * d,
            newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = MarkerColors.ME },
        )
        val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        c.drawText(name, rect.left + 7f * d, baseline, textPaint)
        return RenderedMarker(bmp, cx / w, 0.5f)
    }

    /** Pulse ring of a stopped stop (web `::before`: inset -5, border 2): a 30 dp outline, scaled and faded per frame. */
    fun pulse(density: Float): RenderedMarker {
        val d = density
        val size = ceil(32f * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(size / 2f, size / 2f, 15f * d - 1f * d, newPaint().apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = MarkerColors.ME })
        return RenderedMarker(bmp, 0.5f, 0.5f)
    }
}

/** Small LRU used for the bitmap caches: a heading change renders a new bus bitmap, old ones fall out. */
class LruMap<K, V>(private val maxSize: Int) : LinkedHashMap<K, V>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
}

enum class StopDotKind { Route, Catalog, Selected, Express }

/** Stop dot look; [diameterDp] is the visible dot (border included). */
data class StopDotSpec(
    val kind: StopDotKind,
    val diameterDp: Float,
    val borderDp: Float,
    val ringDp: Float,
    val filled: Boolean = false,
    val routeOpen: Boolean = false,
)

/** Zoom tiers from `STOP_TIERS`: hi >= 15 (every stop), mid >= 13 (every 2nd), lo (every 4th). */
enum class MapStopTier(val minZoom: Double, val step: Int, val dotDp: Float) {
    Hi(15.0, 1, 12f), Mid(13.0, 2, 9f), Lo(0.0, 4, 7f);

    companion object {
        fun of(zoom: Double): MapStopTier = entries.first { zoom >= it.minZoom }
    }
}

object StopDots {
    fun route(tier: MapStopTier, routeOpen: Boolean) = StopDotSpec(
        kind = StopDotKind.Route,
        diameterDp = tier.dotDp,
        borderDp = if (tier == MapStopTier.Lo) 1f else 2.5f,
        ringDp = 1f,
        filled = tier == MapStopTier.Lo,
        routeOpen = routeOpen,
    )

    val Catalog = StopDotSpec(StopDotKind.Catalog, 8f, 2f, 1f)
    val Selected = StopDotSpec(StopDotKind.Selected, 18f, 3f, 1.5f)

    fun express(tier: MapStopTier) = when (tier) {
        MapStopTier.Hi -> StopDotSpec(StopDotKind.Express, 16f, 3f, 2f)
        MapStopTier.Mid -> StopDotSpec(StopDotKind.Express, 12f, 2f, 1.5f)
        MapStopTier.Lo -> StopDotSpec(StopDotKind.Express, 9f, 1.5f, 1f)
    }

    /** Whether a route stop is drawn at this tier: ends, selected and ride target always, otherwise by step. */
    fun visible(index: Int, end: Boolean, forced: Boolean, tier: MapStopTier): Boolean =
        end || forced || index % tier.step == 0
}

/** Opacity for a bus marker by freshness: stale .45, other direction .35, ambient .6, otherwise 1. */
fun busAlpha(stale: Boolean, otherDir: Boolean, ambient: Boolean, highlighted: Boolean): Float = when {
    highlighted -> 1f
    stale -> 0.45f
    otherDir -> 0.35f
    ambient -> 0.6f
    else -> 1f
}

/** Marker fill region rule of the web: only Gyeongsan differs from the default sign colour. */
fun isGyeongsanMarker(region: Region): Boolean = region == Region.Gyeongsan
