/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Build
import android.os.UserManager
import android.view.View
import android.view.Menu
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.keyboardtest.KeyboardTestDialog
import org.fcitx.fcitx5.android.ui.main.keyboardtest.KeyboardTestMenu
import org.fcitx.fcitx5.android.utils.Locales
import org.fcitx.fcitx5.android.utils.settingsColor

/**
 * Shared Material theme for app pages, floating editors and transparent selection hosts.
 * 设置界面配色引擎已移除：所有设置页固定使用系统动态色主题（跟随系统明暗）。
 */
abstract class SettingsUiActivity : AppCompatActivity() {
    private var keyboardTest: KeyboardTestDialog? = null
    protected open val floatingSettingsWindow: Boolean get() = false
    protected open val transparentSettingsWindow: Boolean get() = false

    internal fun showKeyboardTest() {
        if (isFinishing || isDestroyed || keyboardTest?.isShowing == true) return
        keyboardTest = KeyboardTestDialog(this).also { dialog ->
            dialog.setOnDismissListener { if (keyboardTest === dialog) keyboardTest = null }
            dialog.show()
        }
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val prepared = super.onPrepareOptionsMenu(menu)
        if (supportActionBar != null && !floatingSettingsWindow && !transparentSettingsWindow) KeyboardTestMenu.add(menu, this)
        return prepared
    }

    override fun onStop() {
        keyboardTest?.dismiss()
        super.onStop()
    }

    private fun applyWindowTheme() {
        when {
            floatingSettingsWindow -> theme.applyStyle(R.style.ThemeOverlay_FcitxSettings_Floating, true)
            transparentSettingsWindow -> theme.applyStyle(R.style.ThemeOverlay_FcitxSettings_Transparent, true)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        // 设置界面配色引擎已移除，明暗固定跟随系统；只处理锁屏直启的存储上下文与语言。
        val storageContext = if (Build.VERSION.SDK_INT >= 24 &&
            !newBase.getSystemService(UserManager::class.java).isUserUnlocked) {
            newBase.createDeviceProtectedStorageContext()
        } else newBase
        super.attachBaseContext(storageContext)
        Locales.pinSimplifiedChinese(resources)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_FcitxSettings_System)
        applyWindowTheme()
        super.onCreate(savedInstanceState)
        applyWindowTheme()
        if (floatingSettingsWindow) {
            val shape = ShapeAppearanceModel.builder()
                .setAllCornerSizes(28f * resources.displayMetrics.density).build()
            window.setBackgroundDrawable(MaterialShapeDrawable(shape).apply {
                fillColor = ColorStateList.valueOf(settingsColor(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            })
            return
        }
        if (transparentSettingsWindow) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            return
        }
        window.setBackgroundDrawable(ColorDrawable(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer)))
        val dark = resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bars = if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    /** 设置界面配色引擎已移除，保留空实现兼容子类调用。 */
    protected fun refreshKeyboardPalette() { /* no-op */ }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (floatingSettingsWindow || transparentSettingsWindow) return
        // Own the bottom/side insets once. Individual toolbars own only the status-bar inset.
        // Consuming these here also keeps existing editor/list helpers from adding them twice.
        val content = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val sides = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val bottom = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()
            ).bottom
            view.updatePadding(left = sides.left, right = sides.right, bottom = bottom)
            WindowInsetsCompat.Builder(insets)
                .setInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
        }
        ViewCompat.requestApplyInsets(content)
    }

    override fun setSupportActionBar(toolbar: Toolbar?) {
        super.setSupportActionBar(toolbar)
        toolbar ?: return
        toolbar.elevation = 0f
        toolbar.minimumHeight = (64 * resources.displayMetrics.density).toInt()
        toolbar.setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
        toolbar.setTitleTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
        toolbar.setSubtitleTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        (toolbar as? MaterialToolbar)?.setNavigationIconTint(
            settingsColor(com.google.android.material.R.attr.colorOnSurface)
        )
        if (toolbar.parent !is CollapsingToolbarLayout) {
            val top = toolbar.paddingTop
            ViewCompat.setOnApplyWindowInsetsListener(toolbar) { view, insets ->
                val statusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                view.updatePadding(top = top + statusTop)
                view.minimumHeight = (64 * resources.displayMetrics.density).toInt() + top + statusTop
                insets
            }
        }
    }
}
