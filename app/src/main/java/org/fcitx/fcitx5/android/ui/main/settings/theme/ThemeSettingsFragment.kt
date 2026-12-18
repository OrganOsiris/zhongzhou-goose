/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import androidx.annotation.StringRes
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.theme.ThemeManager

class ThemeSettingsFragment : ManagedPreferenceFragment(ThemeManager.prefs) {

    private val prefs = ThemeManager.prefs

    override fun populatePreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context
        val remaining = prefs.managedPreferencesUi.associateBy { it.key }.toMutableMap()

        fun addRow(group: PreferenceGroup, ui: ManagedPreferenceUi<*>) {
            group.addPreference(ui.createUi(context).apply { isEnabled = ui.isEnabled() })
        }

        fun addCategory(@StringRes title: Int, vararg preferences: ManagedPreference<*>) {
            val category = PreferenceCategory(context).apply {
                setTitle(title)
                isIconSpaceReserved = false
                isSingleLineTitle = false
            }
            screen.addPreference(category)
            preferences.forEach { preference ->
                remaining.remove(preference.key)?.let { addRow(category, it) }
            }
        }

        screen.addPreference(Preference(context).apply {
            key = "theme_global_settings_scope"
            isSelectable = false
            isIconSpaceReserved = false
            setSummary(R.string.theme_global_settings_summary)
        })

        with(prefs) {
            // 「皮肤亮暗」已拆到「主题库」标签（见 SkinAppearanceFragment），
            // 本页只剩按键形状、标签、候选区与面板外观。
            addCategory(
                R.string.theme_style_key_shapes,
                keyBorder, keyBorderStroke, specialKeyOvalShape, keyRadius,
                keyHorizontalMargin, keyVerticalMargin,
            )
            addCategory(
                R.string.theme_style_key_labels,
                showKeyAltLabels, punctuationPosition, moveMainTextForAltLabel,
                altLabelOnSide, altLabelSide, wideKeyFaceIcons,
            )
            addCategory(
                R.string.theme_style_candidate_area,
                toolbarRadius, preeditRadius, auxBarRadius,
                candidateBarHighlightRadius, candidateBarHighlightInset,
            )
            addCategory(
                R.string.theme_style_panels,
                textEditingButtonRadius, clipboardEntryRadius, navbarBackground,
            )
        }
        // 特效/柔性反馈已拆到独立页（见 EffectsSettingsFragment），皮肤亮暗已拆到
        // SkinAppearanceFragment，都不再重复挂；这里排除键前缀/键名防止兜底行冒出来。
        val effectPrefixes = listOf(
            "key_effect_", "landed_", "key_jelly_",
            "candidate_effect_", "toolbar_effect_",
        )
        val skinAppearanceKeys = setOf(
            prefs.followSystemDayNightTheme.key, prefs.lightModeTheme.key,
            prefs.darkModeTheme.key, prefs.randomThemeOnShow.key,
        )
        remaining.values
            .filterNot { ui ->
                effectPrefixes.any { ui.key.startsWith(it) } || ui.key in skinAppearanceKeys
            }
            .forEach { addRow(screen, it) }
    }
}
