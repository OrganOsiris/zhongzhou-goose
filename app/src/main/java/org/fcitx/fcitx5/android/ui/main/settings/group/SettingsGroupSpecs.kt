/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.group

import android.app.Activity
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.behavior.FontsetEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TextKeyboardLayoutProfileManagerActivity
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeListActivity
import org.fcitx.fcitx5.android.ui.main.settings.im.RimeEngineManagerActivity
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginsActivity

/** 分组内一条目的跳转目标。 */
sealed interface SettingsGroupAction {
    data class Route(val route: SettingsRoute) : SettingsGroupAction
    data class Launch(val activityClass: Class<out Activity>) : SettingsGroupAction
}

/** 分组内一条设置入口。 */
data class SettingsGroupEntry(
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    @StringRes val summary: Int? = null,
    val action: SettingsGroupAction,
    val singleLineSummary: Boolean = false
) {
    companion object {
        fun route(
            @StringRes title: Int,
            @DrawableRes icon: Int,
            route: SettingsRoute,
            @StringRes summary: Int? = null,
            singleLineSummary: Boolean = false
        ) = SettingsGroupEntry(title, icon, summary, SettingsGroupAction.Route(route), singleLineSummary)

        fun activity(
            @StringRes title: Int,
            @DrawableRes icon: Int,
            activityClass: Class<out Activity>,
            @StringRes summary: Int? = null,
            singleLineSummary: Boolean = false
        ) = SettingsGroupEntry(title, icon, summary, SettingsGroupAction.Launch(activityClass),
            singleLineSummary)
    }
}

/**
 * 分组页内的一个分节，对应页面顶部的一个标签。
 *
 * 分节是**导航层**的概念：条目多到一屏放不下、且彼此属于不同用途时（例如「外观」下的
 * 主题、图标字体、特效），按标签切开比一路往下滚更容易找到目标。
 */
data class SettingsGroupSection(
    @StringRes val title: Int,
    val entries: List<SettingsGroupEntry>
)

/**
 * 设置首页的一级分组。
 *
 * 设计说明：分组页用**一张规格表 + 一个通用 Fragment** 实现，而不是为每个分组
 * 各写一个 Fragment——分组的全部内容就是「若干条带图标的跳转入口」，没有各自
 * 独有的状态或逻辑，建多个几乎相同的类只会增加维护面。
 *
 * 分组与分节的划分沿用参考版（Tigcitr v0.4.15）的分类，并按本版实际功能收敛：
 * 输入设置、外观、虚拟键盘、便捷功能、高级。数据与备份一组已删除——本版的
 * 数据备份模块早已精简，留下空壳只会让用户点进去找不到东西；输入统计与字词云
 * 改为首页直达。
 * 注意「虚拟键盘」一组没有出现在这里：它直接复用既有的 VirtualKeyboard 页
 * （那边已是五个子分组的列表），另建一个分组页只会产生两个重复入口。
 */
data class SettingsGroupSpec(
    val id: String,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    /** 条目在页面上的显示顺序。需要 Context 是因为 rime 配置页的标题要参与路由参数。 */
    val sections: (Context) -> List<SettingsGroupSection>
) {
    /** 展平后的条目，供只关心「有哪些入口」的调用方使用。 */
    fun entries(context: Context): List<SettingsGroupEntry> =
        sections(context).flatMap { it.entries }
}

object SettingsGroupSpecs {

    /** Additional tool in the existing keyboard editors group; the quick selector stays. */
    val keyboardLayoutManager = SettingsGroupEntry.activity(
        R.string.text_keyboard_layout_manage_title,
        R.drawable.ic_baseline_keyboard_24,
        TextKeyboardLayoutProfileManagerActivity::class.java
    )

    const val ID_INPUT = "input"
    const val ID_APPEARANCE = "appearance"
    const val ID_CONVENIENCE = "convenience"
    const val ID_ADVANCED = "advanced"

    private val all: List<SettingsGroupSpec> = listOf(
        SettingsGroupSpec(
            id = ID_INPUT,
            title = R.string.settings_group_input,
            summary = R.string.settings_group_input_summary,
            icon = R.drawable.ic_status_rime,
            sections = { context ->
                listOf(
                    SettingsGroupSection(
                        R.string.settings_section_input_method,
                        listOf(
                            // 引擎/方案的切换是配置输入法的第一步，因此排在本组首节。
                            // 「输入类型」入口已删：其 MultiSelect 内容与「启用的输入方案」
                            // （schema-selector）重复，保留两条路径只会让人困惑。
                            SettingsGroupEntry.route(
                                R.string.rime_settings,
                                R.drawable.ic_status_rime,
                                SettingsRoute.InputMethodConfig(
                                    context.getString(R.string.rime_settings), "rime"
                                ),
                                R.string.settings_home_rime_engine_summary
                            ),
                            SettingsGroupEntry.activity(
                                R.string.rime_engine_variants_title,
                                R.drawable.ic_baseline_extension_24,
                                RimeEngineManagerActivity::class.java
                            )
                        )
                    ),
                    SettingsGroupSection(
                        R.string.settings_section_voice,
                        listOf(
                            SettingsGroupEntry.route(
                                R.string.keyboard_category_voice,
                                R.drawable.ic_baseline_keyboard_voice_24,
                                SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_VOICE)
                            )
                        )
                    )
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_APPEARANCE,
            title = R.string.settings_group_appearance,
            summary = R.string.settings_group_appearance_summary,
            icon = R.drawable.ic_baseline_palette_24,
            sections = {
                listOf(
                    // 外观只有三条，平铺一层即可；特效在主题页里是第三个标签。
                    SettingsGroupSection(
                        R.string.settings_section_icons_fonts,
                        listOf(
                            SettingsGroupEntry.route(
                                R.string.theme,
                                R.drawable.ic_baseline_palette_24,
                                SettingsRoute.Theme
                            ),
                            SettingsGroupEntry.activity(
                                R.string.icon_theme,
                                R.drawable.ic_icon_theme_24,
                                IconThemeListActivity::class.java
                            ),
                            SettingsGroupEntry.activity(
                                R.string.edit_fontset,
                                R.drawable.ic_baseline_text_format_24,
                                FontsetEditorActivity::class.java
                            )
                        )
                    )
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_CONVENIENCE,
            title = R.string.settings_group_convenience,
            summary = R.string.settings_group_convenience_summary,
            icon = R.drawable.ic_clipboard,
            sections = {
                listOf(
                    // 只有四条，平铺一层；分标签反而多一次切换。
                    SettingsGroupSection(
                        R.string.settings_group_convenience,
                        listOf(
                            SettingsGroupEntry.route(
                                R.string.clipboard,
                                R.drawable.ic_clipboard,
                                SettingsRoute.Clipboard
                            ),
                            SettingsGroupEntry.route(
                                R.string.text_editing,
                                R.drawable.ic_cursor_move,
                                SettingsRoute.TextEditing
                            ),
                            SettingsGroupEntry.route(
                                R.string.emoji_and_symbols,
                                R.drawable.ic_baseline_emoji_symbols_24,
                                SettingsRoute.Symbol
                            ),
                            SettingsGroupEntry.activity(
                                R.string.js_voice_plugins_title,
                                R.drawable.ic_baseline_extension_24,
                                JsVoicePluginsActivity::class.java,
                                R.string.js_voice_plugins_summary
                            )
                        )
                    )
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_ADVANCED,
            title = R.string.settings_group_advanced,
            summary = R.string.settings_group_advanced_summary,
            icon = R.drawable.ic_baseline_more_horiz_24,
            sections = {
                listOf(
                    // 三条平铺：全局选项、关于、开发者。「附加组件」入口已删：
                    // Rime 插件属于开发者/深度用户范畴，普通用户点进去只会看到一列
                    // 陌生的 .so；仍有需要时可经自定义动作 addon_list 打开。
                    SettingsGroupSection(
                        R.string.settings_group_advanced,
                        listOf(
                            SettingsGroupEntry.route(
                                R.string.settings_advanced_options_title,
                                R.drawable.ic_baseline_tune_24,
                                SettingsRoute.Advanced,
                                R.string.settings_advanced_options_summary
                            ),
                            SettingsGroupEntry.route(
                                R.string.about,
                                R.drawable.ic_baseline_info_24,
                                SettingsRoute.About
                            ),
                            SettingsGroupEntry.route(
                                R.string.developer,
                                R.drawable.ic_baseline_code_24,
                                SettingsRoute.Developer
                            )
                        )
                    )
                )
            }
        )
    )

    fun find(id: String): SettingsGroupSpec? = all.firstOrNull { it.id == id }
}
