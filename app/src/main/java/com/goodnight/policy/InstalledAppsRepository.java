package com.goodnight.policy;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.widget.ImageView;

import com.goodnight.R;
import com.goodnight.model.InstalledAppInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 进程级共享的应用信息与图标仓库：
 * 1. 单后台线程按需工作，空闲 30 秒自动回收线程；
 * 2. 使用按字节上限控制的 LruCache 并按展示尺寸降采样图标，防止内存峰值膨胀；
 * 3. 缓存应用显示名与短时应用列表扫描结果，退出选择器后主动清理临时图标缓存。
 */
public final class InstalledAppsRepository {

    private static final int ICON_CACHE_MAX_KB = 4 * 1024;
    private static final int LABEL_CACHE_MAX_ENTRIES = 256;
    private static final long LAUNCHABLE_CACHE_TTL_MS = 60_000L;

    private static volatile InstalledAppsRepository instance;

    private final Context context;
    private final PackageManager packageManager;
    private final ThreadPoolExecutor executor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final int targetIconPx;
    private final LruCache<String, Drawable> iconCache;
    private final LruCache<String, String> labelCache = new LruCache<>(LABEL_CACHE_MAX_ENTRIES);

    private final Object appsLock = new Object();
    private List<InstalledAppInfo> cachedLaunchableApps;
    private long cachedLaunchableAtElapsedMs;

    private InstalledAppsRepository(Context context) {
        this.context = context.getApplicationContext();
        this.packageManager = this.context.getPackageManager();
        float density = this.context.getResources().getDisplayMetrics().density;
        this.targetIconPx = Math.max(72, Math.min(192, Math.round(48 * density)));

        this.executor = new ThreadPoolExecutor(
                1,
                1,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>()
        );
        this.executor.allowCoreThreadTimeOut(true);

        this.iconCache = new LruCache<String, Drawable>(ICON_CACHE_MAX_KB) {
            @Override
            protected int sizeOf(String key, Drawable value) {
                if (value instanceof BitmapDrawable) {
                    Bitmap bitmap = ((BitmapDrawable) value).getBitmap();
                    if (bitmap != null) {
                        return Math.max(1, bitmap.getAllocationByteCount() / 1024);
                    }
                }
                return 16;
            }
        };
    }

    public static InstalledAppsRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (InstalledAppsRepository.class) {
                if (instance == null) {
                    instance = new InstalledAppsRepository(context);
                }
            }
        }
        return instance;
    }

    public void executeBackground(Runnable task) {
        executor.execute(task);
    }

    public void postToMain(Runnable task) {
        mainHandler.post(task);
    }

    public String getCachedLabel(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        return labelCache.get(packageName);
    }

    public void putCachedLabel(String packageName, String label) {
        if (packageName == null || packageName.isEmpty() || label == null || label.isEmpty()) {
            return;
        }
        labelCache.put(packageName, label);
    }

    public void loadLaunchableAppsAsync(Consumer<List<InstalledAppInfo>> callback) {
        List<InstalledAppInfo> freshCache = getValidLaunchableCache();
        if (freshCache != null) {
            callback.accept(freshCache);
            return;
        }
        executor.execute(() -> {
            List<InstalledAppInfo> cachedAgain = getValidLaunchableCache();
            List<InstalledAppInfo> apps = cachedAgain != null ? cachedAgain : queryAndCacheLaunchableApps();
            mainHandler.post(() -> callback.accept(apps));
        });
    }

    public void loadIconAsync(String packageName, Consumer<Drawable> callback) {
        Drawable cached = iconCache.get(packageName);
        if (cached != null) {
            callback.accept(cached);
            return;
        }
        executor.execute(() -> {
            Drawable cachedInWorker = iconCache.get(packageName);
            Drawable drawable = cachedInWorker != null ? cachedInWorker : normalizeIcon(resolveIconSync(packageName));
            if (drawable != null && cachedInWorker == null) {
                iconCache.put(packageName, drawable);
            }
            mainHandler.post(() -> callback.accept(drawable));
        });
    }

    /**
     * 安全地将应用图标绑定到可能被 RecyclerView 复用的 ImageView。
     */
    public void bindIcon(ImageView imageView, String packageName) {
        imageView.setTag(packageName);
        Drawable cached = iconCache.get(packageName);
        if (cached != null) {
            imageView.setImageDrawable(cached);
            return;
        }
        imageView.setImageResource(R.mipmap.ic_launcher_round);
        loadIconAsync(packageName, drawable -> {
            if (packageName.equals(imageView.getTag()) && drawable != null) {
                imageView.setImageDrawable(drawable);
            }
        });
    }

    /**
     * 退出应用选择器时，剔除未受管控应用的临时图标缓存以释放位图内存。
     */
    public void trimPickerCaches(Collection<String> keepPackages) {
        Set<String> keepSet = keepPackages == null || keepPackages.isEmpty()
                ? Collections.emptySet()
                : new HashSet<>(keepPackages);
        for (String key : iconCache.snapshot().keySet()) {
            if (!keepSet.contains(key)) {
                iconCache.remove(key);
            }
        }
    }

    private List<InstalledAppInfo> getValidLaunchableCache() {
        synchronized (appsLock) {
            if (cachedLaunchableApps != null
                    && (SystemClock.elapsedRealtime() - cachedLaunchableAtElapsedMs) < LAUNCHABLE_CACHE_TTL_MS) {
                return cachedLaunchableApps;
            }
            return null;
        }
    }

    private List<InstalledAppInfo> queryAndCacheLaunchableApps() {
        List<InstalledAppInfo> apps = Collections.unmodifiableList(queryLaunchableApps());
        synchronized (appsLock) {
            cachedLaunchableApps = apps;
            cachedLaunchableAtElapsedMs = SystemClock.elapsedRealtime();
        }
        return apps;
    }

    private List<InstalledAppInfo> queryLaunchableApps() {
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.MATCH_ALL | PackageManager.MATCH_DISABLED_COMPONENTS
        );

        String selfPackage = context.getPackageName();
        Map<String, InstalledAppInfo> unique = new LinkedHashMap<>();

        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) {
                continue;
            }
            ApplicationInfo appInfo = ri.activityInfo.applicationInfo;
            String pkg = appInfo.packageName;
            if (pkg == null || pkg.equals(selfPackage) || unique.containsKey(pkg)) {
                continue;
            }
            if ((appInfo.flags & ApplicationInfo.FLAG_INSTALLED) == 0) {
                continue;
            }
            String label = labelCache.get(pkg);
            if (label == null || label.isEmpty()) {
                CharSequence labelSeq = appInfo.loadLabel(packageManager);
                label = labelSeq != null && labelSeq.length() > 0 ? labelSeq.toString() : pkg;
                labelCache.put(pkg, label);
            }
            boolean isSystem = (appInfo.flags
                    & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            unique.put(pkg, new InstalledAppInfo(pkg, label, isSystem));
        }

        List<InstalledAppInfo> list = new ArrayList<>(unique.values());
        Collator collator = Collator.getInstance(Locale.CHINA);
        list.sort((a, b) -> collator.compare(a.getLabel(), b.getLabel()));
        return list;
    }

    private Drawable resolveIconSync(String packageName) {
        try {
            ApplicationInfo info = packageManager.getApplicationInfo(
                    packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES);
            return info.loadIcon(packageManager);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private Drawable normalizeIcon(Drawable raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof BitmapDrawable) {
            Bitmap src = ((BitmapDrawable) raw).getBitmap();
            if (src != null && src.getWidth() > 0 && src.getHeight() > 0
                    && src.getWidth() <= targetIconPx && src.getHeight() <= targetIconPx) {
                return raw;
            }
        }
        Bitmap bitmap = Bitmap.createBitmap(targetIconPx, targetIconPx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        raw.setBounds(0, 0, targetIconPx, targetIconPx);
        raw.draw(canvas);
        return new BitmapDrawable(context.getResources(), bitmap);
    }
}
