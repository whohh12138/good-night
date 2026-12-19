package com.goodnight.policy;

import android.content.Context;
import android.content.SharedPreferences;

import com.goodnight.model.AppControlRule;
import com.goodnight.model.ControlMode;
import com.goodnight.model.ScheduleTimeRange;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 持久化存储各应用的互斥管控方案、定时段列表、独立 observerId 及锁定状态。
 */
public final class ControlRuleStore {

    private static final String PREFS_NAME = "goodnight_control_rules";
    private static final String KEY_RULES_JSON = "rules_json";
    private static final String KEY_NEXT_OBSERVER_ID = "next_observer_id";
    private static final String KEY_GLOBAL_ACTIONS_LOCKED = "global_actions_locked";
    private static final int INITIAL_OBSERVER_ID = 100;

    private static final String FIELD_PACKAGE = "packageName";
    private static final String FIELD_MODE = "mode";
    private static final String FIELD_SCHEDULE_RANGES = "scheduleRanges";
    private static final String FIELD_START_MINUTE = "start";
    private static final String FIELD_END_MINUTE = "end";
    private static final String FIELD_OBSERVER_ID = "observerId";
    private static final String FIELD_UNFREEZE_AT = "unfreezeAtMillis";
    private static final String FIELD_LOCKED = "locked";
    private static final String FIELD_LAST_ERROR = "lastError";
    private static final String FIELD_UPDATED_AT = "updatedAtMillis";

    // 旧版字段名，仅用于兼容读取历史已存 JSON
    private static final String LEGACY_FIELD_BLOCK_OPEN = "blockOpen";
    private static final String LEGACY_FIELD_BLOCK_OPEN_UNINSTALL = "blockOpenAndUninstall";
    private static final String LEGACY_FIELD_TIMED_CONTROL = "timedControlEnabled";

    private static volatile ControlRuleStore instance;

    private final SharedPreferences prefs;
    private Map<String, AppControlRule> cachedRules;
    private Boolean cachedGlobalLocked;

    private ControlRuleStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static ControlRuleStore getInstance(Context context) {
        if (instance == null) {
            synchronized (ControlRuleStore.class) {
                if (instance == null) {
                    instance = new ControlRuleStore(context);
                }
            }
        }
        return instance;
    }

    private Map<String, AppControlRule> ensureRulesLoaded() {
        if (cachedRules == null) {
            cachedRules = readMap();
        }
        return cachedRules;
    }

    public synchronized List<AppControlRule> getAllRules() {
        List<AppControlRule> result = new ArrayList<>(ensureRulesLoaded().values());
        result.sort(Comparator.comparingLong(AppControlRule::getUpdatedAtMillis).reversed());
        return Collections.unmodifiableList(result);
    }

    public synchronized AppControlRule getRule(String packageName) {
        return ensureRulesLoaded().get(packageName);
    }

    public synchronized boolean isGlobalActionsLocked() {
        if (cachedGlobalLocked == null) {
            cachedGlobalLocked = prefs.getBoolean(KEY_GLOBAL_ACTIONS_LOCKED, false);
        }
        return cachedGlobalLocked;
    }

    public synchronized int allocateObserverIdIfNeeded(String packageName) {
        AppControlRule existing = ensureRulesLoaded().get(packageName);
        if (existing != null && existing.getObserverId() > 0) {
            return existing.getObserverId();
        }
        int nextId = Math.max(INITIAL_OBSERVER_ID, prefs.getInt(KEY_NEXT_OBSERVER_ID, INITIAL_OBSERVER_ID));
        if (!prefs.edit().putInt(KEY_NEXT_OBSERVER_ID, nextId + 1).commit()) {
            throw new IllegalStateException("无法分配应用监听编号");
        }
        return nextId;
    }

    public synchronized void saveRuleSync(AppControlRule rule) {
        Map<String, AppControlRule> next = new LinkedHashMap<>(ensureRulesLoaded());
        next.put(rule.getPackageName(), rule);
        writeMapSync(next, "无法保存应用管控规则");
        cachedRules = next;
    }

    public synchronized void removeRuleSync(String packageName) {
        Map<String, AppControlRule> current = ensureRulesLoaded();
        if (!current.containsKey(packageName)) {
            return;
        }
        Map<String, AppControlRule> next = new LinkedHashMap<>(current);
        next.remove(packageName);
        writeMapSync(next, "无法删除应用管控规则");
        cachedRules = next;
    }

    /**
     * 锁定当前全部已添加应用规则及全局解除/移除入口（后续新增应用的规则仍默认未锁定）。
     */
    public synchronized void lockCurrentSettingsSync() {
        Map<String, AppControlRule> current = ensureRulesLoaded();
        Map<String, AppControlRule> lockedMap = new LinkedHashMap<>(current.size());
        for (Map.Entry<String, AppControlRule> entry : current.entrySet()) {
            lockedMap.put(entry.getKey(), entry.getValue().withLocked(true));
        }
        JSONArray array = serializeMap(lockedMap, "无法锁定应用管控规则");
        if (!prefs.edit()
                .putString(KEY_RULES_JSON, array.toString())
                .putBoolean(KEY_GLOBAL_ACTIONS_LOCKED, true)
                .commit()) {
            throw new IllegalStateException("无法保存锁定状态");
        }
        cachedRules = lockedMap;
        cachedGlobalLocked = Boolean.TRUE;
    }

    public synchronized void clearAllSync() {
        if (!prefs.edit()
                .remove(KEY_RULES_JSON)
                .putBoolean(KEY_GLOBAL_ACTIONS_LOCKED, false)
                .commit()) {
            throw new IllegalStateException("无法清空应用管控规则");
        }
        cachedRules = new LinkedHashMap<>();
        cachedGlobalLocked = Boolean.FALSE;
    }

    private Map<String, AppControlRule> readMap() {
        String raw = prefs.getString(KEY_RULES_JSON, "");
        if (raw == null || raw.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, AppControlRule> map = new LinkedHashMap<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String pkg = obj.optString(FIELD_PACKAGE, "");
                if (pkg.isEmpty()) {
                    continue;
                }
                ControlMode mode = parseMode(obj);
                if (mode == ControlMode.NONE) {
                    continue;
                }
                List<ScheduleTimeRange> ranges = parseRanges(obj.optJSONArray(FIELD_SCHEDULE_RANGES));
                if (mode == ControlMode.SCHEDULED_FREEZE && ranges.isEmpty()) {
                    continue;
                }
                String error = obj.isNull(FIELD_LAST_ERROR) ? null : obj.optString(FIELD_LAST_ERROR, null);
                AppControlRule rule = new AppControlRule(
                        pkg,
                        mode,
                        ranges,
                        obj.optInt(FIELD_OBSERVER_ID, 0),
                        obj.optLong(FIELD_UNFREEZE_AT, 0L),
                        obj.optBoolean(FIELD_LOCKED, false),
                        error,
                        obj.optLong(FIELD_UPDATED_AT, 0L)
                );
                map.put(pkg, rule);
            }
        } catch (JSONException ignored) {
            return Collections.emptyMap();
        }
        return map;
    }

    private ControlMode parseMode(JSONObject obj) {
        if (obj.has(FIELD_MODE)) {
            return ControlMode.fromName(obj.optString(FIELD_MODE, ""));
        }
        boolean legacyBlock = obj.optBoolean(LEGACY_FIELD_BLOCK_OPEN, false)
                || obj.optBoolean(LEGACY_FIELD_BLOCK_OPEN_UNINSTALL, false);
        if (legacyBlock) {
            return ControlMode.BLOCK_OPEN;
        }
        if (obj.optBoolean(LEGACY_FIELD_TIMED_CONTROL, false)) {
            return ControlMode.TIMED_QUOTA;
        }
        return ControlMode.NONE;
    }

    private List<ScheduleTimeRange> parseRanges(JSONArray arr) {
        if (arr == null || arr.length() == 0) {
            return Collections.emptyList();
        }
        List<ScheduleTimeRange> list = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) {
                continue;
            }
            int start = item.optInt(FIELD_START_MINUTE, -1);
            int end = item.optInt(FIELD_END_MINUTE, -1);
            if (start >= 0 && start < ScheduleTimeRange.MINUTES_PER_DAY
                    && end >= 0 && end < ScheduleTimeRange.MINUTES_PER_DAY
                    && start != end) {
                list.add(new ScheduleTimeRange(start, end));
            }
        }
        return list;
    }

    private void writeMapSync(Map<String, AppControlRule> map, String failureMsg) {
        JSONArray array = serializeMap(map, failureMsg);
        if (!prefs.edit().putString(KEY_RULES_JSON, array.toString()).commit()) {
            throw new IllegalStateException(failureMsg);
        }
    }

    private JSONArray serializeMap(Map<String, AppControlRule> map, String failureMsg) {
        JSONArray array = new JSONArray();
        for (AppControlRule rule : map.values()) {
            JSONObject obj = new JSONObject();
            try {
                obj.put(FIELD_PACKAGE, rule.getPackageName());
                obj.put(FIELD_MODE, rule.getMode().name());
                JSONArray rangeArr = new JSONArray();
                for (ScheduleTimeRange range : rule.getScheduleRanges()) {
                    JSONObject rObj = new JSONObject();
                    rObj.put(FIELD_START_MINUTE, range.getStartMinute());
                    rObj.put(FIELD_END_MINUTE, range.getEndMinute());
                    rangeArr.put(rObj);
                }
                obj.put(FIELD_SCHEDULE_RANGES, rangeArr);
                obj.put(FIELD_OBSERVER_ID, rule.getObserverId());
                obj.put(FIELD_UNFREEZE_AT, rule.getUnfreezeAtMillis());
                obj.put(FIELD_LOCKED, rule.isLocked());
                obj.put(FIELD_LAST_ERROR, rule.getLastError() == null ? JSONObject.NULL : rule.getLastError());
                obj.put(FIELD_UPDATED_AT, rule.getUpdatedAtMillis());
                array.put(obj);
            } catch (JSONException e) {
                throw new IllegalStateException(failureMsg + "：" + e.getMessage(), e);
            }
        }
        return array;
    }
}
