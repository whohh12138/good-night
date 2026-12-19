package com.goodnight.model;

/**
 * 首页顶部「已管控应用」卡片所需的组合展示模型。
 */
public final class ManagedAppDisplayItem {

    private final AppControlRule rule;
    private final String label;
    private final boolean installed;
    private final boolean suspended;
    private final boolean uninstallBlocked;
    private final boolean stateReadFailed;

    public ManagedAppDisplayItem(
            AppControlRule rule,
            String label,
            boolean installed,
            boolean suspended,
            boolean uninstallBlocked,
            boolean stateReadFailed
    ) {
        this.rule = rule;
        this.label = label;
        this.installed = installed;
        this.suspended = suspended;
        this.uninstallBlocked = uninstallBlocked;
        this.stateReadFailed = stateReadFailed;
    }

    public AppControlRule getRule() {
        return rule;
    }

    public String getPackageName() {
        return rule.getPackageName();
    }

    public String getLabel() {
        return label;
    }

    public boolean isInstalled() {
        return installed;
    }

    public boolean isSuspended() {
        return suspended;
    }

    public boolean isUninstallBlocked() {
        return uninstallBlocked;
    }

    public boolean isStateReadFailed() {
        return stateReadFailed;
    }
}
