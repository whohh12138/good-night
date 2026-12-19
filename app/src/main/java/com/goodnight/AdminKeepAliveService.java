package com.goodnight;

import android.app.admin.DeviceAdminService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;

import androidx.core.content.ContextCompat;

import com.goodnight.policy.DeviceControlManager;

/**
 * 设备所有者保活服务：
 * 1. 拉起时（onCreate）与常规电源恢复事件：补冻结、覆盖精确闹钟，3/5 分钟先测 FLAG_NO_CREATE（null 才补）；
 * 2. 动态监听退出省电（!isPowerSaveMode() -> 高危直接强补 3/5 分钟监听）、插上充电器（ACTION_POWER_CONNECTED）与电量恢复（ACTION_BATTERY_OKAY）。
 */
public class AdminKeepAliveService extends DeviceAdminService {

    private BroadcastReceiver powerStateReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        registerPowerStateReceiver();
        runBackgroundReconcile(this, false);
    }

    @Override
    public void onDestroy() {
        if (powerStateReceiver != null) {
            try {
                unregisterReceiver(powerStateReceiver);
            } catch (IllegalArgumentException ignored) {
                // 防止重复注销抛出异常
            }
            powerStateReceiver = null;
        }
        super.onDestroy();
    }

    private void registerPowerStateReceiver() {
        if (powerStateReceiver != null) {
            return;
        }
        powerStateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) {
                    return;
                }
                String action = intent.getAction();
                if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(action)) {
                    PowerManager pm = context.getSystemService(PowerManager.class);
                    if (pm != null && !pm.isPowerSaveMode()) {
                        runBackgroundReconcile(context, true);
                    }
                } else if (Intent.ACTION_POWER_CONNECTED.equals(action)
                        || Intent.ACTION_BATTERY_OKAY.equals(action)) {
                    runBackgroundReconcile(context, false);
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_BATTERY_OKAY);
        ContextCompat.registerReceiver(
                this,
                powerStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
    }

    private static void runBackgroundReconcile(Context context, boolean forceReRegisterObservers) {
        Context appContext = context.getApplicationContext();
        DeviceControlManager.executeBackground(() -> {
            try {
                new DeviceControlManager(appContext).reconcileAllStates(forceReRegisterObservers);
            } catch (Exception | LinkageError ignored) {
                // 异常交由规则状态记录处理
            }
        });
    }
}
