package com.goodnight.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;

/**
 * 统一的胶囊状态标签配色工具。
 */
public final class UiStyleHelper {

    private UiStyleHelper() {
    }

    public static void stylePill(
            TextView view,
            @StringRes int textRes,
            @ColorRes int textColorRes,
            @ColorRes int bgColorRes
    ) {
        Context context = view.getContext();
        view.setText(textRes);
        view.setTextColor(ContextCompat.getColor(context, textColorRes));
        view.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(context, bgColorRes)));
    }
}
