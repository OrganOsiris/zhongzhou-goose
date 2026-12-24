/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.view.View
import android.view.animation.LinearInterpolator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.effect.EffectGroup
import org.fcitx.fcitx5.android.input.effect.EffectJsEngine
import org.fcitx.fcitx5.android.input.effect.EffectStore
import kotlin.math.abs

/**
 * 按键柔性形变（key.press）。
 *
 * 参数与曲线全部来自外部 JS 特效包：宿主只提供按键触点/尺寸，按 JS 返回的时长驱动动画，
 * 每帧请求 JS 采样并把返回的 scale / skew / rotate 应用到真实按键视图上。
 */
class KeyJellyEffect(
    private val view: View
) : ValueAnimator.AnimatorUpdateListener, Animator.AnimatorListener {

    private var pkgId: String? = null
    private var payload: String = "{}"
    private var animator: ValueAnimator? = null

    private var scaleX = 1f
    private var scaleY = 1f
    private var skewX = 0f
    private var skewY = 0f
    private var rotateDeg = 0f

    val isDeformed: Boolean
        get() = abs(scaleX - 1f) >= 0.001f || abs(scaleY - 1f) >= 0.001f ||
            abs(skewX) >= 0.0005f || abs(skewY) >= 0.0005f || abs(rotateDeg) >= 0.05f

    /** 按键按下：根据触点相对键心的方向由 JS 决定倾斜与形变。 */
    fun start(x: Float, y: Float) {
        animator?.cancel()
        resetValues()
        val ctx = view.context
        val pkg = EffectStore.packageForEvent(
            ctx,
            EffectGroup.KEY,
            "key.press",
            ThemeManager.prefs.keyEffectRandomEnabled.getValue()
        )
        if (pkg == null) {
            cancel()
            return
        }
        val data = EffectJsEngine.payload(
            "x" to x,
            "y" to y,
            "w" to view.width,
            "h" to view.height
        )
        val plan = EffectJsEngine.plan(ctx, pkg.id, "key.press", data) ?: run {
            cancel()
            return
        }
        val durationMs = (plan.float("durationMs") ?: 320f).toLong().coerceIn(1L, 5000L)
        pkgId = pkg.id
        payload = data
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener(this@KeyJellyEffect)
            addListener(this@KeyJellyEffect)
            start()
        }.also { animator = it }
    }

    private fun JsonObject.float(key: String): Float? =
        (this[key] ?: return null)?.jsonPrimitive?.floatOrNull

    private fun resetValues() {
        scaleX = 1f
        scaleY = 1f
        skewX = 0f
        skewY = 0f
        rotateDeg = 0f
    }

    override fun onAnimationUpdate(animation: ValueAnimator) {
        val id = pkgId ?: return
        val result = EffectJsEngine.sample(
            view.context, id, "key.press", animation.animatedFraction.toDouble(), payload
        )
        if (result == null) {
            resetValues()
        } else {
            scaleX = result.float("scaleX") ?: 1f
            scaleY = result.float("scaleY") ?: 1f
            skewX = result.float("skewX") ?: 0f
            skewY = result.float("skewY") ?: 0f
            rotateDeg = result.float("rotateDeg") ?: 0f
        }
        view.invalidate()
    }

    fun transform(canvas: Canvas, drawChildren: (Canvas) -> Unit) {
        if (!isDeformed || view.width <= 0 || view.height <= 0) {
            drawChildren(canvas)
            return
        }
        transformAt(canvas, view.width * 0.5f, view.height * 0.5f, drawChildren)
    }

    fun transformAt(canvas: Canvas, pivotX: Float, pivotY: Float, draw: (Canvas) -> Unit) {
        if (!isDeformed) {
            draw(canvas)
            return
        }
        val saved = canvas.save()
        try {
            canvas.translate(pivotX, pivotY)
            if (rotateDeg != 0f) canvas.rotate(rotateDeg)
            if (skewX != 0f || skewY != 0f) canvas.skew(skewX, skewY)
            canvas.scale(scaleX, scaleY)
            if (rotateDeg != 0f) canvas.rotate(-rotateDeg)
            canvas.translate(-pivotX, -pivotY)
            draw(canvas)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
        pkgId = null
        resetValues()
    }

    override fun onAnimationStart(animation: Animator) = Unit
    override fun onAnimationEnd(animation: Animator) {
        animator = null
        resetValues()
        view.invalidate()
    }

    override fun onAnimationCancel(animation: Animator) {
        resetValues()
    }

    override fun onAnimationRepeat(animation: Animator) = Unit
}
