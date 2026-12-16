/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Color
import android.os.Bundle
import android.widget.ScrollView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceVisibilityEvaluator
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import java.util.Locale

/**
 * 特效动画。
 *
 * 作为「主题」页的第三个标签内嵌使用（标签文本见 `R.string.effects_title`）。
 * 原先这些项混在「键盘样式」「候选窗口」「工具栏」几处的最底部，改动画要挨个页面找；
 * 独立成标签后与皮肤、按键样式并列，互不挤占高度。
 *
 * 这里同时编辑三个偏好提供者（主题、候选窗、键盘）——动画本身跨这几个域，
 * 按「效果」而不是「数据归属」归类比按 provider 拆页更符合用户的找法。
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

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        // 基类的 evaluator 只管主题偏好；候选窗/键盘的联动（如形变强度依赖展开动效开关）
        // 需要为各自的 provider 各挂一个。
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

    override fun populatePreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context
        val remaining = prefs.managedPreferencesUi.associateBy { it.key }.toMutableMap()

        fun addRow(group: PreferenceGroup, ui: ManagedPreferenceUi<*>) {
            group.addPreference(ui.createUi(context).apply { isEnabled = ui.isEnabled() })
        }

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

        with(prefs) {
            // 「按键反馈」（按键果冻）放最前：它是敲键时最直接的手感反馈，
            // 用户进本页最常调的就是它；落字与候选动画随后。
            addCategory(
                R.string.keyboard_category_feedback,
                keyJellyEnabled, keyJellyScale, keyJellyDuration,
                keyJellyTilt, keyJellyBgSquash,
            )
            val typingEffects = addCategory(
                R.string.theme_style_typing_effects,
                keyEffectEnabled, keyEffectStyle, keyEffectSpeed, keyEffectDensity,
                keyEffectCustomColorEnabled,
            )
            // 「光效颜色」不能用 EditTextPreference：DialogPreference 会先弹原生文本输入框，
            // 再执行下面的点击监听打开调色板，用户就会看到两个窗口。这里换成普通 Preference，
            // 色值输入框已合并进调色板底部，点击只打开一个对话框。
            remaining.remove(prefs.keyEffectCustomColor.key)?.let { colorUi ->
                typingEffects.addPreference(Preference(context).apply {
                    key = colorUi.key
                    setTitle(R.string.key_effect_custom_color)
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    isEnabled = colorUi.isEnabled()
                })
            }
            addCategory(
                R.string.theme_style_landed_effects,
                landedEffectEnabled, landedEffectDirection, landedEffectSize, landedEffectSpeed,
                landedAllowHan, landedAllowAlpha, landedAllowSymbol,
            )
        }
        // 原「候选窗口」页：展开形变、位移动效、跟随光标的平滑移动
        addUiCategory(
            R.string.effects_candidate_animation,
            AppPrefs.getInstance().candidates.managedPreferencesUi,
            listOf(
                "candidate_jelly_enabled", "candidate_jelly_move_enabled",
                "candidate_jelly_strength", "candidate_jelly_duration",
                "candidate_follow_anim_enabled", "candidate_follow_anim_duration",
            )
        )
        // 原「工具栏」组：工具栏与候选栏的滑动切换
        addUiCategory(
            R.string.effects_toolbar_animation,
            AppPrefs.getInstance().keyboard.managedPreferencesUi,
            listOf("toolbar_candidate_animation")
        )
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val effectColor = checkNotNull(screen.findPreference<Preference>(prefs.keyEffectCustomColor.key))
        refreshEffectColor(effectColor)
        effectColor.setOnPreferenceClickListener {
            showEffectColorPicker(effectColor)
            true
        }
    }

    override fun onDestroyView() {
        effectColorDialog?.dismiss()
        effectColorDialog = null
        super.onDestroyView()
    }

    private fun refreshEffectColor(preference: Preference) {
        // keyEffectCustomColor 由 ManagedPreferenceUi 设置了 SummaryProvider，
        // 此时再直接赋值 summary 会抛「Preference already has a SummaryProvider set」。
        // 改为安装自己的 provider，按当前取值动态生成摘要。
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
}
