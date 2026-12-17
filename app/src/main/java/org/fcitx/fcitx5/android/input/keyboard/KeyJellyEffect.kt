/*
 * 豆包输入法「柔性反馈」的 AOSP 等价实现。
 *
 * 原版（LSPosed 修改版 swipe.JellyHelper / JellyCurve）在 KeyboardView 绘制按键时
 * 对 Canvas 做 translate → rotate → scale 变换，按压后按阻尼正弦曲线回弹。
 * 这里把同样的变换放到 KeyView.dispatchDraw 上，不动 View 的实际布局与触摸坐标。
 *
 * 现在由导入的 JSON 特效包驱动（规则 on = key.press），不再内置参数。
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.animation.Animator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.view.View
import org.fcitx.fcitx5.android.input.effect.EffectStore
import org.fcitx.fcitx5.android.input.effect.TransformRuleSpec
import kotlin.math.absoluteValue
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** 通用的阻尼正弦曲线：exp(-damping·t) * sin(freq·t) * amplitude，末端归零。 */
private class DampedSineCurve(
    private val amplitude: Float,
    private val damping: Float,
    private val freq: Float
) : TimeInterpolator {
    override fun getInterpolation(input: Float): Float {
        if (input <= 0f || input >= 1f) return 0f
        return (exp(-damping.toDouble() * input) * sin(freq.toDouble() * input) * amplitude).toFloat()
    }
}

/** 按键果冻形变：读取已启用特效包里的 `key.press` 形变规则。 */
class KeyJellyEffect(
    private val view: View
) : ValueAnimator.AnimatorUpdateListener, Animator.AnimatorListener {

    private var deformation = 0f
    val isDeformed: Boolean get() = deformation.absoluteValue >= 0.001f
    private var tilt = 0f
    private var animator: ValueAnimator? = null
    private var rule: TransformRuleSpec? = null

    /** 按键按下：根据触点相对键心的方向决定倾斜方向。 */
    fun start(x: Float, y: Float) {
        animator?.cancel()
        val r = EffectStore.transformRule(view.context, "key.press")
        if (r == null) {
            cancel()
            return
        }
        rule = r
        val cx = view.width * 0.5f
        val cy = view.height * 0.5f
        if (r.tiltMaxDeg > 0f) {
            var angle = Math.toDegrees(atan2((x - cx).toDouble(), (y - cy).toDouble())).toFloat()
            if (angle > 90f) angle -= 180f
            if (angle < -90f) angle += 180f
            tilt = angle.coerceIn(-r.tiltMaxDeg, r.tiltMaxDeg)
        } else {
            tilt = 0f
        }
        deformation = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = r.durationMs.coerceIn(100L, 1500L)
            interpolator = DampedSineCurve(r.curve.amplitude, r.curve.damping, r.curve.freq)
            addUpdateListener(this@KeyJellyEffect)
            addListener(this@KeyJellyEffect)
            start()
        }.also { animator = it }
    }

    override fun onAnimationUpdate(animation: ValueAnimator) {
        deformation = animation.animatedValue as Float
        view.invalidate()
    }

    /** 包裹一次子 View 绘制；只有形变接近零时才绕过 Canvas 变换。 */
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
        val r = rule ?: run {
            draw(canvas)
            return
        }
        val chX = r.scaleX
        val chY = r.scaleY
        val scaleX = 1f + deformation * (chX?.factor ?: 0.5f) *
            ((chX?.shareX ?: 1f) + (chX?.shareY ?: 0f))
        val rawY = 1f + deformation * (chY?.factor ?: -0.5f) *
            ((chY?.shareX ?: 1f) + (chY?.shareY ?: 0f))
        val scaleY = if (chY?.min != null) max(chY.min, rawY) else rawY
        val saved = canvas.save()
        try {
            canvas.translate(pivotX, pivotY)
            canvas.rotate(tilt)
            canvas.scale(scaleX, scaleY)
            canvas.rotate(-tilt)
            canvas.translate(-pivotX, -pivotY)
            draw(canvas)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    fun cancel() {
        animator?.cancel()
        animator = null
        deformation = 0f
    }

    override fun onAnimationStart(animation: Animator) = Unit
    override fun onAnimationEnd(animation: Animator) {
        deformation = 0f
        view.invalidate()
    }

    override fun onAnimationCancel(animation: Animator) {
        deformation = 0f
    }

    override fun onAnimationRepeat(animation: Animator) = Unit
}
