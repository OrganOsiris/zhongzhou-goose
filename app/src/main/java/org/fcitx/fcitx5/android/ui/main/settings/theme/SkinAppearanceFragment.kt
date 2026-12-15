/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Rect
import android.os.Bundle
import androidx.core.view.doOnNextLayout
import androidx.core.widget.NestedScrollView
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/**
 * 皮肤亮暗。
 *
 * 2026-12-15 从「键盘样式」标签拆出，内嵌在「主题库」标签中，位于主题预览卡
 * 与皮肤列表之间：亮暗是**选皮肤时**最常动的开关（换到哪个亮版/暗版、是否跟随
 * 系统），放在皮肤列表正上方正好顺手；留在「键盘样式」里反而要切标签才能找到。
 *
 * 只包含这一组分节；按键形状、标签、候选区圆角等仍归 [ThemeSettingsFragment]。
 */
class SkinAppearanceFragment : ManagedPreferenceFragment(ThemeManager.prefs) {

    private val prefs = ThemeManager.prefs

    private lateinit var switchPreference: SwitchPreferenceCompat
    private var fixedModePreference: Preference? = null
    private var lightModePreference: Preference? = null
    private var darkModePreference: Preference? = null

    override fun populatePreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context
        val remaining = prefs.managedPreferencesUi.associateBy { it.key }.toMutableMap()

        fun addRow(group: PreferenceGroup, ui: ManagedPreferenceUi<*>) {
            group.addPreference(ui.createUi(context).apply { isEnabled = ui.isEnabled() })
        }

        val category = PreferenceCategory(context).apply {
            setTitle(R.string.theme_style_skin_appearance)
            isIconSpaceReserved = false
            isSingleLineTitle = false
        }
        screen.addPreference(category)
        with(prefs) {
            listOf(followSystemDayNightTheme, lightModeTheme, darkModeTheme, randomThemeOnShow)
                .forEach { preference ->
                    remaining.remove(preference.key)?.let { addRow(category, it) }
                }
        }
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val context = screen.context
        switchPreference = checkNotNull(screen.findPreference(prefs.followSystemDayNightTheme.key))
        switchPreference.summary = getString(R.string.follow_system_day_night_theme_summary)
        lightModePreference = screen.findPreference(prefs.lightModeTheme.key)
        darkModePreference = screen.findPreference(prefs.darkModeTheme.key)
        switchPreference.setOnPreferenceChangeListener { _, value ->
            ThemeManager.applyFollowSystemChange(value as Boolean)
            view?.post { refreshDayNightUi() }
            true
        }

        val fixedMode = Preference(context).apply {
            key = "theme_fixed_appearance_mode"
            title = getString(R.string.theme_fixed_appearance)
            order = switchPreference.order + 1
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setOnPreferenceClickListener {
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.theme_fixed_appearance)
                    .setSingleChoiceItems(
                        arrayOf(getString(R.string.theme_fixed_light), getString(R.string.theme_fixed_dark)),
                        if (prefs.fixedDarkMode.getValue()) 1 else 0,
                    ) { dialog, which ->
                        ThemeManager.setFixedAppearanceDark(which == 1)
                        dialog.dismiss()
                        refreshDayNightUi()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }
        fixedModePreference = fixedMode
        checkNotNull(switchPreference.parent).addPreference(fixedMode)
        refreshDayNightUi()
    }

    override fun onResume() {
        super.onResume()
        refreshDayNightUi()
    }

    override fun scrollToPreference(preference: Preference) {
        super.scrollToPreference(preference)
        val list = listView
        // 本页嵌在主题页的 NestedScrollView 里：等外层视口完成布局后再按外层坐标滚动，
        // 否则列表会用中间尺寸计算滚动范围，落点偏差一屏。
        list.doOnNextLayout {
            list.post {
                if (!list.isAttachedToWindow) return@post
                val viewport = generateSequence(list.parent) { it.parent }
                    .filterIsInstance<NestedScrollView>().firstOrNull() ?: return@post
                val positions = list.adapter as? PreferenceGroup.PreferencePositionCallback ?: return@post
                val position = positions.getPreferenceAdapterPosition(preference)
                val row = list.layoutManager?.findViewByPosition(position) ?: return@post
                val bounds = Rect(0, 0, row.width, row.height)
                viewport.offsetDescendantRectToMyCoords(row, bounds)
                viewport.scrollTo(viewport.scrollX, bounds.top)
            }
        }
    }

    private fun refreshDayNightUi() {
        val followsSystem = prefs.followSystemDayNightTheme.getValue()
        if (::switchPreference.isInitialized) switchPreference.isChecked = followsSystem
        // 关闭「跟随系统夜间模式」后，亮/暗两个主题项失去作用，整项收起而不是留灰。
        lightModePreference?.isVisible = followsSystem
        darkModePreference?.isVisible = followsSystem
        fixedModePreference?.apply {
            isVisible = !followsSystem
            summary = getString(
                if (prefs.fixedDarkMode.getValue()) R.string.theme_fixed_dark_summary
                else R.string.theme_fixed_light_summary,
            )
        }
    }
}
