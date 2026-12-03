/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.companion

import android.os.SystemClock

/**
 * 最近输入速度的简易度量：只看最近 [WINDOW_MS] 内的按键次数。
 *
 * 参考同文「大海版」键盘底部那条随打字起伏的波浪：它读的就是实时输入速度。
 * 这里不做任何统计持久化，只在内存里留一小段按键时间戳，键盘隐藏后自然过期。
 */
object CompanionTypingSpeed {

    private const val WINDOW_MS = 2000L

    /** 达到这个每秒按键数就认为「打得很急」，速度归一化为 1。 */
    private const val SATURATION_KEYS_PER_SECOND = 7f

    private val hits = ArrayDeque<Long>()

    /** 记录一次按键。由 BaseKeyboard 在触发按键特效时调用。 */
    fun onKeyDown() {
        val now = SystemClock.uptimeMillis()
        hits.addLast(now)
        // 上限只是兜底：正常打字 2 秒内不可能超过 64 键。
        while (hits.size > 64) hits.removeFirst()
    }

    /** 归一化输入速度（0 静止 ~ 1 飞快）。 */
    fun level(): Float {
        val now = SystemClock.uptimeMillis()
        while (hits.isNotEmpty() && now - hits.first() > WINDOW_MS) {
            hits.removeFirst()
        }
        if (hits.isEmpty()) return 0f
        val perSecond = hits.size * 1000f / WINDOW_MS
        return (perSecond / SATURATION_KEYS_PER_SECOND).coerceIn(0f, 1f)
    }
}
