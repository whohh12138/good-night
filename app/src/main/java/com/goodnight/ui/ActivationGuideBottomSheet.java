package com.goodnight.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import com.goodnight.R;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;

/**
 * 标准分步式 ADB 设备所有者激活引导弹窗。
 */
public final class ActivationGuideBottomSheet {

    private ActivationGuideBottomSheet() {
    }

    public static void show(Context context, View snackbarAnchor, String adbCommand) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View root = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_activation_guide, null);
        dialog.setContentView(root);
        UiInsetsHelper.prepareBottomSheet(dialog, root);

        TextView tvCmd = root.findViewById(R.id.tv_adb_command);
        tvCmd.setText(adbCommand);

        root.findViewById(R.id.btn_copy_adb).setOnClickListener(v -> {
            ClipboardManager cm = context.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("adb", adbCommand));
                dialog.dismiss();
                Snackbar.make(snackbarAnchor, R.string.msg_adb_copied, Snackbar.LENGTH_SHORT).show();
            }
        });

        root.findViewById(R.id.btn_guide_close).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }
}
