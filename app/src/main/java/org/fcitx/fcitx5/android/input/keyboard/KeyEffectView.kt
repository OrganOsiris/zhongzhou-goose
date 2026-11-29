/*
 * 「指尖生花」按键特效绘制层。
 *
 * 一个覆盖整个键盘的透明 View，挂在 BaseKeyboard 上（与 KeyboardWaterRippleView 同级）。
 * 每次按键向它投递一个 KeyHit，它在 onDraw 里按当前样式绘制粒子，
 * 用 Choreographer 逐帧刷新，粒子寿命结束后自动停止调度。
 *
 * 全部为 Kotlin/Canvas 自绘：不触碰 native，不依赖 GPU 特殊能力。
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * 单个粒子。所有样式共用这一套状态，靠 [kind] 与样式参数决定绘制形态。
 */
private data class Particle(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val bornAt: Long,
    val lifeMs: Long,
    val color: Int,
    val angle: Float,
    val spin: Float,
    val glyph: Char? = null
)

/**
 * 一次按键产生的效果批次。同一批粒子共享起始时间与样式，便于统一淡出。
 */
private data class HitBatch(
    val particles: List<Particle>,
    val style: KeyEffectStyle,
    val bornAt: Long,
    val durationMs: Long
)

/**
 * 「落字」上屏特效的单个文字粒子：每个上屏汉字对应一个。
 */
private data class LandedParticle(
    val ch: Char,
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val angle: Float,
    val spin: Float,
    val color: Int
)

/**
 * 一次上屏产生的落字批次，共享起始时间与运动方向。
 */
private data class LandedBatch(
    val particles: List<LandedParticle>,
    val bornAt: Long,
    val durationMs: Long
)

class KeyEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), Choreographer.FrameCallback {

    init {
        // 特效层置于所有按键之上，但必须让触摸穿透到下面的按键。
        // View 默认 clickable/focusable 均为 false，这里显式声明避免以后被主题代码改动。
        isClickable = false
        isFocusable = false
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePath = Path()

    private val batches = ArrayDeque<HitBatch>()
    private val landedBatches = ArrayDeque<LandedBatch>()
    private var frameScheduled = false
    private var speedFactor = 1.0f
    private var density = 1.0f

    /** 当前生效样式，由外部（偏好设置）设置。 */
    var style: KeyEffectStyle = KeyEffectStyle.OFF

    /** 「落字」上屏特效开关，独立于按键特效。 */
    var landedEnabled: Boolean = false

    /** 「落字」飘散方向，默认向上。 */
    var landedDirection: LandedDirection = LandedDirection.UP

    /** 特效主色，跟随主题强调色。 */
    var accentColor: Int = Color.WHITE

    /** 动画速度倍率，越大越快。 */
    fun setSpeed(factor: Float) {
        speedFactor = factor.coerceIn(0.3f, 3f)
    }

    /** 粒子密度倍率。 */
    fun setDensity(factor: Float) {
        density = factor.coerceIn(0.3f, 2f)
    }

    /**
     * 按键触发入口。坐标是相对本 View 的按键中心点。
     */
    fun onKeyHit(centerX: Float, centerY: Float, keyWidth: Float, keyHeight: Float) {
        if (style == KeyEffectStyle.OFF) return
        val effective = if (style == KeyEffectStyle.RANDOM) {
            KeyEffectStyle.randomDrawable()
        } else {
            style
        }
        val now = SystemClock.uptimeMillis()
        val life = (BASE_LIFE_MS / speedFactor).toLong()
        val particles = buildParticles(effective, centerX, centerY, keyWidth, keyHeight, now, life)
        if (particles.isEmpty()) return
        batches.addLast(HitBatch(particles, effective, now, life))
        if (batches.size > MAX_BATCHES) batches.removeFirst()
        scheduleFrame()
    }

    /**
     * 「落字」上屏入口：[text] 是本次上屏的文本。只取其中的汉字（CJK 基本区），
     * 逐字生成一个文字粒子，从键盘中部沿 [landedDirection] 飘散并淡出。
     *
     * 与按键特效完全独立：即使 style == OFF，只要 landedEnabled 开启就会绘制。
     */
    fun onCommitText(text: String) {
        if (!landedEnabled || width <= 0 || height <= 0) return
        val chars = text.filter { it in '\u4E00'..'\u9FFF' }
        if (chars.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val life = (LANDED_LIFE_MS / speedFactor).toLong()
        val r = Random(now.toInt() xor text.hashCode())
        val size = (height * 0.075f).coerceIn(28f, 76f)

        // 起点：键盘中部偏下的一小片区域，横向铺开，避免所有字叠在一点。
        val originX = width * 0.5f
        val originY = height * 0.62f
        val spreadX = width * 0.30f
        val speed = height * 0.55f / speedFactor

        val particles = chars.map { ch ->
            val baseX = originX + (r.nextFloat() - 0.5f) * spreadX
            val baseY = originY + (r.nextFloat() - 0.5f) * height * 0.10f
            // 沿主方向给速度，垂直方向加一点随机抖动，形成自然飘散。
            val jitter = (r.nextFloat() - 0.5f) * speed * 0.42f
            val (vx, vy) = when (landedDirection) {
                LandedDirection.UP -> jitter to -speed * (0.7f + r.nextFloat() * 0.5f)
                LandedDirection.DOWN -> jitter to speed * (0.7f + r.nextFloat() * 0.5f)
                LandedDirection.LEFT -> -speed * (0.7f + r.nextFloat() * 0.5f) to jitter
                LandedDirection.RIGHT -> speed * (0.7f + r.nextFloat() * 0.5f) to jitter
            }
            LandedParticle(
                ch = ch,
                x = baseX,
                y = baseY,
                vx = vx,
                vy = vy,
                size = size * (0.85f + r.nextFloat() * 0.3f),
                angle = (r.nextFloat() - 0.5f) * 0.5f,
                spin = (r.nextFloat() - 0.5f) * 0.02f,
                color = accentColor
            )
        }
        landedBatches.addLast(LandedBatch(particles, now, life))
        if (landedBatches.size > MAX_LANDED_BATCHES) landedBatches.removeFirst()
        scheduleFrame()
    }

    private fun buildParticles(
        style: KeyEffectStyle,
        cx: Float,
        cy: Float,
        kw: Float,
        kh: Float,
        now: Long,
        life: Long
    ): List<Particle> {
        val r = Random(now.toInt() xor cx.toInt() xor cy.toInt())
        val scale = max(kw, kh)
        fun p(
            x: Float, y: Float, vx: Float, vy: Float, size: Float,
            color: Int = accentColor, angle: Float = 0f, spin: Float = 0f,
            glyph: Char? = null, lifeMul: Float = 1f
        ) = Particle(
            x, y, vx, vy, size, now, (life * lifeMul).toLong(), color, angle, spin, glyph
        )

        return when (style) {
            KeyEffectStyle.FINGER_FLOWER -> {
                // 花瓣从按键中心向外旋开
                val count = (10 * density).toInt()
                (0 until count).map { i ->
                    val a = (i / count.toFloat()) * 2f * PI_F + r.nextFloat() * 0.4f
                    val sp = scale * (0.6f + r.nextFloat() * 0.6f)
                    p(cx, cy, cos(a.toDouble()).toFloat() * sp, sin(a.toDouble()).toFloat() * sp, scale * (0.10f + r.nextFloat() * 0.06f),
                        angle = a, spin = (if (r.nextBoolean()) 1 else -1) * 0.008f)
                }
            }

            KeyEffectStyle.STARDUST -> {
                // 星尘：细小的点向上飘散
                val count = (16 * density).toInt()
                (0 until count).map {
                    p(
                        cx + (r.nextFloat() - 0.5f) * kw,
                        cy + (r.nextFloat() - 0.5f) * kh,
                        (r.nextFloat() - 0.5f) * scale * 0.5f,
                        -scale * (0.3f + r.nextFloat() * 0.7f),
                        scale * (0.02f + r.nextFloat() * 0.03f)
                    )
                }
            }

            KeyEffectStyle.INK_WASH -> {
                // 水墨：几团缓慢扩散的淡墨
                val count = (5 * density).toInt()
                (0 until count).map { i ->
                    val a = i / count.toFloat() * 2f * PI_F
                    p(cx, cy, cos(a.toDouble()).toFloat() * scale * 0.25f, sin(a.toDouble()).toFloat() * scale * 0.25f,
                        scale * (0.20f + r.nextFloat() * 0.15f), lifeMul = 1.5f)
                }
            }

            KeyEffectStyle.SPLASH -> {
                // 水花：向上一圈抛物线水滴
                val count = (14 * density).toInt()
                (0 until count).map { i ->
                    val a = PI_F + (i / (count - 1).toFloat()) * PI_F
                    val sp = scale * (0.8f + r.nextFloat() * 0.5f)
                    p(cx, cy, cos(a.toDouble()).toFloat() * sp, sin(a.toDouble()).toFloat() * sp * 0.7f,
                        scale * (0.03f + r.nextFloat() * 0.04f))
                }
            }

            KeyEffectStyle.RIPPLE -> {
                // 涟漪：一个扩散的圆（用单粒子半径表达）
                listOf(p(cx, cy, 0f, 0f, scale * 1.2f, lifeMul = 1.3f))
            }

            KeyEffectStyle.TWINKLE -> {
                // 零零星星：十字星闪烁
                val count = (7 * density).toInt()
                (0 until count).map {
                    p(
                        cx + (r.nextFloat() - 0.5f) * kw * 1.5f,
                        cy + (r.nextFloat() - 0.5f) * kh * 1.5f,
                        0f, 0f, scale * (0.05f + r.nextFloat() * 0.05f),
                        angle = r.nextFloat() * PI_F
                    )
                }
            }

            KeyEffectStyle.HEARTBEAT -> {
                // 心有灵犀：几颗心形上浮
                val count = (5 * density).toInt()
                (0 until count).map {
                    p(
                        cx + (r.nextFloat() - 0.5f) * kw,
                        cy + (r.nextFloat() - 0.5f) * kh,
                        (r.nextFloat() - 0.5f) * scale * 0.3f,
                        -scale * (0.2f + r.nextFloat() * 0.3f),
                        scale * (0.12f + r.nextFloat() * 0.08f)
                    )
                }
            }

            KeyEffectStyle.CODE_FLOWER -> {
                // 码上生花：按键字符化作飘散的字
                val chars = "花好月圆码上生花输入如飞"
                val count = (8 * density).toInt()
                (0 until count).map { i ->
                    val a = (i / count.toFloat()) * 2f * PI_F
                    val sp = scale * (0.3f + r.nextFloat() * 0.4f)
                    p(cx, cy, cos(a.toDouble()).toFloat() * sp, sin(a.toDouble()).toFloat() * sp - scale * 0.2f,
                        scale * 0.16f, angle = a, spin = (r.nextFloat() - 0.5f) * 0.01f,
                        glyph = chars[i % chars.length])
                }
            }

            KeyEffectStyle.OFF, KeyEffectStyle.RANDOM -> emptyList()
        }
    }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        val now = SystemClock.uptimeMillis()
        var alive = false
        val iter = batches.iterator()
        while (iter.hasNext()) {
            val batch = iter.next()
            if (now - batch.bornAt >= batch.durationMs) iter.remove() else alive = true
        }
        val landedIter = landedBatches.iterator()
        while (landedIter.hasNext()) {
            val batch = landedIter.next()
            if (now - batch.bornAt >= batch.durationMs) landedIter.remove() else alive = true
        }
        invalidate()
        if (alive) scheduleFrame()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        for (batch in batches) {
            val elapsed = now - batch.bornAt
            val t = (elapsed.toFloat() / batch.durationMs).coerceIn(0f, 1f)
            val alpha = ((1f - t) * 255f).toInt().coerceIn(0, 255)
            when (batch.style) {
                KeyEffectStyle.RIPPLE -> drawRipple(canvas, batch, t, alpha)
                KeyEffectStyle.TWINKLE -> drawTwinkle(canvas, batch, t, alpha)
                KeyEffectStyle.HEARTBEAT -> drawHearts(canvas, batch, t, alpha)
                KeyEffectStyle.INK_WASH -> drawInk(canvas, batch, t, alpha)
                KeyEffectStyle.CODE_FLOWER -> drawGlyphs(canvas, batch, t, alpha)
                else -> drawParticles(canvas, batch, t, alpha)
            }
        }
        for (batch in landedBatches) {
            val elapsed = now - batch.bornAt
            val t = (elapsed.toFloat() / batch.durationMs).coerceIn(0f, 1f)
            drawLanded(canvas, batch, t)
        }
    }

    /**
     * 绘制落字：文字沿初速度飘散，前段快速淡入、后段淡出，带轻微旋转。
     * 字号随进度略微放大，模拟 dahi「落字」从键盘浮现的效果。
     */
    private fun drawLanded(canvas: Canvas, batch: LandedBatch, t: Float) {
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        // 0~0.15 淡入，0.15~1 淡出
        val alpha = if (t < 0.15f) {
            (t / 0.15f * 255f).toInt()
        } else {
            ((1f - (t - 0.15f) / 0.85f) * 255f).toInt()
        }.coerceIn(0, 255)
        val ease = 1f - (1f - t) * (1f - t)
        for (p in batch.particles) {
            val x = p.x + p.vx * ease
            val y = p.y + p.vy * ease
            paint.textSize = p.size * (1f + t * 0.18f)
            paint.color = colorAlpha(p.color, alpha)
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate((p.angle + p.spin * t * 100f).toDegrees())
            canvas.drawText(p.ch.toString(), 0f, paint.textSize * 0.35f, paint)
            canvas.restore()
        }
    }

    private fun particlePos(p: Particle, t: Float): Pair<Float, Float> {
        // 速度随 t 衰减，模拟阻力；无重力，粒子沿初速度方向漂移
        val ease = 1f - (1f - t) * (1f - t)
        return p.x + p.vx * ease to p.y + p.vy * ease
    }

    private fun colorAlpha(base: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))

    private fun drawParticles(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        for (p in batch.particles) {
            val (x, y) = particlePos(p, t)
            val a = (alpha * (1f - t * 0.3f)).toInt().coerceIn(0, 255)
            paint.color = colorAlpha(p.color, a)
            val sz = p.size * (1f - t * 0.5f)
            when (batch.style) {
                KeyEffectStyle.FINGER_FLOWER -> {
                    // 椭圆花瓣，绕出生角度旋转
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.rotate((p.angle + p.spin * t * 100f).toDegrees())
                    canvas.drawOval(-sz, -sz * 0.45f, sz, sz * 0.45f, paint)
                    canvas.restore()
                }
                KeyEffectStyle.STARDUST, KeyEffectStyle.SPLASH -> {
                    canvas.drawCircle(x, y, sz * 0.5f, paint)
                }
                else -> canvas.drawCircle(x, y, sz * 0.5f, paint)
            }
        }
    }

    private fun drawRipple(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        val p = batch.particles.first()
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(2f, p.size * 0.04f)
        strokePaint.color = colorAlpha(p.color, alpha)
        val radius = p.size * t
        canvas.drawCircle(p.x, p.y, radius, strokePaint)
        strokePaint.color = colorAlpha(p.color, alpha / 2)
        canvas.drawCircle(p.x, p.y, radius * 0.6f, strokePaint)
    }

    private fun drawTwinkle(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(1.5f, height * 0.008f)
        val pulse = abs(sin((t * PI_F * 3f).toDouble()).toFloat())
        for (p in batch.particles) {
            strokePaint.color = colorAlpha(p.color, (alpha * pulse).toInt().coerceIn(0, 255))
            val len = p.size * (0.6f + pulse)
            canvas.drawLine(p.x - len, p.y, p.x + len, p.y, strokePaint)
            canvas.drawLine(p.x, p.y - len, p.x, p.y + len, strokePaint)
        }
    }

    private fun drawHearts(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        for (p in batch.particles) {
            val (x, y) = particlePos(p, t)
            paint.color = colorAlpha(p.color, alpha)
            val s = p.size * 0.5f
            // 用两个圆 + 一个三角形拼心形
            canvas.drawCircle(x - s * 0.45f, y - s * 0.25f, s * 0.5f, paint)
            canvas.drawCircle(x + s * 0.45f, y - s * 0.25f, s * 0.5f, paint)
            wavePath.reset()
            wavePath.moveTo(x - s, y - s * 0.05f)
            wavePath.lineTo(x + s, y - s * 0.05f)
            wavePath.lineTo(x, y + s)
            wavePath.close()
            canvas.drawPath(wavePath, paint)
        }
    }

    private fun drawInk(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        for (p in batch.particles) {
            val (x, y) = particlePos(p, t)
            paint.color = colorAlpha(p.color, (alpha * 0.45f).toInt().coerceIn(0, 255))
            canvas.drawCircle(x, y, p.size * (0.5f + t), paint)
        }
    }

    private fun drawGlyphs(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = batch.particles.firstOrNull()?.size ?: height * 0.06f
        for (p in batch.particles) {
            val ch = p.glyph ?: continue
            val (x, y) = particlePos(p, t)
            paint.color = colorAlpha(p.color, alpha)
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate((p.angle + p.spin * t * 100f).toDegrees())
            canvas.drawText(ch.toString(), 0f, paint.textSize * 0.35f, paint)
            canvas.restore()
        }
    }

    private fun Float.toDegrees(): Float = (this * 180f / PI_F)

    /** 清空所有正在播放的特效（键盘重建时调用）。 */
    fun clear() {
        batches.clear()
        landedBatches.clear()
        invalidate()
    }

    companion object {
        private const val PI_F = 3.1415927f
        private const val BASE_LIFE_MS = 720L
        private const val MAX_BATCHES = 12
        private const val LANDED_LIFE_MS = 1200L
        private const val MAX_LANDED_BATCHES = 8
    }
}
