/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.companion

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.companion.CompanionTheme
import org.fcitx.fcitx5.android.data.companion.CompanionThemeManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.utils.FileNames
import org.fcitx.fcitx5.android.utils.settingsColor
import splitties.dimensions.dp

/**
 * 「伙伴主题」设置页。
 *
 * 交互与图标主题一致：导入文件 → 列表里选一个 → 键盘底部的伙伴栏立刻换成它。
 * 主题文件自己声明 overlay 类型与参数（见 CompanionTheme），这里只负责导入、选择、删除。
 */
class CompanionThemeListActivity : SettingsUiActivity() {

    private companion object {
        const val MENU_IMPORT_JSON = 1
        const val MENU_IMPORT_ZIP = 2

        /** 与 CompanionThemeManager 的上限保持一致，避免先把超大文件读进内存。 */
        const val MAX_JSON_BYTES = 512 * 1024

        const val MATCH_PARENT = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP_CONTENT = LinearLayout.LayoutParams.WRAP_CONTENT
    }

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private var themes: List<CompanionTheme> = emptyList()

    private lateinit var listContainer: LinearLayout
    private lateinit var emptyView: TextView

    private val jsonImportLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let(::importJson) }

    private val zipImportLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let(::importZip) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = MaterialToolbar(this).apply {
            title = getString(R.string.companion_theme)
            setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
        }
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        root.addView(toolbar)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        content.addView(buildEnableRow())
        content.addView(sectionTitle(getString(R.string.companion_theme)))
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listContainer)
        emptyView = TextView(this).apply {
            text = getString(R.string.companion_theme_empty)
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp(8), 0, dp(8))
        }
        content.addView(emptyView)
        content.addView(hintText(getString(R.string.companion_theme_format_hint)))
        content.addView(hintText(getString(R.string.companion_bar_enabled_summary)))

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    // ------------------------------------------------------------ UI 构建

    private fun buildEnableRow(): LinearLayout {
        val switch = SwitchCompat(this).apply {
            text = getString(R.string.companion_bar_enabled)
            isChecked = keyboardPrefs.companionBarEnabled.getValue()
            setOnCheckedChangeListener { _, checked ->
                keyboardPrefs.companionBarEnabled.setValue(checked)
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(switch)
        }
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(settingsColor(androidx.appcompat.R.attr.colorPrimary))
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun hintText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        setPadding(0, dp(6), 0, 0)
    }

    private fun refresh() {
        themes = CompanionThemeManager.listThemes()
        val activeId = CompanionThemeManager.activeThemeResolvedId()
        listContainer.removeAllViews()
        listContainer.addView(
            themeRow(
                title = getString(R.string.companion_theme_builtin),
                subtitle = "overlay: wave",
                active = activeId.isBlank(),
                onClick = {
                    CompanionThemeManager.setActiveThemeId("")
                    refresh()
                },
                onLongClick = null
            )
        )
        themes.forEach { theme ->
            val id = FileNames.sanitize(theme.name)
            val params = theme.overlay.params
            listContainer.addView(
                themeRow(
                    title = theme.name,
                    subtitle = "overlay: ${theme.overlay.type.name.lowercase()} · " +
                        "栏高 ${params.barHeightPercent.toInt()}% · " +
                        "帧 ${theme.idleFrames.size}/${theme.typingFrames.size}",
                    active = id == activeId,
                    onClick = {
                        CompanionThemeManager.setActiveThemeId(id)
                        refresh()
                    },
                    onLongClick = {
                        MaterialAlertDialogBuilder(this)
                            .setMessage(getString(R.string.companion_theme_delete_confirm, theme.name))
                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                CompanionThemeManager.deleteTheme(id)
                                toast(getString(R.string.companion_theme_deleted))
                                refresh()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                )
            )
        }
        emptyView.visibility = if (themes.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun themeRow(
        title: String,
        subtitle: String,
        active: Boolean,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)?
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            onLongClick?.let { action -> setOnLongClickListener { action(); true } }
            // 选中行用强调色描边，不需要额外的图标资源。
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(settingsColor(com.google.android.material.R.attr.colorSurfaceVariant))
                if (active) {
                    setStroke(dp(2), settingsColor(androidx.appcompat.R.attr.colorPrimary))
                }
            }
        }
        row.addView(TextView(this).apply {
            text = if (active) "$title  ·  ${getString(R.string.companion_theme_in_use)}" else title
            textSize = 15f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
        })
        row.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        row.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
        return row
    }

    // ------------------------------------------------------------ 菜单 / 导入

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(Menu.NONE, MENU_IMPORT_JSON, Menu.NONE, getString(R.string.companion_theme_import_json))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_IMPORT_ZIP, Menu.NONE, getString(R.string.companion_theme_import_zip))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        MENU_IMPORT_JSON -> {
            jsonImportLauncher.launch("application/json")
            true
        }

        MENU_IMPORT_ZIP -> {
            zipImportLauncher.launch("application/zip")
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    private fun importJson(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes()
                    } ?: error("无法读取文件")
                    require(bytes.size <= MAX_JSON_BYTES) { "文件过大" }
                    // 编码判定交给 CompanionThemeManager：兼容 BOM / UTF-8 / GBK。
                    CompanionThemeManager.importFromJson(bytes)
                }
            }
            handleImportResult(result)
        }
    }

    private fun importZip(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { input ->
                        CompanionThemeManager.importFromZip(input)
                    } ?: error("无法读取文件")
                }
            }
            handleImportResult(result)
        }
    }

    private fun handleImportResult(result: Result<CompanionTheme>) {
        result.onSuccess { theme ->
            // 导入即启用：用户导入一个伙伴主题，本来就是为了马上看到它。
            CompanionThemeManager.setActiveThemeId(FileNames.sanitize(theme.name))
            toast(getString(R.string.companion_theme_imported, theme.name))
            refresh()
        }.onFailure {
            toast(getString(R.string.companion_theme_import_failed, it.localizedMessage ?: ""))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
