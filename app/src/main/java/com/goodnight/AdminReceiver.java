package com.goodnight;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.goodnight.policy.DeviceControlManager;

import java.util.function.Consumer;

/**
 * 设备管理员接收器。
 *
 * <p>作为最高权限（Device Owner）与静态系统广播入口：
 * 1. 保持 com.goodnight.AdminReceiver 类名与清单声明不变，兼容已激活的设备所有者；
 * 2. ACTION_APP_USAGE_LIMIT 仅处理 3/5 分钟使用到达；
 * 3. ACTION_SCHEDULE_FREEZE_START 仅处理定时段冻结批量冻结与下一精确闹钟预约；
 * 4. MY_PACKAGE_REPLACED 覆盖升级后高危强补全部规则（含强补 3/5 分钟监听）；TIME_SET / TIMEZONE_CHANGED 仅校准定时段与精确闹钟。</p>
 */
public class AdminReceiver extends DeviceAdminReceiver {

    public static final String ACTION_APP_USAGE_LIMIT = "com.goodnight.ACTION_APP_USAGE_LIMIT";
    public static final String ACTION_SCHEDULE_FREEZE_START = "com.goodnight.ACTION_SCHEDULE_FREEZE_START";
    public static final String EXTRA_PACKAGE_NAME = "package_name";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (ACTION_APP_USAGE_LIMIT.equals(action)) {
            String packageName = resolvePackageName(intent);
            dispatchAsync(context, packageName, manager -> manager.onUsageLimitReached(packageName));
            return;
        }
        if (ACTION_SCHEDULE_FREEZE_START.equals(action)) {
            dispatchAsync(context, null, DeviceControlManager::onScheduleAlarmTriggered);
            return;
        }
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            dispatchAsync(context, null, DeviceControlManager::reconcileAllStatesForceObservers);
            return;
        }
        if (Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            dispatchAsync(context, null, DeviceControlManager::reconcileScheduleAndAlarm);
            return;
        }
        super.onReceive(context, intent);
    }

    private void dispatchAsync(
            Context context,
            String errorPackageName,
            Consumer<DeviceControlManager> task
    ) {
        PendingResult pendingResult = goAsync();
        Context appContext = context.getApplicationContext();
        DeviceControlManager.executeBackground(() -> {
            DeviceControlManager manager = new DeviceControlManager(appContext);
            try {
                task.accept(manager);
            } catch (Exception | LinkageError e) {
                manager.recordBackgroundError(errorPackageName, e);
            } finally {
                if (pendingResult != null) {
                    pendingResult.finish();
                }
            }
        });
    }

    private String resolvePackageName(Intent intent) {
        String pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME);
        if (pkg != null && !pkg.isEmpty()) {
            return pkg;
        }
        Uri data = intent.getData();
        return data != null ? data.getSchemeSpecificPart() : null;
    }

    @Override
    public void onEnabled(Context context, Intent intent) {
        Toast.makeText(context, R.string.msg_admin_enabled, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Toast.makeText(context, R.string.msg_admin_disabled, Toast.LENGTH_SHORT).show();
    }
}
