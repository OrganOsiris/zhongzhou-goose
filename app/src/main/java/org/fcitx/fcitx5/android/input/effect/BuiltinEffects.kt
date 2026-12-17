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

    /** 内置包原文，key 为 id。 */
    val all: Map<String, String> = linkedMapOf(LANDED_ID to LANDED_JSON)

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
