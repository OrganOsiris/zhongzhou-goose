/*
 * 候选窗口跟随光标的平滑位移动画。
 *
 * 移植自虎壳（Rime-虎壳 / TigerShell）native/tsf/FrameTransition.h：
 *   - 20261207 更新：由「离散帧数 + smoothstep」改为「按真实经过时间连续插值
 *     + ease-out cubic」eased = 1 - (1-t)^3（先快后慢、收尾柔和，接近白虎候选窗）
 *   - 每帧都是独立位置，不再量化到固定步数；Choreographer 掉帧时不会整帧跳过
 *   - 纯函数式采样：只依赖 from/to/started/duration，可被新目标随时打断，
 *     因此连续移动光标时会平滑重定向，不会抖动
 * 注意：不是弹簧，没有刚度/阻尼参数。
 */
package org.fcitx.fcitx5.android.input.candidates.floating

import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class CandidatePoint(val x: Int, val y: Int) {
    operator fun minus(other: CandidatePoint) = x != other.x || y != other.y
}

class CandidateFrameTransition {
    private var from = CandidatePoint(0, 0)
    private var to = CandidatePoint(0, 0)
    private var startedAt = 0L
    private var durationMs = 0L
    var active = false
        private set

    /** 对齐虎壳 20261207：只记录起止和时长，不再按 hz 计算帧数/步数。 */
    fun start(from: CandidatePoint, to: CandidatePoint, now: Long, durationMs: Int) {
        this.from = from
        this.to = to
        this.startedAt = now
        this.durationMs = durationMs.toLong()
        this.active = (from != to) && durationMs != 0
    }

    /** 按真实经过时间连续采样；结束帧直接落到精确目标，避免取整残差。 */
    fun sample(now: Long): CandidatePoint {
        if (durationMs == 0L) return to
        val elapsed = min(if (now >= startedAt) now - startedAt else 0L, durationMs)
        if (elapsed >= durationMs) {
            active = false
            return to
        }
        val t = elapsed.toDouble() / durationMs.toDouble()
        val eased = 1.0 - (1.0 - t).pow(3.0) // ease-out cubic
        fun mix(a: Int, b: Int) = (a + (b - a) * eased).roundToInt()
        return CandidatePoint(mix(from.x, to.x), mix(from.y, to.y))
    }

    fun cancel() {
        active = false
    }

    fun target(): CandidatePoint = to
}
