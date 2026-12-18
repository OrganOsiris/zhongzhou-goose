/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 特效包格式错误，消息直接展示给用户。 */
class EffectFormatException(message: String) : IllegalArgumentException(message)

/** 一个可由用户导入的特效包（单个 JSON 文件）。 */
data class EffectPackage(
    val id: String,
    val name: String,
    val description: String,
    val rules: List<EffectRuleSpec>
)

sealed interface EffectRuleSpec {
    val event: String
}

data class CurveSpec(
    val type: String,
    val damping: Float,
    val freq: Float,
    val amplitude: Float
)

data class ChannelSpec(
    val factor: Float,
    val shareX: Float = 1f,
    val shareY: Float = 0f,
    val min: Float? = null,
    val axis: String? = null
)

/** 作用于按键 / 候选窗等宿主的形变规则。 */
data class TransformRuleSpec(
    override val event: String,
    val durationMs: Long,
    val curve: CurveSpec,
    val scaleX: ChannelSpec?,
    val scaleY: ChannelSpec?,
    val skewX: ChannelSpec?,
    val skewY: ChannelSpec?,
    val tiltMaxDeg: Float,
    val minAxisDp: Float,
    val axisPolicy: String,
    val intensityRefFactor: Float,
    val intensityMin: Float,
    val intensityMax: Float,
    val durationFactor: Float
) : EffectRuleSpec

data class ColorSpec(
    val base: String = "accent",
    val value: Float = 1f,
    val sat: Float = 1f,
    val hue: Float = 0f,
    val alpha: Float = 1f
)

data class GradientStop(val offset: Float, val color: ColorSpec)

sealed interface PaintSpec

data class SolidPaint(val color: ColorSpec) : PaintSpec

data class LinearGradientPaint(
    val stops: List<GradientStop>
) : PaintSpec

data class RadialGradientPaint(
    val cx: Float,
    val cy: Float,
    val r: Float,
    val stops: List<GradientStop>
) : PaintSpec

data class ProfilePoint(val u: Float, val w: Float)

data class TrailMotionSpec(
    val maxTailKeyUnits: Float,
    val travelMs: Float,
    val startDelayMs: Long,
    val catchUpMs: Float,
    val idleMs: Long,
    val fadeMs: Long,
    val curveControl: Float,
    val minSegmentPx: Float,
    val maxSegments: Int,
    val curveSamples: Int
)

data class TrailBodySpec(
    val sizeFactor: Float,
    val maxWidthFactor: Float,
    val minHalfWidthPx: Float,
    val sampleStepPx: Float,
    val maxSamples: Int,
    val minSteps: Int,
    val waveAmplitude: Float,
    val waveCycles: Float,
    val widthProfile: List<ProfilePoint>
)

data class ScaleOscSpec(
    val base: Float,
    val amp: Float,
    val indexFreq: Float,
    val timeFreq: Float
)

sealed interface TrailLayerSpec

data class CenterlineStrokeLayer(
    val width: Float,
    val minWidthPx: Float,
    val cap: String,
    val gradient: LinearGradientPaint
) : TrailLayerSpec

data class BodyFillLayer(
    val gradient: LinearGradientPaint
) : TrailLayerSpec

data class FramePathLayer(
    val at: String,
    val u: Float?,
    val unit: String,
    val path: String,
    val fill: PaintSpec?,
    val stroke: PaintSpec?,
    val strokeWidth: Float,
    val minStrokePx: Float,
    val cap: String,
    val minMaxWidthPx: Float
) : TrailLayerSpec

data class RepeatPathLayer(
    val us: List<Float>?,
    val from: Float,
    val to: Float,
    val count: Int,
    val unit: String,
    val path: String,
    val fill: PaintSpec?,
    val stroke: PaintSpec?,
    val strokeWidth: Float,
    val minStrokePx: Float,
    val cap: String,
    val clipToBody: Boolean,
    val minMaxWidthPx: Float,
    val scale: Float,
    val scaleOsc: ScaleOscSpec?
) : TrailLayerSpec

sealed interface ShapeLayerSpec

data class PathShape(
    val path: String,
    val fill: PaintSpec?,
    val stroke: PaintSpec?,
    val strokeWidth: Float,
    val cap: String
) : ShapeLayerSpec

data class CircleShape(
    val cx: Float,
    val cy: Float,
    val r: Float,
    val fill: PaintSpec
) : ShapeLayerSpec

data class GroupShape(
    val scale: Float,
    val translateX: Float,
    val translateY: Float,
    val rotate: Float,
    val children: List<ShapeLayerSpec>
) : ShapeLayerSpec

data class HeadFrameLayer(
    val sizeFactor: Float,
    val minPx: Float,
    val layers: List<ShapeLayerSpec>
) : TrailLayerSpec

data class TrailRuleSpec(
    override val event: String,
    val motion: TrailMotionSpec,
    val body: TrailBodySpec,
    val layers: List<TrailLayerSpec>
) : EffectRuleSpec

/** 按键粒子特效（指尖生花、星尘、水花、涟漪、零零星星、心有灵犀、字粒四散）。 */
data class ParticleRuleSpec(
    override val event: String,
    val durationMs: Long,
    val count: Int,
    val spawnWidthFactor: Float,
    val spawnHeightFactor: Float,
    val motionType: String,
    val evenAngles: Boolean,
    val angleOffsetDeg: Float,
    val angleRangeDeg: Float,
    val angleJitterDeg: Float,
    val speedMin: Float,
    val speedMax: Float,
    val yFactor: Float,
    val vxMin: Float,
    val vxMax: Float,
    val vyMin: Float,
    val vyMax: Float,
    val sizeMin: Float,
    val sizeMax: Float,
    val initialAngle: String,
    val spinMin: Float,
    val spinMax: Float,
    val renderKind: String,
    val aspect: Float,
    val shrink: Float,
    val alphaExtraDecay: Float,
    val ringInnerScale: Float,
    val ringStrokeFactor: Float,
    val minStrokePx: Float,
    val pulseCycles: Float,
    val pulseBase: Float,
    val pulseAmp: Float,
    val twinkleStrokeHeightFactor: Float,
    val minTwinkleStrokePx: Float,
    /**
     * 粒子飞行的速度曲线，取值见 `motion.curve`：
     * `easeOut`（默认，二次缓出，兼容既有特效）/ `easeOutBack`（冲过头再回落）/
     * `spring`（欠阻尼弹簧）/ `mixed`（每个粒子随机抽一条，让散开不再齐步走）。
     */
    val motionCurve: String,
    /** 粒子出发的错峰比例（0~0.9，乘以时长）：让一圈粒子陆续飞出而不是同时起步。 */
    val motionStagger: Float
) : EffectRuleSpec

data class ArcBoltLayerSpec(val widthScale: Float, val alpha: Float)

/** 电弧特效：折线闪电 + 递归分叉 + 多层描边。 */
data class ArcRuleSpec(
    override val event: String,
    val maxBolts: Int,
    val nodeMinDistPx: Float,
    val boltWidthRatio: Float,
    val minBoltWidthPx: Float,
    val mainDepth: Int,
    val branchDepth: Int,
    val mainJitter: Float,
    val branchJitter: Float,
    val branchProb0: Float,
    val branchProb1: Float,
    val branchAngleJitter: Float,
    val branchLenMin: Float,
    val branchLenMax: Float,
    val branchMinDepth: Int,
    val mainDecayMin: Float,
    val mainDecayMax: Float,
    val branchDecayMin: Float,
    val branchDecayMax: Float,
    val branchWidthScale: Float,
    val layers: List<ArcBoltLayerSpec>,
    val flickerBase: Float,
    val flickerAmp: Float,
    val flickerFreq: Float,
    val dotRadiusFactor: Float,
    val dotAlpha: Float
) : EffectRuleSpec

/** 落字（上屏文字飘散）特效。 */
data class LandedRuleSpec(
    override val event: String,
    val durationMs: Long,
    val speedFactor: Float,
    val maxGlyphs: Int,
    val maxScan: Int,
    val direction: String,
    val baseFontOfHeight: Float,
    val minFontPx: Float,
    val maxFontPx: Float,
    val originXFactor: Float,
    val originYFactor: Float,
    val spreadXFactor: Float,
    val jitterYFactor: Float,
    val travelFactor: Float,
    val speedMin: Float,
    val speedMax: Float,
    val jitterFactor: Float,
    val sizeMin: Float,
    val sizeMax: Float,
    val angleRangeRad: Float,
    val spinRange: Float,
    val fadeInT: Float,
    val grow: Float,
    val allowHan: Boolean,
    val allowAlpha: Boolean,
    val allowSymbol: Boolean
) : EffectRuleSpec

/** 候选窗跟随光标的平滑过渡。 */
data class FollowRuleSpec(
    override val event: String,
    val durationMs: Long
) : EffectRuleSpec

/** 工具栏与候选栏的切换动画。 */
data class ToolbarRuleSpec(
    override val event: String,
    val durationMs: Long
) : EffectRuleSpec

/** JSON 特效包解析器（宽松读取未知字段，严格校验必需字段与范围）。 */
object EffectParser {
    const val FORMAT = "fcitx-fx"
    const val VERSION = 1
    private const val MAX_RULES = 32
    private const val MAX_LAYERS = 64
    private const val MAX_DEPTH = 8
    private const val MAX_PATH_LEN = 8192

    fun parse(text: String): EffectPackage {
        if (text.length > 1024 * 1024) throw EffectFormatException("文件过大（上限 1MB）")
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
                ?: throw EffectFormatException("顶层必须是 JSON 对象")
        } catch (e: EffectFormatException) {
            throw e
        } catch (e: Exception) {
            throw EffectFormatException("不是合法的 JSON：${e.message}")
        }
        val format = root.str("format")
        if (format != FORMAT) throw EffectFormatException("format 必须是 \"$FORMAT\"")
        val version = root.num("version")?.toInt()
        if (version != VERSION) throw EffectFormatException("不支持的版本：${version ?: "缺失"}")
        val id = root.str("id")?.trim().orEmpty()
        if (id.isEmpty()) throw EffectFormatException("缺少 id")
        if (id.length > 128) throw EffectFormatException("id 过长")
        val name = root.str("name")?.trim().orEmpty()
        if (name.isEmpty()) throw EffectFormatException("缺少 name")
        val description = root.str("description").orEmpty()
        val rulesEl = root.arr("rules") ?: throw EffectFormatException("缺少 rules 数组")
        if (rulesEl.isEmpty()) throw EffectFormatException("rules 不能为空")
        if (rulesEl.size > MAX_RULES) throw EffectFormatException("rules 数量超过上限")
        val rules = rulesEl.mapIndexed { index, el ->
            val obj = el as? JsonObject
                ?: throw EffectFormatException("rules[$index] 必须是对象")
            parseRule(obj, index)
        }
        return EffectPackage(id, name, description, rules)
    }

    private fun parseRule(obj: JsonObject, index: Int): EffectRuleSpec {
        val event = obj.str("on") ?: throw EffectFormatException("rules[$index].on 缺失")
        val type = obj.str("type") ?: when (event) {
            "key.trail" -> "trail"
            else -> "transform"
        }
        return when (type) {
            "trail" -> parseTrailRule(event, obj, index)
            "transform" -> parseTransformRule(event, obj, index)
            "particle" -> parseParticleRule(event, obj, index)
            "arc" -> parseArcRule(event, obj, index)
            "landed" -> parseLandedRule(event, obj, index)
            "follow" -> FollowRuleSpec(event, durationMs = (obj.num("durationMs") ?: 120f).toLong())
            "toolbar" -> ToolbarRuleSpec(event, durationMs = (obj.num("durationMs") ?: 200f).toLong())
            else -> throw EffectFormatException("rules[$index].type 不支持：$type")
        }
    }

    private fun parseParticleRule(event: String, obj: JsonObject, index: Int): ParticleRuleSpec {
        val where = "rules[$index]"
        val motion = obj.obj("motion") ?: JsonObject(emptyMap())
        val speed = motion.obj("speed")
        val vx = motion.obj("vx")
        val vy = motion.obj("vy")
        val spawn = obj.obj("spawn")
        val size = obj.obj("size")
        val rotation = obj.obj("rotation")
        val render = obj.obj("render") ?: JsonObject(emptyMap())
        val sizeMin = size?.num("min") ?: 0.1f
        val sizeMax = size?.num("max") ?: sizeMin
        val spec = ParticleRuleSpec(
            event = event,
            durationMs = (obj.num("durationMs") ?: 720f).toLong(),
            count = (obj.num("count") ?: 1f).toInt().coerceIn(1, 256),
            spawnWidthFactor = spawn?.num("width") ?: 0f,
            spawnHeightFactor = spawn?.num("height") ?: 0f,
            motionType = motion.str("type") ?: "vector",
            evenAngles = motion.bool("even") ?: false,
            angleOffsetDeg = motion.num("angleOffset") ?: 0f,
            angleRangeDeg = motion.num("angleRange") ?: 360f,
            angleJitterDeg = motion.num("angleJitter") ?: 0f,
            speedMin = speed?.num("min") ?: motion.num("speedMin") ?: 0f,
            speedMax = speed?.num("max") ?: motion.num("speedMax") ?: 0f,
            yFactor = motion.num("yFactor") ?: 1f,
            vxMin = vx?.num("min") ?: 0f,
            vxMax = vx?.num("max") ?: 0f,
            vyMin = vy?.num("min") ?: 0f,
            vyMax = vy?.num("max") ?: 0f,
            sizeMin = sizeMin,
            sizeMax = sizeMax,
            initialAngle = rotation?.str("initial") ?: "zero",
            spinMin = rotation?.num("spinMin") ?: 0f,
            spinMax = rotation?.num("spinMax") ?: 0f,
            renderKind = render.str("kind") ?: "dot",
            aspect = render.num("aspect") ?: 0.45f,
            shrink = render.num("shrink") ?: 0.5f,
            alphaExtraDecay = render.num("alphaExtraDecay") ?: 0.3f,
            ringInnerScale = render.num("ringInnerScale") ?: 0.6f,
            ringStrokeFactor = render.num("ringStrokeFactor") ?: 0.04f,
            minStrokePx = render.num("minStrokePx") ?: 2f,
            pulseCycles = render.num("pulseCycles") ?: 3f,
            pulseBase = render.num("pulseBase") ?: 0.6f,
            pulseAmp = render.num("pulseAmp") ?: 1f,
            twinkleStrokeHeightFactor = render.num("twinkleStrokeHeightFactor") ?: 0.008f,
            minTwinkleStrokePx = render.num("minTwinkleStrokePx") ?: 1.5f,
            motionCurve = motion.str("curve") ?: "easeOut",
            motionStagger = (motion.num("stagger") ?: 0f).coerceIn(0f, 0.9f)
        )
        if (spec.durationMs <= 0L) throw EffectFormatException("$where.durationMs 必须大于 0")
        if (spec.renderKind !in setOf("petal", "dot", "ring", "twinkle", "heart", "glyph")) {
            throw EffectFormatException("$where.render.kind 不支持：${spec.renderKind}")
        }
        if (spec.motionType !in setOf("radial", "vector")) {
            throw EffectFormatException("$where.motion.type 不支持：${spec.motionType}")
        }
        if (spec.motionCurve !in setOf("easeOut", "easeOutBack", "spring", "mixed")) {
            throw EffectFormatException("$where.motion.curve 不支持：${spec.motionCurve}")
        }
        return spec
    }

    private fun parseArcRule(event: String, obj: JsonObject, index: Int): ArcRuleSpec {
        val where = "rules[$index]"
        val branch = obj.obj("branch")
        val decays = obj.obj("decay")
        val main = decays?.obj("main")
        val branchDecay = decays?.obj("branch")
        val layersArr = obj.arr("layers") ?: throw EffectFormatException("$where.layers 缺失")
        val layers = layersArr.mapIndexed { i, el ->
            val o = el as? JsonObject ?: throw EffectFormatException("$where.layers[$i] 必须是对象")
            ArcBoltLayerSpec(
                widthScale = o.num("width") ?: throw EffectFormatException("$where.layers[$i].width 缺失"),
                alpha = o.num("alpha") ?: 1f
            )
        }
        val flicker = obj.obj("flicker")
        val dot = obj.obj("dot")
        val spec = ArcRuleSpec(
            event = event,
            maxBolts = (obj.num("maxBolts") ?: 3f).toInt().coerceIn(1, 16),
            nodeMinDistPx = obj.num("nodeMinDistPx") ?: 8f,
            boltWidthRatio = obj.num("boltWidthRatio") ?: 0.05f,
            minBoltWidthPx = obj.num("minBoltWidthPx") ?: 2.5f,
            mainDepth = (obj.num("mainDepth") ?: 6f).toInt().coerceIn(1, 10),
            branchDepth = (branch?.num("depth") ?: 4f).toInt().coerceIn(1, 10),
            mainJitter = obj.num("mainJitter") ?: 0.2f,
            branchJitter = branch?.num("jitter") ?: 0.3f,
            branchProb0 = branch?.num("probLevel0") ?: 0.3f,
            branchProb1 = branch?.num("probLevel1") ?: 0.15f,
            branchAngleJitter = branch?.num("angleJitter") ?: 0.9f,
            branchLenMin = branch?.obj("length")?.num("min") ?: branch?.num("lengthMin") ?: 0.15f,
            branchLenMax = branch?.obj("length")?.num("max") ?: branch?.num("lengthMax") ?: 0.4f,
            branchMinDepth = (branch?.num("minParentDepth") ?: 2f).toInt(),
            mainDecayMin = main?.num("min") ?: 0.02f,
            mainDecayMax = main?.num("max") ?: 0.04f,
            branchDecayMin = branchDecay?.num("min") ?: 0.055f,
            branchDecayMax = branchDecay?.num("max") ?: 0.095f,
            branchWidthScale = branch?.num("widthScale") ?: 0.5f,
            layers = layers,
            flickerBase = flicker?.num("base") ?: 0.85f,
            flickerAmp = flicker?.num("amp") ?: 0.15f,
            flickerFreq = flicker?.num("freq") ?: 0.03f,
            dotRadiusFactor = dot?.num("radiusFactor") ?: 1.2f,
            dotAlpha = dot?.num("alpha") ?: 0.4f
        )
        if (spec.layers.isEmpty()) throw EffectFormatException("$where.layers 不能为空")
        if (spec.branchLenMin < 0f || spec.branchLenMax < spec.branchLenMin) {
            throw EffectFormatException("$where.branch.length 非法")
        }
        return spec
    }

    private fun parseLandedRule(event: String, obj: JsonObject, index: Int): LandedRuleSpec {
        val where = "rules[$index]"
        val spawn = obj.obj("spawn")
        val size = obj.obj("size")
        val allow = obj.obj("allow")
        val variant = obj.obj("variant")
        val fade = obj.obj("fade")
        val spec = LandedRuleSpec(
            event = event,
            durationMs = (obj.num("durationMs") ?: 1200f).toLong(),
            speedFactor = obj.num("speedFactor") ?: 1f,
            maxGlyphs = (obj.num("maxGlyphs") ?: 16f).toInt().coerceIn(1, 64),
            maxScan = (obj.num("maxScan") ?: 512f).toInt().coerceIn(1, 4096),
            direction = obj.str("direction") ?: "up",
            baseFontOfHeight = obj.num("fontOfHeight") ?: 0.11f,
            minFontPx = obj.num("minFontPx") ?: 20f,
            maxFontPx = obj.num("maxFontPx") ?: 160f,
            originXFactor = spawn?.num("originX") ?: 0.5f,
            originYFactor = spawn?.num("originY") ?: 0.55f,
            spreadXFactor = spawn?.num("spreadX") ?: 0.34f,
            jitterYFactor = spawn?.num("jitterY") ?: 0.10f,
            travelFactor = spawn?.num("travel") ?: 0.55f,
            speedMin = spawn?.num("speedMin") ?: 0.7f,
            speedMax = spawn?.num("speedMax") ?: 1.2f,
            jitterFactor = spawn?.num("jitter") ?: 0.42f,
            sizeMin = size?.num("min") ?: 0.85f,
            sizeMax = size?.num("max") ?: 1.15f,
            angleRangeRad = variant?.num("angleRange") ?: 0.5f,
            spinRange = variant?.num("spinRange") ?: 0.02f,
            fadeInT = fade?.num("in") ?: 0.15f,
            grow = fade?.num("grow") ?: 0.18f,
            allowHan = allow?.bool("han") ?: true,
            allowAlpha = allow?.bool("alpha") ?: true,
            allowSymbol = allow?.bool("symbol") ?: true
        )
        if (spec.durationMs <= 0L) throw EffectFormatException("$where.durationMs 必须大于 0")
        if (spec.direction !in setOf("up", "down", "left", "right")) {
            throw EffectFormatException("$where.direction 不支持：${spec.direction}")
        }
        if (spec.fadeInT < 0f || spec.fadeInT > 0.9f) {
            throw EffectFormatException("$where.fade.in 必须在 0~0.9 之间")
        }
        return spec
    }

    private fun parseTransformRule(event: String, obj: JsonObject, index: Int): TransformRuleSpec {
        val duration = obj.num("durationMs") ?: 320f
        if (duration <= 0f) throw EffectFormatException("rules[$index].durationMs 必须大于 0")
        val curveObj = obj.obj("curve") ?: JsonObject(emptyMap())
        val curveType = curveObj.str("type") ?: "dampedSine"
        val curve = CurveSpec(
            type = curveType,
            damping = curveObj.num("damping") ?: 4f,
            freq = curveObj.num("freq") ?: 11f,
            amplitude = curveObj.num("amplitude") ?: 0.35f
        )
        if (curve.damping < 0f || curve.freq < 0f) throw EffectFormatException("rules[$index].curve 参数非法")
        val tilt = obj.obj("tilt")
        val intensity = obj.obj("intensity")
        return TransformRuleSpec(
            event = event,
            durationMs = duration.toLong(),
            curve = curve,
            scaleX = parseChannel(obj["scaleX"], index),
            scaleY = parseChannel(obj["scaleY"], index),
            skewX = parseChannel(obj["skewX"], index),
            skewY = parseChannel(obj["skewY"], index),
            tiltMaxDeg = tilt?.num("maxDeg") ?: 0f,
            minAxisDp = obj.num("minAxisDp") ?: 1.5f,
            axisPolicy = obj.str("axisPolicy") ?: "preferX",
            intensityRefFactor = intensity?.num("refSpanFactor") ?: 0.45f,
            intensityMin = intensity?.num("min") ?: 0.35f,
            intensityMax = intensity?.num("max") ?: 1f,
            durationFactor = obj.num("durationFactor") ?: 1f
        )
    }

    private fun parseChannel(el: JsonElement?, index: Int): ChannelSpec? {
        if (el == null || el is JsonNull) return null
        val obj = el as? JsonObject ?: throw EffectFormatException("rules[$index] 通道必须是对象")
        val factor = obj.num("factor") ?: 1f
        return ChannelSpec(
            factor = factor,
            shareX = obj.num("shareX") ?: 1f,
            shareY = obj.num("shareY") ?: 0f,
            min = obj.num("min"),
            axis = obj.str("axis")
        )
    }

    private fun parseTrailRule(event: String, obj: JsonObject, index: Int): TrailRuleSpec {
        val motionObj = obj.obj("motion") ?: JsonObject(emptyMap())
        val motion = TrailMotionSpec(
            maxTailKeyUnits = motionObj.num("maxTailKeyUnits") ?: 4f,
            travelMs = motionObj.num("travelMs") ?: 600f,
            startDelayMs = (motionObj.num("startDelayMs") ?: 80f).toLong(),
            catchUpMs = motionObj.num("catchUpMs") ?: 220f,
            idleMs = (motionObj.num("idleMs") ?: 500f).toLong(),
            fadeMs = (motionObj.num("fadeMs") ?: 450f).toLong(),
            curveControl = motionObj.num("curveControl") ?: 0.35f,
            minSegmentPx = motionObj.num("minSegmentPx") ?: 2f,
            maxSegments = (motionObj.num("maxSegments") ?: 32f).toInt(),
            curveSamples = (motionObj.num("curveSamples") ?: 40f).toInt()
        )
        if (motion.travelMs <= 0f || motion.fadeMs <= 0L || motion.maxSegments < 1 ||
            motion.curveSamples < 2) {
            throw EffectFormatException("rules[$index].motion 参数非法")
        }
        val bodyObj = obj.obj("body") ?: JsonObject(emptyMap())
        val profileEl = bodyObj.arr("widthProfile") ?: JsonArray(emptyList())
        val profile = if (profileEl.isEmpty()) {
            listOf(ProfilePoint(0f, 1f), ProfilePoint(1f, 1f))
        } else {
            profileEl.mapIndexed { i, el ->
                val p = el as? JsonObject
                    ?: throw EffectFormatException("body.widthProfile[$i] 必须是对象")
                ProfilePoint(
                    u = p.num("u") ?: throw EffectFormatException("body.widthProfile[$i].u 缺失"),
                    w = p.num("w") ?: throw EffectFormatException("body.widthProfile[$i].w 缺失")
                )
            }.sortedBy { it.u }
        }
        val body = TrailBodySpec(
            sizeFactor = bodyObj.num("sizeFactor") ?: 0.16f,
            maxWidthFactor = bodyObj.num("maxWidthFactor") ?: 0.5f,
            minHalfWidthPx = bodyObj.num("minHalfWidthPx") ?: 3.5f,
            sampleStepPx = bodyObj.num("sampleStepPx") ?: 5f,
            maxSamples = (bodyObj.num("maxSamples") ?: 96f).toInt().coerceIn(16, 256),
            minSteps = (bodyObj.num("minSteps") ?: 10f).toInt().coerceIn(2, 64),
            waveAmplitude = bodyObj.num("waveAmplitude") ?: 0.34f,
            waveCycles = bodyObj.num("waveCycles") ?: 1.6f,
            widthProfile = profile
        )
        if (body.sampleStepPx <= 0f) throw EffectFormatException("body.sampleStepPx 必须大于 0")
        val layersArr = obj.arr("layers") ?: throw EffectFormatException("rules[$index].layers 缺失")
        if (layersArr.size > MAX_LAYERS) throw EffectFormatException("rules[$index].layers 过多")
        val layers = layersArr.mapIndexed { i, el ->
            val lo = el as? JsonObject ?: throw EffectFormatException("rules[$index].layers[$i] 必须是对象")
            parseTrailLayer(lo, index, i, 0)
        }
        return TrailRuleSpec(event, motion, body, layers)
    }

    private fun parseTrailLayer(obj: JsonObject, ruleIndex: Int, i: Int, depth: Int): TrailLayerSpec {
        if (depth > MAX_DEPTH) throw EffectFormatException("rules[$ruleIndex].layers[$i] 嵌套过深")
        val where = "rules[$ruleIndex].layers[$i]"
        return when (val type = obj.str("type")) {
            "centerlineStroke" -> CenterlineStrokeLayer(
                width = obj.num("width") ?: 2.6f,
                minWidthPx = obj.num("minWidthPx") ?: 0f,
                cap = obj.str("cap") ?: "round",
                gradient = parseLinearGradient(obj["gradient"], "$where.gradient")
            )
            "bodyPath" -> BodyFillLayer(
                gradient = parseLinearGradient(obj["gradient"], "$where.gradient")
            )
            "framePath" -> FramePathLayer(
                at = obj.str("at") ?: "tail",
                u = obj.num("u"),
                unit = obj.str("unit") ?: "maxWidth",
                path = requirePath(obj.str("path"), where),
                fill = parsePaint(obj["fill"]),
                stroke = parsePaint(obj["stroke"]),
                strokeWidth = obj.num("strokeWidth") ?: 0f,
                minStrokePx = obj.num("minStrokePx") ?: 0f,
                cap = obj.str("cap") ?: "round",
                minMaxWidthPx = obj.num("minMaxWidthPx") ?: 0f
            )
            "repeatPath" -> RepeatPathLayer(
                us = obj.arr("us")?.map {
                    (it as? JsonPrimitive)?.content?.toFloatOrNull()
                        ?: throw EffectFormatException("$where.us 必须是数字数组")
                },
                from = obj.num("from") ?: 0f,
                to = obj.num("to") ?: 1f,
                count = (obj.num("count") ?: 1f).toInt().coerceIn(1, 128),
                unit = obj.str("unit") ?: "width",
                path = requirePath(obj.str("path"), where),
                fill = parsePaint(obj["fill"]),
                stroke = parsePaint(obj["stroke"]),
                strokeWidth = obj.num("strokeWidth") ?: 0f,
                minStrokePx = obj.num("minStrokePx") ?: 0f,
                cap = obj.str("cap") ?: "round",
                clipToBody = obj.bool("clipToBody") ?: false,
                minMaxWidthPx = obj.num("minMaxWidthPx") ?: 0f,
                scale = obj.num("scale") ?: 1f,
                scaleOsc = obj.obj("scaleOsc")?.let { o ->
                    ScaleOscSpec(
                        base = o.num("base") ?: 0.85f,
                        amp = o.num("amp") ?: 0.4f,
                        indexFreq = o.num("indexFreq") ?: 1.7f,
                        timeFreq = o.num("timeFreq") ?: 2f
                    )
                }
            )
            "headFrame" -> HeadFrameLayer(
                sizeFactor = obj.num("sizeFactor") ?: 0.62f,
                minPx = obj.num("minPx") ?: 9f,
                layers = parseShapeLayers(obj.arr("layers"), where, depth + 1)
            )
            else -> throw EffectFormatException("$where.type 不支持：$type")
        }
    }

    private fun parseShapeLayers(arr: JsonArray?, where: String, depth: Int): List<ShapeLayerSpec> {
        if (arr == null || arr.isEmpty()) throw EffectFormatException("$where.layers 缺失")
        if (arr.size > MAX_LAYERS) throw EffectFormatException("$where.layers 过多")
        if (depth > MAX_DEPTH) throw EffectFormatException("$where 嵌套过深")
        return arr.mapIndexed { i, el ->
            val obj = el as? JsonObject ?: throw EffectFormatException("$where.layers[$i] 必须是对象")
            when (val type = obj.str("type")) {
                "path" -> PathShape(
                    path = requirePath(obj.str("path") ?: obj.str("d"), "$where.layers[$i]"),
                    fill = parsePaint(obj["fill"]),
                    stroke = parsePaint(obj["stroke"]),
                    strokeWidth = obj.num("strokeWidth") ?: 0f,
                    cap = obj.str("cap") ?: "round"
                )
                "circle" -> CircleShape(
                    cx = obj.num("cx") ?: throw EffectFormatException("$where.layers[$i].cx 缺失"),
                    cy = obj.num("cy") ?: throw EffectFormatException("$where.layers[$i].cy 缺失"),
                    r = obj.num("r") ?: throw EffectFormatException("$where.layers[$i].r 缺失"),
                    fill = parsePaint(obj["fill"])
                        ?: throw EffectFormatException("$where.layers[$i].fill 缺失")
                )
                "group" -> GroupShape(
                    scale = obj.num("scale") ?: 1f,
                    translateX = obj.num("translateX") ?: 0f,
                    translateY = obj.num("translateY") ?: 0f,
                    rotate = obj.num("rotate") ?: 0f,
                    children = parseShapeLayers(obj.arr("layers"), "$where.layers[$i]", depth + 1)
                )
                else -> throw EffectFormatException("$where.layers[$i].type 不支持：$type")
            }
        }
    }

    private fun requirePath(path: String?, where: String): String {
        if (path.isNullOrBlank()) throw EffectFormatException("$where.path 缺失")
        if (path.length > MAX_PATH_LEN) throw EffectFormatException("$where.path 过长")
        return path
    }

    private fun parseLinearGradient(el: JsonElement?, where: String): LinearGradientPaint {
        val obj = el as? JsonObject ?: throw EffectFormatException("$where 缺失")
        if (obj.str("type") != null && obj.str("type") != "linear") {
            throw EffectFormatException("$where.type 必须是 linear")
        }
        return LinearGradientPaint(parseStops(obj.arr("stops"), where))
    }

    private fun parseStops(arr: JsonArray?, where: String): List<GradientStop> {
        if (arr == null || arr.isEmpty()) throw EffectFormatException("$where.stops 缺失")
        if (arr.size > 16) throw EffectFormatException("$where.stops 过多")
        return arr.mapIndexed { i, el ->
            val o = el as? JsonObject ?: throw EffectFormatException("$where.stops[$i] 必须是对象")
            GradientStop(
                offset = o.num("offset") ?: 0f,
                color = parseColorSpec(o["color"] ?: o)
            )
        }.sortedBy { it.offset }
    }

    private fun parsePaint(el: JsonElement?): PaintSpec? {
        if (el == null || el is JsonNull) return null
        if (el !is JsonObject) return SolidPaint(parseColorSpec(el))
        return when (el.str("type")) {
            "linear" -> LinearGradientPaint(parseStops(el.arr("stops"), "paint"))
            "radial" -> RadialGradientPaint(
                cx = el.num("cx") ?: 0f,
                cy = el.num("cy") ?: 0f,
                r = el.num("r") ?: 1f,
                stops = parseStops(el.arr("stops"), "paint")
            )
            null -> SolidPaint(parseColorSpec(el))
            else -> throw EffectFormatException("不支持的画刷类型：${el.str("type")}")
        }
    }

    private fun parseColorSpec(el: JsonElement?): ColorSpec {
        if (el == null || el is JsonNull) return ColorSpec()
        if (el !is JsonObject) {
            val s = (el as? JsonPrimitive)?.content ?: return ColorSpec()
            return ColorSpec(base = s, value = 1f, sat = 1f, hue = 0f, alpha = 1f)
        }
        return ColorSpec(
            base = el.str("base") ?: el.str("color") ?: "accent",
            value = el.num("value") ?: 1f,
            sat = el.num("sat") ?: 1f,
            hue = el.num("hue") ?: 0f,
            alpha = (el.num("alpha") ?: 1f).coerceIn(0f, 1f)
        )
    }
}

private fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.obj(key: String): JsonObject? = objOrNull(key)

private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.str(key: String): String? {
    val v = this[key] as? JsonPrimitive ?: return null
    if (v is JsonNull) return null
    return v.content
}

private fun JsonObject.num(key: String): Float? {
    val v = this[key] as? JsonPrimitive ?: return null
    if (v is JsonNull) return null
    return v.content.toFloatOrNull()
}

private fun JsonObject.bool(key: String): Boolean? {
    val v = this[key] as? JsonPrimitive ?: return null
    if (v is JsonNull) return null
    return when (v.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}
