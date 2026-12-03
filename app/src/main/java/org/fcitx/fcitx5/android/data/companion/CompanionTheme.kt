/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.companion

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 伙伴主题：决定键盘底部「伙伴栏」怎么画。
 *
 * 一个主题文件 = 一个 overlay 声明（类型 + 参数）+ 若干帧图素材。
 * 与图标主题同一种思路：用户导入文件即可更换，不需要改代码。
 */
@Serializable
data class CompanionTheme(
    @SerialName("name")
    val name: String,
    @SerialName("author")
    val author: String = "",
    @SerialName("version")
    val version: Int = 1,
    @SerialName("overlay")
    val overlay: CompanionOverlay = CompanionOverlay(),
    /**
     * 帧动画素材：键是状态名（`idle` 待机 / `typing` 打字），值是按播放顺序排列的
     * 图片相对路径（相对主题文件所在目录）。没写 `typing` 时沿用 `idle`。
     */
    @SerialName("sprites")
    val sprites: Map<String, List<String>> = emptyMap()
) {
    val idleFrames: List<String> get() = sprites[SPRITE_IDLE] ?: emptyList()
    val typingFrames: List<String> get() = sprites[SPRITE_TYPING] ?: idleFrames

    /** 主题里引用到的全部图片路径，导入时据此校验素材是否齐全。 */
    val allSpritePaths: List<String> get() = sprites.values.flatten().distinct()

    companion object {
        const val SPRITE_IDLE = "idle"
        const val SPRITE_TYPING = "typing"

        /** 没有导入任何主题时的内置默认：只有一条跟随输入速度起伏的波浪。 */
        fun builtinWave(): CompanionTheme = CompanionTheme(
            name = "默认波浪",
            overlay = CompanionOverlay(type = CompanionOverlayType.WAVE)
        )
    }
}

/**
 * 叠加层类型。文件里用 `wave` / `sprite` / `wave_sprite` 三个字符串声明。
 */
@Serializable
enum class CompanionOverlayType {
    /** 只画波浪。 */
    @SerialName("wave")
    WAVE,

    /** 只画伙伴帧动画。 */
    @SerialName("sprite")
    SPRITE,

    /** 波浪 + 伙伴帧动画（默认）。 */
    @SerialName("wave_sprite")
    WAVE_SPRITE;

    val drawsWave: Boolean get() = this != SPRITE
    val drawsSprite: Boolean get() = this != WAVE
}

@Serializable
data class CompanionOverlay(
    @SerialName("type")
    val type: CompanionOverlayType = CompanionOverlayType.WAVE_SPRITE,
    @SerialName("params")
    val params: CompanionParams = CompanionParams()
)

/**
 * overlay 参数。全部带默认值，主题文件里只写想改的那几项即可。
 */
@Serializable
data class CompanionParams(
    /**
     * 伙伴栏高度，相对「按键区总高度」的百分比。
     *
     * 键盘会按这个比例**整体长高**（见 BaseKeyboard.keyboardHeightScaleFactor），
     * 按键绝对高度不变，所以伙伴栏是「多出来的一条」，不会挤到按键。
     */
    @SerialName("barHeightPercent")
    val barHeightPercent: Float = 18f,
    /** 波浪主色，#RRGGBB；留空则跟随主题强调色。 */
    @SerialName("waveColor")
    val waveColor: String = "",
    /** 波浪副色 #RRGGBB：多层波浪由主色渐变到副色，留空则各层沿用主色。 */
    @SerialName("waveColorSecondary")
    val waveColorSecondary: String = "",
    /** 波浪层数（1~5）：层数越多越有「水面起伏」的层次。 */
    @SerialName("waveLayers")
    val waveLayers: Int = 3,
    @SerialName("waveAmplitudeDp")
    val waveAmplitudeDp: Float = 5f,
    /** 打字时振幅相对待机的倍数：调大让快打时起伏更夸张。 */
    @SerialName("waveAmplitudeTypingScale")
    val waveAmplitudeTypingScale: Float = 2.4f,
    @SerialName("waveLengthDp")
    val waveLengthDp: Float = 150f,
    /** 打字时波长相对待机的倍数：小于 1 表示波纹变密。 */
    @SerialName("waveLengthTypingScale")
    val waveLengthTypingScale: Float = 0.6f,
    /** 波浪自身基础速度倍率（不含输入速度加成）。 */
    @SerialName("waveBaseSpeed")
    val waveBaseSpeed: Float = 1f,
    /** 待机时的相位速度倍率。 */
    @SerialName("waveSpeedIdle")
    val waveSpeedIdle: Float = 0.55f,
    /** 打字时的相位速度倍率：越大越快，快打时像翻涌。 */
    @SerialName("waveSpeedTyping")
    val waveSpeedTyping: Float = 3.4f,
    /** 主波线宽（dp）。 */
    @SerialName("waveLineWidthDp")
    val waveLineWidthDp: Float = 1.6f,
    /** 主波不透明度（0~1）。 */
    @SerialName("waveOpacity")
    val waveOpacity: Float = 0.92f,
    /** 波峰泛光强度（0~1）：用宽描边叠出柔光，0 关闭。 */
    @SerialName("waveGlow")
    val waveGlow: Float = 0.35f,
    /** 波下填充不透明度（0~1），给栏位铺一层底色。 */
    @SerialName("waveFillOpacity")
    val waveFillOpacity: Float = 0.08f,
    /** 波浪基准线位置（占栏高百分比）。 */
    @SerialName("waveBaselinePercent")
    val waveBaselinePercent: Float = 62f,
    /** 打字时波浪整体上抬幅度（dp），做出「涨潮」感。 */
    @SerialName("waveLiftDp")
    val waveLiftDp: Float = 3f,
    /** 每次按键在波纹上激起的凸起高度（dp），0 关闭。 */
    @SerialName("rippleStrengthDp")
    val rippleStrengthDp: Float = 8f,
    /** 涟漪沿水面扩散的速度（dp/秒）。 */
    @SerialName("rippleSpeedDp")
    val rippleSpeedDp: Float = 140f,
    /** 涟漪基础宽度（dp）。 */
    @SerialName("rippleSpreadDp")
    val rippleSpreadDp: Float = 36f,
    /** 涟漪存续时间（毫秒）。 */
    @SerialName("rippleDecayMs")
    val rippleDecayMs: Int = 700,
    /** 伙伴每次按键的弹跳高度（占伙伴高度百分比）。 */
    @SerialName("bounceHeightPercent")
    val bounceHeightPercent: Float = 14f,
    /** 弹跳周期（毫秒）：越小越急促。 */
    @SerialName("bouncePeriodMs")
    val bouncePeriodMs: Int = 300,
    /** 打字时伙伴左右倾斜角度（度）。 */
    @SerialName("tiltDegrees")
    val tiltDegrees: Float = 6f,
    /** 待机呼吸的缩放幅度（占伙伴尺寸百分比）。 */
    @SerialName("breathAmplitudePercent")
    val breathAmplitudePercent: Float = 2.5f,
    /** 待机呼吸周期（毫秒）。 */
    @SerialName("breathPeriodMs")
    val breathPeriodMs: Int = 2800,
    /** 伙伴贴图高度占伙伴栏高度的百分比。 */
    @SerialName("spriteHeightPercent")
    val spriteHeightPercent: Float = 82f,
    /** 伙伴水平位置：left / center / right。 */
    @SerialName("spriteAlign")
    val spriteAlign: String = "center",
    /** 打字时伙伴左右摆动的幅度（占栏宽的百分比），0 表示不摆。 */
    @SerialName("spriteSwayPercent")
    val spriteSwayPercent: Float = 2.5f,
    /** 待机帧间隔（毫秒）。 */
    @SerialName("idleFrameMs")
    val idleFrameMs: Int = 220,
    /** 打字帧间隔（毫秒），越小越活泼。 */
    @SerialName("typingFrameMs")
    val typingFrameMs: Int = 90,
    /** 输入速度归一化阈值（0~1），超过后切到打字帧。 */
    @SerialName("typingSpeedThreshold")
    val typingSpeedThreshold: Float = 0.18f
) {
    /** 把文件里的数值收进安全范围，避免导入一个极值把键盘撑坏或让动画空转。 */
    fun sanitized(): CompanionParams = copy(
        barHeightPercent = barHeightPercent.takeIf { it.isFinite() }?.coerceIn(6f, 45f) ?: 18f,
        waveLayers = waveLayers.coerceIn(1, 5),
        waveAmplitudeDp = waveAmplitudeDp.takeIf { it.isFinite() }?.coerceIn(0f, 24f) ?: 5f,
        waveAmplitudeTypingScale = waveAmplitudeTypingScale.takeIf { it.isFinite() }
            ?.coerceIn(1f, 6f) ?: 2.4f,
        waveLengthDp = waveLengthDp.takeIf { it.isFinite() }?.coerceIn(40f, 600f) ?: 150f,
        waveLengthTypingScale = waveLengthTypingScale.takeIf { it.isFinite() }
            ?.coerceIn(0.2f, 1.5f) ?: 0.6f,
        waveBaseSpeed = waveBaseSpeed.takeIf { it.isFinite() }?.coerceIn(0.2f, 3f) ?: 1f,
        waveSpeedIdle = waveSpeedIdle.takeIf { it.isFinite() }?.coerceIn(0.05f, 3f) ?: 0.55f,
        waveSpeedTyping = waveSpeedTyping.takeIf { it.isFinite() }?.coerceIn(0.2f, 8f) ?: 3.4f,
        waveLineWidthDp = waveLineWidthDp.takeIf { it.isFinite() }?.coerceIn(0.5f, 6f) ?: 1.6f,
        waveOpacity = waveOpacity.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f) ?: 0.92f,
        waveGlow = waveGlow.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.35f,
        waveFillOpacity = waveFillOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 0.5f) ?: 0.08f,
        waveBaselinePercent = waveBaselinePercent.takeIf { it.isFinite() }
            ?.coerceIn(20f, 95f) ?: 62f,
        waveLiftDp = waveLiftDp.takeIf { it.isFinite() }?.coerceIn(0f, 24f) ?: 3f,
        rippleStrengthDp = rippleStrengthDp.takeIf { it.isFinite() }
            ?.coerceIn(0f, 30f) ?: 8f,
        rippleSpeedDp = rippleSpeedDp.takeIf { it.isFinite() }?.coerceIn(0f, 600f) ?: 140f,
        rippleSpreadDp = rippleSpreadDp.takeIf { it.isFinite() }?.coerceIn(8f, 200f) ?: 36f,
        rippleDecayMs = rippleDecayMs.coerceIn(120, 3000),
        bounceHeightPercent = bounceHeightPercent.takeIf { it.isFinite() }
            ?.coerceIn(0f, 60f) ?: 14f,
        bouncePeriodMs = bouncePeriodMs.coerceIn(120, 1500),
        tiltDegrees = tiltDegrees.takeIf { it.isFinite() }?.coerceIn(0f, 25f) ?: 6f,
        breathAmplitudePercent = breathAmplitudePercent.takeIf { it.isFinite() }
            ?.coerceIn(0f, 12f) ?: 2.5f,
        breathPeriodMs = breathPeriodMs.coerceIn(800, 8000),
        spriteHeightPercent = spriteHeightPercent.takeIf { it.isFinite() }?.coerceIn(20f, 100f) ?: 82f,
        spriteSwayPercent = spriteSwayPercent.takeIf { it.isFinite() }?.coerceIn(0f, 20f) ?: 2.5f,
        idleFrameMs = idleFrameMs.coerceIn(40, 2000),
        typingFrameMs = typingFrameMs.coerceIn(30, 1000),
        typingSpeedThreshold = typingSpeedThreshold.takeIf { it.isFinite() }?.coerceIn(0.02f, 1f) ?: 0.18f
    )
}
