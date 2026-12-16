/*
 * 「指尖生花」按键特效绘制层。
 *
 * 一个覆盖整个键盘的透明 View，挂在 BaseKeyboard 上。
 * 每次按键向它投递一个 KeyHit，它在 onDraw 里按当前样式绘制粒子，
 * 用 Choreographer 逐帧刷新，粒子寿命结束后自动停止调度。
 *
 * 龙游是「素材骨架分段蒙皮」动画：CC0 黑白龙图按关节切段后蒙在轨迹链上
 * （SRC_IN 按当前光效颜色滤镜）；电弧是程序化闪电（借鉴网页 Canvas 闪电算法），
 * 其余粒子特效仍是 Kotlin/Canvas 自绘：不触碰 native，不依赖 GPU 特殊能力。
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import org.fcitx.fcitx5.android.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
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

/** 电弧折线的一个落点；重复按同一个键只刷新时刻，不重复入队。 */
private class ArcNode(var x: Float, var y: Float, var at: Long)

/**
 * 一条程序化闪电（借鉴网页 Canvas 闪电算法的关键设计）：
 * 路径只在生成时递归算一次（中点位移 + 概率分叉），之后每帧只衰减 [life]，
 * 形状保持稳定，淡出过程不会每帧重排锯齿；分支是独立对象，衰减更快、更细更淡。
 */
private class LightningBolt(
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

    /** 主路径顶点（x,y 成对，不含起点），按从起点到终点顺序排列 */
    private val points = ArrayList<Float>()

    /** 从本条闪电分出的支线，各自独立衰减 */
    val branches = ArrayList<LightningBolt>()

    /** 已经生成好的绘制路径（顶点固定，只需 build 一次） */
    val path = Path()

    val startX = ax
    val startY = ay
    val endX: Float
    val endY: Float

    /** 生命值 1 → 0，归零后整条移除 */
    var life = 1f
        private set

    /** 每帧衰减速度（按 16.67ms 一帧折算）：支线消失得更干脆 */
    private val decay = if (isBranch) 0.055f + rnd.nextFloat() * 0.04f else 0.02f + rnd.nextFloat() * 0.02f

    /** 分叉概率：只在前两层长支线，更深层不再分叉（与网页版一致） */
    private val branchProb = when (depthLevel) {
        0 -> 0.3f
        1 -> 0.15f
        else -> 0f
    }

    init {
        generate(ax, ay, bx, by, if (isBranch) 4 else 6, if (isBranch) 0.3f else 0.2f)
        endX = if (points.size >= 2) points[points.size - 2] else bx
        endY = if (points.size >= 2) points[points.size - 1] else by
        path.moveTo(ax, ay)
        var i = 0
        while (i < points.size) {
            path.lineTo(points[i], points[i + 1])
            i += 2
        }
    }

    /** 递归中点位移：抖动幅度与当前子段长度成正比，越细分叉越小 */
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
        // 狂暴分叉：从当前中点随机长出一条支线，支线还能再生一层更细的支线
        if (depth > 2 && rnd.nextFloat() < branchProb) {
            val angle = atan2((by - my).toDouble(), (bx - mx).toDouble()) +
                (rnd.nextFloat() - 0.5f) * 0.9 * PI
            val branchLen = dist * (0.3 + rnd.nextFloat() * 0.5)
            branches.add(
                LightningBolt(
                    mx, my,
                    (mx + cos(angle) * branchLen).toFloat(),
                    (my + sin(angle) * branchLen).toFloat(),
                    rnd, true, depthLevel + 1
                )
            )
        }
    }

    /** 推进生命值（dtMs = 距上一帧毫秒数）；返回 false 表示主路径已消散 */
    fun advance(dtMs: Float): Boolean {
        life -= decay * dtMs / 16.67f
        val branchIter = branches.iterator()
        while (branchIter.hasNext()) {
            if (!branchIter.next().advance(dtMs)) branchIter.remove()
        }
        return life > 0f
    }
}

/**
 * 一次按键产生的效果批次。同一批粒子共享起始时间与样式，便于统一淡出。
 *
 * 普通样式批次创建后状态不变；星轨 / 龙游（trail）批次是**单实例共用**的：
 * 特效存活期间每次按键不再新建批次，而是把新轨迹段追加到 [chain] 里，
 * 全程只有一条龙 / 一条流星沿按键轨迹行进。
 */
private class HitBatch(
    val particles: List<Particle>,
    val style: KeyEffectStyle,
    val bornAt: Long,
    val durationMs: Long,
    /** 最新轨迹段的终点与起点，用于拼接下一段。 */
    var lastX: Float = 0f,
    var lastY: Float = 0f,
    var trailPrevX: Float = 0f,
    var trailPrevY: Float = 0f,
    /** 一次普通按键的宽度，作为拖尾长度与行进速度的标尺（4 个键宽） */
    var keyUnit: Float = 0f,
    // 默认值 = KeyEffectView 里的 TRAIL_IDLE_MS(500) / TRAIL_FADE_MS(450)；
    // 这里是 top-level 类，无法引用 KeyEffectView.companion 的常量，故写字面量。
    /** 抵达终点后等待新落点的时长（星轨/龙游用）。 */
    var idleMs: Long = 500L,
    /** 淡出时长（星轨/龙游用）。 */
    var fadeMs: Long = 450L
) {
    /** trail 样式的轨迹链：多次按键的曲线段依次拼接，null = 普通批次 */
    var chain: TrailChain? = null

    /** 电弧专用：最近最多四个落点，null = 非电弧批次 */
    var arcNodes: ArrayList<ArcNode>? = null

    /** 电弧专用：活跃的闪电对象（带独立生命值，按帧衰减淡出） */
    var arcBolts: ArrayList<LightningBolt>? = null

    /** 电弧专用：上一帧时刻，用于推进闪电生命值 */
    var arcLastFrameAt: Long = 0L

    /** trail 当前配色：每次追加轨迹段时更新，龙身按它派生深浅色 */
    var tint: Int = Color.WHITE

    /** trail 龙头已沿链走过的弧长（px） */
    var headDist = 0f

    /** trail 龙头到达链尾（最新落点）的时刻，-1 = 尚未到达 */
    var reachEndAt = -1L

    /** trail 淡出开始时刻，-1 = 未开始 */
    var fadeStartAt = -1L

    /** 批次移除时刻：普通批次 = bornAt + durationMs；trail 由淡出进度决定 */
    var expireAt: Long = bornAt + durationMs

    /** trail 上一帧时刻，用于计算行进增量 */
    var lastMoveAt = bornAt

    /**
     * 每段轨迹的「计划行进」参数：segPlanStart[i] 是第 i 段计划出发时刻
     * （落键 + 起步延迟），segPlanDur[i] 是这段计划走完的时长。
     * 龙头的目标位置由计划表驱动：每段固定 TRAIL_TRAVEL_MS 走完，
     * 所以无论两键相距多远，段内的行进节奏都和上一版一致。
     */
    val segPlanStart = ArrayList<Long>()
    val segPlanDur = ArrayList<Float>()
}

/**
 * 星轨轨迹：把「上上次 → 上次 → 本次」三个落点拟合成三次贝塞尔并等距采样，
 * 取点时按弧长插值，保证龙头和拖尾沿曲线按真实长度移动，而不是按参数跑。
 */
private class MeteorCurve(
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val distances: FloatArray
) {
    val length: Float get() = distances[distances.size - 1]

    private fun segment(dist: Float): Int {
        val v = dist.coerceIn(0f, length)
        var lo = 0
        var hi = distances.size - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (distances[mid] <= v) lo = mid else hi = mid
        }
        return lo
    }

    fun pointAt(dist: Float, out: FloatArray) {
        val v = dist.coerceIn(0f, length)
        val lo = segment(v)
        val hi = (lo + 1).coerceAtMost(distances.size - 1)
        val span = distances[hi] - distances[lo]
        val f = if (span <= 0f) 0f else (v - distances[lo]) / span
        out[0] = xs[lo] + (xs[hi] - xs[lo]) * f
        out[1] = ys[lo] + (ys[hi] - ys[lo]) * f
    }

    fun tangentAt(dist: Float, out: FloatArray) {
        val lo = segment(dist)
        val hi = (lo + 1).coerceAtMost(distances.size - 1)
        var dx = xs[hi] - xs[lo]
        var dy = ys[hi] - ys[lo]
        if (abs(dx) < 1e-4f && abs(dy) < 1e-4f) {
            dx = 0f
            dy = 1f
        }
        val len = hypot(dx, dy)
        out[0] = dx / len
        out[1] = dy / len
    }
}

/**
 * 轨迹链：多次按键各自拟合出的 [MeteorCurve] 段按顺序拼接成一条长曲线。
 * 取点时传「全局弧长」，链内定位到对应段再做段内插值。
 * 段间切线天然连续（每段起点切线沿上一段方向），所以龙头跨段不会出现折角。
 */
private class TrailChain {
    private val segments = ArrayList<MeteorCurve>()
    /** 每段在链上的全局起点弧长 */
    private val starts = ArrayList<Float>()

    /** 链总长（px） */
    var length = 0f
        private set

    /** 第 [index] 段在链上的全局起点弧长 */
    fun startAt(index: Int): Float = starts[index]

    /** 第 [index] 段自身的长度 */
    fun lengthAt(index: Int): Float =
        if (index == segments.size - 1) length - starts[index]
        else starts[index + 1] - starts[index]

    /** 追加一段曲线到链尾。 */
    fun append(seg: MeteorCurve) {
        starts.add(length)
        length += seg.length
        segments.add(seg)
    }

    /** 定位全局弧长所在的段索引（段顺序拼接，线性找最后一个 starts[i] <= d 的段） */
    private fun locate(d: Float): Int {
        var idx = 0
        for (i in segments.indices) {
            if (starts[i] <= d + 0.001f) idx = i else break
        }
        return idx
    }

    /** Rebase distances and discard the same prefix from the caller's timing arrays. */
    fun trimHistory(visibleTail: Float, maxSegments: Int): Pair<Int, Float> {
        val count = maxOf(locate(visibleTail), segments.size - maxSegments)
        if (count == 0) return 0 to 0f
        val offset = starts[count]
        segments.subList(0, count).clear()
        starts.subList(0, count).clear()
        for (i in starts.indices) starts[i] -= offset
        length -= offset
        return count to offset
    }

    fun pointAt(dist: Float, out: FloatArray) {
        val d = dist.coerceIn(0f, length)
        val i = locate(d)
        segments[i].pointAt(d - starts[i], out)
    }

    fun tangentAt(dist: Float, out: FloatArray) {
        val d = dist.coerceIn(0f, length)
        val i = locate(d)
        segments[i].tangentAt(d - starts[i], out)
    }
}


/**
 * 「落字」上屏特效的单个文字粒子：每个上屏汉字对应一个。
 */
private data class LandedParticle(
    val glyph: String,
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
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val wavePath = Path()
    private val dragonDetailPath = Path()

    private val scratchPoint = FloatArray(2)
    private val scratchTail = FloatArray(2)
    private val scratchHead = FloatArray(2)

    /**
     * 龙游素材：把用户提供的横版龙图转成竖版剪影，运行时按当前光效颜色做 SRC_IN 滤镜。
     * 电弧改为纯程序化闪电算法，不再依赖位图素材。
     */
    private val dragonBitmap: Bitmap? by lazy {
        runCatching { BitmapFactory.decodeResource(resources, R.drawable.key_effect_dragon) }.getOrNull()
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bitmapSrcRect = Rect()
    private val bitmapDstRect = RectF()
    private var cachedBitmapFilterColor = Int.MIN_VALUE

    private val batches = ArrayDeque<HitBatch>()
    private val landedBatches = ArrayDeque<LandedBatch>()
    private var scheduledFrameAt = NO_FRAME
    private var speedFactor = 1.0f
    private var density = 1.0f

    /** 上一次按键中心，星轨的起点 */
    private var lastHitX = Float.NaN
    private var lastHitY = Float.NaN

    /** 上上次按键中心，用来把两段折线之间的拐角抹圆 */
    private var prevHitX = Float.NaN
    private var prevHitY = Float.NaN

    /** 当前生效样式，由外部（偏好设置）设置。 */
    var style: KeyEffectStyle = KeyEffectStyle.OFF

    /** 「落字」飘散方向，默认向上。 */
    var landedDirection: LandedDirection = LandedDirection.UP

    /**
     * 「落字」字号倍率。1f 为基准（键盘高度的 11%），越大字越大。
     * 与按键特效的 density/speed 独立，方便用户单独调整落字观感。
     */
    var landedSizeFactor: Float = 1.0f

    /** 「落字」速度倍率。增大时在更短的时间内走完同一段距离。 */
    var landedSpeedFactor: Float = 1.0f

    /** 三类字符是否参与落字特效。默认全开，保持老用户行为不变。 */
    var landedAllowHan: Boolean = true      // 汉字（CJK）
    var landedAllowAlpha: Boolean = true    // 英文字母/数字
    var landedAllowSymbol: Boolean = true   // 符号/标点/各类特殊字符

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
        if (style == KeyEffectStyle.OFF || Color.alpha(accentColor) == 0) return
        val effective = if (style == KeyEffectStyle.RANDOM) {
            KeyEffectStyle.randomDrawable()
        } else {
            style
        }
        val now = SystemClock.uptimeMillis()
        // 电弧不再沿用星轨轨迹链：只记最近四个按键，按折线连起来后整体淡出。
        if (effective == KeyEffectStyle.ARC) {
            addArcHit(centerX, centerY, keyWidth, keyHeight, now)
            return
        }
        val trailStyle = effective == KeyEffectStyle.METEOR || effective == KeyEffectStyle.DRAGON

        if (trailStyle) {
            // 星轨 / 龙游：全程只养一条。特效还活着就把本次按键作为新轨迹段
            // 追加到现有批次上（龙头沿链继续追），淡出中也会被拉回来继续飞；
            // 完全没有活跃批次（首次按键或上一条已淡出）才新建。
            val existing = batches.lastOrNull { it.style == effective && it.chain != null }
            if (lastHitX.isNaN()) {
                recordHitPoint(centerX, centerY)
                return
            }
            val dx = centerX - (existing?.lastX ?: lastHitX)
            val dy = centerY - (existing?.lastY ?: lastHitY)
            if (dx * dx + dy * dy < MIN_TRAIL_LENGTH * MIN_TRAIL_LENGTH) {
                if (existing != null && existing.reachEndAt >= 0) {
                    val wasFading = existing.fadeStartAt >= 0
                    existing.reachEndAt = now
                    existing.fadeStartAt = -1L
                    existing.expireAt = Long.MAX_VALUE
                    if (wasFading) scheduleFrame()
                }
                return
            }
            if (existing != null) {
                appendTrailSegment(existing, centerX, centerY, keyWidth, keyHeight, now)
                scheduleFrame()
            } else {
                startTrailBatch(effective, centerX, centerY, keyWidth, keyHeight, now)
                scheduleFrame(now + TRAIL_START_DELAY_MS)
            }
            recordHitPoint(centerX, centerY)
            return
        }

        val life = (BASE_LIFE_MS / speedFactor).toLong()
        val particles = buildParticles(effective, centerX, centerY, keyWidth, keyHeight, now, life)
        if (particles.isEmpty()) return
        // 普通样式没有轨迹概念，直接以本次落点为中心爆炸
        batches.addLast(
            HitBatch(particles, effective, now, life, keyUnit = trailKeyUnit(keyWidth, keyHeight))
        )
        if (batches.size > MAX_BATCHES) batches.removeFirst()
        recordHitPoint(centerX, centerY)
        scheduleFrame()
    }

    /** 拖尾长度与行进速度用「普通键宽」作标尺：宽键（空格/回车）不放大标尺 */
    private fun trailKeyUnit(keyWidth: Float, keyHeight: Float): Float =
        min(keyWidth, keyHeight * 1.35f).coerceAtLeast(1f)

    /** 记录全局落点历史：lastHit 是上一次按键，prevHit 是上上次（用于曲线拐角圆滑） */
    private fun recordHitPoint(centerX: Float, centerY: Float) {
        prevHitX = lastHitX
        prevHitY = lastHitY
        lastHitX = centerX
        lastHitY = centerY
    }

    /**
     * 电弧落点：最多保留最近四个按键中心，落点之间两两连成闪电段。
     * 每次落键都为整条折线重新生成一批 [LightningBolt]（电流重激一遍，
     * 同时替换掉旧闪电避免叠加过亮）；停止落键后各条闪电按自身生命值逐渐消散。
     */
    private fun addArcHit(
        centerX: Float,
        centerY: Float,
        keyWidth: Float,
        keyHeight: Float,
        now: Long
    ) {
        val keyUnit = trailKeyUnit(keyWidth, keyHeight)
        var batch = batches.lastOrNull { it.style == KeyEffectStyle.ARC && it.arcNodes != null }
        if (batch == null) {
            batch = HitBatch(
                emptyList(), KeyEffectStyle.ARC, now, 0L,
                keyUnit = keyUnit
            ).apply {
                arcNodes = ArrayList()
                arcBolts = ArrayList()
                arcLastFrameAt = now
                expireAt = Long.MAX_VALUE
            }
            batches.addLast(batch)
            if (batches.size > MAX_BATCHES) batches.removeFirst()
        }

        val nodes = batch.arcNodes ?: return
        val last = nodes.lastOrNull()
        if (last == null || hypot(centerX - last.x, centerY - last.y) >= ARC_NODE_MIN_DIST) {
            nodes.add(ArcNode(centerX, centerY, now))
            if (nodes.size > MAX_ARC_NODES) nodes.removeAt(0)
        } else {
            // 同一键连击：不增长折线，只把这个落点当作"刚刚按过"
            last.x = centerX
            last.y = centerY
            last.at = now
        }
        batch.keyUnit = keyUnit
        batch.tint = accentColor
        batch.arcLastFrameAt = now
        batch.expireAt = Long.MAX_VALUE
        // 为折线的每一对相邻落点重新生成一条闪电（旧的全部替换）
        val bolts = batch.arcBolts ?: return
        bolts.clear()
        val rnd = Random(now.toInt() xor nodes.size)
        for (i in 0 until nodes.size - 1) {
            val a = nodes[i]
            val b = nodes[i + 1]
            if (hypot(b.x - a.x, b.y - a.y) < MIN_ARC_SEGMENT_PX) continue
            bolts.add(LightningBolt(a.x, a.y, b.x, b.y, rnd, isBranch = false, depthLevel = 0))
        }
        recordHitPoint(centerX, centerY)
        scheduleFrame()
    }

    /**
     * 电弧逐帧推进：只衰减每条闪电的生命值，全部消散后移除批次。
     * 完全不经过星轨的轨迹链与龙头追点逻辑。
     */
    private fun advanceArc(batch: HitBatch, now: Long): Long {
        val bolts = batch.arcBolts ?: return NEXT_VSYNC
        val dt = (now - batch.arcLastFrameAt).coerceAtMost(100L).toFloat()
        batch.arcLastFrameAt = now
        val boltIter = bolts.iterator()
        while (boltIter.hasNext()) {
            if (!boltIter.next().advance(dt)) boltIter.remove()
        }
        if (bolts.isEmpty()) batch.expireAt = now
        return NEXT_VSYNC
    }

    /**
     * 新建一条 trail 批次（一条龙 / 一条流星）。
     * 首段曲线 = 全局「上上次 → 上次 → 本次」三个落点，龙头从链头开始行进。
     */
    private fun startTrailBatch(
        effective: KeyEffectStyle,
        centerX: Float,
        centerY: Float,
        keyWidth: Float,
        keyHeight: Float,
        now: Long
    ) {
        val life = (METEOR_LIFE_MS / speedFactor).toLong()
        val particles = buildParticles(effective, centerX, centerY, keyWidth, keyHeight, now, life)
        if (particles.isEmpty()) return
        val originX = lastHitX
        val originY = lastHitY
        val prevX = if (prevHitX.isNaN()) originX else prevHitX
        val prevY = if (prevHitY.isNaN()) originY else prevHitY
        val keyUnit = trailKeyUnit(keyWidth, keyHeight)
        val seg = buildMeteorCurve(prevX, prevY, originX, originY, centerX, centerY)
        val batch = HitBatch(
            particles, effective, now, life,
            centerX, centerY, originX, originY, keyUnit
        ).apply {
            chain = TrailChain().also { it.append(seg) }
            tint = accentColor
            expireAt = Long.MAX_VALUE   // trail 的移除时刻由淡出进度决定
            // 首段计划：落键 + 起步延迟出发，TRAIL_TRAVEL_MS 走完
            segPlanStart.add(now + TRAIL_START_DELAY_MS)
            segPlanDur.add(TRAIL_TRAVEL_MS / speedFactor)
        }
        batches.addLast(batch)
        if (batches.size > MAX_BATCHES) batches.removeFirst()
    }

    /**
     * 把本次按键落点追加为活跃 trail 批次的新轨迹段。
     * 新段三点 =（上一段起点, 上一段终点, 本次落点），段间切线连续；
     * 新段计划固定 TRAIL_TRAVEL_MS 走完（与首段节奏一致），
     * 若批次正在淡出，取消淡出让龙继续追。
     */
    private fun appendTrailSegment(
        batch: HitBatch,
        centerX: Float,
        centerY: Float,
        keyWidth: Float,
        keyHeight: Float,
        now: Long
    ) {
        val chain = batch.chain ?: return
        val seg = buildMeteorCurve(batch.trailPrevX, batch.trailPrevY, batch.lastX, batch.lastY, centerX, centerY)
        chain.append(seg)
        batch.segPlanStart.add(now + TRAIL_START_DELAY_MS)
        batch.segPlanDur.add(TRAIL_TRAVEL_MS / speedFactor)
        batch.trailPrevX = batch.lastX
        batch.trailPrevY = batch.lastY
        batch.lastX = centerX
        batch.lastY = centerY
        batch.keyUnit = trailKeyUnit(keyWidth, keyHeight)
        // 随机光效色时每次按键都换了主色，龙也随之整条换色
        batch.tint = accentColor
        val tail = (batch.headDist - batch.keyUnit * METEOR_TAIL_KEY_WIDTHS).coerceAtLeast(0f)
        val (discarded, offset) = chain.trimHistory(tail, MAX_TRAIL_SEGMENTS)
        if (discarded > 0) {
            batch.segPlanStart.subList(0, discarded).clear()
            batch.segPlanDur.subList(0, discarded).clear()
            batch.headDist = (batch.headDist - offset).coerceAtLeast(0f)
        }
        if (batch.reachEndAt >= 0) batch.lastMoveAt = now
        batch.reachEndAt = -1L
        batch.fadeStartAt = -1L
        batch.expireAt = Long.MAX_VALUE
    }

    /**
     * 用三个落点拟合一段三次贝塞尔并等距采样。
     * 起点切线沿「上上次 → 上次」方向，终点切线沿「上次 → 本次」方向，
     * 相邻两段的切线因此在共用落点处连续，连续按键就不会出现折角。
     */
    private fun buildMeteorCurve(
        prevX: Float,
        prevY: Float,
        originX: Float,
        originY: Float,
        endX: Float,
        endY: Float
    ): MeteorCurve {
        val segX = endX - originX
        val segY = endY - originY
        val segLen = hypot(segX, segY)
        val beforeX = originX - prevX
        val beforeY = originY - prevY
        val beforeLen = hypot(beforeX, beforeY)

        // 起点控制点：沿上一段方向伸出；第一次按键时退化到起点
        var c1x = originX
        var c1y = originY
        if (beforeLen > 0.5f && segLen > 0.5f) {
            val reach = min(beforeLen, segLen) * CURVE_CONTROL_RATIO
            c1x = originX + beforeX / beforeLen * reach
            c1y = originY + beforeY / beforeLen * reach
        }
        // 终点控制点：沿本段方向回退，保证与下一段起始切线衔接
        val c2x = endX - segX * CURVE_CONTROL_RATIO
        val c2y = endY - segY * CURVE_CONTROL_RATIO

        val xs = FloatArray(METEOR_CURVE_SAMPLES + 1)
        val ys = FloatArray(METEOR_CURVE_SAMPLES + 1)
        val distances = FloatArray(METEOR_CURVE_SAMPLES + 1)
        var lastX = originX
        var lastY = originY
        var total = 0f
        for (i in 0..METEOR_CURVE_SAMPLES) {
            val u = i / METEOR_CURVE_SAMPLES.toFloat()
            val v = 1f - u
            val b0 = v * v * v
            val b1 = 3f * v * v * u
            val b2 = 3f * v * u * u
            val b3 = u * u * u
            val x = b0 * originX + b1 * c1x + b2 * c2x + b3 * endX
            val y = b0 * originY + b1 * c1y + b2 * c2y + b3 * endY
            if (i > 0) total += hypot(x - lastX, y - lastY)
            xs[i] = x
            ys[i] = y
            distances[i] = total
            lastX = x
            lastY = y
        }
        return MeteorCurve(xs, ys, distances)
    }

    /** Generate a bounded sample of glyphs from an accepted editor commit. */
    fun onCommitText(text: String) {
        if (width <= 0 || height <= 0 || Color.alpha(accentColor) == 0) return
        val glyphs = landedGlyphs(text)
        if (glyphs.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val sp = landedSpeedFactor.coerceIn(0.3f, 3f)
        val life = (LANDED_LIFE_MS / sp).toLong()
        val r = Random(now.toInt() xor glyphs.first().hashCode())
        val kbH = height.toFloat()
        val size = (kbH * 0.11f * landedSizeFactor.coerceIn(0.4f, 2f)).coerceIn(20f, 160f)
        val originY = kbH * 0.55f
        val originX = width * 0.5f
        val spreadX = width * 0.34f
        val travel = kbH * 0.55f

        val particles = glyphs.map { glyph ->
            val baseX = originX + (r.nextFloat() - 0.5f) * spreadX
            val baseY = originY + (r.nextFloat() - 0.5f) * kbH * 0.10f
            // 沿主方向给速度，垂直方向加一点随机抖动，形成自然飘散。
            val jitter = (r.nextFloat() - 0.5f) * travel * 0.42f
            val (vx, vy) = when (landedDirection) {
                LandedDirection.UP -> jitter to -travel * (0.7f + r.nextFloat() * 0.5f)
                LandedDirection.DOWN -> jitter to travel * (0.7f + r.nextFloat() * 0.5f)
                LandedDirection.LEFT -> -travel * (0.7f + r.nextFloat() * 0.5f) to jitter
                LandedDirection.RIGHT -> travel * (0.7f + r.nextFloat() * 0.5f) to jitter
            }
            LandedParticle(
                glyph = glyph,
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
                // 星尘：稍大的星点向上飘散（半径 0.03~0.07 × scale，比原先的 0.02~0.05 明显一点）
                val count = (16 * density).toInt()
                (0 until count).map {
                    p(
                        cx + (r.nextFloat() - 0.5f) * kw,
                        cy + (r.nextFloat() - 0.5f) * kh,
                        (r.nextFloat() - 0.5f) * scale * 0.5f,
                        -scale * (0.3f + r.nextFloat() * 0.7f),
                        scale * (0.03f + r.nextFloat() * 0.04f)
                    )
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

            KeyEffectStyle.METEOR, KeyEffectStyle.DRAGON -> {
                // 星轨 / 龙游：单个粒子代表头部，实际轨迹由各自的 draw* 绘制
                listOf(p(cx, cy, 0f, 0f, scale * 0.16f))
            }

            KeyEffectStyle.ARC, KeyEffectStyle.OFF, KeyEffectStyle.RANDOM -> emptyList()
        }
    }

    private fun scheduleFrame(at: Long = NEXT_VSYNC) {
        if (!isAttachedToWindow || at >= scheduledFrameAt) return
        val clock = Choreographer.getInstance()
        if (scheduledFrameAt != NO_FRAME) clock.removeFrameCallback(this)
        scheduledFrameAt = at
        if (at == NEXT_VSYNC) clock.postFrameCallback(this)
        else clock.postFrameCallbackDelayed(this, (at - SystemClock.uptimeMillis()).coerceAtLeast(0L))
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduledFrameAt = NO_FRAME
        val now = SystemClock.uptimeMillis()
        var nextFrame = NO_FRAME
        val iter = batches.iterator()
        while (iter.hasNext()) {
            val batch = iter.next()
            val chain = batch.chain
            val next = when {
                batch.arcNodes != null -> advanceArc(batch, now)
                chain != null -> advanceTrail(batch, chain, now)
                else -> NEXT_VSYNC
            }
            if (now >= batch.expireAt) iter.remove() else nextFrame = minOf(nextFrame, next)
        }
        val landedIter = landedBatches.iterator()
        while (landedIter.hasNext()) {
            val batch = landedIter.next()
            if (now - batch.bornAt >= batch.durationMs) landedIter.remove() else nextFrame = NEXT_VSYNC
        }
        if (nextFrame != NO_FRAME) {
            visibility = VISIBLE
            invalidate()
            scheduleFrame(nextFrame)
        } else {
            visibility = INVISIBLE
        }
    }

    /**
     * trail 批次的逐帧推进：龙头目标位置由「每段计划行进」驱动——
     * 每段固定 [TRAIL_TRAVEL_MS] 毫秒（smoothstep，起步慢靠站慢）走完自己那段，
     * 因此 AB、BC 任何相邻两键之间的行进节奏都与上一版单段一致；
     * 快速连按导致龙头落后于计划时，按 [TRAIL_CATCH_UP_MS] 的收敛节奏加速追上，
     * 既不瞬移也不会永远追不上。到达链尾（最新落点）后原地等待 [TRAIL_IDLE_MS]，
     * 期间落新键会继续追（见 appendTrailSegment），等满仍无新落点才开始淡出。
     */
    private fun advanceTrail(batch: HitBatch, chain: TrailChain, now: Long): Long {
        // 帧间隔上限 100ms：长时间掉帧（切后台等）不让龙头瞬移
        val dt = (now - batch.lastMoveAt).coerceAtMost(100L)
        batch.lastMoveAt = now
        if (batch.fadeStartAt >= 0) return NEXT_VSYNC
        if (batch.reachEndAt < 0) {
            val last = batch.segPlanStart.lastIndex
            val start = batch.segPlanStart[last]
            if (now < start && batch.headDist >= chain.startAt(last)) return start
            val plan = trailPlanDist(batch, now)
            val gap = plan - batch.headDist
            if (gap > 0f) {
                val step = maxOf(gap * dt / TRAIL_CATCH_UP_MS, batch.keyUnit / 1000f * dt)
                batch.headDist = (batch.headDist + step).coerceAtMost(plan)
            }
            if (batch.headDist < chain.length - 0.5f) return NEXT_VSYNC
            batch.headDist = chain.length
            batch.reachEndAt = now
        }
        val fadeAt = batch.reachEndAt + batch.idleMs
        if (now < fadeAt) return fadeAt
        batch.fadeStartAt = fadeAt
        batch.expireAt = fadeAt + batch.fadeMs
        return NEXT_VSYNC
    }

    /**
     * 龙头在 now 时刻的「计划弧长」：取最近一段已到出发时间的轨迹段，
     * 段内用 smoothstep（与上一版同款缓动）从段起点推进到段终点。
     * 全部段尚未出发时返回 0。
     */
    private fun trailPlanDist(batch: HitBatch, now: Long): Float {
        val chain = batch.chain ?: return 0f
        var idx = -1
        for (i in batch.segPlanStart.indices) {
            if (batch.segPlanStart[i] <= now) idx = i else break
        }
        if (idx < 0) return 0f
        val dur = batch.segPlanDur[idx].coerceAtLeast(1f)
        val u = ((now - batch.segPlanStart[idx]) / dur).coerceIn(0f, 1f)
        val eased = u * u * (3f - 2f * u)
        return chain.startAt(idx) + eased * chain.lengthAt(idx)
    }

    /** trail 批次当前淡出系数：未开始淡出为 1，淡出完成后为 0 */
    private fun trailFade(batch: HitBatch, now: Long): Float =
        if (batch.fadeStartAt < 0) {
            1f
        } else {
            (1f - (now - batch.fadeStartAt) / batch.fadeMs.toFloat()).coerceIn(0f, 1f)
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        for (batch in batches) {
            when (batch.style) {
                // trail 样式：位置/淡出由 advanceTrail 维护，直接画
                KeyEffectStyle.METEOR -> drawMeteor(canvas, batch, now)
                KeyEffectStyle.DRAGON -> drawDragonSwim(canvas, batch, now)
                KeyEffectStyle.ARC -> drawArc(canvas, batch, now)
                else -> {
                    val elapsed = now - batch.bornAt
                    val t = (elapsed.toFloat() / batch.durationMs).coerceIn(0f, 1f)
                    val alpha = ((1f - t) * 255f).toInt().coerceIn(0, 255)
                    when (batch.style) {
                        KeyEffectStyle.RIPPLE -> drawRipple(canvas, batch, t, alpha)
                        KeyEffectStyle.TWINKLE -> drawTwinkle(canvas, batch, t, alpha)
                        KeyEffectStyle.HEARTBEAT -> drawHearts(canvas, batch, t, alpha)
                        else -> drawParticles(canvas, batch, t, alpha)
                    }
                }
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
            canvas.drawText(p.glyph, 0f, paint.textSize * 0.35f, paint)
            canvas.restore()
        }
    }

    private fun particleEase(t: Float): Float = 1f - (1f - t) * (1f - t)

    private fun modulatedAlpha(color: Int, alpha: Int): Int = (Color.alpha(color) * alpha + 127) / 255

    private fun colorAlpha(base: Int, alpha: Int): Int =
        Color.argb(modulatedAlpha(base, alpha), Color.red(base), Color.green(base), Color.blue(base))

    private fun drawParticles(canvas: Canvas, batch: HitBatch, t: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        val ease = particleEase(t)
        val a = (alpha * (1f - t * 0.3f)).toInt().coerceIn(0, 255)
        for (p in batch.particles) {
            val x = p.x + p.vx * ease
            val y = p.y + p.vy * ease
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
        val ease = particleEase(t)
        for (p in batch.particles) {
            val x = p.x + p.vx * ease
            val y = p.y + p.vy * ease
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

    /**
     * 星轨：保留原来的流星观感（渐变尾焰 + 发光头部），
     * 拖尾同样按 4 个普通键宽封顶，沿轨迹链飞行；到达最新落点后等待新落点，
     * 等满仍无新键才整体淡出，期间新按键会让流星继续追。
     */
    private fun drawMeteor(canvas: Canvas, batch: HitBatch, now: Long) {
        val p = batch.particles.first()
        val chain = batch.chain ?: return
        if (chain.length < MIN_TRAIL_LENGTH) return

        val fade = trailFade(batch, now)
        if (fade <= 0f) return

        val headDist = batch.headDist
        // 拖尾长度上限：4 个普通键宽；不足 4 键宽的距离整段都是尾焰
        val tailDist = (headDist - batch.keyUnit * METEOR_TAIL_KEY_WIDTHS).coerceAtLeast(0f)
        val tailLength = headDist - tailDist
        if (tailLength < 1f) return

        chain.pointAt(tailDist, scratchTail)
        chain.pointAt(headDist, scratchHead)
        val baseAlpha = (255f * fade).toInt().coerceIn(0, 255)
        val width = max(3f, p.size * 0.55f)
        val color = p.color

        // 尾焰沿曲线采样后连成路径，用「透明 → 亮色」的渐变描边
        val segments = (tailLength / 6f).toInt().coerceIn(8, 48)
        dragonDetailPath.reset()
        dragonDetailPath.moveTo(scratchTail[0], scratchTail[1])
        for (i in 1..segments) {
            chain.pointAt(tailDist + tailLength * i / segments, scratchPoint)
            dragonDetailPath.lineTo(scratchPoint[0], scratchPoint[1])
        }
        strokePaint.shader = null
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeWidth = width
        strokePaint.alpha = 255
        strokePaint.shader = LinearGradient(
            scratchTail[0], scratchTail[1], scratchHead[0], scratchHead[1],
            colorAlpha(color, 0),
            colorAlpha(color, baseAlpha),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(dragonDetailPath, strokePaint)
        strokePaint.shader = null

        // 外圈光晕 + 白色核心，像一颗流星头
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = colorAlpha(color, (baseAlpha * 0.3f).toInt().coerceIn(0, 255))
        canvas.drawCircle(scratchHead[0], scratchHead[1], width * 1.35f, paint)
        paint.color = colorAlpha(Color.WHITE, modulatedAlpha(color, (baseAlpha * 0.9f).toInt()))
        canvas.drawCircle(scratchHead[0], scratchHead[1], width * 0.45f, paint)
    }

    /**
     * 以指定点为旋转轴绘制素材的一个纵向区段（龙骨架的一节）。
     *
     * `offsetX/offsetY` 是区段中心相对旋转轴的偏移（先按未旋转坐标计算），
     * `srcTop/srcBottom` 是素材内绘制区段的上下边界，用于骨架分段蒙皮。
     */
    private fun drawTintedBitmapPivot(
        canvas: Canvas,
        bitmap: Bitmap,
        pivotX: Float,
        pivotY: Float,
        rotationDeg: Float,
        offsetX: Float,
        offsetY: Float,
        halfWidth: Float,
        halfHeight: Float,
        color: Int,
        alpha: Int,
        srcTop: Int = 0,
        srcBottom: Int = bitmap.height,
        flip: Boolean = false
    ) {
        if (alpha <= 0 || halfWidth <= 0f || halfHeight <= 0f) return
        val argb = colorAlpha(color, alpha)
        if (cachedBitmapFilterColor != argb) {
            bitmapPaint.colorFilter = PorterDuffColorFilter(argb, PorterDuff.Mode.SRC_IN)
            cachedBitmapFilterColor = argb
        }
        bitmapPaint.alpha = 255
        bitmapSrcRect.set(0, srcTop, bitmap.width, srcBottom)
        bitmapDstRect.set(
            offsetX - halfWidth,
            offsetY - halfHeight,
            offsetX + halfWidth,
            offsetY + halfHeight
        )
        canvas.save()
        canvas.translate(pivotX, pivotY)
        canvas.rotate(rotationDeg)
        if (flip) canvas.scale(-1f, 1f)
        canvas.drawBitmap(bitmap, bitmapSrcRect, bitmapDstRect, bitmapPaint)
        canvas.restore()
    }

    /**
     * 电弧：借鉴网页 Canvas 闪电算法——每次落键为最近四个按键的折线
     * 生成一批「形状固定、生命值衰减」的闪电对象，绘制时按生命值
     * 叠四层色带（宽晕 → 提亮中层 → 白芯 → 细白芯），并随时间轻微闪烁；
     * 分支是独立对象，衰减更快、更细更淡。颜色跟随当前光效颜色。
     */
    private fun drawArc(canvas: Canvas, batch: HitBatch, now: Long) {
        val bolts = batch.arcBolts ?: return
        if (bolts.isEmpty()) return
        val color = batch.tint
        val baseWidth = max(2.5f, batch.keyUnit * ARC_BOLT_WIDTH_RATIO)
        val flicker = 0.85f + 0.15f * sin(now * 0.03f)
        for (bolt in bolts) drawLightningBolt(canvas, bolt, color, baseWidth, flicker, 1f)
    }

    /** 递归绘制一条闪电及其全部支线；主闪电两端补一点电光落点。 */
    private fun drawLightningBolt(
        canvas: Canvas,
        bolt: LightningBolt,
        color: Int,
        baseWidth: Float,
        flicker: Float,
        widthScale: Float
    ) {
        strokeBoltPath(canvas, bolt.path, color, bolt.life, flicker, baseWidth, widthScale)
        if (widthScale == 1f && bolt.life > 0f) {
            // 端点亮斑，增强「电流落点」的感觉
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = colorAlpha(color, (bolt.life * flicker * 0.4f * 255f).toInt().coerceIn(0, 255))
            val r = baseWidth * 1.2f
            canvas.drawCircle(bolt.startX, bolt.startY, r, paint)
            canvas.drawCircle(bolt.endX, bolt.endY, r, paint)
        }
        for (branch in bolt.branches) {
            drawLightningBolt(canvas, branch, color, baseWidth, flicker, widthScale * 0.5f)
        }
    }

    /** 按网页版闪电的四层色带描边：宽晕 → 提亮中层 → 白芯 → 细白芯 */
    private fun strokeBoltPath(
        canvas: Canvas,
        path: Path,
        color: Int,
        life: Float,
        flicker: Float,
        baseWidth: Float,
        widthScale: Float
    ) {
        val a = (life * flicker * 255f).toInt().coerceIn(0, 255)
        if (a <= 0) return
        strokePaint.shader = null
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.ROUND
        val pale = lightenColor(color, 0.55f)
        // (宽度倍率, alpha 倍率)：与网页版 layers 一致
        val paleAlpha = modulatedAlpha(pale, (a * 0.22f).toInt().coerceIn(0, 255))
        val whiteCore = modulatedAlpha(color, (a * 0.55f).toInt().coerceIn(0, 255))
        strokePaint.color = colorAlpha(color, (a * 0.06f).toInt().coerceIn(0, 255))
        strokePaint.strokeWidth = baseWidth * 4f * widthScale
        canvas.drawPath(path, strokePaint)
        strokePaint.color = colorAlpha(pale, paleAlpha)
        strokePaint.strokeWidth = baseWidth * 2f * widthScale
        canvas.drawPath(path, strokePaint)
        strokePaint.color = colorAlpha(Color.WHITE, whiteCore)
        strokePaint.strokeWidth = baseWidth * widthScale
        canvas.drawPath(path, strokePaint)
        strokePaint.color = colorAlpha(Color.WHITE, a)
        strokePaint.strokeWidth = baseWidth * 0.45f * widthScale
        canvas.drawPath(path, strokePaint)
    }

    /** 把颜色向白色提亮 ratio（0 = 原色，1 = 全白） */
    private fun lightenColor(color: Int, ratio: Float): Int {
        fun mix(c: Int) = (c + (255 - c) * ratio).toInt().coerceIn(0, 255)
        return Color.argb(255, mix(Color.red(color)), mix(Color.green(color)), mix(Color.blue(color)))
    }

    /**
     * 龙游：骨架分段蒙皮动画。
     *
     * 把龙素材沿身体切成若干节骨头（对应关节截图上的红点），
     * 龙头关节固定在轨迹链的当前点上，后面每节骨头按弧长依次取链上
     * 更靠后的位置与局部切线，所以路径一弯，龙身就跟着弯曲——
     * 像蛇一样真正「游」过按键轨迹，而不是整条硬邦邦地平移。
     * 每节再叠加沿弧长传播的正弦摆角，越靠尾部摆幅越大。
     * 轨迹还不长时，越界的骨头收拢在链头，像龙正从按键里钻出来。
     */
    private fun drawDragonSwim(canvas: Canvas, batch: HitBatch, now: Long) {
        val bitmap = dragonBitmap ?: return
        val chain = batch.chain ?: return
        if (chain.length < MIN_TRAIL_LENGTH) return
        val fade = trailFade(batch, now)
        if (fade <= 0f) return

        val destHeight = max(DRAGON_BITMAP_MIN_H, batch.keyUnit * DRAGON_BITMAP_KEY_HEIGHTS)
        val destWidth = destHeight * bitmap.width.toFloat() / bitmap.height.toFloat()
        val alpha = (255f * fade).toInt().coerceIn(0, 255)

        // 从尾骨画到头骨：后画的盖在上面，龙头永远在最上层
        for (i in DRAGON_BONES - 1 downTo 0) {
            // 这节骨头的关节距龙头的弧长（按关节比例表切分）
            val boneStart = DRAGON_JOINTS[i] * destHeight
            val d = (batch.headDist - boneStart).coerceAtLeast(0f)
            chain.pointAt(d, scratchHead)
            chain.tangentAt(d, scratchPoint)
            val rotation = atan2(scratchPoint[1].toDouble(), scratchPoint[0].toDouble())
                .toFloat() * 180f / PI_F + 90f
            // 摆动：头部幅度小保持稳定，尾部幅度大；相位沿弧长传播，
            // 龙往前游时波峰自然向尾端滚动
            val swayT = i / DRAGON_BONES.toFloat()
            val phase = d * DRAGON_SWAY_PHASE_RATIO
            val swayDeg = sin(now * 0.001f * DRAGON_SWAY_SPEED_LOW + phase) *
                DRAGON_SWAY_DEG_LOW * (0.25f + 0.75f * swayT) +
                sin(now * 0.001f * DRAGON_SWAY_SPEED_HIGH + phase * 1.7f) *
                DRAGON_SWAY_DEG_HIGH * swayT

            // 素材带：按关节比例取位图的一段，两端各留一点重叠补旋转缝隙
            val srcTopFull = DRAGON_JOINTS[i] * bitmap.height
            val srcBottomFull = DRAGON_JOINTS[i + 1] * bitmap.height
            val srcOverlap = (srcBottomFull - srcTopFull) * DRAGON_SEG_OVERLAP
            val srcTop = (srcTopFull - srcOverlap).toInt().coerceAtLeast(0)
            val srcBottom = (srcBottomFull + srcOverlap).toInt().coerceAtMost(bitmap.height)
            val bandHeight = destHeight * (srcBottom - srcTop) / bitmap.height
            val topOverlap = destHeight * (srcTopFull - srcTop) / bitmap.height

            drawTintedBitmapPivot(
                canvas, bitmap,
                pivotX = scratchHead[0],
                pivotY = scratchHead[1],
                rotationDeg = rotation + swayDeg,
                offsetX = 0f,
                offsetY = bandHeight * 0.5f - topOverlap,
                halfWidth = destWidth * 0.5f,
                halfHeight = bandHeight * 0.5f,
                color = batch.tint,
                alpha = alpha,
                srcTop = srcTop,
                srcBottom = srcBottom
            )
        }
    }

    private fun Float.toDegrees(): Float = (this * 180f / PI_F)

    private enum class CharCategory { None, Han, Alpha, Symbol }

    private fun landedGlyphs(text: String): List<String> {
        val glyphs = ArrayList<String>(MAX_LANDED_GLYPHS)
        var start = 0
        var scanned = 0
        while (start < text.length && scanned < MAX_LANDED_SCAN && glyphs.size < MAX_LANDED_GLYPHS) {
            val codePoint = Character.codePointAt(text, start)
            val end = start + Character.charCount(codePoint)
            val allowed = when (classifyChar(codePoint)) {
                CharCategory.Han -> landedAllowHan
                CharCategory.Alpha -> landedAllowAlpha
                CharCategory.Symbol -> landedAllowSymbol
                CharCategory.None -> false
            }
            if (allowed) glyphs.add(text.substring(start, end))
            start = end
            scanned++
        }
        return glyphs
    }

    private fun classifyChar(c: Int): CharCategory {
        if (c < 0x20 || c == 0x7F) return CharCategory.None    // 控制字符
        if (c == 0x20 || c == 0x3000) return CharCategory.None // 半角/全角空格
        // Han：CJK 基本区、扩展区和兼容表意文字。
        if (c in 0x4E00..0x9FFF) return CharCategory.Han
        if (c in 0x3400..0x4DBF) return CharCategory.Han
        if (c in 0x20000..0x2A6DF) return CharCategory.Han
        if (c in 0x2A700..0x2EE5F) return CharCategory.Han
        if (c in 0x2F800..0x2FA1F || c in 0x30000..0x323AF) return CharCategory.Han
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

    /** Drop all visual state at the editor and window boundaries. */
    fun clear() {
        if (scheduledFrameAt != NO_FRAME) {
            Choreographer.getInstance().removeFrameCallback(this)
            scheduledFrameAt = NO_FRAME
        }
        batches.clear()
        landedBatches.clear()
        lastHitX = Float.NaN
        lastHitY = Float.NaN
        prevHitX = Float.NaN
        prevHitY = Float.NaN
        visibility = INVISIBLE
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val NEXT_VSYNC = 0L
        private const val NO_FRAME = Long.MAX_VALUE
        private const val MIN_TRAIL_LENGTH = 2f
        private const val PI_F = 3.1415927f
        private const val BASE_LIFE_MS = 720L
        private const val MAX_BATCHES = 12
        /** 星轨 / 龙游粒子寿命标尺（仅用于粒子尺寸/相位，行进与淡出走 trail 常量） */
        private const val METEOR_LIFE_MS = 1000L
        /** trail 起步延迟：落键后先停一下再出发（与上一版一致） */
        private const val TRAIL_START_DELAY_MS = 80L
        /** trail 每段轨迹的计划行进时长：与上一版「600ms smoothstep 走完一段」同款节奏 */
        private const val TRAIL_TRAVEL_MS = 600f
        /** trail 龙头落后于计划时的追赶收敛时间（毫秒）：越小追得越急 */
        private const val TRAIL_CATCH_UP_MS = 220f
        /** trail 抵达最新落点后等待新落点的时间，超时才开始淡出 */
        private const val TRAIL_IDLE_MS = 500L
        /** trail 淡出时长 */
        private const val TRAIL_FADE_MS = 450L
        /** 电弧折线最多连接最近四个按键；极近的重复按键视为同一点 */
        private const val MAX_ARC_NODES = 4
        private const val ARC_NODE_MIN_DIST = 8f
        private const val MIN_ARC_SEGMENT_PX = 4f
        /** 闪电主线宽度基准（占普通键宽比例），四层色带按 4/2/1/0.45 倍展开 */
        private const val ARC_BOLT_WIDTH_RATIO = 0.05f
        /** 拖尾长度上限（普通键宽的倍数）：超过这个距离的跳跃，拖尾也不会再拉长 */
        private const val METEOR_TAIL_KEY_WIDTHS = 4f
        private const val MAX_TRAIL_SEGMENTS = 32
        /** 贝塞尔曲线采样段数，越大拐角越顺、开销越大 */
        private const val METEOR_CURVE_SAMPLES = 40
        /** 控制点相对段长的比例，0.35 左右拐角圆弧自然且不会甩出去 */
        private const val CURVE_CONTROL_RATIO = 0.35f
        /** 龙素材尺寸：至少 96dp 高，常规按 4.4 个键宽放大 */
        private const val DRAGON_BITMAP_MIN_H = 96f
        private const val DRAGON_BITMAP_KEY_HEIGHTS = 4.4f
        /**
         * 龙骨架关节比例表（0 = 龙头顶，1 = 尾尖），对应关节截图上的红点：
         * 头部一节偏大，身体与尾巴逐节变短，观感接近截图的骨架划分
         */
        private val DRAGON_JOINTS = floatArrayOf(0f, 0.24f, 0.44f, 0.62f, 0.80f, 1f)
        private val DRAGON_BONES = DRAGON_JOINTS.size - 1
        /** 相邻骨头在素材上多切一点重叠，旋转错开时不露缝 */
        private const val DRAGON_SEG_OVERLAP = 0.35f
        /** 龙身摆动：头部幅度小，尾部幅度大；低频大摆 + 高频小摆更像游动 */
        private const val DRAGON_SWAY_DEG_LOW = 10f
        private const val DRAGON_SWAY_DEG_HIGH = 4f
        private const val DRAGON_SWAY_SPEED_LOW = 2.1f
        private const val DRAGON_SWAY_SPEED_HIGH = 4.7f
        private const val DRAGON_SWAY_PHASE_RATIO = 0.012f

        private const val LANDED_LIFE_MS = 1200L
        private const val MAX_LANDED_BATCHES = 4
        private const val MAX_LANDED_GLYPHS = 16
        private const val MAX_LANDED_SCAN = 512
    }
}
