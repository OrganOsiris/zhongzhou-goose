/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.companion

import android.os.SystemClock

/**
 * 最近输入速度的简易度量：只看最近一段窗口内的按键次数。
 *
 * 参考同文「大海版」键盘底部那条随打字起伏的波浪：它读的就是实时输入速度。
 * 这里不做任何统计持久化，只在内存里留一小段按键时间戳，键盘隐藏后自然过期。
 *
 * 提供两种速度：
 * - [level]：2 秒窗口的持续速度，决定波浪整体的「水位」；
 * - [burstLevel]：0.5 秒窗口的瞬时速度，让快速敲击立刻反映到波浪上。
 */
object CompanionTypingSpeed {

    private const val WINDOW_MS = 2000L
    private const val BURST_WINDOW_MS = 500L

    /** 达到这个每秒按键数就认为「打得很急」，速度归一化为 1。 */
    private const val SATURATION_KEYS_PER_SECOND = 7f

    /** 瞬时窗口饱和得更快：连打两三下就能看出反应。 */
    private const val BURST_SATURATION_KEYS_PER_SECOND = 4.5f

    /** 待处理按键事件上限：伙伴栏不绘制时没人取，防止队列无限增长。 */
    private const val MAX_PENDING_HITS = 48

    /** 一次按键事件：位置用相对键盘宽度的比例表示，伙伴栏据此生成涟漪。 */
    data class KeyHit(val atMs: Long, val xFraction: Float)

    private val hits = ArrayDeque<Long>()
    private val pendingHits = ArrayDeque<KeyHit>()

    /** 记录一次按键。由 BaseKeyboard 在触发按键特效时调用。 */
    fun onKeyDown(xFraction: Float = 0.5f) {
        val now = SystemClock.uptimeMillis()
        hits.addLast(now)
        // 超出长窗口的旧按键没有必要继续留着（上限只是兜底）。
        while (hits.isNotEmpty() && now - hits.first() > WINDOW_MS) hits.removeFirst()
        while (hits.size > 64) hits.removeFirst()
        pendingHits.addLast(KeyHit(now, xFraction.coerceIn(0f, 1f)))
        while (pendingHits.size > MAX_PENDING_HITS) pendingHits.removeFirst()
    }

    /** 归一化输入速度（0 静止 ~ 1 飞快），2 秒窗口。 */
    fun level(): Float = levelIn(WINDOW_MS, SATURATION_KEYS_PER_SECOND)

    /** 瞬时输入速度（0~1），0.5 秒窗口，用于波浪的即时起伏。 */
    fun burstLevel(): Float = levelIn(BURST_WINDOW_MS, BURST_SATURATION_KEYS_PER_SECOND)

    /** 取走自上次调用以来累计的按键事件；伙伴栏每帧取一次。 */
    fun drainHits(): List<KeyHit> {
        if (pendingHits.isEmpty()) return emptyList()
        val result = pendingHits.toList()
        pendingHits.clear()
        return result
    }

    private fun levelIn(windowMs: Long, saturation: Float): Float {
        val now = SystemClock.uptimeMillis()
        // 不在这里裁剪 hits：短窗口统计不能把长窗口还要用的时间戳删掉。
        // hits 按时间正序存放，从末尾往前数落在窗口内的按键。
        var count = 0
        var index = hits.size - 1
        while (index >= 0 && now - hits[index] <= windowMs) {
            count++
            index--
        }
        if (count == 0) return 0f
        val perSecond = count * 1000f / windowMs
        return (perSecond / saturation).coerceIn(0f, 1f)
    }
}
