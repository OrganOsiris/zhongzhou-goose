/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File

/**
 * 特效图片素材仓库。
 *
 * 素材不随应用打包，放在应用外部目录 `files/fx/<name>.<ext>`，由特效 JS 通过
 * `image` / `texturePath` 指令的 `src` 字段按名字引用（通常不带扩展名），
 * 例如 `src: "dragon/head"` 对应 `files/fx/dragon/head.png`。
 *
 * 为减少「解压层级 / 扩展名」踩坑，按以下顺序尝试多个根目录与常见图片格式：
 *  1. `files/fx/`                  —— 标准位置（把 fx.zip 里的 dragon/ 解压到这里）
 *  2. `files/fx/fx/`               —— 兼容在 fx/ 里又解压了一层 fx.zip
 *  3. `files/`                     —— 兼容直接把 dragon/ 放在 files/ 下
 * 扩展名优先级：png → jpg → jpeg → webp。
 *
 * 首次使用时解码并缓存，找不到的名字也缓存下来避免每帧重复读磁盘；
 * 每次挂载特效层或设置页手动刷新时清空缓存，补放 / 替换素材无需重启。
 */
object EffectAssets {
    private const val TAG = "EffectAssets"
    private val cache = HashMap<String, Bitmap>()
    private val missing = HashSet<String>()
    private var roots: List<File> = emptyList()

    private val extensions = arrayOf("png", "jpg", "jpeg", "webp")

    /** 只允许字母数字、下划线、连字符与路径分隔符，避免越权读取素材目录之外的文件。 */
    private val safeName = Regex("[A-Za-z0-9_\\-/]{1,64}")

    /** 标准素材根目录，用于设置页向用户展示放置路径。 */
    fun rootDir(context: Context): File? =
        context.getExternalFilesDir(null)?.resolve("fx")

    private fun ensureRoots(context: Context) {
        if (roots.isNotEmpty()) return
        val external = context.getExternalFilesDir(null)
        roots = buildList {
            if (external != null) {
                val fx = File(external, "fx")
                add(fx)
                add(File(fx, "fx"))
                add(external)
            }
        }
    }

    fun init(context: Context) {
        ensureRoots(context)
        reload()
    }

    /** 清空已解码与「未找到」缓存，使补放 / 替换素材后立即生效。 */
    fun reload() {
        synchronized(this) {
            cache.clear()
            missing.clear()
        }
    }

    private fun findFile(name: String): File? {
        for (root in roots) {
            for (ext in extensions) {
                val file = File(root, "$name.$ext")
                if (file.isFile) return file
            }
        }
        return null
    }

    @Synchronized
    fun get(name: String?): Bitmap? {
        var key = name?.trim()?.replace('\\', '/')?.removePrefix("/") ?: return null
        // 允许脚本在 src 中带常见扩展名，统一归一化成无扩展名的名字
        val dot = key.lastIndexOf('.')
        if (dot >= 0 && key.substring(dot + 1).lowercase() in extensions) {
            key = key.substring(0, dot)
        }
        if (key.isEmpty() || !safeName.matches(key)) return null
        cache[key]?.let { return it }
        if (key in missing) return null
        val file = findFile(key)
        val bitmap = file?.let {
            try {
                BitmapFactory.decodeFile(it.absolutePath)
            } catch (_: Exception) {
                null
            }
        }
        if (bitmap == null) {
            missing.add(key)
            Log.w(TAG, "图片素材未找到: $key (期望路径: ${roots.firstOrNull()}/$key.png)")
            return null
        }
        cache[key] = bitmap
        return bitmap
    }

    /** 设置页摘要：显示标准目录与龙游素材就绪数量。 */
    fun statusSummary(context: Context): String {
        ensureRoots(context)
        val root = rootDir(context)?.absolutePath ?: "未取得外部存储目录"
        val samples = arrayOf(
            "dragon/head", "dragon/tail", "dragon/fin", "dragon/claw", "dragon/body-scales"
        )
        // 用 findFile 而不是 get：只判断文件是否存在，不解码位图
        val found = samples.count { findFile(it) != null }
        return "$root\n龙游素材 $found/${samples.size} 就绪 · 点击可重新载入"
    }
}
