/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

/**
 * 内置特效包。
 *
 * 它们和导入的 `*.fx.json` 走同一套解析器与启用/固定状态，只是内容随 APK 一起分发、
 * 不占用户文件目录。用户若导入相同 id 的包，文件版本会覆盖内置版本；删除该导入包后，
 * 内置版本自动恢复。
 */
object BuiltinEffects {

    /** 内置「落字」特效：用户常用参数（方向上 / 字号 80% / 速度 80% / 三类字符全开）。 */
    const val LANDED_ID = "builtin.landed"

    /** 候选窗动画单独成包，不再和按键特效混在同一个 JSON 里。 */
    const val CANDIDATE_SHOW_ID = "builtin.candidate.show"
    const val CANDIDATE_MOVE_ID = "builtin.candidate.move"
    const val CANDIDATE_FOLLOW_ID = "builtin.candidate.follow"

    val LANDED_JSON: String = """
        {
          "format": "fcitx-fx",
          "version": 1,
          "id": "builtin.landed",
          "name": "落字特效（上屏飘散）",
          "description": "内置预设：落字方向向上，字号 80%，速度 80%，汉字、字母数字、标点全部参与。可导出后修改参数再导入覆盖。",
          "rules": [
            {
              "on": "text.commit",
              "type": "landed",
              "durationMs": 1200,
              "speedFactor": 0.8,
              "maxGlyphs": 16,
              "maxScan": 512,
              "direction": "up",
              "fontOfHeight": 0.088,
              "minFontPx": 20,
              "maxFontPx": 160,
              "spawn": {
                "originX": 0.5,
                "originY": 0.55,
                "spreadX": 0.34,
                "jitterY": 0.10,
                "travel": 0.55,
                "speedMin": 0.7,
                "speedMax": 1.2,
                "jitter": 0.42
              },
              "size": { "min": 0.85, "max": 1.15 },
              "variant": { "angleRange": 0.5, "spinRange": 0.02 },
              "fade": { "in": 0.15, "grow": 0.18 },
              "allow": { "han": true, "alpha": true, "symbol": true }
            }
          ]
        }
    """.trimIndent()

    /** 候选窗「展开」果冻：弹出时围绕中心做一次挤压回弹。参数沿用旧展开动效默认值。 */
    val CANDIDATE_SHOW_JSON: String = """
        {
          "format": "fcitx-fx",
          "version": 1,
          "id": "builtin.candidate.show",
          "name": "候选窗展开果冻",
          "description": "候选窗从隐藏到显示时的一次挤压回弹；横向与纵向反相缩放，围绕窗口中心。",
          "rules": [
            {
              "on": "candidate.show",
              "type": "transform",
              "durationMs": 420,
              "curve": { "type": "dampedSine", "damping": 4, "freq": 11, "amplitude": 0.32 },
              "scaleX": { "factor": 0.5, "shareX": 1, "shareY": 0 },
              "scaleY": { "factor": -1, "shareX": 1, "shareY": 0, "min": 0.5 },
              "axisPolicy": "preferX"
            }
          ]
        }
    """.trimIndent()

    /** 候选窗「位移」果冻：跟随光标移动时按方向拉伸，默认两轴同时移动只做横向。 */
    val CANDIDATE_MOVE_JSON: String = """
        {
          "format": "fcitx-fx",
          "version": 1,
          "id": "builtin.candidate.move",
          "name": "候选窗位移动果冻",
          "description": "候选窗跟随光标移动时按位移方向做柔性拉伸；小于阈值的抖动忽略，两轴都有位移时默认只做横向。",
          "rules": [
            {
              "on": "candidate.move",
              "type": "transform",
              "durationMs": 420,
              "curve": { "type": "dampedSine", "damping": 4, "freq": 11, "amplitude": 0.32 },
              "scaleX": { "factor": 0.55, "shareX": 0.9, "shareY": -0.45 },
              "scaleY": { "factor": 0.55, "shareX": -0.45, "shareY": 0.9 },
              "minAxisDp": 1.5,
              "axisPolicy": "preferX",
              "intensity": { "refSpanFactor": 0.45, "min": 0.35, "max": 1 },
              "durationFactor": 0.8
            }
          ]
        }
    """.trimIndent()

    /** 候选窗跟随光标的平滑过渡：用户设定时长 90ms（连续 ease-out）。 */
    val CANDIDATE_FOLLOW_JSON: String = """
        {
          "format": "fcitx-fx",
          "version": 1,
          "id": "builtin.candidate.follow",
          "name": "候选窗跟随光标平滑移动",
          "description": "候选窗跟随光标时用连续 ease-out 过渡，动画时长固定 90ms。关闭此包即关闭跟随平滑移动。",
          "rules": [
            {
              "on": "candidate.follow",
              "type": "follow",
              "durationMs": 90
            }
          ]
        }
    """.trimIndent()

    /** 内置包原文，key 为 id。 */
    val all: Map<String, String> = linkedMapOf(
        LANDED_ID to LANDED_JSON,
        CANDIDATE_SHOW_ID to CANDIDATE_SHOW_JSON,
        CANDIDATE_MOVE_ID to CANDIDATE_MOVE_JSON,
        CANDIDATE_FOLLOW_ID to CANDIDATE_FOLLOW_JSON,
    )

    /**
     * 首次安装时默认启用的内置包。
     *
     * 只把「跟随光标平滑移动」设为默认开：它原来就是默认开启的旧偏好，且用户设定为 90ms。
     * 落字与两个果冻形变保持旧行为的默认关闭，由用户自行在列表里打开。
     */
    val DEFAULT_ENABLED_IDS: Set<String> = setOf(CANDIDATE_FOLLOW_ID)

    /** 解析后的内置包，解析失败时宁可不带内置包，也不让输入法启动崩溃。 */
    val parsed: Map<String, EffectPackage> = all.mapNotNull { (id, json) ->
        try {
            val pkg = EffectParser.parse(json)
            if (pkg.id == id) id to pkg else null
        } catch (_: Exception) {
            null
        }
    }.toMap()
}
