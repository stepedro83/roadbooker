package ch.pedretti.roadbooker.canvas

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import ch.pedretti.roadbooker.core.DigitalTulip
import ch.pedretti.roadbooker.core.ElementKind
import ch.pedretti.roadbooker.core.LandmarkHint
import ch.pedretti.roadbooker.core.RallySnapshot
import ch.pedretti.roadbooker.core.RoadbookBundle
import ch.pedretti.roadbooker.core.TrackSurfaceKind
import ch.pedretti.roadbooker.core.WaypointType
import ch.pedretti.roadbooker.core.formatEuropeanKm
import ch.pedretti.roadbooker.core.formatTimeMMSS
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

object TulipCanvasRenderer {
    fun formatOffTrackDistance(meters: Double): String =
        if (meters >= 1000.0) {
            "${formatEuropeanKm(meters / 1000.0)} km"
        } else {
            "${meters.toInt()} m"
        }

    private val TRACK_BLUE = Color.rgb(0, 62, 179)
    private val SHORT_GREEN_BG = Color.rgb(185, 246, 202)
    private val SPEED_GREEN = Color.rgb(27, 127, 42)
    private val DANGER_RED = Color.rgb(212, 0, 0)
    private val SPEED_ORANGE = Color.rgb(230, 81, 0)
    private val WATER_BLUE = Color.rgb(33, 150, 243)
    private val CP_PINK = Color.rgb(233, 30, 99)
    private val ACTIVE_YELLOW = Color.rgb(255, 240, 90)
    private val OFF_TRACK_PURPLE = Color.rgb(106, 27, 154)
    private val BROWN = Color.rgb(78, 52, 46)

    private fun wpBadgeColors(type: WaypointType): Pair<Int, Int> = when (type) {
        WaypointType.WPV, WaypointType.WPM -> Color.rgb(0, 188, 212) to Color.BLACK
        WaypointType.WPS -> DANGER_RED to Color.WHITE
        WaypointType.WPC -> Color.rgb(255, 241, 118) to Color.BLACK
        WaypointType.WPE -> TRACK_BLUE to Color.WHITE
        WaypointType.WPN -> Color.WHITE to TRACK_BLUE
    }

    fun drawTulipDiagram(
        canvas: Canvas,
        rect: RectF,
        tulip: DigitalTulip,
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val minDim = min(rect.width(), rect.height())
        val size = if (tulip.danger > 0) minDim * 0.44f else minDim * 0.58f
        val symCy = if (tulip.danger > 0) cy - minDim * 0.11f else cy
        val h = size / 2f

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        if (tulip.isCp) {
            strokePaint.color = CP_PINK
            strokePaint.strokeWidth = max(2f, minDim * 0.045f)
            strokePaint.pathEffect = null
            canvas.drawRect(rect.left + 3f, rect.top + 3f, rect.right - 3f, rect.bottom - 3f, strokePaint)
        }

        val dash = DashPathEffect(floatArrayOf(size * 0.18f, size * 0.12f), 0f)

        if (tulip.tulipBranches.isNotEmpty()) {
            // Incoming stem + dot (bold high-sunlight strokes)
            strokePaint.color = TRACK_BLUE
            strokePaint.strokeWidth = max(3.8f, size * 0.135f)
            strokePaint.pathEffect = if (tulip.surfaceKind == TrackSurfaceKind.OFF_TRACK) dash else null
            canvas.drawLine(cx, symCy + h, cx, symCy, strokePaint)
            fillPaint.color = TRACK_BLUE
            canvas.drawCircle(cx, symCy + h, max(4.2f, size * 0.095f), fillPaint)

            val rayLen = h * 0.92f
            // Untaken branches (pure black for sunlight contrast)
            for (b in tulip.tulipBranches) {
                if (b.isTaken) continue
                val rad = Math.toRadians(b.angleDeg)
                val tx = cx + (sin(rad) * rayLen).toFloat()
                val ty = symCy - (cos(rad) * rayLen).toFloat()
                strokePaint.color = Color.BLACK
                strokePaint.strokeWidth = if (b.surfaceKind == TrackSurfaceKind.ROAD) {
                    max(3.2f, size * 0.10f)
                } else {
                    max(2.3f, size * 0.075f)
                }
                strokePaint.pathEffect = if (b.surfaceKind == TrackSurfaceKind.OFF_TRACK) dash else null
                canvas.drawLine(cx, symCy, tx, ty, strokePaint)
            }
            // Taken branches on top with bold arrowhead
            for (b in tulip.tulipBranches) {
                if (!b.isTaken) continue
                val rad = Math.toRadians(b.angleDeg)
                val ux = sin(rad).toFloat()
                val uy = -cos(rad).toFloat()
                val tx = cx + ux * rayLen
                val ty = symCy + uy * rayLen
                strokePaint.color = TRACK_BLUE
                strokePaint.strokeWidth = max(4.2f, size * 0.145f)
                strokePaint.pathEffect = if (b.surfaceKind == TrackSurfaceKind.OFF_TRACK) dash else null
                canvas.drawLine(cx, symCy, tx, ty, strokePaint)

                drawArrowHead(canvas, tx, ty, ux, uy, max(8.5f, h * 0.40f), fillPaint, TRACK_BLUE)
            }
        } else {
            strokePaint.color = TRACK_BLUE
            strokePaint.strokeWidth = max(3.8f, size * 0.145f)
            strokePaint.pathEffect = if (tulip.surfaceKind == TrackSurfaceKind.OFF_TRACK) dash else null
            drawSimpleSymbol(canvas, cx, symCy, h, tulip.symbolKey, strokePaint, fillPaint)
        }

        // Landmark pictograms along edges
        drawLandmarksOverlay(canvas, rect, tulip.landmarks, strokePaint, fillPaint)

        // Danger exclamation marks
        if (tulip.danger > 0) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = DANGER_RED
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
                textSize = minDim * 0.24f
            }
            canvas.drawText("!".repeat(tulip.danger), cx, rect.bottom - minDim * 0.08f, textPaint)
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        tx: Float,
        ty: Float,
        ux: Float,
        uy: Float,
        headLen: Float,
        fillPaint: Paint,
        color: Int,
    ) {
        val px = -uy
        val py = ux
        val hw = headLen * 0.54f
        val bx = tx - ux * headLen
        val by = ty - uy * headLen
        val path = Path().apply {
            moveTo(tx, ty)
            lineTo(bx + px * hw, by + py * hw)
            lineTo(bx - px * hw, by - py * hw)
            close()
        }
        fillPaint.color = color
        canvas.drawPath(path, fillPaint)
    }

    private fun drawSimpleSymbol(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        h: Float,
        symbolKey: String,
        strokePaint: Paint,
        fillPaint: Paint,
    ) {
        val path = Path()
        when (symbolKey) {
            "DSS", "ASS" -> {
                strokePaint.pathEffect = null
                strokePaint.color = TRACK_BLUE
                canvas.drawCircle(cx, cy, h * 0.78f, strokePaint)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = TRACK_BLUE
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = h * 0.62f
                }
                val fm = tp.fontMetrics
                canvas.drawText(symbolKey, cx, cy - (fm.ascent + fm.descent) / 2f, tp)
            }
            "DZ" -> {
                fillPaint.color = SPEED_ORANGE
                canvas.drawCircle(cx, cy, h * 0.75f, fillPaint)
                strokePaint.pathEffect = null
                strokePaint.color = Color.BLACK
                strokePaint.strokeWidth = max(2f, h * 0.1f)
                canvas.drawCircle(cx, cy, h * 0.75f, strokePaint)
            }
            "FZ" -> {
                fillPaint.color = SPEED_GREEN
                canvas.drawCircle(cx, cy, h * 0.75f, fillPaint)
                strokePaint.pathEffect = null
                strokePaint.color = Color.BLACK
                strokePaint.strokeWidth = max(2f, h * 0.1f)
                canvas.drawCircle(cx, cy, h * 0.75f, strokePaint)
            }
            "CP" -> {
                fillPaint.color = CP_PINK
                canvas.drawCircle(cx, cy, h * 0.75f, fillPaint)
                strokePaint.pathEffect = null
                strokePaint.color = Color.BLACK
                strokePaint.strokeWidth = max(2f, h * 0.1f)
                canvas.drawCircle(cx, cy, h * 0.75f, strokePaint)
            }
            "TURN_LEFT", "TURN_RIGHT" -> {
                val sign = if (symbolKey == "TURN_LEFT") -1f else 1f
                val tx = cx + sign * h * 0.85f
                val ty = cy - h * 0.15f
                path.moveTo(cx, cy + h)
                path.lineTo(cx, ty)
                path.lineTo(tx, ty)
                canvas.drawPath(path, strokePaint)
                strokePaint.pathEffect = null
                drawArrowHead(canvas, tx, ty, sign, 0f, h * 0.42f, fillPaint, TRACK_BLUE)
            }
            "TURN_SLIGHT_LEFT", "TURN_SLIGHT_RIGHT" -> {
                val sign = if (symbolKey == "TURN_SLIGHT_LEFT") -1f else 1f
                val tx = cx + sign * h * 0.72f
                val ty = cy - h * 0.72f
                path.moveTo(cx, cy + h)
                path.lineTo(cx, cy + h * 0.05f)
                path.lineTo(tx, ty)
                canvas.drawPath(path, strokePaint)
                strokePaint.pathEffect = null
                val inv = 0.7071f
                drawArrowHead(canvas, tx, ty, sign * inv, -inv, h * 0.42f, fillPaint, TRACK_BLUE)
            }
            "HAIRPIN_LEFT", "HAIRPIN_RIGHT" -> {
                val sign = if (symbolKey == "HAIRPIN_LEFT") -1f else 1f
                val r = max(h * 0.42f, 4f)
                val xIn = cx - sign * r
                val xOut = cx + sign * r
                val yTop = cy - h * 0.35f
                val yEnd = cy + h * 0.80f
                val oval = RectF(cx - r, yTop - r, cx + r, yTop + r)
                path.moveTo(xIn, cy + h)
                path.lineTo(xIn, yTop)
                val startAngle = if (sign < 0) 0f else 180f
                val sweep = if (sign < 0) -180f else 180f
                path.arcTo(oval, startAngle, sweep)
                path.lineTo(xOut, yEnd)
                canvas.drawPath(path, strokePaint)
                strokePaint.pathEffect = null
                drawArrowHead(canvas, xOut, yEnd, 0f, 1f, h * 0.40f, fillPaint, TRACK_BLUE)
            }
            "UP_HILL", "DOWN_HILL" -> {
                strokePaint.pathEffect = null
                strokePaint.color = SPEED_ORANGE
                val y1 = if (symbolKey == "UP_HILL") cy + h * 0.55f else cy - h * 0.55f
                val y2 = if (symbolKey == "UP_HILL") cy - h * 0.55f else cy + h * 0.55f
                canvas.drawLine(cx - h * 0.85f, y1, cx + h * 0.85f, y2, strokePaint)
                val dx = h * 1.7f
                val dy = y2 - y1
                val len = kotlin.math.hypot(dx, dy)
                drawArrowHead(canvas, cx + h * 0.85f, y2, dx / len, dy / len, h * 0.40f, fillPaint, SPEED_ORANGE)
            }
            else -> {
                // STRAIGHT
                path.moveTo(cx, cy + h)
                path.lineTo(cx, cy - h * 0.82f)
                canvas.drawPath(path, strokePaint)
                strokePaint.pathEffect = null
                drawArrowHead(canvas, cx, cy - h * 0.82f, 0f, -1f, h * 0.42f, fillPaint, TRACK_BLUE)
            }
        }
    }

    private fun drawLandmarksOverlay(
        canvas: Canvas,
        rect: RectF,
        landmarks: List<LandmarkHint>,
        strokePaint: Paint,
        fillPaint: Paint,
    ) {
        if (landmarks.isEmpty()) return
        val iconR = min(rect.width(), rect.height()) * 0.105f
        val leftX = rect.left + rect.width() * 0.14f
        val rightX = rect.right - rect.width() * 0.14f
        val slotsY = floatArrayOf(rect.centerY() - iconR * 2.1f, rect.centerY() + iconR * 2.1f)
        var leftUsed = 0
        var rightUsed = 0
        var centerUsed = 0

        strokePaint.pathEffect = null
        strokePaint.strokeWidth = max(1.6f, iconR * 0.22f)

        for (lm in landmarks) {
            val pos: Pair<Float, Float>? = when {
                lm.side == "L" && leftUsed < 2 -> leftX to slotsY[leftUsed++]
                lm.side == "R" && rightUsed < 2 -> rightX to slotsY[rightUsed++]
                (lm.side == "AHEAD" || lm.side == "ON") && centerUsed < 1 -> {
                    centerUsed++
                    if (leftUsed < 2) leftX to slotsY[leftUsed++] else if (rightUsed < 2) rightX to slotsY[rightUsed++] else null
                }
                else -> null
            }
            if (pos != null) {
                drawLandmarkGlyph(canvas, pos.first, pos.second, iconR, lm.kind, strokePaint, fillPaint)
            }
        }
    }

    private fun drawLandmarkGlyph(
        canvas: Canvas,
        x: Float,
        y: Float,
        r: Float,
        kind: String,
        strokePaint: Paint,
        fillPaint: Paint,
    ) {
        when (kind.uppercase()) {
            "BUILDING", "HUT", "VILLAGE", "RUINS", "CHURCH" -> {
                strokePaint.color = if (kind == "RUINS") Color.DKGRAY else Color.BLACK
                val path = Path().apply {
                    moveTo(x - r * 0.8f, y + r * 0.8f)
                    lineTo(x - r * 0.8f, y - r * 0.1f)
                    lineTo(x, y - r * 0.85f)
                    lineTo(x + r * 0.8f, y - r * 0.1f)
                    lineTo(x + r * 0.8f, y + r * 0.8f)
                    close()
                }
                canvas.drawPath(path, strokePaint)
                if (kind == "CHURCH") {
                    canvas.drawLine(x, y - r * 0.85f, x, y - r * 1.4f, strokePaint)
                    canvas.drawLine(x - r * 0.35f, y - r * 1.15f, x + r * 0.35f, y - r * 1.15f, strokePaint)
                }
            }
            "TREE", "FOREST" -> {
                strokePaint.color = BROWN
                canvas.drawLine(x, y + r * 0.4f, x, y + r, strokePaint)
                val tri = Path().apply {
                    moveTo(x, y - r)
                    lineTo(x - r * 0.85f, y + r * 0.45f)
                    lineTo(x + r * 0.85f, y + r * 0.45f)
                    close()
                }
                fillPaint.color = SPEED_GREEN
                canvas.drawPath(tri, fillPaint)
            }
            "WATER", "FORD", "SPRING" -> {
                strokePaint.color = if (kind == "FORD") TRACK_BLUE else WATER_BLUE
                if (kind == "SPRING") {
                    fillPaint.color = WATER_BLUE
                    canvas.drawCircle(x, y, r * 0.7f, fillPaint)
                    canvas.drawCircle(x, y, r * 0.7f, strokePaint)
                } else {
                    canvas.drawLine(x - r, y - r * 0.35f, x + r, y - r * 0.35f, strokePaint)
                    canvas.drawLine(x - r, y + r * 0.35f, x + r, y + r * 0.35f, strokePaint)
                }
            }
            "GATE", "GRID", "FENCE", "RAILWAY" -> {
                strokePaint.color = if (kind == "GATE") DANGER_RED else Color.BLACK
                canvas.drawLine(x - r * 0.8f, y - r * 0.6f, x - r * 0.8f, y + r * 0.7f, strokePaint)
                canvas.drawLine(x + r * 0.8f, y - r * 0.6f, x + r * 0.8f, y + r * 0.7f, strokePaint)
                canvas.drawLine(x - r * 0.8f, y, x + r * 0.8f, y, strokePaint)
            }
            "PEAK", "CLIFF", "QUARRY", "CAMP" -> {
                strokePaint.color = if (kind == "CAMP") TRACK_BLUE else BROWN
                val tri = Path().apply {
                    moveTo(x, y - r * 0.85f)
                    lineTo(x - r * 0.9f, y + r * 0.8f)
                    lineTo(x + r * 0.9f, y + r * 0.8f)
                    close()
                }
                canvas.drawPath(tri, strokePaint)
            }
            "FUEL" -> {
                fillPaint.color = SPEED_ORANGE
                canvas.drawRect(x - r * 0.7f, y - r * 0.8f, x + r * 0.7f, y + r * 0.8f, fillPaint)
            }
            else -> {
                strokePaint.color = Color.DKGRAY
                canvas.drawLine(x, y - r * 0.9f, x, y + r * 0.9f, strokePaint)
                canvas.drawLine(x - r * 0.7f, y - r * 0.3f, x + r * 0.7f, y - r * 0.3f, strokePaint)
            }
        }
    }

    fun drawTrailMap(
        canvas: Canvas,
        rect: RectF,
        bundle: RoadbookBundle,
        snapshot: RallySnapshot,
        nightMode: Boolean,
        centerLat: Double = snapshot.lat,
        centerLon: Double = snapshot.lon,
        zoom: Double = 13.5,
        layer: MapLayer = MapLayer.TOPO,
    ) {
        val saveCount = canvas.save()
        val clipPath = Path().apply { addRoundRect(rect, 16f, 16f, Path.Direction.CW) }
        canvas.clipPath(clipPath)

        val bgPaint = Paint().apply {
            color = if (nightMode) Color.rgb(18, 24, 34) else Color.rgb(228, 236, 244)
        }
        canvas.drawRect(rect, bgPaint)

        val zClamped = zoom.coerceIn(2.0, 17.5)
        val cxW = MapProjection.worldX(centerLon, zClamped)
        val cyW = MapProjection.worldY(centerLat, zClamped)
        val midX = rect.centerX()
        val midY = rect.centerY()

        // Slippy background tiles (Web Mercator with fractional zoom & parent fallback)
        val tileZ = zClamped.toInt().coerceIn(2, layer.maxZoom)
        val scaleFactor = 2.0.pow(zClamped - tileZ)
        val tilePx = (MapProjection.TILE_SIZE * scaleFactor).toFloat()
        val tilesPerAxis = 1 shl tileZ
        val tileCenterX = MapProjection.worldX(centerLon, tileZ.toDouble()) / MapProjection.TILE_SIZE
        val tileCenterY = MapProjection.worldY(centerLat, tileZ.toDouble()) / MapProjection.TILE_SIZE
        val minTx = floor(tileCenterX - (rect.width() / 2f) / tilePx).toInt()
        val maxTx = ceil(tileCenterX + (rect.width() / 2f) / tilePx).toInt()
        val minTy = floor(tileCenterY - (rect.height() / 2f) / tilePx).toInt().coerceAtLeast(0)
        val maxTy = ceil(tileCenterY + (rect.height() / 2f) / tilePx).toInt().coerceAtMost(tilesPerAxis - 1)

        val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (nightMode) {
            val cm = ColorMatrix(
                floatArrayOf(
                    0.62f, 0f, 0f, 0f, 0f,
                    0f, 0.62f, 0f, 0f, 0f,
                    0f, 0f, 0.62f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
            tilePaint.colorFilter = ColorMatrixColorFilter(cm)
        }
        val dstRect = RectF()
        val srcRect = Rect()

        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val left = midX + ((tx - tileCenterX) * tilePx).toFloat()
                val top = midY + ((ty - tileCenterY) * tilePx).toFloat()
                dstRect.set(left - 0.5f, top - 0.5f, left + tilePx + 0.5f, top + tilePx + 0.5f)
                val bmp = SlippyTileCache.getTile(layer, tileZ, tx, ty)
                if (bmp != null) {
                    canvas.drawBitmap(bmp, null, dstRect, tilePaint)
                } else if (tileZ > 2) {
                    val ptx = Math.floorDiv(tx, 2)
                    val pty = Math.floorDiv(ty, 2)
                    val parentBmp = SlippyTileCache.getCachedOnly(layer, tileZ - 1, ptx, pty)
                    if (parentBmp != null) {
                        val subX = Math.floorMod(tx, 2)
                        val subY = Math.floorMod(ty, 2)
                        val halfW = parentBmp.width / 2
                        val halfH = parentBmp.height / 2
                        srcRect.set(subX * halfW, subY * halfH, (subX + 1) * halfW, (subY + 1) * halfH)
                        canvas.drawBitmap(parentBmp, srcRect, dstRect, tilePaint)
                    }
                }
            }
        }

        fun px(lon: Double): Float = midX + (MapProjection.worldX(lon, zClamped) - cxW).toFloat()
        fun py(lat: Double): Float = midY + (MapProjection.worldY(lat, zClamped) - cyW).toFloat()

        val track = bundle.track
        if (track.size >= 2) {
            // Crisp halo under track polyline for legibility over topo/satellite imagery
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 9f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = if (nightMode) Color.argb(180, 10, 14, 20) else Color.argb(200, 255, 255, 255)
            }
            val haloPath = Path()
            haloPath.moveTo(px(track[0].lon), py(track[0].lat))
            for (i in 1 until track.size) {
                haloPath.lineTo(px(track[i].lon), py(track[i].lat))
            }
            canvas.drawPath(haloPath, haloPaint)

            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f
                strokeCap = Paint.Cap.ROUND
            }
            val dash = DashPathEffect(floatArrayOf(12f, 8f), 0f)
            for (i in 0 until track.size - 1) {
                val a = track[i]
                val c = track[i + 1]
                when (a.surfaceKind) {
                    TrackSurfaceKind.ROAD -> {
                        linePaint.color = TRACK_BLUE
                        linePaint.pathEffect = null
                    }
                    TrackSurfaceKind.TRACK -> {
                        linePaint.color = SPEED_ORANGE
                        linePaint.pathEffect = null
                    }
                    TrackSurfaceKind.OFF_TRACK -> {
                        linePaint.color = OFF_TRACK_PURPLE
                        linePaint.pathEffect = dash
                    }
                }
                val x1 = px(a.lon)
                val y1 = py(a.lat)
                val x2 = px(c.lon)
                val y2 = py(c.lat)
                if ((x1 < rect.left - 32f && x2 < rect.left - 32f) ||
                    (x1 > rect.right + 32f && x2 > rect.right + 32f) ||
                    (y1 < rect.top - 32f && y2 < rect.top - 32f) ||
                    (y1 > rect.bottom + 32f && y2 > rect.bottom + 32f)
                ) {
                    continue
                }
                canvas.drawLine(x1, y1, x2, y2, linePaint)
            }
        }

        // Landmarks within expanded viewport
        val lmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val lmRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            color = Color.WHITE
        }
        val padView = 24f
        for (lm in bundle.stageLandmarks.take(200)) {
            val la = lm.lat ?: continue
            val lo = lm.lon ?: continue
            val lx = px(lo)
            val ly = py(la)
            if (lx < rect.left - padView || lx > rect.right + padView || ly < rect.top - padView || ly > rect.bottom + padView) {
                continue
            }
            lmPaint.color = when (lm.kind) {
                "FOREST", "TREE" -> SPEED_GREEN
                "WATER", "FORD", "SPRING" -> WATER_BLUE
                "GATE", "RAILWAY", "FUEL" -> DANGER_RED
                else -> BROWN
            }
            canvas.drawCircle(lx, ly, 4.5f, lmPaint)
            canvas.drawCircle(lx, ly, 4.5f, lmRing)
        }

        // Active tulip
        bundle.tulips.getOrNull(snapshot.activeTulipIdx)?.let { t ->
            val tx = px(t.lon)
            val ty = py(t.lat)
            lmPaint.color = ACTIVE_YELLOW
            canvas.drawCircle(tx, ty, 9f, lmPaint)
            lmRing.strokeWidth = 2.5f
            lmRing.color = Color.BLACK
            canvas.drawCircle(tx, ty, 9f, lmRing)
        }

        // Return-to-track vector when off-track
        val nLat = snapshot.nearestTrackLat
        val nLon = snapshot.nearestTrackLon
        if (snapshot.isOffTrack && nLat != null && nLon != null) {
            val retPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f
                color = DANGER_RED
                pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
            }
            canvas.drawLine(px(snapshot.lon), py(snapshot.lat), px(nLon), py(nLat), retPaint)
        }

        // Vehicle arrow
        val vx = px(snapshot.lon)
        val vy = py(snapshot.lat)
        canvas.save()
        canvas.translate(vx, vy)
        canvas.rotate(snapshot.capDeg.toFloat())
        val arrow = Path().apply {
            moveTo(0f, -15f)
            lineTo(10f, 11f)
            lineTo(0f, 5f)
            lineTo(-10f, 11f)
            close()
        }
        lmPaint.color = Color.rgb(255, 23, 68)
        canvas.drawPath(arrow, lmPaint)
        val arrowOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.WHITE
        }
        canvas.drawPath(arrow, arrowOutline)
        canvas.restore()

        // Off-track high-contrast warning banner at top-center of map
        if (snapshot.isOffTrack) {
            val warnText = "OFF TRACK · ${formatOffTrackDistance(snapshot.offTrackMeters)} · CAP %03d°"
                .format(snapshot.returnToTrackBearingDeg ?: 0)
            val warnTp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                textSize = max(18f, min(rect.width(), rect.height()) * 0.045f)
            }
            val tw = warnTp.measureText(warnText)
            val bh = warnTp.textSize * 1.7f
            val bx = rect.centerX()
            val by = rect.top + 10f
            val warnRect = RectF(bx - tw / 2f - 16f, by, bx + tw / 2f + 16f, by + bh)
            val warnBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DANGER_RED }
            canvas.drawRoundRect(warnRect, 10f, 10f, warnBg)
            canvas.drawText(warnText, bx, warnRect.centerY() + warnTp.textSize * 0.35f, warnTp)
        }

        // Attribution label in bottom-left corner
        val attrText = layer.attribution
        val attrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 20f
            color = Color.WHITE
            typeface = Typeface.DEFAULT
        }
        val attrW = attrPaint.measureText(attrText)
        val pillRect = RectF(rect.left + 8f, rect.bottom - 30f, rect.left + 20f + attrW, rect.bottom - 6f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 16, 22, 32)
        }
        canvas.drawRoundRect(pillRect, 6f, 6f, pillBg)
        canvas.drawText(attrText, pillRect.left + 6f, pillRect.bottom - 6f, attrPaint)

        canvas.restoreToCount(saveCount)
    }

    /** Full landscape Android Auto NavigationTemplate Surface dashboard. */
    fun drawCockpitSurface(
        canvas: Canvas,
        width: Int,
        height: Int,
        bundle: RoadbookBundle?,
        snapshot: RallySnapshot?,
        showMap: Boolean,
        nightMode: Boolean,
        visibleArea: Rect? = null,
        wheelModeBadge: String? = null,
        emptyPrompt: String = "Open Roadbooker on phone to import a GPX",
    ) {
        val bg = if (nightMode) Color.rgb(10, 14, 20) else Color.WHITE
        val card = if (nightMode) Color.rgb(18, 24, 34) else Color.WHITE
        val text = if (nightMode) Color.WHITE else Color.BLACK
        val muted = if (nightMode) Color.rgb(203, 213, 225) else Color.BLACK

        canvas.drawColor(bg)

        val safeLeft = visibleArea?.takeIf { !it.isEmpty }?.left?.coerceIn(0, width) ?: 0
        val safeTop = visibleArea?.takeIf { !it.isEmpty }?.top?.coerceIn(0, height) ?: 0
        val safeRight = visibleArea?.takeIf { !it.isEmpty }?.right?.coerceIn(safeLeft + 1, width) ?: width
        val safeBottom = visibleArea?.takeIf { !it.isEmpty }?.bottom?.coerceIn(safeTop + 1, height) ?: height
        val safeW = (safeRight - safeLeft).toFloat()
        val safeH = (safeBottom - safeTop).toFloat()

        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        if (bundle == null || snapshot == null) {
            tp.color = text
            tp.textSize = min(safeW, safeH) * 0.06f
            tp.textAlign = Paint.Align.CENTER
            canvas.drawText(
                emptyPrompt,
                safeLeft + safeW / 2f,
                safeTop + safeH / 2f,
                tp,
            )
            return
        }

        val pad = 8f
        val leftW = safeLeft + safeW * 0.36f
        val leftRect = RectF(safeLeft + pad, safeTop + pad, leftW - pad / 2f, safeBottom - pad)
        val rightRect = RectF(leftW + pad / 2f, safeTop + pad, safeRight - pad, safeBottom - pad)

        // LEFT: High-sunlight Instruments OR Trail Map
        if (showMap) {
            drawTrailMap(canvas, leftRect, bundle, snapshot, nightMode)
        } else {
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = card }
            canvas.drawRoundRect(leftRect, 12f, 12f, cardPaint)
            val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = if (nightMode) Color.rgb(74, 91, 115) else Color.BLACK
            }
            canvas.drawRoundRect(leftRect, 12f, 12f, cardBorder)

            // Enlarged CAP readout
            val capY = leftRect.top + leftRect.height() * 0.27f
            tp.color = muted
            tp.textAlign = Paint.Align.CENTER
            tp.textSize = leftRect.height() * 0.055f
            canvas.drawText("CAP", leftRect.centerX(), leftRect.top + leftRect.height() * 0.09f, tp)
            tp.color = text
            tp.textSize = leftRect.height() * 0.23f
            canvas.drawText("%03d".format(snapshot.capDeg), leftRect.centerX(), capY, tp)

            // Enlarged saturated-blue ODO band
            val odoTop = leftRect.top + leftRect.height() * 0.33f
            val odoBottom = odoTop + leftRect.height() * 0.28f
            val odoRect = RectF(leftRect.left + 10f, odoTop, leftRect.right - 10f, odoBottom)
            cardPaint.color = TRACK_BLUE
            canvas.drawRoundRect(odoRect, 10f, 10f, cardPaint)
            tp.color = Color.WHITE
            tp.textSize = odoRect.height() * 0.76f
            canvas.drawText(formatEuropeanKm(snapshot.odoKm), odoRect.centerX(), odoRect.centerY() + tp.textSize * 0.34f, tp)

            // Enlarged Partial
            tp.color = text
            tp.textSize = leftRect.height() * 0.115f
            canvas.drawText(
                "PART ${formatEuropeanKm(snapshot.partialKm)}",
                leftRect.centerX(),
                odoBottom + leftRect.height() * 0.135f,
                tp,
            )

            // Enlarged Speed + Timer
            val botY = odoBottom + leftRect.height() * 0.255f
            tp.textSize = leftRect.height() * 0.09f
            tp.color = text
            canvas.drawText(
                "${snapshot.speedKph.toInt()} km/h  ·  ${formatTimeMMSS(snapshot.elapsedSec)}",
                leftRect.centerX(),
                botY,
                tp,
            )

            val dz = snapshot.activeSpeedZone
            if (dz != null) {
                val signR = leftRect.height() * 0.08f
                val signX = leftRect.right - signR - 14f
                val signY = leftRect.top + signR + 12f
                val sp = Paint(Paint.ANTI_ALIAS_FLAG)
                sp.color = if (dz.overspeed) DANGER_RED else Color.WHITE
                canvas.drawCircle(signX, signY, signR, sp)
                sp.style = Paint.Style.STROKE
                sp.strokeWidth = 7f
                sp.color = if (dz.approaching) SPEED_ORANGE else DANGER_RED
                canvas.drawCircle(signX, signY, signR, sp)
                tp.color = if (dz.overspeed) Color.WHITE else Color.BLACK
                tp.textSize = signR * 0.90f
                canvas.drawText(dz.limitKph.toString(), signX, signY + tp.textSize * 0.34f, tp)
            }

            if (snapshot.isOffTrack) {
                val offTop = leftRect.bottom - leftRect.height() * 0.13f
                val pill = RectF(leftRect.left + 10f, offTop, leftRect.right - 10f, leftRect.bottom - 10f)
                cardPaint.color = DANGER_RED
                canvas.drawRoundRect(pill, 10f, 10f, cardPaint)
                tp.color = Color.WHITE
                tp.textSize = pill.height() * 0.50f
                canvas.drawText(
                    "OFF TRACK ${formatOffTrackDistance(snapshot.offTrackMeters)} · %03d°".format(snapshot.returnToTrackBearingDeg ?: 0),
                    pill.centerX(),
                    pill.centerY() + tp.textSize * 0.34f,
                    tp,
                )
            } else {
                snapshot.openWaypoint?.let { wp ->
                    val pillTop = leftRect.bottom - leftRect.height() * 0.13f
                    val pill = RectF(leftRect.left + 10f, pillTop, leftRect.right - 10f, leftRect.bottom - 10f)
                    cardPaint.color = SPEED_GREEN
                    canvas.drawRoundRect(pill, 10f, 10f, cardPaint)
                    tp.color = Color.WHITE
                    tp.textSize = pill.height() * 0.54f
                    canvas.drawText("${wp.name} · ${wp.distM.toInt()}m", pill.centerX(), pill.centerY() + tp.textSize * 0.34f, tp)
                }
            }
        }

        // Steering-wheel media control mode badge (top-left of left cockpit card)
        if (!wheelModeBadge.isNullOrBlank()) {
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (wheelModeBadge.contains("ODO")) SPEED_ORANGE else TRACK_BLUE
            }
            val badgeTp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                color = Color.WHITE
                textAlign = Paint.Align.LEFT
                textSize = max(14f, leftRect.height() * 0.044f)
            }
            val tw = badgeTp.measureText(wheelModeBadge)
            val bh = badgeTp.textSize * 1.55f
            val badgeRect = RectF(leftRect.left + 10f, leftRect.top + 10f, leftRect.left + 26f + tw, leftRect.top + 10f + bh)
            canvas.drawRoundRect(badgeRect, 8f, 8f, badgePaint)
            canvas.drawText(wheelModeBadge, badgeRect.left + 8f, badgeRect.centerY() + badgeTp.textSize * 0.35f, badgeTp)
        }

        // RIGHT: Rolling FIM Roadbook (active tulip + next 2, crisp single borders)
        val visibleCount = 3
        val rowGap = 4f
        val rowH = (rightRect.height() - rowGap * (visibleCount - 1)) / visibleCount
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        for (slot in 0 until visibleCount) {
            val tIdx = snapshot.activeTulipIdx + slot
            val tulip = bundle.tulips.getOrNull(tIdx) ?: break
            val top = rightRect.top + slot * (rowH + rowGap)
            val rowRect = RectF(rightRect.left, top, rightRect.right, top + rowH)

            fillPaint.color = if (slot == 0) ACTIVE_YELLOW else Color.WHITE
            canvas.drawRect(rowRect, fillPaint)

            val distW = rowRect.width() * 0.27f
            val diagW = rowRect.width() * 0.37f
            val distRect = RectF(rowRect.left, rowRect.top, rowRect.left + distW, rowRect.bottom)
            val diagRect = RectF(distRect.right, rowRect.top, distRect.right + diagW, rowRect.bottom)
            val descRect = RectF(diagRect.right, rowRect.top, rowRect.right, rowRect.bottom)

            if (tulip.shortPrevHighlight && slot != 0) {
                fillPaint.color = SHORT_GREEN_BG
                canvas.drawRect(distRect, fillPaint)
            }
            // White diagram background for instant tulip readability
            if (slot == 0) {
                fillPaint.color = Color.rgb(255, 251, 224)
                canvas.drawRect(diagRect, fillPaint)
            }

            // Marginal badge
            fillPaint.color = Color.BLACK
            val mb = RectF(distRect.left + 6f, distRect.top + 6f, distRect.left + 44f, distRect.top + 30f)
            canvas.drawRoundRect(mb, 5f, 5f, fillPaint)
            tp.color = Color.WHITE
            tp.textAlign = Paint.Align.CENTER
            tp.textSize = 17f
            canvas.drawText(tulip.marginal.toString(), mb.centerX(), mb.centerY() + 6f, tp)

            // WP circle badge
            tulip.waypoint?.let { wp ->
                val (bgC, fgC) = wpBadgeColors(wp.wpType)
                val bx = distRect.right - 18f
                val by = distRect.top + 18f
                fillPaint.color = bgC
                canvas.drawCircle(bx, by, 13f, fillPaint)
                tp.color = fgC
                tp.textSize = 14f
                canvas.drawText(wp.wpType.code, bx, by + 5f, tp)
            }

            // Blue total km band
            val bandTop = distRect.top + distRect.height() * 0.28f
            val bandRect = RectF(distRect.left, bandTop, distRect.right, bandTop + distRect.height() * 0.31f)
            fillPaint.color = TRACK_BLUE
            canvas.drawRect(bandRect, fillPaint)
            tp.color = Color.WHITE
            tp.textSize = bandRect.height() * 0.72f
            canvas.drawText(tulip.cumKmDisplay, bandRect.centerX(), bandRect.centerY() + tp.textSize * 0.34f, tp)

            // Partial km
            tp.color = Color.BLACK
            tp.textSize = distRect.height() * 0.27f
            canvas.drawText(tulip.relKmDisplay, distRect.centerX(), distRect.bottom - distRect.height() * 0.13f, tp)
            if (tulip.shortNextArrow) {
                tp.color = SPEED_GREEN
                tp.textSize = distRect.height() * 0.24f
                canvas.drawText("↓", distRect.right - 16f, distRect.bottom - 10f, tp)
            }

            // Diagram
            drawTulipDiagram(canvas, diagRect, tulip)

            // Description
            tp.textAlign = Paint.Align.LEFT
            var yCursor = descRect.top + rowH * 0.28f
            if (tulip.bearingDeg != null) {
                tp.color = Color.BLACK
                tp.textSize = rowH * 0.28f
                canvas.drawText("${tulip.bearingDeg}°", descRect.left + 12f, yCursor, tp)
                yCursor += rowH * 0.21f
            }
            tp.textSize = rowH * 0.16f
            for (note in tulip.annotations.take(3)) {
                tp.color = if (note.startsWith("DZ")) DANGER_RED else Color.BLACK
                canvas.drawText(note.replace("_", " "), descRect.left + 12f, yCursor, tp)
                yCursor += rowH * 0.18f
            }

            // Single column dividers & single outer row frame (no overlapping double borders)
            borderPaint.color = Color.BLACK
            borderPaint.strokeWidth = 2.5f
            canvas.drawLine(distRect.right, rowRect.top, distRect.right, rowRect.bottom, borderPaint)
            canvas.drawLine(diagRect.right, rowRect.top, diagRect.right, rowRect.bottom, borderPaint)

            borderPaint.color = when {
                tulip.danger == 3 -> DANGER_RED
                tulip.kind == ElementKind.SPEED_ZONE || tulip.speedLimitKph != null -> SPEED_ORANGE
                else -> Color.BLACK
            }
            borderPaint.strokeWidth = if (slot == 0 || tulip.danger == 3 || tulip.kind == ElementKind.SPEED_ZONE) 6f else 2f
            canvas.drawRect(rowRect, borderPaint)
        }
    }
}
