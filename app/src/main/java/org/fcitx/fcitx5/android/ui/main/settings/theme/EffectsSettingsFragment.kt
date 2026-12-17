/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.CompoundButton
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceVisibilityEvaluator
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.effect.EffectPackage
import org.fcitx.fcitx5.android.input.effect.EffectStore
import org.fcitx.fcitx5.android.input.effect.FollowRuleSpec
import org.fcitx.fcitx5.android.input.effect.LandedRuleSpec
import org.fcitx.fcitx5.android.input.effect.ToolbarRuleSpec
import org.fcitx.fcitx5.android.input.effect.TransformRuleSpec
import org.fcitx.fcitx5.android.input.effect.TrailRuleSpec
import java.util.Locale

/**
 * 特效动画。
 *
 * 作为「主题」页的第三个标签内嵌使用（标签文本见 `R.string.effects_title`）。
 * 「随机特效 + 导入特效 + 内置特效」合并为同一个分组：随机开关在最上，
 * 下面每一行是一个特效包，右侧可直接启停 / 固定，`...` 菜单负责导出与删除。
 *
 * 落字已从旧偏好组改成内置 JSON 特效包（见 BuiltinEffects），与导入包共用列表；
 * 旧的落字偏好定义保留在 ThemePrefs 中，仅在没有落字包时作为回退。
 */
class EffectsSettingsFragment : ManagedPreferenceFragment(ThemeManager.prefs) {

    private val prefs = ThemeManager.prefs
    private var effectColorDialog: AlertDialog? = null

    /** 主题之外、但同属动效的偏好来源。 */
    private val extraProviders = listOf(
        AppPrefs.getInstance().candidates,
        AppPrefs.getInstance().keyboard,
    )
    private val extraEvaluators = mutableListOf<ManagedPreferenceVisibilityEvaluator>()

    private var packagesCategory: PreferenceCategory? = null
    private var candidateCategory: PreferenceCategory? = null
    private var pendingExportName = "effect.fx.json"
    private var pendingExportContent = ""

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        val text = try {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (_: Exception) {
            null
        }
        if (text.isNullOrBlank()) {
            Toast.makeText(ctx, R.string.effects_package_import_failed_read, Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        try {
            val pkg = EffectStore.importJson(ctx, text)
            Toast.makeText(ctx, getString(R.string.effects_package_imported, pkg.name), Toast.LENGTH_SHORT).show()
            rebuildPackages()
        } catch (e: Exception) {
            Toast.makeText(
                ctx,
                getString(R.string.effects_package_import_failed, e.message ?: ""),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(pendingExportContent.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(ctx, getString(R.string.effects_package_exported, pendingExportName), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(ctx, R.string.effects_package_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        // 基类的 evaluator 只管主题偏好；候选窗/键盘的联动需要为各自的 provider 各挂一个。
        extraProviders.forEach { provider ->
            extraEvaluators += ManagedPreferenceVisibilityEvaluator(provider) { changed ->
                lifecycleScope.launch {
                    changed.forEach { (key, enabled) ->
                        findPreference<Preference>(key)?.isEnabled = enabled
                    }
                }
            }.also { it.evaluateVisibility() }
        }
    }

    override fun onDestroy() {
        extraEvaluators.forEach { it.destroy() }
        extraEvaluators.clear()
        super.onDestroy()
    }

    override fun onDestroyView() {
        effectColorDialog?.dismiss()
        effectColorDialog = null
        super.onDestroyView()
    }

    private fun addManagedRow(group: PreferenceGroup, ui: ManagedPreferenceUi<*>) {
        group.addPreference(ui.createUi(group.context).apply { isEnabled = ui.isEnabled() })
    }

    override fun populatePreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context
        val remaining = prefs.managedPreferencesUi.associateBy { it.key }.toMutableMap()

        fun addRow(group: PreferenceGroup, ui: ManagedPreferenceUi<*>) = addManagedRow(group, ui)

        fun addCategory(@StringRes title: Int, vararg preferences: ManagedPreference<*>): PreferenceCategory {
            val category = PreferenceCategory(context).apply {
                setTitle(title)
                isIconSpaceReserved = false
                isSingleLineTitle = false
            }
            screen.addPreference(category)
            preferences.forEach { preference ->
                remaining.remove(preference.key)?.let { addRow(category, it) }
            }
            return category
        }

        fun addUiCategory(@StringRes title: Int, uiList: List<ManagedPreferenceUi<*>>, keys: List<String>) {
            val category = PreferenceCategory(context).apply {
                setTitle(title)
                isIconSpaceReserved = false
                isSingleLineTitle = false
            }
            screen.addPreference(category)
            keys.forEach { key ->
                uiList.firstOrNull { it.key == key }?.let { addRow(category, it) }
            }
        }

        // 随机特效、导入特效、内置特效（含落字）统一在这一组，随机开关由 rebuildPackages 置顶。
        val pkgCategory = PreferenceCategory(context).apply {
            setTitle(R.string.effects_group_title)
            isIconSpaceReserved = false
            isSingleLineTitle = false
        }
        packagesCategory = pkgCategory
        screen.addPreference(pkgCategory)

        // 候选窗动画单独一组：candidate.show / candidate.move / candidate.follow
        // 各自是独立 JSON 包，不再和按键特效、落字包混在同一组。
        val candCategory = PreferenceCategory(context).apply {
            setTitle(R.string.effects_candidate_animation)
            isIconSpaceReserved = false
            isSingleLineTitle = false
        }
        candidateCategory = candCategory
        screen.addPreference(candCategory)

        with(prefs) {
            // 光效颜色：开关 + 调色板入口。颜色对话框内部带 HEX 输入框，只弹一个窗口。
            val colorCategory = addCategory(R.string.effects_key_effect_title, keyEffectCustomColorEnabled)
            remaining.remove(keyEffectCustomColor.key)?.let { colorUi ->
                colorCategory.addPreference(Preference(context).apply {
                    key = colorUi.key
                    setTitle(R.string.key_effect_custom_color)
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    isEnabled = colorUi.isEnabled()
                })
            }
            // 旧落字偏好组不再展示：落字已作为内置 JSON 特效包出现在上面的特效列表里。
        }

        // 候选窗包与旧跟随偏好由 rebuildPackages 按是否有 follow 包决定显示。
        // 原「工具栏」组：工具栏与候选栏的滑动切换
        addUiCategory(
            R.string.effects_toolbar_animation,
            AppPrefs.getInstance().keyboard.managedPreferencesUi,
            listOf("toolbar_candidate_animation")
        )
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        rebuildPackages()
        val effectColor = checkNotNull(screen.findPreference<Preference>(prefs.keyEffectCustomColor.key))
        refreshEffectColor(effectColor)
        effectColor.setOnPreferenceClickListener {
            showEffectColorPicker(effectColor)
            true
        }
    }

    private fun refreshEffectColor(preference: Preference) {
        preference.summaryProvider = Preference.SummaryProvider<Preference> {
            val stored = prefs.keyEffectCustomColor.getValue().trim()
            val selected = parseEffectColor(stored)
            when {
                stored.isEmpty() -> getString(R.string.key_effect_color_random)
                selected != null -> formatEffectColor(selected)
                else -> getString(R.string.key_effect_color_theme)
            }
        }
    }

    private fun showEffectColorPicker(preference: Preference) {
        val builder = MaterialAlertDialogBuilder(preference.context)
        val savedColor = parseEffectColor(prefs.keyEffectCustomColor.getValue().trim())
        val picker = EffectColorPickerView(
            builder.context,
            savedColor ?: ThemeManager.activeTheme.accentKeyBackgroundColor,
        )
        fun saveColor(value: String) {
            prefs.keyEffectCustomColor.setValue(value)
            refreshEffectColor(preference)
        }
        effectColorDialog = builder
            .setTitle(R.string.key_effect_custom_color)
            .setView(ScrollView(builder.context).apply { addView(picker) })
            .setNeutralButton(R.string.key_effect_color_random) { _, _ -> saveColor("") }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ -> saveColor(formatEffectColor(picker.color)) }
            .setOnDismissListener { effectColorDialog = null }
            .show()
    }

    private fun parseEffectColor(value: String): Int? {
        if (value.isEmpty()) return null
        return try {
            Color.parseColor(value)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun formatEffectColor(color: Int) = String.format(Locale.ROOT, "#%08X", color)

    private fun rebuildPackages() {
        val category = packagesCategory ?: return
        val candGroup = candidateCategory ?: return
        val ctx = context ?: return
        category.removeAll()
        candGroup.removeAll()

        // 随机开关固定在主分组最上方。
        prefs.managedPreferencesUi.firstOrNull { it.key == prefs.keyEffectRandomEnabled.key }
            ?.let { addManagedRow(category, it) }

        category.addPreference(Preference(ctx).apply {
            key = "effect_package_import"
            title = getString(R.string.effects_package_import)
            summary = getString(R.string.effects_package_import_summary)
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setOnPreferenceClickListener {
                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                true
            }
        })

        val packages = EffectStore.all(ctx)
        // 只含 candidate.* 规则的包归到「候选窗动画」组，按键/落字包留在主特效组。
        val (candidatePackages, otherPackages) = packages.partition(::isCandidatePackage)
        if (otherPackages.isEmpty()) {
            category.addPreference(Preference(ctx).apply {
                key = "effect_package_empty"
                title = getString(R.string.effects_package_empty)
                isSelectable = false
                isIconSpaceReserved = false
                isSingleLineTitle = false
            })
        } else {
            for (pkg in otherPackages) category.addPreference(createPackagePreference(ctx, pkg))
        }
        for (pkg in candidatePackages) candGroup.addPreference(createPackagePreference(ctx, pkg))
        // follow 包被用户导入同 id 包覆盖但被删掉等情况：旧偏好仍作为回退入口保留。
        if (!EffectStore.hasFollowRulePackage(ctx)) addCandidateFallbackRows(candGroup)
    }

    private fun isCandidatePackage(pkg: EffectPackage): Boolean =
        pkg.rules.isNotEmpty() && pkg.rules.all { it.event.startsWith("candidate.") }

    private fun addCandidateFallbackRows(group: PreferenceGroup) {
        val uiList = AppPrefs.getInstance().candidates.managedPreferencesUi
        listOf("candidate_follow_anim_enabled", "candidate_follow_anim_duration").forEach { key ->
            uiList.firstOrNull { it.key == key }?.let { addManagedRow(group, it) }
        }
    }

    private fun createPackagePreference(ctx: Context, pkg: EffectPackage): Preference {
        val builtin = EffectStore.isBuiltin(pkg.id)
        return object : Preference(ctx) {
            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                val switchView = holder.findViewById(R.id.effectPackageSwitch) as? CompoundButton ?: return
                val pinView = holder.findViewById(R.id.effectPackagePin) as? CompoundButton ?: return
                val moreView = holder.findViewById(R.id.effectPackageMore) ?: return
                switchView.isChecked = EffectStore.isEnabled(ctx, pkg.id)
                pinView.isChecked = EffectStore.isPinned(ctx, pkg.id)
                switchView.setOnCheckedChangeListener { _, checked ->
                    EffectStore.setEnabled(ctx, pkg.id, checked)
                    if (!checked) pinView.isChecked = false
                    summary = packageSummary(ctx, pkg)
                }
                pinView.setOnCheckedChangeListener { _, checked ->
                    EffectStore.setPinned(ctx, pkg.id, checked)
                    if (checked) switchView.isChecked = true
                    summary = packageSummary(ctx, pkg)
                }
                moreView.setOnClickListener { anchor -> showPackageMenu(anchor, pkg, builtin) }
            }
        }.apply {
            key = "effect_package_${pkg.id}"
            title = pkg.name
            summary = packageSummary(ctx, pkg)
            widgetLayoutResource = R.layout.preference_effect_package
            isIconSpaceReserved = false
            isSingleLineTitle = false
        }
    }

    private fun packageSummary(ctx: Context, pkg: EffectPackage): String = buildString {
        append(eventSummary(pkg))
        append(" · ")
        append(getString(if (EffectStore.isEnabled(ctx, pkg.id)) R.string.effects_package_enabled else R.string.effects_package_disabled))
        if (EffectStore.isPinned(ctx, pkg.id)) {
            append(" · ")
            append(getString(R.string.effects_package_pinned))
        }
        if (EffectStore.isBuiltin(pkg.id)) {
            append(" · ")
            append(getString(R.string.effects_package_builtin))
        }
    }

    private fun eventSummary(pkg: EffectPackage): String =
        pkg.rules.joinToString(" / ") { rule ->
            when (rule) {
                is TrailRuleSpec, is org.fcitx.fcitx5.android.input.effect.ArcRuleSpec -> "key.trail"
                is org.fcitx.fcitx5.android.input.effect.ParticleRuleSpec -> "key.hit"
                is LandedRuleSpec, is FollowRuleSpec, is ToolbarRuleSpec -> rule.event
                is TransformRuleSpec -> rule.event
                else -> "other"
            }
        }

    private fun showPackageMenu(anchor: View, pkg: EffectPackage, builtin: Boolean) {
        val ctx = context ?: return
        val pinned = EffectStore.isPinned(ctx, pkg.id)
        PopupMenu(ctx, anchor).apply {
            menu.add(0, MENU_PIN, 0, if (pinned) R.string.effects_package_unpin else R.string.effects_package_pin)
            menu.add(0, MENU_EXPORT, 0, R.string.effects_package_export)
            if (!builtin) menu.add(0, MENU_DELETE, 0, R.string.effects_package_delete)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_PIN -> {
                        EffectStore.setPinned(ctx, pkg.id, !pinned)
                        rebuildPackages()
                        true
                    }
                    MENU_EXPORT -> {
                        pendingExportName = pkg.id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".fx.json"
                        pendingExportContent = EffectStore.rawJson(ctx, pkg.id).orEmpty()
                        exportLauncher.launch(pendingExportName)
                        true
                    }
                    MENU_DELETE -> {
                        MaterialAlertDialogBuilder(ctx)
                            .setTitle(R.string.effects_package_delete_confirm_title)
                            .setMessage(getString(R.string.effects_package_delete_confirm_message, pkg.name))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.effects_package_delete) { _, _ ->
                                EffectStore.delete(ctx, pkg.id)
                                rebuildPackages()
                            }
                            .show()
                        true
                    }
                    else -> false
                }
            }
        }.show()
    }

    private companion object {
        const val MENU_PIN = 1
        const val MENU_EXPORT = 2
        const val MENU_DELETE = 3
    }
}
