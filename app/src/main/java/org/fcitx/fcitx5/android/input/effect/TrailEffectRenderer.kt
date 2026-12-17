/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class EffectCurve(
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val distances: FloatArray
) {
    val length: Float get() = distances[distances.size - 1]

    private fun segment(dist: Float): Int {
        val v = dist.coerceIn(0f, length)
        var lo = 0
        var hi = distances.size - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (distances[mid] <= v) lo = mid else hi = mid
        }
        return lo
    }

    fun pointAt(dist: Float, out: FloatArray) {
        val v = dist.coerceIn(0f, length)
        val lo = segment(v)
        val hi = (lo + 1).coerceAtMost(distances.size - 1)
        val span = distances[hi] - distances[lo]
        val f = if (span <= 0f) 0f else (v - distances[lo]) / span
        out[0] = xs[lo] + (xs[hi] - xs[lo]) * f
        out[1] = ys[lo] + (ys[hi] - ys[lo]) * f
    }

    fun tangentAt(dist: Float, out: FloatArray) {
        val lo = segment(dist)
        val hi = (lo + 1).coerceAtMost(distances.size - 1)
        var dx = xs[hi] - xs[lo]
        var dy = ys[hi] - ys[lo]
        if (kotlin.math.abs(dx) < 1e-4f && kotlin.math.abs(dy) < 1e-4f) {
            dx = 0f
            dy = 1f
        }
        val len = hypot(dx, dy)
        out[0] = dx / len
        out[1] = dy / len
    }
}

class EffectTrailChain {
    private val segments = ArrayList<EffectCurve>()
    private val starts = ArrayList<Float>()
    var length = 0f
        private set

    fun startAt(index: Int): Float = starts[index]

    fun lengthAt(index: Int): Float =
        if (index == segments.size - 1) length - starts[index]
        else starts[index + 1] - starts[index]

    fun append(seg: EffectCurve) {
        starts.add(length)
        length += seg.length
        segments.add(seg)
    }

    private fun locate(d: Float): Int {
        var idx = 0
        for (i in segments.indices) {
            if (starts[i] <= d + 0.001f) idx = i else break
        }
        return idx
    }

    fun trimHistory(visibleTail: Float, maxSegments: Int): Pair<Int, Float> {
        val count = maxOf(locate(visibleTail), segments.size - maxSegments)
        if (count == 0) return 0 to 0f
        val offset = starts[count]
        segments.subList(0, count).clear()
        starts.subList(0, count).clear()
        for (i in starts.indices) starts[i] -= offset
        length -= offset
        return count to offset
    }

    fun pointAt(dist: Float, out: FloatArray) {
        val d = dist.coerceIn(0f, length)
        val i = locate(d)
        segments[i].pointAt(d - starts[i], out)
    }

    fun tangentAt(dist: Float, out: FloatArray) {
        val d = dist.coerceIn(0f, length)
        val i = locate(d)
        segments[i].tangentAt(d - starts[i], out)
    }
}

fun buildEffectCurve(
    prevX: Float,
    prevY: Float,
    originX: Float,
    originY: Float,
    endX: Float,
    endY: Float,
    samples: Int,
    curveControl: Float
): EffectCurve {
    val segX = endX - originX
    val segY = endY - originY
    val segLen = hypot(segX, segY)
    val beforeX = originX - prevX
    val beforeY = originY - prevY
    val beforeLen = hypot(beforeX, beforeY)
    var c1x = originX
    var c1y = originY
    if (beforeLen > 0.5f && segLen > 0.5f) {
        val reach = min(beforeLen, segLen) * curveControl
        c1x = originX + beforeX / beforeLen * reach
        c1y = originY + beforeY / beforeLen * reach
    }
    val c2x = endX - segX * curveControl
    val c2y = endY - segY * curveControl
    val xs = FloatArray(samples + 1)
    val ys = FloatArray(samples + 1)
    val distances = FloatArray(samples + 1)
    var lastX = originX
    var lastY = originY
    var total = 0f
    for (i in 0..samples) {
        val u = i / samples.toFloat()
        val v = 1f - u
        val b0 = v * v * v
        val b1 = 3f * v * v * u
        val b2 = 3f * v * u * u
        val b3 = u * u * u
        val x = b0 * originX + b1 * c1x + b2 * c2x + b3 * endX
        val y = b0 * originY + b1 * c1y + b2 * c2y + b3 * endY
        if (i > 0) total += hypot(x - lastX, y - lastY)
        xs[i] = x
        ys[i] = y
        distances[i] = total
        lastX = x
        lastY = y
    }
    return EffectCurve(xs, ys, distances)
}

/** 一个正在进行的轨迹特效实例（按键轨迹链 + 龙头行进/淡出状态）。 */
class ActiveTrailState(
    val rule: TrailRuleSpec,
    val bornAt: Long,
    var keyUnit: Float,
    val chain: EffectTrailChain,
    var tint: Int,
    var particleSize: Float,
    var lastX: Float,
    var lastY: Float,
    var trailPrevX: Float,
    var trailPrevY: Float
) {
    var headDist = 0f
    var reachEndAt = -1L
    var fadeStartAt = -1L
    var expireAt = Long.MAX_VALUE
    var lastMoveAt = bornAt
    val segPlanStart = ArrayList<Long>()
    val segPlanDur = ArrayList<Float>()

    fun revive(now: Long) {
        reachEndAt = now
        fadeStartAt = -1L
        expireAt = Long.MAX_VALUE
        lastMoveAt = now
    }

    fun appendSegment(seg: EffectCurve, now: Long, speedFactor: Float, keyUnit: Float, newX: Float, newY: Float) {
        val motion = rule.motion
        chain.append(seg)
        segPlanStart.add(now + motion.startDelayMs)
        segPlanDur.add(motion.travelMs / speedFactor)
        trailPrevX = lastX
        trailPrevY = lastY
        lastX = newX
        lastY = newY
        this.keyUnit = keyUnit
    }

    fun planDist(now: Long): Float {
        var idx = -1
        for (i in segPlanStart.indices) {
            if (segPlanStart[i] <= now) idx = i else break
        }
        if (idx < 0) return 0f
        val dur = segPlanDur[idx].coerceAtLeast(1f)
        val u = ((now - segPlanStart[idx]) / dur).coerceIn(0f, 1f)
        val eased = u * u * (3f - 2f * u)
        return chain.startAt(idx) + eased * chain.lengthAt(idx)
    }

    fun advance(now: Long, speedFactor: Float): Long {
        val motion = rule.motion
        val dt = (now - lastMoveAt).coerceAtMost(100L).toFloat()
        lastMoveAt = now
        if (fadeStartAt >= 0) return NEXT_VSYNC
        if (reachEndAt < 0) {
            val last = segPlanStart.lastIndex
            if (last < 0) {
                reachEndAt = now
                return NEXT_VSYNC
            }
            val start = segPlanStart[last]
            if (now < start && headDist >= chain.startAt(last)) return start
            val plan = planDist(now)
            val gap = plan - headDist
            if (gap > 0f) {
                val catchUp = motion.catchUpMs.coerceAtLeast(1f)
                val step = maxOf(gap * dt / catchUp, keyUnit / 1000f * dt)
                headDist = (headDist + step).coerceAtMost(plan)
            }
            if (headDist < chain.length - 0.5f) return NEXT_VSYNC
            headDist = chain.length
            reachEndAt = now
        }
        val fadeAt = reachEndAt + motion.idleMs
        if (now < fadeAt) return fadeAt
        fadeStartAt = fadeAt
        expireAt = fadeAt + motion.fadeMs
        return NEXT_VSYNC
    }

    fun fade(now: Long): Float {
        val motion = rule.motion
        return if (fadeStartAt < 0) 1f else
            (1f - (now - fadeStartAt) / motion.fadeMs.toFloat()).coerceIn(0f, 1f)
    }

    companion object {
        const val NEXT_VSYNC = 0L
    }
}

private sealed interface PathOp {
    data class Move(val x: Float, val y: Float) : PathOp
    data class Line(val x: Float, val y: Float) : PathOp
    data class Quad(val cx: Float, val cy: Float, val x: Float, val y: Float) : PathOp
    data class Cubic(
        val c1x: Float, val c1y: Float,
        val c2x: Float, val c2y: Float,
        val x: Float, val y: Float
    ) : PathOp
    object Close : PathOp
}

private object PathCompiler {
    private val token = Regex("[MLQCZ]|-?\\d*\\.?\\d+(?:[eE][+-]?\\d+)?")

    fun compile(d: String): List<PathOp> {
        val tokens = token.findAll(d).map { it.value }.toList()
        val ops = ArrayList<PathOp>()
        var i = 0
        var cmd = ' '
        fun num(): Float {
            if (i >= tokens.size) throw EffectFormatException("path 数据不完整：$d")
            return tokens[i++].toFloatOrNull()
                ?: throw EffectFormatException("path 数据非法：$d")
        }
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length == 1 && t[0] in "MLQCZ") {
                cmd = t[0]
                i++
                if (cmd == 'Z') {
                    ops += PathOp.Close
                    continue
                }
            }
            when (cmd) {
                'M' -> {
                    ops += PathOp.Move(num(), num())
                    cmd = 'L'
                }
                'L' -> ops += PathOp.Line(num(), num())
                'Q' -> {
                    val cx = num(); val cy = num(); val x = num(); val y = num()
                    ops += PathOp.Quad(cx, cy, x, y)
                }
                'C' -> {
                    val c1x = num(); val c1y = num(); val c2x = num(); val c2y = num()
                    val x = num(); val y = num()
                    ops += PathOp.Cubic(c1x, c1y, c2x, c2y, x, y)
                }
                else -> throw EffectFormatException("path 缺少起止命令：$d")
            }
        }
        return ops
    }
}

/**
 * 轨迹特效通用渲染器：读取 JSON 定义的轨迹参数与图层（body / repeatPath / headFrame 等）绘制。
 * 不包含任何具体特效的写死逻辑。
 */
class TrailEffectRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val centerPath = Path()
    private val bodyPath = Path()
    private val shapePath = Path()
    private val point = FloatArray(2)
    private val tangent = FloatArray(2)
    private val hsv = FloatArray(3)
    private val compiledPaths = HashMap<String, List<PathOp>>()

    private val sx = FloatArray(256)
    private val sy = FloatArray(256)
    private val snx = FloatArray(256)
    private val sny = FloatArray(256)
    private val sw = FloatArray(256)
    private val su = FloatArray(256)
    private var lastSteps = 0

    fun draw(canvas: Canvas, state: ActiveTrailState, accentColor: Int, now: Long) {
        val rule = state.rule
        val motion = rule.motion
        val body = rule.body
        val fade = state.fade(now)
        if (fade <= 0f) return
        val headDist = state.headDist
        val tailDist = (headDist - state.keyUnit * motion.maxTailKeyUnits).coerceAtLeast(0f)
        val bodyLength = headDist - tailDist
        if (bodyLength < 0.5f) return
        val steps = (bodyLength / body.sampleStepPx).toInt()
            .coerceIn(body.minSteps, body.maxSamples - 1)
        lastSteps = steps
        val maxWidth = max(body.minHalfWidthPx, state.particleSize * body.maxWidthFactor)
        val phase = (state.bornAt % 1000L) / 1000f * (2f * PI.toFloat())

        for (i in 0..steps) {
            val u = i / steps.toFloat()
            val dist = tailDist + bodyLength * u
            state.chain.pointAt(dist, point)
            state.chain.tangentAt(dist, tangent)
            val nx = -tangent[1]
            val ny = tangent[0]
            val wave = sin(u * 2f * PI.toFloat() * body.waveCycles + phase) *
                maxWidth * body.waveAmplitude * (4f * u * (1f - u))
            val width = maxWidth * profileAt(body.widthProfile, u)
            sx[i] = point[0] + nx * wave
            sy[i] = point[1] + ny * wave
            snx[i] = nx
            sny[i] = ny
            sw[i] = width
            su[i] = u
        }
        buildBodyPath(steps)

        for (layer in rule.layers) {
            when (layer) {
                is CenterlineStrokeLayer -> drawCenterlineStroke(canvas, steps, maxWidth, layer, accentColor, fade)
                is BodyFillLayer -> drawGradientPath(canvas, bodyPath, layer.gradient, steps, accentColor, fade, strokeOrFill = paint)
                is FramePathLayer -> drawFramePath(canvas, state, steps, maxWidth, layer, accentColor, fade, headDist)
                is RepeatPathLayer -> drawRepeatPath(canvas, state, steps, maxWidth, phase, layer, accentColor, fade)
                is HeadFrameLayer -> drawHeadFrame(canvas, state, layer, accentColor, fade, headDist)
            }
        }
    }

    private fun profileAt(profile: List<ProfilePoint>, u: Float): Float {
        if (profile.isEmpty()) return 1f
        if (u <= profile.first().u) return profile.first().w
        if (u >= profile.last().u) return profile.last().w
        for (i in 0 until profile.size - 1) {
            val a = profile[i]
            val b = profile[i + 1]
            if (u in a.u..b.u) {
                val span = b.u - a.u
                val t = if (span <= 0f) 0f else (u - a.u) / span
                val eased = t * t * (3f - 2f * t)
                return a.w + (b.w - a.w) * eased
            }
        }
        return profile.last().w
    }

    private fun buildBodyPath(steps: Int) {
        bodyPath.reset()
        bodyPath.moveTo(sx[0] + snx[0] * sw[0] * 0.5f, sy[0] + sny[0] * sw[0] * 0.5f)
        for (i in 1..steps) {
            bodyPath.lineTo(sx[i] + snx[i] * sw[i] * 0.5f, sy[i] + sny[i] * sw[i] * 0.5f)
        }
        for (i in steps downTo 0) {
            bodyPath.lineTo(sx[i] - snx[i] * sw[i] * 0.5f, sy[i] - sny[i] * sw[i] * 0.5f)
        }
        bodyPath.close()
    }

    private fun drawCenterlineStroke(
        canvas: Canvas,
        steps: Int,
        maxWidth: Float,
        layer: CenterlineStrokeLayer,
        accent: Int,
        fade: Float
    ) {
        centerPath.reset()
        centerPath.moveTo(sx[0], sy[0])
        for (i in 1..steps) centerPath.lineTo(sx[i], sy[i])
        stroke.style = Paint.Style.STROKE
        stroke.strokeCap = capOf(layer.cap)
        stroke.strokeWidth = max(layer.minWidthPx, layer.width * maxWidth)
        stroke.shader = linearShader(layer.gradient, accent, fade)
        canvas.drawPath(centerPath, stroke)
        stroke.shader = null
    }

    private fun drawBodyPath(canvas: Canvas, gradient: LinearGradientPaint, accent: Int, fade: Float) {
        paint.style = Paint.Style.FILL
        paint.shader = linearShader(gradient, accent, fade)
        canvas.drawPath(bodyPath, paint)
        paint.shader = null
    }

    private fun drawGradientPath(
        canvas: Canvas,
        path: Path,
        gradient: LinearGradientPaint,
        steps: Int,
        accent: Int,
        fade: Float,
        strokeOrFill: Paint
    ) {
        paint.style = Paint.Style.FILL
        paint.shader = linearShader(gradient, accent, fade)
        canvas.drawPath(path, paint)
        paint.shader = null
    }

    private fun drawFramePath(
        canvas: Canvas,
        state: ActiveTrailState,
        steps: Int,
        maxWidth: Float,
        layer: FramePathLayer,
        accent: Int,
        fade: Float,
        headDist: Float
    ) {
        if (maxWidth < layer.minMaxWidthPx) return
        val idx = when {
            layer.u != null -> (layer.u.coerceIn(0f, 1f) * steps).toInt().coerceIn(0, steps)
            layer.at == "head" -> steps
            else -> 0
        }
        val unit = if (layer.unit == "width") sw[idx] else maxWidth
        buildTransformedPath(layer.path, sx[idx], sy[idx], snx[idx], sny[idx], unit, 1f)
        drawTemplatePath(canvas, layer.fill, layer.stroke, layer.strokeWidth, layer.minStrokePx, layer.cap, unit, accent, fade)
    }

    private fun drawRepeatPath(
        canvas: Canvas,
        state: ActiveTrailState,
        steps: Int,
        maxWidth: Float,
        phase: Float,
        layer: RepeatPathLayer,
        accent: Int,
        fade: Float
    ) {
        if (maxWidth < layer.minMaxWidthPx) return
        val indices = if (layer.us != null) {
            layer.us.map { (it.coerceIn(0f, 1f) * steps).toInt().coerceIn(0, steps) }
        } else {
            if (layer.count <= 1) listOf((layer.from.coerceIn(0f, 1f) * steps).toInt().coerceIn(0, steps))
            else (0 until layer.count).map { k ->
                val u = layer.from + (layer.to - layer.from) * k / (layer.count - 1f)
                (u.coerceIn(0f, 1f) * steps).toInt().coerceIn(0, steps)
            }
        }
        val saved = if (layer.clipToBody) canvas.save() else -1
        if (layer.clipToBody) canvas.clipPath(bodyPath)
        try {
            indices.forEachIndexed { itemIndex, idx ->
                val unit = if (layer.unit == "maxWidth") maxWidth else sw[idx]
                val osc = layer.scaleOsc?.let { o ->
                    o.base + o.amp * sin(idx * o.indexFreq + phase * o.timeFreq)
                } ?: 1f
                val scale = layer.scale * osc
                buildTransformedPath(layer.path, sx[idx], sy[idx], snx[idx], sny[idx], unit, scale)
                drawTemplatePath(canvas, layer.fill, layer.stroke, layer.strokeWidth, layer.minStrokePx, layer.cap, unit, accent, fade)
            }
        } finally {
            if (saved >= 0) canvas.restoreToCount(saved)
        }
    }

    private fun drawTemplatePath(
        canvas: Canvas,
        fill: PaintSpec?,
        strokeSpec: PaintSpec?,
        strokeWidth: Float,
        minStrokePx: Float,
        cap: String,
        unit: Float,
        accent: Int,
        fade: Float
    ) {
        if (fill != null) {
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = paintColor(fill, accent, fade)
            canvas.drawPath(shapePath, paint)
        }
        if (strokeSpec != null) {
            stroke.style = Paint.Style.STROKE
            stroke.strokeCap = capOf(cap)
            stroke.shader = null
            stroke.strokeWidth = max(minStrokePx, strokeWidth * unit)
            stroke.color = paintColor(strokeSpec, accent, fade)
            canvas.drawPath(shapePath, stroke)
        }
    }

    private fun drawHeadFrame(
        canvas: Canvas,
        state: ActiveTrailState,
        layer: HeadFrameLayer,
        accent: Int,
        fade: Float,
        headDist: Float
    ) {
        state.chain.pointAt(headDist, point)
        state.chain.tangentAt(headDist, tangent)
        val s = max(layer.minPx, state.particleSize * layer.sizeFactor)
        val saved = canvas.save()
        try {
            canvas.translate(point[0], point[1])
            canvas.rotate(atan2(tangent[1], tangent[0]) * 180f / PI.toFloat())
            canvas.scale(s, s)
            drawShapes(canvas, layer.layers, accent, fade, 0)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun drawShapes(canvas: Canvas, shapes: List<ShapeLayerSpec>, accent: Int, fade: Float, depth: Int) {
        if (depth > 8) return
        for (shape in shapes) {
            when (shape) {
                is PathShape -> {
                    buildLocalPath(shape.path)
                    if (shape.fill != null) {
                        paint.style = Paint.Style.FILL
                        paint.shader = null
                        paint.color = paintColor(shape.fill, accent, fade)
                        canvas.drawPath(shapePath, paint)
                    }
                    if (shape.stroke != null) {
                        stroke.style = Paint.Style.STROKE
                        stroke.strokeCap = capOf(shape.cap)
                        stroke.shader = null
                        stroke.strokeWidth = shape.strokeWidth
                        stroke.color = paintColor(shape.stroke, accent, fade)
                        canvas.drawPath(shapePath, stroke)
                    }
                }
                is CircleShape -> {
                    paint.style = Paint.Style.FILL
                    paint.shader = null
                    val fill = shape.fill
                    if (fill is RadialGradientPaint && fill.stops.size >= 2) {
                        val colors = IntArray(fill.stops.size) { i ->
                            resolveColor(fill.stops[i].color, accent, fade)
                        }
                        val offsets = FloatArray(fill.stops.size) { i -> fill.stops[i].offset }
                        paint.shader = RadialGradient(shape.cx, shape.cy, shape.r, colors, offsets, Shader.TileMode.CLAMP)
                    } else {
                        paint.color = paintColor(fill, accent, fade)
                    }
                    canvas.drawCircle(shape.cx, shape.cy, shape.r, paint)
                    paint.shader = null
                }
                is GroupShape -> {
                    val saved = canvas.save()
                    try {
                        if (shape.translateX != 0f || shape.translateY != 0f) {
                            canvas.translate(shape.translateX, shape.translateY)
                        }
                        if (shape.rotate != 0f) canvas.rotate(shape.rotate)
                        if (shape.scale != 1f) canvas.scale(shape.scale, shape.scale)
                        drawShapes(canvas, shape.children, accent, fade, depth + 1)
                    } finally {
                        canvas.restoreToCount(saved)
                    }
                }
            }
        }
    }

    private fun paintColor(spec: PaintSpec, accent: Int, fade: Float): Int {
        return when (spec) {
            is SolidPaint -> resolveColor(spec.color, accent, fade)
            is LinearGradientPaint -> resolveColor(
                spec.stops.firstOrNull()?.color ?: ColorSpec(), accent, fade
            )
            is RadialGradientPaint -> resolveColor(
                spec.stops.firstOrNull()?.color ?: ColorSpec(), accent, fade
            )
        }
    }

    private fun resolveColor(spec: ColorSpec, accent: Int, fade: Float): Int {
        val base = when {
            spec.base == "accent" -> accent
            spec.base == "white" -> Color.WHITE
            spec.base == "black" -> Color.BLACK
            spec.base.startsWith("#") -> try {
                Color.parseColor(spec.base)
            } catch (_: IllegalArgumentException) {
                accent
            }
            else -> accent
        }
        Color.colorToHSV(base, hsv)
        if (spec.hue != 0f) hsv[0] = (hsv[0] + spec.hue + 360f) % 360f
        if (spec.sat != 1f) hsv[1] = (hsv[1] * spec.sat).coerceIn(0f, 1f)
        if (spec.value != 1f) hsv[2] = (hsv[2] * spec.value).coerceIn(0f, 1f)
        val a = (spec.alpha * fade * Color.alpha(base) / 255f * 255f).toInt().coerceIn(0, 255)
        return Color.HSVToColor(a, hsv)
    }

    private fun linearShader(gradient: LinearGradientPaint, accent: Int, fade: Float): Shader? {
        val stops = gradient.stops
        if (stops.isEmpty()) return null
        if (stops.size == 1) return null
        val colors = IntArray(stops.size) { resolveColor(stops[it].color, accent, fade) }
        val offsets = FloatArray(stops.size) { stops[it].offset.coerceIn(0f, 1f) }
        val end = lastSteps.coerceAtLeast(0)
        return LinearGradient(sx[0], sy[0], sx[end], sy[end], colors, offsets, Shader.TileMode.CLAMP)
    }

    private fun buildLocalPath(d: String) {
        shapePath.reset()
        replay(compiled(d)) { x, y -> px = x; py = y }
    }

    // 路径重放使用的临时坐标
    private var px = 0f
    private var py = 0f

    private fun replay(ops: List<PathOp>, apply: (Float, Float) -> Unit) {
        for (op in ops) {
            when (op) {
                is PathOp.Move -> { apply(op.x, op.y); shapePath.moveTo(px, py) }
                is PathOp.Line -> { apply(op.x, op.y); shapePath.lineTo(px, py) }
                is PathOp.Quad -> {
                    apply(op.cx, op.cy); val cx = px; val cy = py
                    apply(op.x, op.y)
                    shapePath.quadTo(cx, cy, px, py)
                }
                is PathOp.Cubic -> {
                    apply(op.c1x, op.c1y); val c1x = px; val c1y = py
                    apply(op.c2x, op.c2y); val c2x = px; val c2y = py
                    apply(op.x, op.y)
                    shapePath.cubicTo(c1x, c1y, c2x, c2y, px, py)
                }
                PathOp.Close -> shapePath.close()
            }
        }
    }

    private fun compiled(d: String): List<PathOp> =
        compiledPaths.getOrPut(d) { PathCompiler.compile(d) }

    private fun buildTransformedPath(
        d: String,
        ox: Float, oy: Float, nx: Float, ny: Float,
        unit: Float, scale: Float
    ) {
        shapePath.reset()
        // 局部坐标 (a=法线方向, b=背向切线方向) → 世界坐标
        val bx = -ny
        val by = nx
        val k = unit * scale
        replay(compiled(d)) { a, b ->
            px = ox + (nx * a + bx * b) * k
            py = oy + (ny * a + by * b) * k
        }
    }

    private fun capOf(cap: String): Paint.Cap = when (cap.lowercase()) {
        "butt" -> Paint.Cap.BUTT
        "square" -> Paint.Cap.SQUARE
        else -> Paint.Cap.ROUND
    }
}
