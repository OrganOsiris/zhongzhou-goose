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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * 键盘底部的「伙伴栏」。
 *
 * 与按键区完全分开：它占据键盘新增出来的一条高度（见 BaseKeyboard 的
 * keyboardHeightScaleFactor），按键不会因为伙伴变小。
 *
 * 栏内画两样东西，画什么由主题文件的 overlay 类型决定：
 * - 波浪：多层正弦波叠加，振幅/波长/速度随输入速度连续变化；
 *   每次按键还会在按键的横向位置激起一圈涟漪；
 * - 伙伴：按 idle / typing 两组帧循环播放，打字时随每次按键弹跳、轻微倾斜，
 *   待机时缓慢呼吸。
 */
class CompanionBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), Choreographer.FrameCallback {

    private companion object {
        const val MAX_WAVE_LAYERS = 5
        const val MAX_RIPPLES = 10
        const val TWO_PI = 2f * PI.toFloat()

        /** 波动相位超过这个值就取模，避免 float 精度在长时间运行后变差。 */
        const val PHASE_WRAP = 10000f
    }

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

    /** 每层波各自的相位：不同层流速不同，叠起来才有自然的水面感。 */
    private val layerPhases = FloatArray(MAX_WAVE_LAYERS)

    /** 按键激起、正在衰减的涟漪。 */
    private val ripples = ArrayDeque<Ripple>()

    private data class Ripple(val x: Float, val startMs: Long, val strength: Float)

    private var lastFrameMs = 0L
    private var frameScheduled = false

    /** 平滑后的输入速度（0~1），避免速度突变让波浪抖动。 */
    private var smoothLevel = 0f

    /** 动画累计时间（毫秒），用于呼吸等与相位无关的周期动画。 */
    private var animMs = 0f

    /** 伙伴弹跳的竖直位移（dp，向上为负）与速度。 */
    private var bounceOffsetDp = 0f
    private var bounceVelocityDp = 0f

    /** 本帧绘制涟漪用的时间基准。 */
    private var rippleNowMs = 0L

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
        // 换主题时清掉上一套主题残留的涟漪与弹跳，避免看起来"抖一下"。
        ripples.clear()
        bounceOffsetDp = 0f
        bounceVelocityDp = 0f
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
        animMs += dt
        val dtSec = dt / 1000f

        // 速度取「持续速度」与「瞬时速度」的较大者：快速敲击时波浪立刻有反应，
        // 停下来后瞬时值先回落、持续值慢慢降，形成自然的退潮。
        val sustained = CompanionTypingSpeed.level()
        val burst = CompanionTypingSpeed.burstLevel()
        val target = maxOf(sustained, burst * 0.92f)
        // 一阶低通：上冲快（打字有反馈），回落慢（不闪）。
        val factor = if (target > smoothLevel) 0.5f else 0.035f
        smoothLevel += (target - smoothLevel) * factor

        rippleNowMs = SystemClock.uptimeMillis()
        consumeKeyHits(rippleNowMs)
        consumeExpiredRipples(rippleNowMs)
        advanceWavePhases(dtSec)
        advanceBounce(dtSec)
        advanceSpriteFrames(dt)

        invalidate()
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** 取出新按键：在对应位置生成涟漪，并给伙伴一次向上的冲量。 */
    private fun consumeKeyHits(nowMs: Long) {
        val hits = CompanionTypingSpeed.drainHits()
        if (hits.isEmpty()) return
        val fresh = hits.filter { nowMs - it.atMs <= 400L }
        if (fresh.isEmpty()) return
        if (overlayType.drawsWave && params.rippleStrengthDp > 0f) {
            val w = width.toFloat()
            fresh.forEachIndexed { index, hit ->
                // strength 用按键时间做一点无规律扰动，避免每次涟漪一模一样。
                val jitter = 0.8f + 0.2f * ((hit.atMs / 7L) % 5L) / 4f
                ripples.addLast(Ripple(hit.xFraction * w, nowMs + index, jitter))
            }
            while (ripples.size > MAX_RIPPLES) ripples.removeFirst()
        }
        if (overlayType.drawsSprite && idleFrames.isNotEmpty() && params.bounceHeightPercent > 0f) {
            val omega = bounceOmega()
            val peakDp = height * params.spriteHeightPercent / 100f *
                params.bounceHeightPercent / 100f / density
            if (peakDp > 0f) {
                // 连打时冲量会叠加，这里限制最高弹跳，避免伙伴飞出伙伴栏。
                val maxUp = peakDp * omega * 2.2f
                bounceVelocityDp = (bounceVelocityDp - peakDp * omega * 0.9f)
                    .coerceAtLeast(-maxUp)
            }
        }
    }

    private fun consumeExpiredRipples(nowMs: Long) {
        val decayMs = params.rippleDecayMs.toLong()
        while (ripples.isNotEmpty() && nowMs - ripples.first().startMs > decayMs) {
            ripples.removeFirst()
        }
    }

    /**
     * 推进各层波的相位。
     *
     * 整体速度在待机速度与打字速度之间随输入速度连续插值，
     * 层号越大越慢，叠起来就有"水面追逐"的层次感。
     */
    private fun advanceWavePhases(dtSec: Float) {
        // 即使主题只画伙伴也要推进：伙伴的摆动/倾斜复用了第 0 层相位。
        val load = smoothLevel.coerceIn(0f, 1f)
        val speed = params.waveBaseSpeed *
            (params.waveSpeedIdle + (params.waveSpeedTyping - params.waveSpeedIdle) * load)
        val layers = params.waveLayers.coerceIn(1, MAX_WAVE_LAYERS)
        for (i in 0 until layers) {
            layerPhases[i] += dtSec * speed * (1f - i * 0.16f)
            if (layerPhases[i] > PHASE_WRAP) layerPhases[i] %= TWO_PI
        }
    }

    /** 伙伴弹跳的弹簧积分：按键给冲量，随后按 [CompanionParams.bouncePeriodMs] 回落。 */
    private fun advanceBounce(dtSec: Float) {
        if (bounceOffsetDp == 0f && bounceVelocityDp == 0f) return
        val omega = bounceOmega()
        val damping = 2f * 0.45f * omega
        bounceVelocityDp += (-omega * omega * bounceOffsetDp - damping * bounceVelocityDp) * dtSec
        bounceOffsetDp += bounceVelocityDp * dtSec
        // 落地后反弹一点，形成"踩一下"的弹性。
        if (bounceOffsetDp > 0f) {
            bounceOffsetDp = 0f
            if (bounceVelocityDp > 0f) bounceVelocityDp = -bounceVelocityDp * 0.22f
        }
        if (abs(bounceOffsetDp) < 0.02f && abs(bounceVelocityDp) < 0.5f) {
            bounceOffsetDp = 0f
            bounceVelocityDp = 0f
        }
    }

    private fun bounceOmega(): Float =
        TWO_PI / (params.bouncePeriodMs.coerceAtLeast(120) / 1000f)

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
        rippleNowMs = SystemClock.uptimeMillis()
        if (overlayType.drawsWave) drawWave(canvas)
        if (overlayType.drawsSprite) drawSprite(canvas)
    }

    private fun waveColor(): Int {
        parseColorOrNull(params.waveColor)?.let { return it }
        return accentColor
    }

    private fun parseColorOrNull(value: String): Int? {
        if (value.isBlank()) return null
        return runCatching { Color.parseColor(value) }.getOrNull()
    }

    private fun drawWave(canvas: Canvas) {
        val primary = waveColor()
        val secondary = parseColorOrNull(params.waveColorSecondary) ?: primary
        val load = smoothLevel.coerceIn(0f, 1f)
        // 振幅、波长、基准线都随输入速度连续变化：待机时舒缓，快打时起伏明显。
        val amplitude = dp(params.waveAmplitudeDp) *
            (1f + (params.waveAmplitudeTypingScale - 1f) * load)
        val wavelength = dp(params.waveLengthDp) *
            (1f + (params.waveLengthTypingScale - 1f) * load)
        val baseline = height * params.waveBaselinePercent / 100f - dp(params.waveLiftDp) * load
        val layers = params.waveLayers.coerceIn(1, MAX_WAVE_LAYERS)

        // 主波路径：既用于波下填充，也是泛光的轮廓。
        buildWavePath(baseline, amplitude, wavelength, layerPhases[0])
        if (params.waveFillOpacity > 0f) {
            waveFillPath.set(wavePath)
            waveFillPath.lineTo(width.toFloat(), height.toFloat())
            waveFillPath.lineTo(0f, height.toFloat())
            waveFillPath.close()
            fillPaint.color = primary
            fillPaint.alpha = (params.waveFillOpacity * 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(waveFillPath, fillPaint)
        }

        // 泛光：宽描边叠低透明度。不用 BlurMaskFilter，它在硬件加速画布上并不可靠。
        if (params.waveGlow > 0f) {
            val glowAlpha = (params.waveGlow * 90f).toInt().coerceIn(0, 255)
            wavePaint.color = primary
            wavePaint.strokeWidth = dp(params.waveLineWidthDp) * (4f + 2f * load)
            wavePaint.alpha = glowAlpha
            canvas.drawPath(wavePath, wavePaint)
            wavePaint.strokeWidth = dp(params.waveLineWidthDp) * (8f + 4f * load)
            wavePaint.alpha = (glowAlpha * 0.65f).toInt().coerceIn(0, 255)
            canvas.drawPath(wavePath, wavePaint)
        }

        // 各层波：从最上层（最淡）画到主波，主色向副色渐变。
        for (i in layers - 1 downTo 0) {
            val fraction = if (layers == 1) 0f else i.toFloat() / (layers - 1)
            buildWavePath(
                baseline = baseline - amplitude * 0.5f * fraction,
                amplitude = amplitude * (1f - 0.42f * fraction),
                wavelength = wavelength * (1f + 0.6f * fraction),
                phase = layerPhases[i]
            )
            wavePaint.color = lerpColor(primary, secondary, fraction)
            wavePaint.alpha = (params.waveOpacity * 255f * (1f - 0.3f * fraction))
                .toInt().coerceIn(0, 255)
            wavePaint.strokeWidth = dp(params.waveLineWidthDp) * (1f + 0.55f * load) *
                (1f - 0.25f * fraction)
            canvas.drawPath(wavePath, wavePaint)
        }
    }

    private fun buildWavePath(baseline: Float, amplitude: Float, wavelength: Float, phase: Float) {
        wavePath.reset()
        val step = (width / 96f).coerceAtLeast(4f)
        val waveLength = wavelength.coerceAtLeast(dp(32f))
        var x = 0f
        while (x <= width) {
            val y = baseline +
                amplitude * sin((x / waveLength * TWO_PI + phase).toFloat()) +
                rippleOffset(x)
            if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
            x += step
        }
    }

    /** 所有未消散的涟漪在 [x] 处叠加出的竖直偏移（向上为负）。 */
    private fun rippleOffset(x: Float): Float {
        if (ripples.isEmpty() || params.rippleStrengthDp <= 0f) return 0f
        val now = rippleNowMs
        val lifeSec = (params.rippleDecayMs / 1000f).coerceAtLeast(0.12f)
        val baseSigma = dp(params.rippleSpreadDp)
        val speed = dp(params.rippleSpeedDp)
        val strength = dp(params.rippleStrengthDp)
        var offset = 0f
        for (ripple in ripples) {
            val age = (now - ripple.startMs) / 1000f
            if (age < 0f || age > lifeSec) continue
            // 涟漪一边向外扩散（sigma 变大）一边衰减。
            val sigma = baseSigma + speed * age
            val dx = x - ripple.x
            val weight = exp(-(dx * dx) / (2f * sigma * sigma))
            val fade = 1f - age / lifeSec
            offset -= strength * weight * fade * fade * ripple.strength
        }
        return offset
    }

    private fun drawSprite(canvas: Canvas) {
        val frames = if (typing) typingFrames else idleFrames
        if (frames.isEmpty()) return
        val frame = frames[(if (typing) typingFrameIndex else idleFrameIndex) % frames.size]
        val targetH = height * params.spriteHeightPercent / 100f
        if (targetH <= 0f || frame.height <= 0) return
        val scale = targetH / frame.height
        val targetW = frame.width * scale
        val load = smoothLevel.coerceIn(0f, 1f)

        // 待机呼吸：缓慢缩放；打字时让位给弹跳，呼吸幅度收窄。
        val breath = if (params.breathAmplitudePercent > 0f) {
            val period = params.breathPeriodMs.coerceAtLeast(800)
            1f + params.breathAmplitudePercent / 100f *
                sin(animMs / period * TWO_PI) * (1f - 0.7f * load)
        } else {
            1f
        }

        val margin = dp(10f)
        val sway = width * params.spriteSwayPercent / 100f * (0.3f + 0.7f * load)
        val swayOffset = sway * sin(layerPhases[0] * 0.9f)
        val baseX = when (params.spriteAlign.lowercase()) {
            "left" -> margin
            "right" -> width - targetW - margin
            else -> (width - targetW) / 2f
        }
        // 倾斜与弹跳都只在打字明显时出现；待机时几乎静止。
        val tilt = params.tiltDegrees * load * sin(layerPhases[0] * 1.15f)
        val centerX = baseX + targetW / 2f + swayOffset
        val centerY = height - targetH / 2f + dp(bounceOffsetDp)

        canvas.save()
        canvas.translate(centerX, centerY)
        canvas.rotate(tilt)
        canvas.scale(scale * breath, scale * breath)
        canvas.drawBitmap(frame, -frame.width / 2f, -frame.height / 2f, null)
        canvas.restore()
    }

    private fun lerpColor(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val a = (from ushr shift) and 0xFF
            val b = (to ushr shift) and 0xFF
            return (a + (b - a) * f).toInt().coerceIn(0, 255)
        }
        return (channel(24) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun dp(value: Float): Float = value * density
}
