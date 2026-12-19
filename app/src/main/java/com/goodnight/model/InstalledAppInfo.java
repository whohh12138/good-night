package com.goodnight.model;

/**
 * 已安装应用基础信息，供应用选择页展示与筛选。
 */
public final class InstalledAppInfo {

    private final String packageName;
    private final String label;
    private final boolean systemApp;

    public InstalledAppInfo(String packageName, String label, boolean systemApp) {
        this.packageName = packageName;
        this.label = label;
        this.systemApp = systemApp;
    }

    public String getPackageName() {
        return packageName;
    }

    public String getLabel() {
        return label;
    }

    public boolean isSystemApp() {
        return systemApp;
    }
}
