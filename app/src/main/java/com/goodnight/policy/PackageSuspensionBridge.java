package com.goodnight.policy;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.UserManager;

import com.goodnight.AdminReceiver;
import com.goodnight.model.AppControlRule;
import com.goodnight.model.ManagedAppDisplayItem;

/**
 * DevicePolicyManager 与 PackageManager 的最小系统原语封装：
 * 在执行写操作前先比对当前系统状态，避免冗余 Binder IPC。
 */
final class PackageSuspensionBridge {

    private final Context context;
    private final DevicePolicyManager dpm;
    private final ComponentName admin;
    private final PackageManager packageManager;

    PackageSuspensionBridge(Context context) {
        this.context = context.getApplicationContext();
        this.dpm = this.context.getSystemService(DevicePolicyManager.class);
        this.admin = new ComponentName(this.context, AdminReceiver.class);
        this.packageManager = this.context.getPackageManager();
    }

    boolean isDeviceOwner() {
        return dpm != null && dpm.isDeviceOwnerApp(context.getPackageName());
    }

    boolean isSelfPackage(String packageName) {
        return context.getPackageName().equals(packageName);
    }

    String buildAdbActivateCommand() {
        return "adb shell dpm set-device-owner "
                + context.getPackageName() + "/.AdminReceiver";
    }

    boolean isInstalled(String packageName) {
        try {
            ApplicationInfo info = packageManager.getApplicationInfo(
                    packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            return (info.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    boolean isSuspendedSafe(String packageName) {
        if (dpm == null) {
            return false;
        }
        try {
            return dpm.isPackageSuspended(admin, packageName);
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    void ensureUninstallBlocked(String packageName, boolean blocked) {
        if (dpm == null) {
            throw new IllegalStateException("DevicePolicyManager 不可用");
        }
        if (dpm.isUninstallBlocked(admin, packageName) != blocked) {
            dpm.setUninstallBlocked(admin, packageName, blocked);
        }
    }

    /**
     * 按需设置冻结状态；仅当状态真实发生改变时调用系统写入，返回是否产生状态变更。
     */
    boolean ensureSuspended(String packageName, boolean suspended) {
        if (dpm == null) {
            throw new IllegalStateException("DevicePolicyManager 不可用");
        }
        if (isSuspendedSafe(packageName) == suspended) {
            return false;
        }
        String[] failed = dpm.setPackagesSuspended(admin, new String[]{packageName}, suspended);
        if (failed.length != 0) {
            throw new IllegalStateException(suspended ? "冻结应用失败" : "解冻应用失败");
        }
        return true;
    }

    void clearDeviceOwner() {
        if (dpm == null) {
            throw new IllegalStateException("DevicePolicyManager 不可用");
        }
        dpm.clearDeviceOwnerApp(context.getPackageName());
    }

    /**
     * 同步系统时间与时区防篡改限制：
     * 开启时先确保自动日期/时区已打开再禁止手动调整；关闭时仅移除禁止修改日期时间限制。
     */
    void syncTimeProtection(boolean enforce) {
        if (dpm == null) {
            throw new IllegalStateException("DevicePolicyManager 不可用");
        }
        Bundle restrictions = dpm.getUserRestrictions(admin);
        boolean restricted = restrictions != null
                && restrictions.getBoolean(UserManager.DISALLOW_CONFIG_DATE_TIME, false);
        if (enforce) {
            if (!dpm.getAutoTimeEnabled(admin)) {
                dpm.setAutoTimeEnabled(admin, true);
            }
            if (!dpm.getAutoTimeZoneEnabled(admin)) {
                dpm.setAutoTimeZoneEnabled(admin, true);
            }
            if (!restricted) {
                dpm.addUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME);
            }
        } else if (restricted) {
            dpm.clearUserRestriction(admin, UserManager.DISALLOW_CONFIG_DATE_TIME);
        }
    }

    String resolveAppLabel(String packageName) {
        InstalledAppsRepository repo = InstalledAppsRepository.getInstance(context);
        String cached = repo.getCachedLabel(packageName);
        if (cached != null && !cached.isEmpty()) {
            return cached;
        }
        try {
            ApplicationInfo info = packageManager.getApplicationInfo(
                    packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            CharSequence label = info.loadLabel(packageManager);
            if (label != null && label.length() > 0) {
                String resolved = label.toString();
                repo.putCachedLabel(packageName, resolved);
                return resolved;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // 回退包名
        }
        return packageName;
    }

    ManagedAppDisplayItem buildDisplayItem(AppControlRule rule, boolean deviceOwner) {
        String pkg = rule.getPackageName();
        String label = resolveAppLabel(pkg);
        boolean installed = isInstalled(pkg);
        boolean suspended = false;
        boolean uninstallBlocked = false;
        boolean readFailed = false;

        if (deviceOwner && installed && dpm != null) {
            try {
                suspended = dpm.isPackageSuspended(admin, pkg);
                uninstallBlocked = dpm.isUninstallBlocked(admin, pkg);
            } catch (Exception e) {
                readFailed = true;
            }
        }
        return new ManagedAppDisplayItem(
                rule, label, installed, suspended, uninstallBlocked, readFailed);
    }
}
