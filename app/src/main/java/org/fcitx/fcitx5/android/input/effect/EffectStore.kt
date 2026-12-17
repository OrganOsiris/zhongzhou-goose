/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.effect

import android.content.Context
import java.io.File

/**
 * 特效包存储：用户导入的 JSON 特效包放在应用私有目录，启用状态保存在 SharedPreferences。
 * 内置特效暂不提供，所有特效均通过 `*.fx.json` 导入。
 */
object EffectStore {
    private const val PREFS_NAME = "effect_packages"
    private const val KEY_ENABLED = "enabled_ids"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_BUILTIN_MIGRATED = "builtin_defaults_migrated"
    private const val DIR_NAME = "effect_packages"

    /** file 为 null 表示随 APK 分发的内置包，不可删除。 */
    private data class Entry(val file: File?, val raw: String, val pkg: EffectPackage)

    private val lock = Any()
    private var loadedApp: Context? = null
    private var entries: Map<String, Entry> = emptyMap()

    private fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureLoaded(context: Context) {
        val app = context.applicationContext
        if (loadedApp === app) return
        synchronized(lock) {
            if (loadedApp === app) return
            loadLocked(app)
            loadedApp = app
        }
    }

    /** 老用户原本没有内置包这个概念，首次加载时把应默认开启的内置包补进启用集合。 */
    private fun ensureBuiltinDefaults(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_BUILTIN_MIGRATED, false)) return
        val current = (p.getStringSet(KEY_ENABLED, emptySet()) ?: emptySet()).toMutableSet()
        current.addAll(BuiltinEffects.DEFAULT_ENABLED_IDS)
        p.edit()
            .putStringSet(KEY_ENABLED, current)
            .putBoolean(KEY_BUILTIN_MIGRATED, true)
            .apply()
    }

    private fun loadLocked(context: Context) {
        ensureBuiltinDefaults(context)
        // 先放内置包；若用户导入了同 id 的包，下面的文件循环会覆盖它。
        val map = LinkedHashMap<String, Entry>()
        for ((id, json) in BuiltinEffects.all) {
            val pkg = BuiltinEffects.parsed[id] ?: continue
            map[id] = Entry(null, json, pkg)
        }
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name } ?: emptyList()
        for (file in files) {
            val raw = try {
                file.readText()
            } catch (_: Exception) {
                continue
            }
            val pkg = try {
                EffectParser.parse(raw)
            } catch (_: Exception) {
                continue
            }
            map[pkg.id] = Entry(file, raw, pkg)
        }
        entries = map
    }

    private fun reload(context: Context) {
        synchronized(lock) {
            loadLocked(context.applicationContext)
        }
    }

    /** 当前已导入的全部特效包（按名称排序）。 */
    fun all(context: Context): List<EffectPackage> {
        ensureLoaded(context)
        synchronized(lock) {
            return entries.values.map { it.pkg }.sortedBy { it.name.lowercase() }
        }
    }

    fun packageOf(context: Context, id: String): EffectPackage? {
        ensureLoaded(context)
        synchronized(lock) { return entries[id]?.pkg }
    }

    fun rawJson(context: Context, id: String): String? {
        ensureLoaded(context)
        synchronized(lock) { return entries[id]?.raw }
    }

    fun isEnabled(context: Context, id: String): Boolean {
        ensureLoaded(context)
        return prefs(context).getStringSet(KEY_ENABLED, emptySet())?.contains(id) == true
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        val p = prefs(context)
        val editor = p.edit()
        val current = (p.getStringSet(KEY_ENABLED, emptySet()) ?: emptySet()).toMutableSet()
        if (enabled) current.add(id) else {
            current.remove(id)
            // 停用后不能继续「固定生效」，否则会出现开关关闭但特效仍在跑的矛盾状态。
            val pinned = (p.getStringSet(KEY_PINNED, emptySet()) ?: emptySet()).toMutableSet()
            pinned.remove(id)
            editor.putStringSet(KEY_PINNED, pinned)
        }
        editor.putStringSet(KEY_ENABLED, current).apply()
    }

    /** 是否为随 APK 分发的内置包（内置包不可删除，但可以导出）。 */
    fun isBuiltin(id: String): Boolean = id in BuiltinEffects.all

    fun isPinned(context: Context, id: String): Boolean {
        ensureLoaded(context)
        return prefs(context).getStringSet(KEY_PINNED, emptySet())?.contains(id) == true
    }

    /**
     * 固定特效：不参与随机抽取，而是在每次输入时持续生效。
     * 打开固定会自动启用该包；关闭启用会自动取消固定。
     */
    fun setPinned(context: Context, id: String, pinned: Boolean) {
        ensureLoaded(context)
        val p = prefs(context)
        val current = (p.getStringSet(KEY_PINNED, emptySet()) ?: emptySet()).toMutableSet()
        if (pinned) current.add(id) else current.remove(id)
        val enabled = (p.getStringSet(KEY_ENABLED, emptySet()) ?: emptySet()).toMutableSet()
        if (pinned) enabled.add(id)
        p.edit()
            .putStringSet(KEY_PINNED, current)
            .putStringSet(KEY_ENABLED, enabled)
            .apply()
    }

    private fun pinnedIds(context: Context): Set<String> {
        ensureLoaded(context)
        val present = synchronized(lock) { entries.keys }
        return (prefs(context).getStringSet(KEY_PINNED, emptySet()) ?: emptySet())
            .filterTo(LinkedHashSet()) { it in present && isEnabled(context, it) }
    }

    private fun enabledIds(context: Context): Set<String> {
        ensureLoaded(context)
        val present = synchronized(lock) { entries.keys }
        return (prefs(context).getStringSet(KEY_ENABLED, emptySet()) ?: emptySet())
            .filterTo(LinkedHashSet()) { it in present }
    }

    fun enabledPackages(context: Context): List<EffectPackage> {
        ensureLoaded(context)
        val ids = enabledIds(context)
        synchronized(lock) {
            return ids.mapNotNull { entries[it]?.pkg }
        }
    }

    /** 导入一个 JSON 特效包；成功后会保存并自动启用。 */
    fun importJson(context: Context, text: String): EffectPackage {
        val pkg = EffectParser.parse(text)
        val safeId = pkg.id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
        val fileName = "${safeId}_${Integer.toHexString(pkg.id.hashCode())}.fx.json"
        val file = File(dir(context), fileName)
        synchronized(lock) {
            file.writeText(text)
            val entry = Entry(file, text, pkg)
            entries = entries.toMutableMap().apply { put(pkg.id, entry) }
        }
        setEnabled(context, pkg.id, true)
        return pkg
    }

    fun delete(context: Context, id: String) {
        if (isBuiltin(id)) return
        ensureLoaded(context)
        synchronized(lock) {
            entries[id]?.file?.delete()
            entries = entries.toMutableMap().apply {
                remove(id)
                // 若用户导入的包覆盖了内置包，删掉文件后让内置版本重新出现。
                BuiltinEffects.parsed[id]?.let { builtin ->
                    put(id, Entry(null, BuiltinEffects.all.getValue(id), builtin))
                }
            }
        }
        setEnabled(context, id, false)
        setPinned(context, id, false)
    }

    /** 查找指定事件的第一条形变规则（按导入顺序）。 */
    fun transformRule(context: Context, event: String): TransformRuleSpec? {
        for (pkg in enabledPackages(context)) {
            for (rule in pkg.rules) {
                if (rule is TransformRuleSpec && rule.event == event) return rule
            }
        }
        return null
    }

    /** 当前启用的全部轨迹类规则（按键特效）。 */
    fun trailRules(context: Context): List<TrailRuleSpec> {
        val result = ArrayList<TrailRuleSpec>()
        for (pkg in enabledPackages(context)) {
            for (rule in pkg.rules) {
                if (rule is TrailRuleSpec) result += rule
            }
        }
        return result
    }

    /**
     * 按键视觉特效按包分组：每个包内所有可触发的按键规则（粒子 / 轨迹 / 电弧）。
     * 一次按键只使用一个特效包的视觉风格，随机模式下从这些组里抽一个。
     */
    fun keyVisualRuleGroups(context: Context): List<List<EffectRuleSpec>> =
        visualGroups(enabledPackages(context))

    /** 随机模式的可抽组：固定包不参与随机。 */
    fun randomKeyVisualRuleGroups(context: Context): List<List<EffectRuleSpec>> {
        val pinned = pinnedIds(context)
        return visualGroups(enabledPackages(context).filterNot { it.id in pinned })
    }

    /** 固定包的按键视觉规则：无论是否随机，每次按键都生效。 */
    fun pinnedKeyVisualRules(context: Context): List<EffectRuleSpec> {
        val ids = pinnedIds(context)
        val result = ArrayList<EffectRuleSpec>()
        for (pkg in enabledPackages(context)) {
            if (pkg.id !in ids) continue
            pkg.rules.filterTo(result) {
                it is ParticleRuleSpec || it is TrailRuleSpec || it is ArcRuleSpec
            }
        }
        return result
    }

    private fun visualGroups(packages: List<EffectPackage>): List<List<EffectRuleSpec>> {
        val groups = ArrayList<List<EffectRuleSpec>>()
        for (pkg in packages) {
            val rules = pkg.rules.filter {
                it is ParticleRuleSpec || it is TrailRuleSpec || it is ArcRuleSpec
            }
            if (rules.isNotEmpty()) groups.add(rules)
        }
        return groups
    }

    /** 落字规则：固定包优先，其次是启用包中的第一条。 */
    fun landedRule(context: Context): LandedRuleSpec? {
        val pinned = pinnedIds(context)
        val packages = enabledPackages(context)
        for (pkg in packages) {
            if (pkg.id !in pinned) continue
            val rule = pkg.rules.firstOrNull { it is LandedRuleSpec } ?: continue
            return rule as LandedRuleSpec
        }
        for (pkg in packages) {
            val rule = pkg.rules.firstOrNull { it is LandedRuleSpec } ?: continue
            return rule as LandedRuleSpec
        }
        return null
    }

    /** 是否有任何启用的落字特效包（用于决定是否捕获上屏编辑器）。 */
    fun hasLandedEffect(context: Context): Boolean = landedRule(context) != null

    /** 是否存在任何 follow 规则包（含已停用）：有则以 JSON 为跟随动画的唯一数据源。 */
    fun hasFollowRulePackage(context: Context): Boolean {
        ensureLoaded(context)
        synchronized(lock) {
            return entries.values.any { entry ->
                entry.pkg.rules.any { it is FollowRuleSpec }
            }
        }
    }

    fun followRule(context: Context): FollowRuleSpec? {
        for (pkg in enabledPackages(context)) {
            for (rule in pkg.rules) {
                if (rule is FollowRuleSpec) return rule
            }
        }
        return null
    }

    fun toolbarRule(context: Context): ToolbarRuleSpec? {
        for (pkg in enabledPackages(context)) {
            for (rule in pkg.rules) {
                if (rule is ToolbarRuleSpec) return rule
            }
        }
        return null
    }
}
