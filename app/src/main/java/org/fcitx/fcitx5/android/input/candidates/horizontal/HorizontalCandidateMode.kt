/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class HorizontalCandidateMode(override val stringRes: Int) : ManagedPreferenceEnum {
    NeverFillWidth(R.string.horizontal_candidate_never_fill),
    AutoFillWidth(R.string.horizontal_candidate_auto_fill),
    AlwaysFillWidth(R.string.horizontal_candidate_always_fill),

    /**
     * 所有候选排成一行（不换行），超出屏幕的部分整栏左右滑动查看；
     * 超出部分也可以点展开按钮查看全部候选。
     */
    ScrollableRow(R.string.horizontal_candidate_scrollable_row);
}
