package com.goodnight.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.goodnight.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * 结构化确认弹窗工具：使用图标标题 + 分条影响列表替代成段大文字。
 */
public final class ConfirmActionDialog {

    private ConfirmActionDialog() {
    }

    public static void show(
            Context context,
            @DrawableRes int iconRes,
            @ColorRes int iconTintRes,
            @StringRes int titleRes,
            int[] bulletTextResIds,
            @StringRes int positiveTextRes,
            boolean destructive,
            Runnable onConfirm
    ) {
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_confirm_action, null);
        ImageView ivIcon = view.findViewById(R.id.iv_confirm_icon);
        TextView tvTitle = view.findViewById(R.id.tv_confirm_title);
        LinearLayout bulletsContainer = view.findViewById(R.id.layout_bullets);

        ivIcon.setImageResource(iconRes);
        ivIcon.setColorFilter(ContextCompat.getColor(context, iconTintRes));
        tvTitle.setText(titleRes);

        float density = context.getResources().getDisplayMetrics().density;
        int textGap = Math.round(10 * density);
        int rowBottomMargin = Math.round(8 * density);

        for (int resId : bulletTextResIds) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rowParams.bottomMargin = rowBottomMargin;
            row.setLayoutParams(rowParams);

            TextView tvBullet = new TextView(context);
            tvBullet.setText(resId);
            tvBullet.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvBullet.setLineSpacing(2f * density, 1f);
            tvBullet.setTextColor(ContextCompat.getColor(context, R.color.text_secondary));
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
            );
            textParams.setMarginStart(textGap);
            tvBullet.setLayoutParams(textParams);

            // 按当前字号与字体度量居中对齐第一行文字，避免大字体下圆点偏上
            Paint.FontMetricsInt fm = tvBullet.getPaint().getFontMetricsInt();
            int dotSize = Math.max(Math.round(6 * density), Math.round(tvBullet.getTextSize() * 0.42f));
            int firstLineCenterY = -fm.top + Math.round((fm.ascent + fm.descent) / 2f);
            int dotTopMargin = Math.max(0, firstLineCenterY - dotSize / 2);

            View dot = new View(context);
            dot.setBackgroundResource(R.drawable.ic_bullet);
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSize, dotSize);
            dotParams.topMargin = dotTopMargin;
            dot.setLayoutParams(dotParams);

            row.addView(dot);
            row.addView(tvBullet);
            bulletsContainer.addView(row);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(view)
                .setPositiveButton(positiveTextRes, (d, which) -> onConfirm.run())
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.show();

        if (destructive) {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                    .setTextColor(ContextCompat.getColor(context, R.color.state_danger));
        }
    }
}
