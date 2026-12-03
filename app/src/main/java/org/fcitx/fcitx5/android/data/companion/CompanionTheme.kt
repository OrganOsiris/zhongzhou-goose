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
    @SerialName("waveAmplitudeDp")
    val waveAmplitudeDp: Float = 5f,
    @SerialName("waveLengthDp")
    val waveLengthDp: Float = 150f,
    /** 波浪自身基础速度倍率（不含输入速度加成）。 */
    @SerialName("waveBaseSpeed")
    val waveBaseSpeed: Float = 1f,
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
        waveAmplitudeDp = waveAmplitudeDp.takeIf { it.isFinite() }?.coerceIn(0f, 24f) ?: 5f,
        waveLengthDp = waveLengthDp.takeIf { it.isFinite() }?.coerceIn(40f, 600f) ?: 150f,
        waveBaseSpeed = waveBaseSpeed.takeIf { it.isFinite() }?.coerceIn(0.2f, 3f) ?: 1f,
        spriteHeightPercent = spriteHeightPercent.takeIf { it.isFinite() }?.coerceIn(20f, 100f) ?: 82f,
        spriteSwayPercent = spriteSwayPercent.takeIf { it.isFinite() }?.coerceIn(0f, 20f) ?: 2.5f,
        idleFrameMs = idleFrameMs.coerceIn(40, 2000),
        typingFrameMs = typingFrameMs.coerceIn(30, 1000),
        typingSpeedThreshold = typingSpeedThreshold.takeIf { it.isFinite() }?.coerceIn(0.02f, 1f) ?: 0.18f
    )
}
