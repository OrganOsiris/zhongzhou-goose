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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

class ActiveArcState(
    val rule: ArcRuleSpec,
    var keyUnit: Float,
    var tint: Int,
    var lastFrameAt: Long,
    var expireAt: Long = Long.MAX_VALUE
) {
    val bolts = ArrayList<ArcBolt>()
}

class ArcBolt(
    private val rule: ArcRuleSpec,
    ax: Float,
    ay: Float,
    bx: Float,
    by: Float,
    rnd: Random,
    isBranch: Boolean,
    depthLevel: Int
) {
    private val rnd = rnd
    private val depthLevel = depthLevel
    private val points = ArrayList<Float>()
    val branches = ArrayList<ArcBolt>()
    val path = Path()
    val startX = ax
    val startY = ay
    val endX: Float
    val endY: Float
    var life = 1f
        private set

    private val decay = if (isBranch) {
        rule.branchDecayMin + rnd.nextFloat() * (rule.branchDecayMax - rule.branchDecayMin)
    } else {
        rule.mainDecayMin + rnd.nextFloat() * (rule.mainDecayMax - rule.mainDecayMin)
    }

    private val branchProb = when (depthLevel) {
        0 -> rule.branchProb0
        1 -> rule.branchProb1
        else -> 0f
    }

    init {
        generate(
            ax, ay, bx, by,
            if (isBranch) rule.branchDepth else rule.mainDepth,
            if (isBranch) rule.branchJitter else rule.mainJitter
        )
        endX = if (points.size >= 2) points[points.size - 2] else bx
        endY = if (points.size >= 2) points[points.size - 1] else by
        path.moveTo(ax, ay)
        var i = 0
        while (i < points.size) {
            path.lineTo(points[i], points[i + 1])
            i += 2
        }
    }

    private fun generate(ax: Float, ay: Float, bx: Float, by: Float, depth: Int, jitterRatio: Float) {
        if (depth == 0) {
            points.add(bx)
            points.add(by)
            return
        }
        val dist = hypot(bx - ax, by - ay)
        val mx = (ax + bx) * 0.5f + (rnd.nextFloat() - 0.5f) * dist * jitterRatio
        val my = (ay + by) * 0.5f + (rnd.nextFloat() - 0.5f) * dist * jitterRatio
        generate(ax, ay, mx, my, depth - 1, jitterRatio)
        generate(mx, my, bx, by, depth - 1, jitterRatio)
        if (depth > rule.branchMinDepth && rnd.nextFloat() < branchProb) {
            val angle = atan2((by - my).toDouble(), (bx - mx).toDouble()) +
                (rnd.nextFloat() - 0.5f) * rule.branchAngleJitter * PI
            val branchLen = dist * (rule.branchLenMin + rnd.nextFloat() * (rule.branchLenMax - rule.branchLenMin))
            branches.add(
                ArcBolt(
                    rule, mx, my,
                    (mx + cos(angle) * branchLen).toFloat(),
                    (my + sin(angle) * branchLen).toFloat(),
                    rnd, true, depthLevel + 1
                )
            )
        }
    }

    fun advance(dtMs: Float): Boolean {
        life -= decay * dtMs / 16.67f
        val it = branches.iterator()
        while (it.hasNext()) {
            if (!it.next().advance(dtMs)) it.remove()
        }
        return life > 0f
    }

    fun revive() {
        life = 1f
        for (b in branches) b.revive()
    }
}

class ArcEffectRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun addBolt(state: ActiveArcState, ax: Float, ay: Float, bx: Float, by: Float, rnd: Random) {
        val rule = state.rule
        state.bolts.add(ArcBolt(rule, ax, ay, bx, by, rnd, isBranch = false, depthLevel = 0))
        if (state.bolts.size > rule.maxBolts) state.bolts.removeAt(0)
    }

    fun advance(state: ActiveArcState, now: Long): Long {
        val dt = (now - state.lastFrameAt).coerceAtMost(100L).toFloat()
        state.lastFrameAt = now
        val it = state.bolts.iterator()
        while (it.hasNext()) {
            if (!it.next().advance(dt)) it.remove()
        }
        if (state.bolts.isEmpty()) state.expireAt = now
        return 0L
    }

    fun draw(canvas: Canvas, state: ActiveArcState, now: Long) {
        val rule = state.rule
        if (state.bolts.isEmpty()) return
        val color = state.tint
        val baseWidth = max(rule.minBoltWidthPx, state.keyUnit * rule.boltWidthRatio)
        val flicker = rule.flickerBase + rule.flickerAmp * sin(now * rule.flickerFreq)
        for (bolt in state.bolts) {
            drawBolt(canvas, bolt, rule, color, baseWidth, flicker, 1f)
        }
    }

    private fun drawBolt(
        canvas: Canvas,
        bolt: ArcBolt,
        rule: ArcRuleSpec,
        color: Int,
        baseWidth: Float,
        flicker: Float,
        widthScale: Float
    ) {
        val a = (bolt.life * flicker * 255f).toInt().coerceIn(0, 255)
        if (a > 0) {
            stroke.style = Paint.Style.STROKE
            stroke.strokeCap = Paint.Cap.ROUND
            for (layer in rule.layers) {
                stroke.color = Color.argb(
                    (a * layer.alpha).toInt().coerceIn(0, 255),
                    Color.red(color), Color.green(color), Color.blue(color)
                )
                stroke.strokeWidth = baseWidth * layer.widthScale * widthScale
                canvas.drawPath(bolt.path, stroke)
            }
            if (widthScale == 1f) {
                paint.color = Color.argb(
                    (bolt.life * flicker * rule.dotAlpha * 255f).toInt().coerceIn(0, 255),
                    Color.red(color), Color.green(color), Color.blue(color)
                )
                val r = baseWidth * rule.dotRadiusFactor
                canvas.drawCircle(bolt.startX, bolt.startY, r, paint)
                canvas.drawCircle(bolt.endX, bolt.endY, r, paint)
            }
        }
        for (branch in bolt.branches) {
            drawBolt(canvas, branch, rule, color, baseWidth, flicker, widthScale * rule.branchWidthScale)
        }
    }
}
