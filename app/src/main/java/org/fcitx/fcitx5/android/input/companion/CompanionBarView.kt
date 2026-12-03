/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.companion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import org.fcitx.fcitx5.android.data.companion.CompanionOverlayType
import org.fcitx.fcitx5.android.data.companion.CompanionParams
import org.fcitx.fcitx5.android.data.companion.CompanionTheme
import org.fcitx.fcitx5.android.data.companion.CompanionThemeManager
import timber.log.Timber
import kotlin.math.PI
import kotlin.math.sin

/**
 * 键盘底部的「伙伴栏」。
 *
 * 与按键区完全分开：它占据键盘新增出来的一条高度（见 BaseKeyboard 的
 * keyboardHeightScaleFactor），按键不会因为伙伴变小。
 *
 * 栏内画两样东西，画什么由主题文件的 overlay 类型决定：
 * - 波浪：振幅与相位速度跟随 [CompanionTypingSpeed] 测得的输入速度；
 * - 伙伴：按 idle / typing 两组帧循环播放，速度变化时切到打字帧。
 */
class CompanionBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), Choreographer.FrameCallback {

    /** 主题 id（磁盘目录名），用于定位素材。 */
    private var themeId: String = ""

    private var theme: CompanionTheme = CompanionTheme.builtinWave()
    private var params: CompanionParams = theme.overlay.params
    private var overlayType: CompanionOverlayType = theme.overlay.type

    private var idleFrames: List<Bitmap> = emptyList()
    private var typingFrames: List<Bitmap> = emptyList()

    /** 主题强调色：主题文件没写 waveColor 时用它。 */
    var accentColor: Int = Color.WHITE

    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wavePath = Path()
    private val waveFillPath = Path()

    private var phase = 0f
    private var lastFrameMs = 0L
    private var frameScheduled = false

    /** 平滑后的输入速度（0~1），避免速度突变让波浪抖动。 */
    private var smoothLevel = 0f

    private var idleFrameIndex = 0
    private var idleFrameElapsed = 0L
    private var typingFrameIndex = 0
    private var typingFrameElapsed = 0L

    private val density = resources.displayMetrics.density

    init {
        // 伙伴栏不接受触摸：它不是按键，也不该抢按键的手势。
        isClickable = false
        isFocusable = false
    }

    /**
     * 设定当前伙伴主题。素材在这里一次性解码进内存，绘制时只做位图拷贝，
     * 不会每帧去扫目录。
     */
    fun setCompanion(id: String, newTheme: CompanionTheme) {
        themeId = id
        theme = newTheme
        params = newTheme.overlay.params
        overlayType = newTheme.overlay.type
        idleFrames = decodeFrames(newTheme.idleFrames)
        typingFrames = decodeFrames(newTheme.typingFrames)
        idleFrameIndex = 0
        typingFrameIndex = 0
        idleFrameElapsed = 0L
        typingFrameElapsed = 0L
        invalidate()
        syncAnimating()
    }

    private fun decodeFrames(paths: List<String>): List<Bitmap> {
        if (paths.isEmpty() || themeId.isBlank()) return emptyList()
        return paths.mapNotNull { path ->
            runCatching { CompanionThemeManager.spriteBitmap(themeId, path) }
                .onFailure { Timber.w(it, "伙伴素材解码失败 $path") }
                .getOrNull()
        }
    }

    // ------------------------------------------------------------ 动画驱动

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimating()
    }

    override fun onDetachedFromWindow() {
        stopAnimating()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnimating()
    }

    private fun shouldAnimate(): Boolean =
        isAttachedToWindow && windowVisibility == VISIBLE && visibility == VISIBLE &&
            (overlayType.drawsWave || idleFrames.isNotEmpty())

    private fun syncAnimating() {
        if (shouldAnimate()) {
            if (!frameScheduled) {
                frameScheduled = true
                Choreographer.getInstance().postFrameCallback(this)
            }
        } else {
            stopAnimating()
        }
    }

    private fun stopAnimating() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(this)
            frameScheduled = false
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (!shouldAnimate()) return
        val now = frameTimeNanos / 1_000_000L
        val dt = if (lastFrameMs == 0L) 16L else (now - lastFrameMs).coerceIn(0L, 80L)
        lastFrameMs = now
        val target = CompanionTypingSpeed.level()
        // 一阶低通：速度上冲要快（打字有反馈），回落要慢（不闪）。
        val factor = if (target > smoothLevel) 0.35f else 0.08f
        smoothLevel += (target - smoothLevel) * factor
        val waveSpeed = params.waveBaseSpeed * (0.55f + 1.9f * smoothLevel)
        phase += dt * 0.001f * waveSpeed
        // 长时间不关键盘时不让 phase 无限增长（float 精度会在几小时后变差）。
        if (phase > 10000f) phase %= (2f * PI.toFloat())
        advanceSpriteFrames(dt)
        invalidate()
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun advanceSpriteFrames(dt: Long) {
        if (typing) {
            typingFrameElapsed += dt
            val step = params.typingFrameMs.toLong()
            while (typingFrameElapsed >= step) {
                typingFrameElapsed -= step
                if (typingFrames.isNotEmpty()) {
                    typingFrameIndex = (typingFrameIndex + 1) % typingFrames.size
                }
            }
        } else {
            idleFrameElapsed += dt
            val step = params.idleFrameMs.toLong()
            while (idleFrameElapsed >= step) {
                idleFrameElapsed -= step
                if (idleFrames.isNotEmpty()) {
                    idleFrameIndex = (idleFrameIndex + 1) % idleFrames.size
                }
            }
        }
    }

    private val typing: Boolean
        get() = smoothLevel >= params.typingSpeedThreshold && typingFrames.isNotEmpty()

    // ------------------------------------------------------------ 绘制

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        if (overlayType.drawsWave) drawWave(canvas)
        if (overlayType.drawsSprite) drawSprite(canvas)
    }

    private fun waveColor(): Int {
        val custom = params.waveColor
        if (custom.isNotBlank()) {
            runCatching { Color.parseColor(custom) }.getOrNull()?.let { return it }
        }
        return accentColor
    }

    private fun drawWave(canvas: Canvas) {
        val color = waveColor()
        val amplitude = dp(params.waveAmplitudeDp) * (0.35f + 1.15f * smoothLevel)
        val wavelength = dp(params.waveLengthDp).coerceAtLeast(dp(48f))
        val baseline = height * 0.62f

        // 先铺主波下方的极淡填充：让栏位和按键区在视觉上分开，又不抢按键的注意力。
        buildWavePath(baseline, amplitude, wavelength, phase)
        waveFillPath.set(wavePath)
        waveFillPath.lineTo(width.toFloat(), height.toFloat())
        waveFillPath.lineTo(0f, height.toFloat())
        waveFillPath.close()
        fillPaint.color = color
        fillPaint.alpha = 22
        canvas.drawPath(waveFillPath, fillPaint)

        // 主波：实线，随速度加粗一点点。
        wavePaint.strokeWidth = dp(1.6f + 1.2f * smoothLevel)
        wavePaint.color = color
        wavePaint.alpha = 235
        canvas.drawPath(wavePath, wavePaint)

        // 副波：错开相位、更淡更高，做出"水面"的层次。
        buildWavePath(
            baseline - amplitude * 0.9f,
            amplitude * 0.55f,
            wavelength * 1.6f,
            phase * 0.75f + 1.7f
        )
        wavePaint.strokeWidth = dp(1.1f)
        wavePaint.alpha = 90
        canvas.drawPath(wavePath, wavePaint)
    }

    private fun buildWavePath(baseline: Float, amplitude: Float, wavelength: Float, phase: Float) {
        wavePath.reset()
        val step = (width / 96f).coerceAtLeast(4f)
        var x = 0f
        while (x <= width) {
            val y = baseline + amplitude * sin((x / wavelength * 2f * PI + phase).toFloat())
            if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
            x += step
        }
    }

    private fun drawSprite(canvas: Canvas) {
        val frames = if (typing) typingFrames else idleFrames
        if (frames.isEmpty()) return
        val frame = frames[(if (typing) typingFrameIndex else idleFrameIndex) % frames.size]
        val targetH = height * params.spriteHeightPercent / 100f
        if (targetH <= 0f || frame.height <= 0) return
        val scale = targetH / frame.height
        val targetW = frame.width * scale

        val margin = dp(10f)
        val sway = width * params.spriteSwayPercent / 100f * (0.25f + 0.75f * smoothLevel)
        val swayOffset = sway * sin(phase * 0.9f)
        val baseX = when (params.spriteAlign.lowercase()) {
            "left" -> margin
            "right" -> width - targetW - margin
            else -> (width - targetW) / 2f
        }
        val left = baseX + swayOffset
        val top = height - targetH

        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        canvas.drawBitmap(frame, 0f, 0f, null)
        canvas.restore()
    }

    private fun dp(value: Float): Float = value * density
}
