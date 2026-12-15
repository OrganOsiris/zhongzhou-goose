/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.group

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.activityViewModels
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.tabs.TabLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.search.scrollToPendingPreference
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.setup

/**
 * 通用分组页：按 [SettingsGroupSpec] 渲染一组带图标的跳转入口。
 *
 * 条目分节时（见 [SettingsGroupSection]），页面顶部出现一排标签，一次只显示一节；
 * 只有一节时不显示标签，避免为一个标签浪费一行高度。
 *
 * 找不到分组规格时（例如规格表被改而路由仍指向旧 id）只显示空页，不崩溃——
 * 设置页因为一个过期路由而闪退的代价远大于空白页。
 */
class SettingsGroupFragment : PaddingPreferenceFragment() {

    private class EntryPreference(
        context: Context,
        private val singleLineSummary: Boolean
    ) : Preference(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            if (!singleLineSummary) return
            (holder.findViewById(android.R.id.summary) as? TextView)?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
    }

    private val args by lazyRoute<SettingsRoute.SettingsGroup>()
    private val viewModel: MainViewModel by activityViewModels()

    private val spec: SettingsGroupSpec? get() = SettingsGroupSpecs.find(args.id)

    private var sections: List<SettingsGroupSection> = emptyList()
    private var selectedSection = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedSection = savedInstanceState?.getInt(STATE_SECTION, 0) ?: 0
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        sections = spec?.sections(requireContext()).orEmpty()
        if (selectedSection !in sections.indices) selectedSection = 0
        renderSection(selectedSection)
    }

    /**
     * 只渲染当前标签的条目。
     *
     * 用「清空 + 重建」而不是「隐藏其它节」：分组条目没有需要保住状态的输入控件，
     * 重建的代价可以忽略，换来的是列表长度与实际条目一致（滚动条、可见性判断都不会失真）。
     */
    private fun renderSection(index: Int) {
        val screen = preferenceScreen ?: return
        val section = sections.getOrNull(index)
        screen.removeAll()
        section?.entries?.forEach { entry ->
            screen.addPreference(EntryPreference(screen.context, entry.singleLineSummary).apply {
                setup(
                    screen.context.getString(entry.title),
                    entry.summary?.let(screen.context::getString),
                    entry.icon
                ) { launch(entry.action) }
                widgetLayoutResource = R.layout.preference_settings_navigation
            })
        }
    }

    /**
     * 在设置页内容区顶部插入标签栏。
     *
     * 做法是把已有的列表视图移进一个纵向容器：`withSettingsPage` 已经把列表放进了
     * `settings_page_content`，这里再包一层，工具栏与返回动画都不受影响。
     */
    private fun installSectionTabs() {
        if (sections.size <= 1) return
        val root = view ?: return
        val content = root.findViewById<ViewGroup>(R.id.settings_page_content) ?: return
        if (content.childCount == 0) return
        val list = content.getChildAt(0)
        content.removeAllViews()
        val context = requireContext()
        val tabs = TabLayout(context).apply {
            setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
            setTabTextColors(
                settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant),
                settingsColor(androidx.appcompat.R.attr.colorPrimary)
            )
            tabMode = TabLayout.MODE_SCROLLABLE
            tabGravity = TabLayout.GRAVITY_CENTER
            isTabIndicatorFullWidth = false
            sections.forEach { addTab(newTab().setText(it.title)) }
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    if (tab.position == selectedSection) return
                    selectedSection = tab.position
                    renderSection(selectedSection)
                    listView?.scrollToPosition(0)
                }

                override fun onTabUnselected(tab: TabLayout.Tab) {}

                override fun onTabReselected(tab: TabLayout.Tab) {}
            })
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabs, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(list, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))
        }
        content.addView(column, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        tabs.getTabAt(selectedSection)?.select()
    }

    /**
     * 搜索跳转的滚动定位。
     *
     * 本页不是 `ManagedPreferenceFragment` 的子类（它不持有 provider），
     * 所以不会自动接入，需要像 `KeyboardModesFragment` 那样手工调用。
     * 放在 `onViewCreated`（super 之后）：`onCreatePreferences` 执行时 `listView`
     * 还可能为空。
     */
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        installSectionTabs()
        scrollToPendingPreference(viewModel)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SECTION, selectedSection)
    }

    private fun launch(action: SettingsGroupAction) = when (action) {
        is SettingsGroupAction.Route -> navigateWithAnim(action.route)
        is SettingsGroupAction.Launch ->
            startActivity(Intent(requireContext(), action.activityClass))
    }

    private companion object {
        const val STATE_SECTION = "settings_group_section"
    }
}
