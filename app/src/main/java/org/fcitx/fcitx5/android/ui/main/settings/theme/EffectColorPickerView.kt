/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 光效颜色调色板。
 *
 * 色值输入框直接嵌在调色板下方，和 HSV / 透明度滑块共用同一份颜色状态：
 * 拖滑块会刷新输入框，输入合法的 ARGB 色值也会反向刷新滑块与预览，避免再弹第二个窗口。
 */
internal class EffectColorPickerView(context: Context, initialColor: Int) : LinearLayout(context) {

    var color = initialColor
        private set

    private val hsv = FloatArray(3)
    private var updatingHex = false

    private val preview = AlphaPreviewSlider(context).apply {
        contentDescription = context.getString(R.string.key_effect_color_preview)
        onAlphaChanged = { alpha ->
            color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
            syncHexInput()
        }
    }

    private val saturationValue = SaturationValuePickerView(context).apply {
        contentDescription = context.getString(R.string.key_effect_color_saturation_value)
        onColorChanged = { saturation, value ->
            hsv[1] = saturation
            hsv[2] = value
            updateColorFromPicker()
        }
    }

    private val hue = HueSliderView(context).apply {
        contentDescription = context.getString(R.string.key_effect_color_hue)
        onHueChanged = { newHue ->
            hsv[0] = newHue
            saturationValue.setHue(newHue)
            updateColorFromPicker()
        }
    }

    private val hexInput = EditText(context).apply {
        hint = context.getString(R.string.key_effect_custom_color_summary)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(9))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingHex) return
                val parsed = parseHexColor(s?.toString().orEmpty()) ?: return
                applyColor(parsed, updateHexInput = false)
            }
        })
    }

    init {
        orientation = VERTICAL
        setPadding(dp(24), dp(8), dp(24), dp(8))

        addView(LinearLayout(context).apply {
            addView(saturationValue, LayoutParams(0, dp(176), 1f))
            addView(hue, LayoutParams(dp(48), dp(176)).apply { marginStart = dp(12) })
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(
            TextView(context).apply { setText(R.string.key_effect_color_preview) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
                bottomMargin = dp(4)
            },
        )
        addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        addView(
            hexInput,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )

        // 把初始颜色同步到所有控件，之后所有改动都走 applyColor / updateColorFromPicker。
        applyColor(initialColor, updateHexInput = true)
    }

    /** 供外部（例如「随机颜色」按钮）切换调色板当前值。 */
    fun setColor(value: Int) = applyColor(value, updateHexInput = true)

    private fun applyColor(value: Int, updateHexInput: Boolean) {
        color = value
        Color.colorToHSV(value, hsv)
        saturationValue.setHue(hsv[0])
        saturationValue.setSaturation(hsv[1])
        saturationValue.setValue(hsv[2])
        hue.setHue(hsv[0])
        preview.setColor(value)
        preview.setAlpha(Color.alpha(value))
        if (updateHexInput) syncHexInput()
    }

    private fun updateColorFromPicker() {
        color = Color.HSVToColor(Color.alpha(color), hsv)
        preview.setColor(color)
        syncHexInput()
    }

    private fun syncHexInput() {
        updatingHex = true
        hexInput.setText(String.format(Locale.ROOT, "#%08X", color))
        hexInput.setSelection(hexInput.text?.length ?: 0)
        updatingHex = false
    }

    private fun parseHexColor(raw: String): Int? {
        val value = raw.trim().trimStart('#')
        if (value.length != 6 && value.length != 8) return null
        return try {
            if (value.length == 6) Color.parseColor("#FF$value") else Color.parseColor("#$value")
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
