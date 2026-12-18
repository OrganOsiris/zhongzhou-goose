/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.random.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

data class ParticleInstance(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val angle: Float,
    val spin: Float
)

class ActiveParticleState(
    val rule: ParticleRuleSpec,
    val bornAt: Long,
    val durationMs: Long,
    val particles: List<ParticleInstance>,
    val tint: Int,
    /** `render.kind = "glyph"` 时要散开的按键标签；其它类型为 null。 */
    val label: String? = null
)

/** 按键粒子特效渲染器：参数全部来自 JSON 的 particle 规则。 */
class ParticleEffectRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    fun spawn(
        rule: ParticleRuleSpec,
        cx: Float,
        cy: Float,
        keyWidth: Float,
        keyHeight: Float,
        color: Int,
        now: Long,
        speedFactor: Float,
        density: Float,
        /** 所按按键的键面标签，供 `render.kind = "glyph"` 使用。 */
        label: String? = null
    ): ActiveParticleState {
        val r = Random(now.toInt() xor cx.toInt() xor cy.toInt())
        // 字粒特效按键高缩放：键面文字的观感本来就跟着键高走。
        // 若沿用长边口径，空格等超宽键会把字形放大到离谱；其它类型保持原口径，
        // 避免改变既有特效的观感。
        val scale = if (rule.renderKind == "glyph") {
            keyHeight
        } else {
            max(keyWidth, keyHeight)
        }
        val count = (rule.count * density).roundToInt().coerceAtLeast(1)
        val durationMs = (rule.durationMs / speedFactor.coerceAtLeast(0.1f)).toLong().coerceAtLeast(1L)
        val particles = ArrayList<ParticleInstance>(count)
        for (i in 0 until count) {
            val x = cx + (r.nextFloat() - 0.5f) * keyWidth * rule.spawnWidthFactor
            val y = cy + (r.nextFloat() - 0.5f) * keyHeight * rule.spawnHeightFactor
            var vx = 0f
            var vy = 0f
            var radialAngle = 0f
            if (rule.motionType == "radial") {
                val deg = if (rule.evenAngles) {
                    val fraction = if (rule.angleRangeDeg >= 359.9f) {
                        if (count > 0) i / count.toFloat() else 0f
                    } else {
                        if (count > 1) i / (count - 1).toFloat() else 0f
                    }
                    rule.angleOffsetDeg + fraction * rule.angleRangeDeg +
                        (r.nextFloat() - 0.5f) * rule.angleJitterDeg
                } else {
                    rule.angleOffsetDeg + r.nextFloat() * rule.angleRangeDeg
                }
                radialAngle = deg * PI.toFloat() / 180f
                val sp = scale * (rule.speedMin + r.nextFloat() * (rule.speedMax - rule.speedMin))
                vx = cos(radialAngle) * sp
                vy = sin(radialAngle) * sp * rule.yFactor
            } else {
                vx = scale * (rule.vxMin + r.nextFloat() * (rule.vxMax - rule.vxMin))
                vy = scale * (rule.vyMin + r.nextFloat() * (rule.vyMax - rule.vyMin))
            }
            val size = scale * (rule.sizeMin + r.nextFloat() * (rule.sizeMax - rule.sizeMin))
            val initialAngle = when (rule.initialAngle) {
                "radial" -> radialAngle
                "random" -> r.nextFloat() * PI.toFloat()
                else -> 0f
            }
            val spin = rule.spinMin + r.nextFloat() * (rule.spinMax - rule.spinMin)
            particles.add(ParticleInstance(x, y, vx, vy, size, initialAngle, spin))
        }
        return ActiveParticleState(rule, now, durationMs, particles, color, label)
    }

    fun draw(canvas: Canvas, state: ActiveParticleState, now: Long, viewHeight: Float) {
        if (state.particles.isEmpty()) return
        val t = ((now - state.bornAt).toFloat() / state.durationMs).coerceIn(0f, 1f)
        val alphaBase = ((1f - t) * 255f).toInt().coerceIn(0, 255)
        if (alphaBase <= 0) return
        val rule = state.rule
        val color = state.tint
        when (rule.renderKind) {
            "petal", "dot" -> {
                val ease = 1f - (1f - t) * (1f - t)
                val a = (alphaBase * (1f - t * rule.alphaExtraDecay)).toInt().coerceIn(0, 255)
                paint.style = Paint.Style.FILL
                paint.color = withAlpha(color, a)
                val szFactor = (1f - t * rule.shrink).coerceAtLeast(0f)
                for (p in state.particles) {
                    val x = p.x + p.vx * ease
                    val y = p.y + p.vy * ease
                    val sz = p.size * szFactor
                    if (rule.renderKind == "petal") {
                        val saved = canvas.save()
                        try {
                            canvas.translate(x, y)
                            canvas.rotate((p.angle + p.spin * t * 100f) * 180f / PI.toFloat())
                            canvas.drawOval(-sz, -sz * rule.aspect, sz, sz * rule.aspect, paint)
                        } finally {
                            canvas.restoreToCount(saved)
                        }
                    } else {
                        canvas.drawCircle(x, y, sz * 0.5f, paint)
                    }
                }
            }
            "ring" -> {
                val p = state.particles.first()
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = max(rule.minStrokePx, p.size * rule.ringStrokeFactor)
                stroke.color = withAlpha(color, alphaBase)
                val radius = p.size * t
                canvas.drawCircle(p.x, p.y, radius, stroke)
                stroke.color = withAlpha(color, alphaBase / 2)
                canvas.drawCircle(p.x, p.y, radius * rule.ringInnerScale, stroke)
            }
            "twinkle" -> {
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = max(rule.minTwinkleStrokePx, viewHeight * rule.twinkleStrokeHeightFactor)
                val pulse = abs(sin((t * PI.toFloat() * rule.pulseCycles).toDouble()).toFloat())
                val a = (alphaBase * pulse).toInt().coerceIn(0, 255)
                stroke.color = withAlpha(color, a)
                for (p in state.particles) {
                    val len = p.size * (rule.pulseBase + rule.pulseAmp * pulse)
                    canvas.drawLine(p.x - len, p.y, p.x + len, p.y, stroke)
                    canvas.drawLine(p.x, p.y - len, p.x, p.y + len, stroke)
                }
            }
            "heart" -> {
                val ease = 1f - (1f - t) * (1f - t)
                paint.style = Paint.Style.FILL
                paint.color = withAlpha(color, alphaBase)
                for (p in state.particles) {
                    val x = p.x + p.vx * ease
                    val y = p.y + p.vy * ease
                    val s = p.size * 0.5f
                    canvas.drawCircle(x - s * 0.45f, y - s * 0.25f, s * 0.5f, paint)
                    canvas.drawCircle(x + s * 0.45f, y - s * 0.25f, s * 0.5f, paint)
                    path.reset()
                    path.moveTo(x - s, y - s * 0.05f)
                    path.lineTo(x + s, y - s * 0.05f)
                    path.lineTo(x, y + s)
                    path.close()
                    canvas.drawPath(path, paint)
                }
            }
            "glyph" -> {
                // 把所按按键的标签当作粒子向四周散开：每个粒子就是一份键面文字。
                val label = state.label
                if (label.isNullOrEmpty()) {
                    // 图标键等没有文字的键退回圆点，避免按键毫无反馈。
                    val ease = 1f - (1f - t) * (1f - t)
                    val a = (alphaBase * (1f - t * rule.alphaExtraDecay)).toInt().coerceIn(0, 255)
                    paint.style = Paint.Style.FILL
                    paint.color = withAlpha(color, a)
                    val szFactor = (1f - t * rule.shrink).coerceAtLeast(0f)
                    for (p in state.particles) {
                        val x = p.x + p.vx * ease
                        val y = p.y + p.vy * ease
                        canvas.drawCircle(x, y, p.size * szFactor * 0.5f, paint)
                    }
                    return
                }
                val ease = 1f - (1f - t) * (1f - t)
                val a = (alphaBase * (1f - t * rule.alphaExtraDecay)).toInt().coerceIn(0, 255)
                textPaint.color = withAlpha(color, a)
                val szFactor = (1f - t * rule.shrink).coerceAtLeast(0f)
                for (p in state.particles) {
                    val x = p.x + p.vx * ease
                    val y = p.y + p.vy * ease
                    val size = p.size * szFactor
                    if (size <= 0.5f) continue
                    textPaint.textSize = size
                    // 用字形自身的度量把文字垂直居中到粒子中心。
                    val fm = textPaint.fontMetrics
                    val baseline = -(fm.ascent + fm.descent) * 0.5f
                    val saved = canvas.save()
                    try {
                        canvas.translate(x, y)
                        canvas.rotate((p.angle + p.spin * t * 100f) * 180f / PI.toFloat())
                        canvas.drawText(label, 0f, baseline, textPaint)
                    } finally {
                        canvas.restoreToCount(saved)
                    }
                }
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
