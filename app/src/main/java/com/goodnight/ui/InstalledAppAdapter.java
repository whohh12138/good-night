package com.goodnight.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.goodnight.R;
import com.goodnight.model.InstalledAppInfo;
import com.goodnight.policy.InstalledAppsRepository;

/**
 * 已安装应用选择页列表适配器。
 */
public final class InstalledAppAdapter extends ListAdapter<InstalledAppAdapter.PickerItem, InstalledAppAdapter.ViewHolder> {

    public static final class PickerItem {
        public final InstalledAppInfo app;
        public final boolean managed;
        public final boolean locked;

        public PickerItem(InstalledAppInfo app, boolean managed, boolean locked) {
            this.app = app;
            this.managed = managed;
            this.locked = locked;
        }
    }

    public interface OnAppClickListener {
        void onAppClick(InstalledAppInfo app);
    }

    private final InstalledAppsRepository appsRepository;
    private final OnAppClickListener listener;

    public InstalledAppAdapter(
            InstalledAppsRepository appsRepository,
            OnAppClickListener listener
    ) {
        super(DIFF_CALLBACK);
        this.appsRepository = appsRepository;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_installed_app, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        PickerItem pickerItem = getItem(position);
        InstalledAppInfo item = pickerItem.app;
        appsRepository.bindIcon(holder.ivIcon, item.getPackageName());
        holder.tvName.setText(item.getLabel());
        holder.tvPackage.setText(item.getPackageName());
        holder.tvSystemBadge.setVisibility(item.isSystemApp() ? View.VISIBLE : View.GONE);
        if (pickerItem.managed) {
            holder.tvManagedBadge.setVisibility(View.VISIBLE);
            if (pickerItem.locked) {
                UiStyleHelper.stylePill(holder.tvManagedBadge, R.string.picker_badge_locked,
                        R.color.state_warn, R.color.state_warn_soft);
            } else {
                UiStyleHelper.stylePill(holder.tvManagedBadge, R.string.picker_badge_managed,
                        R.color.brand_primary, R.color.brand_primary_soft);
            }
        } else {
            holder.tvManagedBadge.setVisibility(View.GONE);
        }
        holder.itemView.setOnClickListener(v -> listener.onAppClick(item));
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivIcon;
        final TextView tvName;
        final TextView tvPackage;
        final TextView tvSystemBadge;
        final TextView tvManagedBadge;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivIcon = itemView.findViewById(R.id.iv_app_icon);
            tvName = itemView.findViewById(R.id.tv_app_name);
            tvPackage = itemView.findViewById(R.id.tv_package_name);
            tvSystemBadge = itemView.findViewById(R.id.tv_system_badge);
            tvManagedBadge = itemView.findViewById(R.id.tv_managed_badge);
        }
    }

    private static final DiffUtil.ItemCallback<PickerItem> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull PickerItem oldItem, @NonNull PickerItem newItem) {
                    return oldItem.app.getPackageName().equals(newItem.app.getPackageName());
                }

                @Override
                public boolean areContentsTheSame(@NonNull PickerItem oldItem, @NonNull PickerItem newItem) {
                    return oldItem.managed == newItem.managed
                            && oldItem.locked == newItem.locked
                            && oldItem.app.getPackageName().equals(newItem.app.getPackageName())
                            && oldItem.app.getLabel().equals(newItem.app.getLabel())
                            && oldItem.app.isSystemApp() == newItem.app.isSystemApp();
                }
            };
}
