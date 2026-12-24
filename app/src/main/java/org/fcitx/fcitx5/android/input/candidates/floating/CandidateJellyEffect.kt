/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.floating

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.effect.EffectGroup
import org.fcitx.fcitx5.android.input.effect.EffectJsEngine
import org.fcitx.fcitx5.android.input.effect.EffectStore
import kotlin.math.abs
import kotlin.math.min

/**
 * 候选窗口柔性形变（candidate.show / candidate.move）。
 *
 * 曲线、通道、方向策略、强度与时长全部来自外部 JS 包；宿主只负责把 JS 每帧返回的
 * scale / skew 应用到真实候选窗视图，并保证绘制与触摸命中区域一致。
 */
class CandidateJellyEffect(
    private val view: View
) : ValueAnimator.AnimatorUpdateListener, Animator.AnimatorListener {

    private var showDeform = 0f
    private var animator: ValueAnimator? = null
    private var showPkgId: String? = null
    private var showPayload = "{}"
    private var showScaleX = 1f
    private var showScaleY = 1f

    private var moveDeform = 0f
    private var moveAnimator: ValueAnimator? = null
    private var movePkgId: String? = null
    private var movePayload = "{}"
    private var moveScaleX = 1f
    private var moveScaleY = 1f
    private var moveSkewX = 0f
    private var moveSkewY = 0f

    val isDeformed: Boolean
        get() = showDeform >= 0.001f || moveDeform >= 0.001f ||
            abs(showScaleX - 1f) >= 0.001f || abs(showScaleY - 1f) >= 0.001f ||
            abs(moveScaleX - 1f) >= 0.001f || abs(moveScaleY - 1f) >= 0.001f ||
            abs(moveSkewX) >= 0.0005f || abs(moveSkewY) >= 0.0005f

    private val viewport = Rect()
    private val projection = RectF()
    private val drawMatrix = Matrix()
    private val gestureMatrix = Matrix()
    private val gestureViewport = Rect()
    private var mapGesture = false

    private fun floatOf(obj: JsonObject, key: String): Float? =
        (obj[key] ?: return null)?.jsonPrimitive?.floatOrNull

    /** 展开时触发一次回弹；没有启用的 candidate.show 包时不处理。 */
    fun start() {
        val ctx = view.context
        val pkg = EffectStore.packageForEvent(
            ctx, EffectGroup.CANDIDATE, "candidate.show",
            ThemeManager.prefs.candidateEffectRandomEnabled.getValue()
        )
        if (pkg == null) {
            cancel()
            return
        }
        val data = EffectJsEngine.payload(
            "width" to view.width,
            "height" to view.height
        )
        val plan = EffectJsEngine.plan(ctx, pkg.id, "candidate.show", data) ?: run {
            cancel()
            return
        }
        val durationMs = (floatOf(plan, "durationMs") ?: 420f).toLong().coerceIn(1L, 5000L)
        moveAnimator?.cancel()
        moveDeform = 0f
        resetMoveValues()
        animator?.cancel()
        showDeform = 0f
        showPkgId = pkg.id
        showPayload = data
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener(this@CandidateJellyEffect)
            addListener(this@CandidateJellyEffect)
            start()
        }.also { animator = it }
    }

    /** 窗口位移时按移动方向触发一次果冻；是否忽略抖动与时长由 JS 规则决定。 */
    fun startMove(dx: Float, dy: Float) {
        if (view.width <= 0 || view.height <= 0) return
        val ctx = view.context
        val pkg = EffectStore.packageForEvent(
            ctx, EffectGroup.CANDIDATE, "candidate.move",
            ThemeManager.prefs.candidateEffectRandomEnabled.getValue()
        ) ?: return
        val data = EffectJsEngine.payload(
            "dx" to dx,
            "dy" to dy,
            "density" to view.resources.displayMetrics.density,
            "width" to view.width,
            "height" to view.height
        )
        val plan = EffectJsEngine.plan(ctx, pkg.id, "candidate.move", data) ?: return
        if (plan["start"]?.jsonPrimitive?.booleanOrNull == false) return
        val durationMs = (floatOf(plan, "durationMs") ?: 340f).toLong().coerceIn(1L, 5000L)
        animator?.cancel()
        showDeform = 0f
        resetShowValues()
        moveAnimator?.cancel()
        moveDeform = 0f
        resetMoveValues()
        movePkgId = pkg.id
        movePayload = data
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val id = movePkgId ?: return@addUpdateListener
                val result = EffectJsEngine.sample(
                    ctx, id, "candidate.move", anim.animatedFraction.toDouble(), movePayload
                )
                if (result == null) {
                    resetMoveValues()
                } else {
                    moveScaleX = floatOf(result, "scaleX") ?: 1f
                    moveScaleY = floatOf(result, "scaleY") ?: 1f
                    moveSkewX = floatOf(result, "skewX") ?: 0f
                    moveSkewY = floatOf(result, "skewY") ?: 0f
                }
                moveDeform = if (anim.animatedFraction <= 0f || anim.animatedFraction >= 1f) 0f else 1f
                view.invalidate()
            }
            addListener(object : Animator.AnimatorListener {
                override fun onAnimationStart(animation: Animator) = Unit
                override fun onAnimationEnd(animation: Animator) {
                    moveDeform = 0f
                    resetMoveValues()
                    view.invalidate()
                }

                override fun onAnimationCancel(animation: Animator) {
                    moveDeform = 0f
                    resetMoveValues()
                }

                override fun onAnimationRepeat(animation: Animator) = Unit
            })
            start()
        }.also { moveAnimator = it }
    }

    override fun onAnimationUpdate(animation: ValueAnimator) {
        val id = showPkgId ?: return
        val result = EffectJsEngine.sample(
            view.context, id, "candidate.show", animation.animatedFraction.toDouble(), showPayload
        )
        if (result == null) {
            resetShowValues()
        } else {
            showScaleX = floatOf(result, "scaleX") ?: 1f
            showScaleY = floatOf(result, "scaleY") ?: 1f
        }
        showDeform = if (animation.animatedFraction <= 0f || animation.animatedFraction >= 1f) 0f else 1f
        view.invalidate()
    }

    private fun resetShowValues() {
        showScaleX = 1f
        showScaleY = 1f
    }

    private fun resetMoveValues() {
        moveScaleX = 1f
        moveScaleY = 1f
        moveSkewX = 0f
        moveSkewY = 0f
    }

    private fun prepareTransform(): Boolean {
        if (!isDeformed) return false
        if (!view.getClipBounds(viewport)) viewport.set(0, 0, view.width, view.height)
        if (viewport.isEmpty) return false

        if (moveDeform >= 0.001f) {
            drawMatrix.setScale(moveScaleX, moveScaleY)
            drawMatrix.preSkew(moveSkewX, moveSkewY)
        } else if (showDeform >= 0.001f) {
            drawMatrix.setScale(showScaleX, showScaleY)
        } else {
            return false
        }
        val halfWidth = viewport.width() * 0.5f
        val halfHeight = viewport.height() * 0.5f
        projection.set(-halfWidth, -halfHeight, halfWidth, halfHeight)
        drawMatrix.mapRect(projection)
        // The popup's input region is fixed during a frame. Fit the painted surface inside it.
        val fitX = viewport.width() / projection.width().coerceAtLeast(0.0001f)
        val fitY = viewport.height() / projection.height().coerceAtLeast(0.0001f)
        drawMatrix.postScale(minOf(1f, fitX), minOf(1f, fitY))
        val cx = viewport.exactCenterX()
        val cy = viewport.exactCenterY()
        drawMatrix.preTranslate(-cx, -cy)
        drawMatrix.postTranslate(cx, cy)
        return true
    }

    fun transform(canvas: Canvas, drawAll: (Canvas) -> Unit) {
        if (!prepareTransform()) {
            drawAll(canvas)
            return
        }
        val saved = canvas.save()
        try {
            canvas.clipRect(viewport)
            canvas.concat(drawMatrix)
            canvas.clipRect(viewport)
            drawAll(canvas)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    fun dispatchTouchEvent(event: MotionEvent, dispatch: (MotionEvent) -> Boolean): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            // Retain the transform at DOWN for the complete gesture, including history and pointers.
            mapGesture = prepareTransform() && drawMatrix.invert(gestureMatrix)
            if (mapGesture) gestureViewport.set(viewport)
        }
        if (!mapGesture) return dispatch(event)
        val mapped = MotionEvent.obtain(event)
        try {
            mapped.transform(gestureMatrix)
            if (action == MotionEvent.ACTION_DOWN &&
                (mapped.x < gestureViewport.left || mapped.x >= gestureViewport.right ||
                    mapped.y < gestureViewport.top || mapped.y >= gestureViewport.bottom)) {
                mapGesture = false
                return false
            }
            return dispatch(mapped)
        } finally {
            mapped.recycle()
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) mapGesture = false
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
        showPkgId = null
        showDeform = 0f
        resetShowValues()
        moveAnimator?.cancel()
        moveAnimator = null
        movePkgId = null
        moveDeform = 0f
        resetMoveValues()
        mapGesture = false
    }

    override fun onAnimationStart(animation: Animator) = Unit
    override fun onAnimationEnd(animation: Animator) {
        animator = null
        showPkgId = null
        showDeform = 0f
        resetShowValues()
        view.invalidate()
    }

    override fun onAnimationCancel(animation: Animator) {
        showDeform = 0f
        resetShowValues()
    }

    override fun onAnimationRepeat(animation: Animator) = Unit
}
