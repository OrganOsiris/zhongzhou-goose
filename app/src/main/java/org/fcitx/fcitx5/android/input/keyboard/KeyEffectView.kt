/*
 * 「指尖生花」按键特效绘制层。
 *
 * 一个覆盖整个键盘的透明 View，挂在 BaseKeyboard 上。
 * 每次按键向它投递一个 KeyHit，它在 onDraw 里按当前样式绘制粒子，
 * 用 Choreographer 逐帧刷新，粒子寿命结束后自动停止调度。
 *
 * 全部为 Kotlin/Canvas 自绘：不触碰 native，不依赖 GPU 特殊能力。
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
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
    val spin: Float
)

/**
 * 一次按键产生的效果批次。同一批粒子共享起始时间与样式，便于统一淡出。
 */
private data class HitBatch(
    val particles: List<Particle>,
    val style: KeyEffectStyle,
    val bornAt: Long,
    val durationMs: Long,
    /** 星轨的起点（上一次按键中心），其他样式不用 */
    val originX: Float = 0f,
    val originY: Float = 0f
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

    /** 上一次按键中心，星轨的起点 */
    private var lastHitX = Float.NaN
    private var lastHitY = Float.NaN

    /** 当前生效样式，由外部（偏好设置）设置。 */
    var style: KeyEffectStyle = KeyEffectStyle.OFF

    /**
     * 「落字」上屏特效开关，独立于按键特效。
     *
     * 注意：这里由外部在**每次绘制/触发时**重新读取偏好，而不是在 View 创建时定格。
     * 原因：键盘实例由 KeyboardWindow 缓存复用，只在首次创建时跑 reloadLayout()；
     * 用户在设置里打开开关后并不会触发键盘重建，若把开关定格在创建时，
     * 特效层会永久处于「关闭」状态，用户表现为「开关打开但完全看不到效果」。
     */
    var landedEnabled: Boolean = false

    /** 「落字」飘散方向，默认向上。 */
    var landedDirection: LandedDirection = LandedDirection.UP

    /**
     * 「落字」字号倍率。1f 为基准（键盘高度的 11%），越大字越大。
     * 与按键特效的 density/speed 独立，方便用户单独调整落字观感。
     */
    var landedSizeFactor: Float = 1.0f

    /**
     * 「落字」速度倍率。1f 为基准，越大飘得越远、存活越短。
     */
    var landedSpeedFactor: Float = 1.0f

    /**
     * 「落字」面积倍率。1f = 仅键盘区域；2f+ 扩展到键盘上方。
     * 用于决定粒子起点散布范围和速度衰减。
     */
    var landedAreaFactor: Float = 1.0f

    /** 三类字符是否参与落字特效。默认全开，保持老用户行为不变。 */
    var landedAllowHan: Boolean = true      // 汉字（CJK）
    var landedAllowAlpha: Boolean = true    // 英文字母/数字
    var landedAllowSymbol: Boolean = true   // 符号/标点/各类特殊字符

    /** 键盘原始高度（未扩展前），用于计算粒子向上能飞多远。 */
    var keyboardHeightPx: Float = 0f

    /** 屏幕总高度（IME Window 高度），用于扩展落字范围到全屏。 */
    var screenHeightPx: Float = 0f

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
        // 星轨存活更久，给「延迟抵达 + 尾焰淡出」留出时间
        val life = if (effective == KeyEffectStyle.METEOR) {
            (METEOR_LIFE_MS / speedFactor).toLong()
        } else {
            (BASE_LIFE_MS / speedFactor).toLong()
        }
        val particles = buildParticles(effective, centerX, centerY, keyWidth, keyHeight, now, life)
        if (particles.isEmpty()) return
        // 第一次按键没有上一落点，起点就用自身，画不出轨迹
        val originX = if (lastHitX.isNaN()) centerX else lastHitX
        val originY = if (lastHitY.isNaN()) centerY else lastHitY
        batches.addLast(HitBatch(particles, effective, now, life, originX, originY))
        if (batches.size > MAX_BATCHES) batches.removeFirst()
        lastHitX = centerX
        lastHitY = centerY
        scheduleFrame()
    }

    /**
     * 「落字」上屏入口：[text] 是本次上屏的文本。取其中的汉字（CJK 统一表意文字，
     * 含基本区 U+4E00–U+9FFF 与扩展 A/B/C 区），逐字生成一个文字粒子，
     * 从键盘中部沿 [landedDirection] 飘散并淡出。
     *
     * 与按键特效完全独立：即使 style == OFF，只要 landedEnabled 开启就会绘制。
     */
    fun onCommitText(text: String) {
        if (!landedEnabled || width <= 0 || height <= 0) return
        // 虎壳分类逻辑：Han（汉字）/ Alpha（字母数字）/ Symbol（符号标点）三类，
        // 每类可独立勾选是否参与落字。过滤掉控制字符、空格、代理对（emoji）。
        val chars = text.filter { ch ->
            when (classifyChar(ch)) {
                CharCategory.Han -> landedAllowHan
                CharCategory.Alpha -> landedAllowAlpha
                CharCategory.Symbol -> landedAllowSymbol
                CharCategory.None -> false
            }
        }
        if (chars.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        // 落字用自己的速度倍率，不跟随按键特效的速度设置。
        val sp = landedSpeedFactor.coerceIn(0.3f, 3f)
        val life = (LANDED_LIFE_MS / sp).toLong()
        val r = Random(now.toInt() xor text.hashCode())
        // 字号：基准为键盘高度 11%，再乘用户设定的倍率。
        val kbH = keyboardHeightPx.takeIf { it > 0 } ?: height.toFloat()
        val size = (kbH * 0.11f * landedSizeFactor.coerceIn(0.4f, 2f)).coerceIn(20f, 160f)

        // 面积倍率：决定落字在垂直方向能飞多远。
        // 1f = 仅键盘内（上限 kbH）；2f = 能飞到 2 倍键盘高度（即键盘上方整个屏幕）
        val areaF = landedAreaFactor.coerceIn(1f, 5f)

        // 起点：水平铺开，Y 根据键盘高度和面积算。
        // KeyEffectView 可能被向上扩展（height > kbH），BaseKeyboard 顶部在 canvas 内的偏移 = height - kbH
        val kbTopInCanvasY = (height - kbH).coerceAtLeast(0f)
        // 键盘中部偏上（相对 BaseKeyboard）
        val originY = kbTopInCanvasY + kbH * 0.55f
        // 水平起点：View 中央（12-01 落字字符类别改动漏删了这一行定义，补回修复编译）
        val originX = width * 0.5f
        // 水平散布始终基于 View 宽度
        val spreadX = width * 0.34f
        // 速度的垂直分量 = 键盘高度的 55%（基准）× 面积倍率（飞得更远）
        val speed = kbH * 0.55f * areaF / sp

        val particles = chars.map { ch ->
            val baseX = originX + (r.nextFloat() - 0.5f) * spreadX
            val baseY = originY + (r.nextFloat() - 0.5f) * kbH * 0.10f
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
            lifeMul: Float = 1f
        ) = Particle(
            x, y, vx, vy, size, now, (life * lifeMul).toLong(), color, angle, spin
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

            KeyEffectStyle.METEOR -> {
                // 星轨：单个粒子代表流星头，实际轨迹由 drawMeteor 按起点/终点绘制
                listOf(p(cx, cy, 0f, 0f, scale * 0.16f))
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
                KeyEffectStyle.METEOR -> drawMeteor(canvas, batch, t)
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

    /**
     * 星轨：流星头从上一个按键位置延迟出发，用比手指慢的 smoothstep 追赶当前按键，
     * 尾焰用「透明 → 亮色」的渐变模拟流星拖尾，抵达终点后整体淡出。
     */
    private fun drawMeteor(canvas: Canvas, batch: HitBatch, t: Float) {
        val p = batch.particles.first()
        val startX = batch.originX
        val startY = batch.originY
        val endX = p.x
        val endY = p.y
        val dx = endX - startX
        val dy = endY - startY
        val distance = hypot(dx, dy)
        // 同一个键连按（或第一次按键）没有轨迹可画
        if (distance < 1f) return

        val elapsed = t * batch.durationMs
        val travel = batch.durationMs * METEOR_TRAVEL_RATIO
        val raw = ((elapsed - METEOR_DELAY_MS) / travel).coerceIn(0f, 1f)
        // smoothstep：起步慢、靠站慢，整体比手指慢半拍，形成「追不上」的感觉
        val eased = raw * raw * (3f - 2f * raw)
        val headX = startX + dx * eased
        val headY = startY + dy * eased

        // 抵达终点后尾焰整体淡出
        val fadeStart = METEOR_DELAY_MS + travel
        val fade = if (elapsed <= fadeStart) {
            1f
        } else {
            (1f - (elapsed - fadeStart) / (batch.durationMs - fadeStart)).coerceIn(0f, 1f)
        }
        if (fade <= 0f) return

        val tailX = startX + dx * (eased - METEOR_TAIL_RATIO).coerceAtLeast(0f)
        val tailY = startY + dy * (eased - METEOR_TAIL_RATIO).coerceAtLeast(0f)
        if (hypot(headX - tailX, headY - tailY) < 1f) return

        val baseAlpha = (255f * fade).toInt().coerceIn(0, 255)
        val width = max(3f, p.size * 0.55f)
        val color = p.color
        val oldCap = strokePaint.strokeCap
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeWidth = width
        strokePaint.shader = LinearGradient(
            tailX, tailY, headX, headY,
            colorAlpha(color, 0),
            colorAlpha(color, baseAlpha),
            Shader.TileMode.CLAMP
        )
        canvas.drawLine(tailX, tailY, headX, headY, strokePaint)
        strokePaint.shader = null
        strokePaint.strokeCap = oldCap

        paint.style = Paint.Style.FILL
        // 外圈光晕 + 白色核心，像一颗流星头
        paint.color = colorAlpha(color, (baseAlpha * 0.3f).toInt().coerceIn(0, 255))
        canvas.drawCircle(headX, headY, width * 1.35f, paint)
        paint.color = colorAlpha(Color.WHITE, (baseAlpha * 0.9f).toInt().coerceIn(0, 255))
        canvas.drawCircle(headX, headY, width * 0.45f, paint)
    }

    private fun Float.toDegrees(): Float = (this * 180f / PI_F)

    /** 落字分类：抄虎壳 LandedEffect.h 的 landedchar::classify。 */
    private enum class CharCategory { None, Han, Alpha, Symbol }

    /**
     * 字符分类（汉字 / 字母数字 / 符号标点），供落字特效过滤。
     * 与虎壳 PC 版 LandedEffect.h 的 landedchar::classify 逻辑保持一致。
     * - None：控制字符、空格、代理对（emoji 等），不参与
     * - Han：CJK 汉字（基本区 + 扩展 A/B/C + 兼容汉字）
     * - Alpha：英文字母 + 数字
     * - Symbol：ASCII 标点、全角标点、全角 ASCII、常用符号（→★№ 等）
     */
    private fun classifyChar(ch: Char): CharCategory {
        val c = ch.code
        if (c < 0x20 || c == 0x7F) return CharCategory.None    // 控制字符
        if (c == 0x20 || c == 0x3000) return CharCategory.None // 半角/全角空格
        if (c in 0xD800..0xDFFF) return CharCategory.None      // 代理对（emoji 等）
        // Han：CJK 汉字（覆盖基本区 + 扩展 A/B/C + 兼容汉字）
        if (c in 0x4E00..0x9FFF) return CharCategory.Han
        if (c in 0x3400..0x4DBF) return CharCategory.Han
        if (c in 0x20000..0x2A6DF) return CharCategory.Han
        if (c in 0x2A700..0x2EBEF) return CharCategory.Han
        if (c in 0xF900..0xFAFF) return CharCategory.Han
        // Alpha：英文字母 + 数字
        if (c in 'A'.code..'Z'.code) return CharCategory.Alpha
        if (c in 'a'.code..'z'.code) return CharCategory.Alpha
        if (c in '0'.code..'9'.code) return CharCategory.Alpha
        // Symbol：符号/标点
        if (c in 0x21..0x7E) return CharCategory.Symbol       // ASCII 非字母（数字/标点）
        if (c in 0x3001..0x303F) return CharCategory.Symbol   // 全角标点（，。！？、…）
        if (c in 0xFF01..0xFF5E) return CharCategory.Symbol   // 全角 ASCII
        if (c in 0x2000..0x2FFF) return CharCategory.Symbol   // 常用符号（→★№ 等）
        return CharCategory.None
    }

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
        /** 星轨总寿命：延迟 + 追赶 + 尾焰淡出 */
        private const val METEOR_LIFE_MS = 1000L
        /** 星轨起步延迟，先停一下再出发 */
        private const val METEOR_DELAY_MS = 80f
        /** 追赶占总寿命的比例，数值越小追得越慢 */
        private const val METEOR_TRAVEL_RATIO = 0.6f
        /** 尾焰长度占整段轨迹的比例 */
        private const val METEOR_TAIL_RATIO = 0.38f
        private const val LANDED_LIFE_MS = 1200L
        private const val MAX_LANDED_BATCHES = 8
    }
}
