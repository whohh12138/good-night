package com.goodnight.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/**
 * 统一处理 Android 15 (targetSdk 35) 边到边系统栏内边距，避免顶部状态栏或底部手势条遮挡内容。
 */
public final class UiInsetsHelper {

    private UiInsetsHelper() {
    }

    public static void applySystemBarPadding(View rootView) {
        final int initialLeft = rootView.getPaddingLeft();
        final int initialTop = rootView.getPaddingTop();
        final int initialRight = rootView.getPaddingRight();
        final int initialBottom = rootView.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(
                    initialLeft + bars.left,
                    initialTop + bars.top,
                    initialRight + bars.right,
                    initialBottom + bars.bottom
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(rootView);
    }

    /**
     * 为 BottomSheetDialog 统一设置全展开态与底部导航/手势栏安全内边距（避免重复叠加）。
     */
    public static void prepareBottomSheet(BottomSheetDialog dialog, View contentRoot) {
        if (contentRoot != null) {
            View paddingTarget = contentRoot;
            if (contentRoot instanceof NestedScrollView) {
                NestedScrollView scrollView = (NestedScrollView) contentRoot;
                scrollView.setClipToPadding(false);
                if (scrollView.getChildCount() > 0) {
                    paddingTarget = scrollView.getChildAt(0);
                }
            }
            final View target = paddingTarget;
            final int initialLeft = target.getPaddingLeft();
            final int initialTop = target.getPaddingTop();
            final int initialRight = target.getPaddingRight();
            final int initialBottom = target.getPaddingBottom();

            ViewCompat.setOnApplyWindowInsetsListener(contentRoot, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                FrameLayout sheetContainer = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                int parentBottomPad = sheetContainer != null ? sheetContainer.getPaddingBottom() : 0;
                int extraBottom = Math.max(0, bars.bottom - parentBottomPad);
                target.setPadding(
                        initialLeft + bars.left,
                        initialTop,
                        initialRight + bars.right,
                        initialBottom + extraBottom
                );
                return insets;
            });
        }

        dialog.setOnShowListener(d -> {
            BottomSheetBehavior<FrameLayout> behavior = dialog.getBehavior();
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            if (contentRoot != null) {
                ViewCompat.requestApplyInsets(contentRoot);
            }
        });
    }
}
