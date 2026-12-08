/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class SpaceKeyLabelMode(override val stringRes: Int) : ManagedPreferenceEnum {
    /** 显示当前 Rime 方案名（ascii 态显示「英文模式」）。 */
    SubModeOnly(R.string.space_key_label_mode_submode_only),
    /** 空格键只显示 Rime 的 ascii_mode 开关状态：英文模式 / 中文模式。 */
    AsciiMode(R.string.space_key_label_mode_ascii_mode);
}
