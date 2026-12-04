package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 本地智能规则、通知来源屏蔽名单与预算预警去重存储（纯本地 SharedPreferences + JSON，零云端依赖）。
 */
final class SmartRuleStore {
    private static final String PREFS = "smart_rules_v1";
    private static final String KEY_CUSTOM_RULES = "custom_rules_json";
    private static final String KEY_BLOCKED_SOURCES = "blocked_sources_json";
    private static final String KEY_BUDGET_ALERTS = "budget_alerts_json";
    private static final int MAX_RULES = 120;
    private static final int MAX_BLOCKED = 80;
    private static final int MAX_ALERTS = 60;

    static final class CustomRule {
        String keyword;
        String type; // "expense" | "income" | "refund" | "" (any)
        String category;
        String purposeTag;
        boolean autoConfirm;

        CustomRule(String keyword, String type, String category, String purposeTag, boolean autoConfirm) {
            this.keyword = keyword == null ? "" : keyword.trim();
            this.type = type == null ? "" : type.trim();
            this.category = category == null ? "" : category.trim();
            this.purposeTag = purposeTag == null ? "" : purposeTag.trim();
            this.autoConfirm = autoConfirm;
        }
    }

    private SmartRuleStore() {
    }

    // ── 自定义分类与免确认规则 ──

    static synchronized List<CustomRule> customRules(Context context) {
        ArrayList<CustomRule> list = new ArrayList<>();
        if (context == null) return list;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = prefs.getString(KEY_CUSTOM_RULES, "");
        if (json == null || json.isEmpty()) return list;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) continue;
                String kw = obj.optString("keyword", "").trim();
                String cat = obj.optString("category", "").trim();
                if (kw.isEmpty() || cat.isEmpty()) continue;
                String type = obj.optString("type", "").trim();
                String tag = obj.optString("tag", "").trim();
                if (tag.isEmpty()) tag = cat;
                boolean autoConfirm = obj.optBoolean("autoConfirm", true);
                list.add(new CustomRule(kw, type, cat, tag, autoConfirm));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static synchronized boolean saveCustomRule(Context context, CustomRule rule) {
        if (context == null || rule == null || rule.keyword.isEmpty() || rule.category.isEmpty()) {
            return false;
        }
        List<CustomRule> current = customRules(context);
        String normalizedKw = rule.keyword.toLowerCase(Locale.CHINA);
        ArrayList<CustomRule> next = new ArrayList<>();
        next.add(new CustomRule(
                rule.keyword,
                rule.type,
                rule.category,
                rule.purposeTag.isEmpty() ? rule.category : rule.purposeTag,
                rule.autoConfirm));
        for (CustomRule item : current) {
            boolean sameKey = item.keyword.toLowerCase(Locale.CHINA).equals(normalizedKw)
                    && item.type.equals(rule.type);
            if (!sameKey) {
                next.add(item);
            }
            if (next.size() >= MAX_RULES) break;
        }
        persistRules(context, next);
        return true;
    }

    static synchronized boolean deleteCustomRule(Context context, String keyword, String type) {
        if (context == null || keyword == null || keyword.trim().isEmpty()) return false;
        String targetKw = keyword.trim().toLowerCase(Locale.CHINA);
        String targetType = type == null ? "" : type.trim();
        List<CustomRule> current = customRules(context);
        ArrayList<CustomRule> next = new ArrayList<>();
        boolean removed = false;
        for (CustomRule item : current) {
            if (item.keyword.toLowerCase(Locale.CHINA).equals(targetKw) && item.type.equals(targetType)) {
                removed = true;
            } else {
                next.add(item);
            }
        }
        if (removed) persistRules(context, next);
        return removed;
    }

    static CustomRule matchRule(Context context, String rawText, String merchant, String sourceApp, String type) {
        if (context == null) return null;
        String combined = ((merchant == null ? "" : merchant) + " "
                + (rawText == null ? "" : rawText) + " "
                + (sourceApp == null ? "" : sourceApp)).toLowerCase(Locale.CHINA);
        if (combined.trim().isEmpty()) return null;
        CustomRule best = null;
        for (CustomRule rule : customRules(context)) {
            if (!rule.type.isEmpty() && type != null && !type.isEmpty() && !rule.type.equals(type)) {
                continue;
            }
            String kw = rule.keyword.toLowerCase(Locale.CHINA);
            if (!kw.isEmpty() && combined.contains(kw)) {
                if (best == null || kw.length() > best.keyword.length()) {
                    best = rule;
                }
            }
        }
        return best;
    }

    private static void persistRules(Context context, List<CustomRule> rules) {
        JSONArray array = new JSONArray();
        for (CustomRule r : rules) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("keyword", r.keyword);
                obj.put("type", r.type);
                obj.put("category", r.category);
                obj.put("tag", r.purposeTag);
                obj.put("autoConfirm", r.autoConfirm);
                array.put(obj);
            } catch (Exception ignored) {
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CUSTOM_RULES, array.toString()).apply();
    }

    // ── 通知来源屏蔽名单 ──

    static synchronized List<String> blockedSources(Context context) {
        return new ArrayList<>(readStringSet(context, KEY_BLOCKED_SOURCES));
    }

    static synchronized boolean isBlockedSource(Context context, String packageName, String sourceName) {
        if (context == null) return false;
        Set<String> blocked = readStringSet(context, KEY_BLOCKED_SOURCES);
        if (blocked.isEmpty()) return false;
        if (packageName != null && !packageName.trim().isEmpty() && blocked.contains(packageName.trim())) {
            return true;
        }
        return sourceName != null && !sourceName.trim().isEmpty() && blocked.contains(sourceName.trim());
    }

    static synchronized boolean blockSource(Context context, String sourceKey) {
        if (context == null || sourceKey == null || sourceKey.trim().isEmpty()) return false;
        LinkedHashSet<String> set = readStringSet(context, KEY_BLOCKED_SOURCES);
        boolean added = set.add(sourceKey.trim());
        while (set.size() > MAX_BLOCKED) {
            set.remove(set.iterator().next());
        }
        persistStringSet(context, KEY_BLOCKED_SOURCES, set);
        return added;
    }

    static synchronized boolean unblockSource(Context context, String sourceKey) {
        if (context == null || sourceKey == null || sourceKey.trim().isEmpty()) return false;
        LinkedHashSet<String> set = readStringSet(context, KEY_BLOCKED_SOURCES);
        boolean removed = set.remove(sourceKey.trim());
        if (removed) persistStringSet(context, KEY_BLOCKED_SOURCES, set);
        return removed;
    }

    // ── 预算预警去重（按 yyyyMM:scope:level 每月只提醒一次） ──

    static synchronized boolean markBudgetAlertIfNeeded(Context context, String alertKey) {
        if (context == null || alertKey == null || alertKey.trim().isEmpty()) return false;
        LinkedHashSet<String> set = readStringSet(context, KEY_BUDGET_ALERTS);
        if (!set.add(alertKey.trim())) return false;
        while (set.size() > MAX_ALERTS) {
            set.remove(set.iterator().next());
        }
        persistStringSet(context, KEY_BUDGET_ALERTS, set);
        return true;
    }

    private static LinkedHashSet<String> readStringSet(Context context, String key) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (context == null) return set;
        String json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "");
        if (json == null || json.isEmpty()) return set;
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty()) set.add(value);
            }
        } catch (Exception ignored) {
        }
        return set;
    }

    private static void persistStringSet(Context context, String key, LinkedHashSet<String> set) {
        JSONArray array = new JSONArray();
        for (String item : set) array.put(item);
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(key, array.toString()).apply();
    }
}
