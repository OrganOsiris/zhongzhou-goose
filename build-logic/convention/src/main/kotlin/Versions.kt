/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

import org.gradle.api.JavaVersion

object Versions {

    val java = JavaVersion.VERSION_17
    const val compileSdk = 36
    const val minSdk = 23
    const val targetSdk = 36

    const val defaultCMake = "3.31.6"
    const val defaultNDK = "28.0.13004108"
    const val defaultBuildTools = "36.1.0"

    // NOTE: increase this value to bump version code
    const val baseVersionCode = 17
    const val baseVersionName = "0.1.7"

    // 本地方案已合入的上游官方基线，下次追更时以此 commit 为 diff 起点。
    // 官方仓库：https://github.com/SandyYuR/Zhongzhou-Goose（分支 Zhongzhou-Goose）
    const val upstreamBaselineCommit = "c7cb869ff9e6496fb505635f466c033c916cdc0f"
    const val upstreamBaselineLabel = "官方 nightly-993 (2026-12-13)"

    val supportedABIs = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
    const val fallbackABI = "arm64-v8a"

    fun calculateVersionCode(abi: String = fallbackABI): Int {
        val abiId = when (abi) {
            "armeabi-v7a" -> 1
            "arm64-v8a" -> 2
            "x86" -> 3
            "x86_64" -> 4
            else -> 0
        }
        return baseVersionCode * 10 + abiId
    }
}
