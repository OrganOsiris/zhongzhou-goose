/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * 特效图片素材仓库。
 *
 * 素材随应用内置在 `assets/bundled/fx/<name>.png`，由特效 JS 通过
 * `image` / `texturePath` 指令的 `src` 字段按名字引用（不带扩展名）。
 * 首次使用时解码并缓存，找不到的名字也缓存下来避免每帧重复打开 assets。
 */
object EffectAssets {
    private val cache = HashMap<String, Bitmap>()
    private val missing = HashSet<String>()
    private var appContext: Context? = null

    /** 只允许字母数字、下划线与路径分隔符，避免越权读取 assets 之外的路径。 */
    private val safeName = Regex("[A-Za-z0-9_\\-/]{1,64}")

    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    @Synchronized
    fun get(name: String?): Bitmap? {
        if (name.isNullOrEmpty() || !safeName.matches(name)) return null
        cache[name]?.let { return it }
        if (name in missing) return null
        val ctx = appContext ?: return null
        val bitmap = try {
            ctx.assets.open("bundled/fx/$name.png").use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
        if (bitmap == null) {
            missing.add(name)
            return null
        }
        cache[name] = bitmap
        return bitmap
    }
}
