package com.personal.xiaomiledger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One directory per direction. Refunds offset expense categories, never income. */
final class PurposeCatalog {
    private static final List<String> EXPENSE = Arrays.asList(
            "三餐", "零食", "衣服", "交通", "旅行", "孩子", "宠物", "话费网费", "烟酒", "学习", "日用品",
            "住房", "美妆", "医疗", "发红包", "汽车/加油", "娱乐", "请客送礼", "电器数码", "运动", "其它", "水电煤");
    private static final List<String> INCOME = Arrays.asList(
            "工资", "生活费", "收红包", "外快", "股票基金", TransactionStore.GOLD_PROFIT_CATEGORY, "其它");
    private static final List<Purpose> DETAILS = Arrays.asList(
            new Purpose("三餐", "早餐"), new Purpose("三餐", "午餐"), new Purpose("三餐", "晚餐"),
            new Purpose("三餐", "夜宵"), new Purpose("三餐", "外卖"), new Purpose("零食", "饮品"),
            new Purpose("日用品", "洗衣服"), new Purpose("日用品", "洗澡"), new Purpose("日用品", "购物"));
    private static final List<String> RESERVED = Arrays.asList(
            "退款", "转账", "内部转账", "平账", "资产平账", "总预算", "买金", "卖金", "黄金收益", "卖金收益", "卖金亏损");

    final List<String> categories;
    final Set<Purpose> options = new LinkedHashSet<>();
    final List<Purpose> custom = new ArrayList<>();
    private final boolean refund;

    static List<String> defaults(String type) {
        return "income".equals(type) ? INCOME : EXPENSE;
    }

    static String direction(String type) {
        return "income".equals(type) ? "income" : "expense";
    }

    PurposeCatalog(String type, List<Category> rows) {
        refund = "refund".equals(type);
        Set<String> parents = new LinkedHashSet<>();
        if (refund) parents.add("退款");
        for (Category row : rows) {
            if (Purpose.clean(row.parentName).isEmpty()) parents.add(row.name);
        }
        if (rows.isEmpty()) parents.addAll(defaults(type));
        categories = new ArrayList<>(parents);
        for (String name : categories) options.add(new Purpose(name, refund ? "退款" : name));
        if (refund) return;
        if ("expense".equals(type)) {
            for (Purpose detail : DETAILS) if (parents.contains(detail.category)) options.add(detail);
        }
        for (Category row : rows) {
            boolean child = !Purpose.clean(row.parentName).isEmpty();
            Purpose item = new Purpose(child ? row.parentName : row.name, row.name);
            if (!parents.contains(item.category)) continue;
            options.add(item);
            if (child || !defaults(type).contains(row.name)) custom.add(item);
        }
    }

    List<String> tags(String category) {
        List<String> result = new ArrayList<>();
        for (Purpose item : options) {
            if (item.category.equals(category)) result.add(item.tag);
        }
        return result;
    }

    /** Reuse existing names so typing 晚餐 cannot split the 三餐 budget. */
    Purpose resolve(String input, String parent) {
        String name = Purpose.clean(input);
        if (name.isEmpty()) throw new IllegalArgumentException("请输入用途名称");
        if (name.codePointCount(0, name.length()) > 24) throw new IllegalArgumentException("用途名称最多 24 个字");
        if (refund) throw new IllegalArgumentException("请选择退款冲减的支出分类");
        for (Purpose item : options) {
            if (!item.tag.equalsIgnoreCase(name)) continue;
            if (parent.isEmpty() || item.category.equals(parent)) return item;
            throw new IllegalArgumentException("已有同名用途，归属「" + item.category + "」");
        }
        if (RESERVED.contains(name)) throw new IllegalArgumentException("这是系统专用名称，请换一个名称");
        if (!parent.isEmpty() && !categories.contains(parent)) throw new IllegalArgumentException("请选择有效分类");
        return new Purpose(parent.isEmpty() ? name : parent, name);
    }

    static Purpose builtIn(String tag) {
        for (Purpose item : DETAILS) if (item.tag.equals(tag)) return item;
        return new Purpose(tag, tag);
    }
}
