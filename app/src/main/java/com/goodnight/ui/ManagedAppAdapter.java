package com.goodnight.ui;

import android.content.Context;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.goodnight.R;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ManagedAppDisplayItem;
import com.goodnight.policy.InstalledAppsRepository;
import com.google.android.material.button.MaterialButton;

/**
 * 已管控应用卡片列表适配器：三段式展示「图标+应用名 | 唯一管控方案 | 当前状态」。
 */
public final class ManagedAppAdapter extends ListAdapter<ManagedAppDisplayItem, ManagedAppAdapter.ViewHolder> {

    public interface OnManagedAppListener {
        void onCardClick(ManagedAppDisplayItem item);

        void onRemoveClick(ManagedAppDisplayItem item);

        void onCheckUnfreezeClick();

        void onErrorDetailClick(ManagedAppDisplayItem item);

        void onRetryClick(ManagedAppDisplayItem item);
    }

    private final InstalledAppsRepository appsRepository;
    private final OnManagedAppListener listener;

    public ManagedAppAdapter(
            InstalledAppsRepository appsRepository,
            OnManagedAppListener listener
    ) {
        super(DIFF_CALLBACK);
        this.appsRepository = appsRepository;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_managed_app, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        ManagedAppDisplayItem item = getItem(position);
        AppControlRule rule = item.getRule();
        Context context = holder.itemView.getContext();

        appsRepository.bindIcon(holder.ivIcon, item.getPackageName());
        holder.tvName.setText(item.getLabel());

        boolean locked = rule.isLocked();
        holder.btnRemove.setVisibility(locked ? View.GONE : View.VISIBLE);
        holder.ivLockedIcon.setVisibility(locked ? View.VISIBLE : View.GONE);

        bindPlanColumn(holder, rule);
        bindStatusColumn(holder, item, rule, context);
        bindErrorBar(holder, item, context);

        holder.itemView.setOnClickListener(v -> listener.onCardClick(item));
        holder.btnRemove.setOnClickListener(locked ? null : v -> listener.onRemoveClick(item));
    }

    private void bindPlanColumn(ViewHolder holder, AppControlRule rule) {
        ControlMode mode = rule.getMode();
        if (mode == ControlMode.BLOCK_OPEN) {
            UiStyleHelper.stylePill(holder.tvPlanPill, R.string.rule_block_open,
                    R.color.state_danger, R.color.state_danger_soft);
        } else if (mode == ControlMode.TIMED_QUOTA) {
            UiStyleHelper.stylePill(holder.tvPlanPill, R.string.rule_timed_control,
                    R.color.brand_primary, R.color.brand_primary_soft);
        } else if (mode == ControlMode.SCHEDULED_FREEZE) {
            UiStyleHelper.stylePill(holder.tvPlanPill, R.string.rule_scheduled_freeze,
                    R.color.state_warn, R.color.state_warn_soft);
        } else {
            UiStyleHelper.stylePill(holder.tvPlanPill, R.string.badge_not_installed,
                    R.color.text_secondary, R.color.surface_subtle);
        }
    }

    private void bindStatusColumn(
            ViewHolder holder,
            ManagedAppDisplayItem item,
            AppControlRule rule,
            Context context
    ) {
        holder.tvStatusSub.setVisibility(View.GONE);
        holder.layoutStatusCol.setOnClickListener(null);
        holder.layoutStatusCol.setClickable(false);

        if (!item.isInstalled()) {
            UiStyleHelper.stylePill(holder.tvStatusPill, R.string.badge_not_installed,
                    R.color.text_secondary, R.color.surface_subtle);
            return;
        }
        if (item.isStateReadFailed()) {
            UiStyleHelper.stylePill(holder.tvStatusPill, R.string.badge_status_error,
                    R.color.state_warn, R.color.state_warn_soft);
            return;
        }

        ControlMode mode = rule.getMode();
        if (item.isSuspended()) {
            UiStyleHelper.stylePill(holder.tvStatusPill, R.string.badge_suspended,
                    R.color.state_danger, R.color.state_danger_soft);
            if (mode == ControlMode.TIMED_QUOTA && rule.getUnfreezeAtMillis() > 0L) {
                long unfreezeAt = rule.getUnfreezeAtMillis();
                CharSequence timeText = DateFormat.format("HH:mm:ss", unfreezeAt);
                holder.tvStatusSub.setVisibility(View.VISIBLE);
                if (System.currentTimeMillis() >= unfreezeAt) {
                    holder.tvStatusSub.setText(context.getString(R.string.status_unfreeze_ready_short, timeText));
                    holder.tvStatusSub.setTextColor(ContextCompat.getColor(context, R.color.state_ok));
                    holder.layoutStatusCol.setClickable(true);
                    holder.layoutStatusCol.setOnClickListener(v -> listener.onCheckUnfreezeClick());
                } else {
                    holder.tvStatusSub.setText(context.getString(R.string.status_unfreeze_at_short, timeText));
                    holder.tvStatusSub.setTextColor(ContextCompat.getColor(context, R.color.state_warn));
                }
            }
            return;
        }

        if (mode == ControlMode.TIMED_QUOTA && rule.getUnfreezeAtMillis() == 0L) {
            UiStyleHelper.stylePill(holder.tvStatusPill, R.string.badge_watching,
                    R.color.brand_primary, R.color.brand_primary_soft);
        } else {
            UiStyleHelper.stylePill(holder.tvStatusPill, R.string.badge_running,
                    R.color.state_ok, R.color.state_ok_soft);
        }
    }

    private void bindErrorBar(ViewHolder holder, ManagedAppDisplayItem item, Context context) {
        String err = item.getRule().getLastError();
        if (err == null || err.isEmpty()) {
            holder.layoutError.setVisibility(View.GONE);
            return;
        }
        holder.layoutError.setVisibility(View.VISIBLE);
        holder.tvError.setText(context.getString(R.string.badge_rule_error, err));
        holder.btnErrorDetail.setOnClickListener(v -> listener.onErrorDetailClick(item));
        holder.btnErrorRetry.setOnClickListener(v -> listener.onRetryClick(item));
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivIcon;
        final TextView tvName;
        final TextView tvPlanPill;
        final LinearLayout layoutStatusCol;
        final TextView tvStatusPill;
        final TextView tvStatusSub;
        final ImageButton btnRemove;
        final ImageView ivLockedIcon;
        final View layoutError;
        final TextView tvError;
        final MaterialButton btnErrorDetail;
        final MaterialButton btnErrorRetry;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivIcon = itemView.findViewById(R.id.iv_app_icon);
            tvName = itemView.findViewById(R.id.tv_app_name);
            tvPlanPill = itemView.findViewById(R.id.tv_plan_pill);
            layoutStatusCol = itemView.findViewById(R.id.layout_status_col);
            tvStatusPill = itemView.findViewById(R.id.tv_status_pill);
            tvStatusSub = itemView.findViewById(R.id.tv_status_sub);
            btnRemove = itemView.findViewById(R.id.btn_remove_app);
            ivLockedIcon = itemView.findViewById(R.id.iv_locked_icon);
            layoutError = itemView.findViewById(R.id.layout_rule_error);
            tvError = itemView.findViewById(R.id.tv_rule_error);
            btnErrorDetail = itemView.findViewById(R.id.btn_error_detail);
            btnErrorRetry = itemView.findViewById(R.id.btn_error_retry);
        }
    }

    private static final DiffUtil.ItemCallback<ManagedAppDisplayItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(
                        @NonNull ManagedAppDisplayItem oldItem,
                        @NonNull ManagedAppDisplayItem newItem
                ) {
                    return oldItem.getPackageName().equals(newItem.getPackageName());
                }

                @Override
                public boolean areContentsTheSame(
                        @NonNull ManagedAppDisplayItem oldItem,
                        @NonNull ManagedAppDisplayItem newItem
                ) {
                    AppControlRule o = oldItem.getRule();
                    AppControlRule n = newItem.getRule();
                    String oErr = o.getLastError() == null ? "" : o.getLastError();
                    String nErr = n.getLastError() == null ? "" : n.getLastError();
                    return oldItem.getLabel().equals(newItem.getLabel())
                            && oldItem.isInstalled() == newItem.isInstalled()
                            && oldItem.isSuspended() == newItem.isSuspended()
                            && oldItem.isUninstallBlocked() == newItem.isUninstallBlocked()
                            && oldItem.isStateReadFailed() == newItem.isStateReadFailed()
                            && o.getMode().equals(n.getMode())
                            && o.getScheduleRanges().equals(n.getScheduleRanges())
                            && o.getUnfreezeAtMillis() == n.getUnfreezeAtMillis()
                            && o.isLocked() == n.isLocked()
                            && oErr.equals(nErr);
                }
            };
}
