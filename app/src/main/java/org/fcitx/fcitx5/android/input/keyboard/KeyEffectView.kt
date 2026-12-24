/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.effect.EffectAssets
import org.fcitx.fcitx5.android.input.effect.EffectDrawList
import org.fcitx.fcitx5.android.input.effect.EffectGroup
import org.fcitx.fcitx5.android.input.effect.EffectJsEngine
import org.fcitx.fcitx5.android.input.effect.EffectStore

/**
 * 按键 / 上屏特效绘制层。
 *
 * 覆盖整个键盘的透明 View，只负责把宿主信号（按键、上屏文字、主题色、速度/密度、画布尺寸）
 * 投递给外部 JS 特效包，并用 [EffectDrawList] 执行 JS 每帧返回的显示列表。
 * 不含任何具体特效的风格逻辑。
 */
class KeyEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), Choreographer.FrameCallback {

    init {
        // 特效 JS 可能引用内置图片素材（龙游等），这里登记应用 Context 供惰性解码。
        EffectAssets.init(context)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    /** 特效主色，跟随主题强调色 / 自定义光效色。 */
    var accentColor: Int = Color.WHITE

    private var speedFactor = 1.0f
    private var density = 1.0f
    private var randomEffectEnabled = false
    private var scheduled = false
    private var pendingFrame: JsonObject? = null

    fun setSpeed(factor: Float) {
        speedFactor = factor.coerceIn(0.3f, 3f)
    }

    fun setDensity(factor: Float) {
        density = factor.coerceIn(0.3f, 2f)
    }

    /** 「随机使用特效」开关：每次按键从本组启用包中随机抽取。 */
    fun setRandomEffectEnabled(enabled: Boolean) {
        randomEffectEnabled = enabled
    }

    /** 按键触发入口；坐标是相对本 View 的按键中心点。 */
    fun onKeyHit(
        centerX: Float,
        centerY: Float,
        keyWidth: Float,
        keyHeight: Float,
        label: String? = null
    ) {
        if (Color.alpha(accentColor) == 0) return
        val now = SystemClock.uptimeMillis()
        val data = EffectJsEngine.payload(
            "x" to centerX,
            "y" to centerY,
            "w" to keyWidth,
            "h" to keyHeight,
            "label" to label,
            "color" to accentColor,
            "speed" to speedFactor,
            "density" to density,
            "now" to now,
            "viewWidth" to width,
            "viewHeight" to height
        )
        var fired = false
        for (pkg in EffectStore.keyVisualPackages(context, randomEffectEnabled)) {
            for (event in pkg.events) {
                if (event == "key.hit" || event == "key.trail") {
                    EffectJsEngine.dispatch(context, pkg.id, event, data)
                    fired = true
                }
            }
        }
        if (fired) scheduleFrame()
    }

    /** 上屏文字触发入口：包的选择、字符筛选与粒子运动全部由 JS 包负责。 */
    fun onCommitText(text: String) {
        if (text.isEmpty() || width <= 0 || height <= 0 || Color.alpha(accentColor) == 0) return
        val pkg = EffectStore.packageForEvent(
            context,
            EffectGroup.LANDED,
            "text.commit",
            ThemeManager.prefs.landedEffectRandomEnabled.getValue()
        ) ?: return
        val now = SystemClock.uptimeMillis()
        val data = EffectJsEngine.payload(
            "text" to text,
            "width" to width,
            "height" to height,
            "color" to accentColor,
            "speed" to speedFactor,
            "density" to density,
            "now" to now
        )
        EffectJsEngine.dispatch(context, pkg.id, "text.commit", data)
        scheduleFrame()
    }

    private fun scheduleFrame() {
        if (scheduled || !isAttachedToWindow) return
        scheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        if (!isAttachedToWindow) {
            pendingFrame = null
            visibility = INVISIBLE
            return
        }
        val frame = EffectJsEngine.render(context, SystemClock.uptimeMillis(), width, height)
        val active = frame?.get("active")?.jsonPrimitive?.booleanOrNull == true
        val hasOps = (frame?.get("ops") as? JsonArray)?.isNotEmpty() == true
        if (frame != null && (active || hasOps)) {
            pendingFrame = frame
            visibility = VISIBLE
            invalidate()
            if (active) scheduleFrame()
        } else {
            pendingFrame = null
            visibility = INVISIBLE
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        pendingFrame?.let { EffectDrawList.draw(canvas, it) }
    }

    /** 清空全部特效状态（切换输入框 / 主题 / 偏好时调用）。 */
    fun clear() {
        if (scheduled) {
            Choreographer.getInstance().removeFrameCallback(this)
            scheduled = false
        }
        pendingFrame = null
        visibility = INVISIBLE
        EffectJsEngine.reset(context)
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }
}
