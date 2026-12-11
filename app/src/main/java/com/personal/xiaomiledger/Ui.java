package com.personal.xiaomiledger;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 钱迹风清新现代 UI 设计系统 (Qianji-inspired Fresh Minimalist Design System)
 */
final class Ui {
    // ── 核心中性色 (Crisp Cool Slate Palette) ──
    static final int INK            = Color.rgb(15, 23, 42);        // #0F172A 主文字
    static final int INK_SUB        = Color.rgb(71, 85, 105);       // #475569 次级文字
    static final int MUTED          = Color.rgb(148, 163, 184);     // #94A3B8 辅助/时间文字
    static final int PAPER_OPAQUE   = Color.rgb(245, 247, 250);     // #F5F7FA 清新浅灰白画布
    static final int PAPER          = Color.rgb(245, 247, 250);     // #F5F7FA 默认画布
    static final int PAPER_LIGHT    = Color.rgb(248, 250, 252);     // #F8FAFC 极浅底色
    static final int PANEL          = Color.rgb(255, 255, 255);     // #FFFFFF 纯白卡片
    static final int LINE           = Color.rgb(238, 242, 246);     // #EEF2F6 细腻分隔线
    static final int BORDER         = Color.rgb(226, 232, 240);     // #E2E8F0 描边色
    static final int CHIP_BG        = Color.rgb(241, 245, 249);     // #F1F5F9 轻灰胶囊底
    static final int PROGRESS_TRACK = Color.rgb(226, 232, 240);     // #E2E8F0 进度条轨道

    // ── 品牌主色 (Qianji Fresh Azure Blue) ──
    static final int ACCENT         = Color.rgb(42, 123, 246);      // #2A7BF6 钱迹清新蓝
    static final int ACCENT_DARK    = Color.rgb(29, 100, 216);      // #1D64D8 深蓝
    static final int ACCENT_LIGHT   = Color.rgb(96, 165, 250);      // #60A5FA 浅蓝
    static final int ACCENT_SOFT    = Color.rgb(235, 243, 255);     // #EBF3FF 淡蓝底
    static final int ACCENT_GOLD    = Color.rgb(42, 123, 246);      // 兼容旧引用 -> 统一为清新蓝

    // ── 语义收支色 (Crisp Semantic Colors) ──
    static final int WARNING        = Color.rgb(239, 68, 68);       // #EF4444 支出红
    static final int SUCCESS        = Color.rgb(16, 185, 129);      // #10B981 收入翡翠绿
    static final int TRANSFER       = Color.rgb(59, 130, 246);      // #3B82F6 转账蓝
    static final int PENDING_AMBER  = Color.rgb(217, 119, 6);       // #D97706 待确认琥珀
    static final int PENDING_BG     = Color.rgb(255, 251, 235);     // #FFFBEB 待确认暖底
    static final int PENDING_BORDER = Color.rgb(253, 230, 138);     // #FDE68A 待确认边框
    static final int INCOME_BG      = Color.rgb(236, 253, 245);     // #ECFDF5 收入柔和底
    static final int EXPENSE_BG     = Color.rgb(254, 242, 242);     // #FEF2F2 支出柔和底
    static final int TRANSFER_BG    = Color.rgb(239, 246, 255);     // #EFF6FF 转账柔和底
    static final int ADJUST_BG      = Color.rgb(241, 245, 249);     // #F1F5F9 调账柔和底

    static final int ELEVATION_CARD = 1;
    static final int ELEVATION_FAB  = 6;

    private Ui() {}

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int statusBarHeight(Context context) {
        int id = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? context.getResources().getDimensionPixelSize(id) : dp(context, 24);
    }

    static int navBarBottomInset(WindowInsets insets) {
        if (insets == null) return 0;
        if (Build.VERSION.SDK_INT >= 30) {
            return insets.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout()).bottom;
        }
        return insets.getSystemWindowInsetBottom();
    }

    /**
     * 适配 Android 15 (targetSdk 35) 强制边到边（Edge-to-Edge）：
     * 自动为底部导航栏/手势条增加底部安全内边距，兼容三键导航与全面屏手势。
     */
    static void applyBottomNavInset(final View view, final int extraBottomDp) {
        final int left = view.getPaddingLeft();
        final int top = view.getPaddingTop();
        final int right = view.getPaddingRight();
        final int baseBottom = dp(view.getContext(), extraBottomDp);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = navBarBottomInset(insets);
            v.setPadding(left, top, right, baseBottom + bottom);
            return insets;
        });
        requestInsetsWhenAttached(view);
    }

    /**
     * 为底部悬浮元素（如居中 + 按钮）叠加系统导航栏高度的底部外边距。
     */
    static void applyBottomMarginInset(final View view, final int extraBottomDp) {
        final int baseBottom = dp(view.getContext(), extraBottomDp);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = navBarBottomInset(insets);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                int target = baseBottom + bottom;
                if (mlp.bottomMargin != target) {
                    mlp.bottomMargin = target;
                    v.setLayoutParams(mlp);
                }
            }
            return insets;
        });
        requestInsetsWhenAttached(view);
    }

    private static void requestInsetsWhenAttached(final View view) {
        if (view.isAttachedToWindow()) {
            view.requestApplyInsets();
        } else {
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    v.removeOnAttachStateChangeListener(this);
                    v.requestApplyInsets();
                }

                @Override
                public void onViewDetachedFromWindow(View v) {}
            });
        }
    }

    static int pageBgColor(Context context) {
        if (PrefsManager.hasCustomBackground(context)) {
            return Color.argb(210, 245, 247, 250);
        }
        return PAPER;
    }

    static TextView text(Context context, String value, float sp, int color, int style) {
        TextView textView = new TextView(context);
        textView.setText(value);
        textView.setTextSize(sp);
        textView.setTextColor(color);
        textView.setTypeface(Typeface.DEFAULT, style);
        textView.setIncludeFontPadding(false);
        return textView;
    }

    static GradientDrawable bg(Context context, int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    static GradientDrawable topRoundedBg(Context context, int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        float r = dp(context, radiusDp);
        drawable.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return drawable;
    }

    static GradientDrawable gradientBg(Context context, int startColor, int endColor, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{startColor, endColor});
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    static GradientDrawable strokeBg(Context context, int color, int radiusDp, int strokeColor) {
        GradientDrawable drawable = bg(context, color, radiusDp);
        drawable.setStroke(dp(context, 1), strokeColor);
        return drawable;
    }

    static LinearLayout card(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(strokeBg(context, PANEL, 16, LINE));
        card.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));
        if (Build.VERSION.SDK_INT >= 21) {
            card.setElevation(dp(context, ELEVATION_CARD));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(context, 10));
        card.setLayoutParams(params);
        return card;
    }

    static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    static TextView chip(Context context, String value, int textColor, int bgColor) {
        TextView chip = text(context, value, 12, textColor, Typeface.BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(bg(context, bgColor, 999));
        chip.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6));
        return chip;
    }

    static View spacer(Context context, int heightDp) {
        View view = new View(context);
        view.setLayoutParams(new ViewGroup.LayoutParams(1, dp(context, heightDp)));
        return view;
    }

    static void ripple(View view) {
        if (Build.VERSION.SDK_INT >= 21) {
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(Color.argb(24, 42, 123, 246)),
                    view.getBackground(),
                    null));
        }
    }

    static void rippleMasked(View view) {
        if (Build.VERSION.SDK_INT >= 21) {
            view.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(Color.argb(24, 42, 123, 246)),
                    null,
                    new ColorDrawable(Color.WHITE)));
        }
    }

    static View line(Context context) {
        View line = new View(context);
        line.setBackgroundColor(LINE);
        line.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 1))));
        return line;
    }

    static LinearLayout topBar(Activity activity, String titleText, View rightView) {
        LinearLayout bar = row(activity);
        bar.setBackgroundColor(PANEL);
        int top = statusBarHeight(activity);
        bar.setPadding(dp(activity, 12), top + dp(activity, 6), dp(activity, 12), dp(activity, 10));
        if (Build.VERSION.SDK_INT >= 21) {
            bar.setElevation(dp(activity, 1));
        }

        TextView back = text(activity, "‹", 28, INK, Typeface.NORMAL);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> activity.finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40)));

        TextView title = text(activity, titleText, 18, INK, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (rightView != null) {
            bar.addView(rightView);
        } else {
            bar.addView(new View(activity), new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40)));
        }
        return bar;
    }

    static void applyBackground(Activity activity) {
        Drawable bg = PrefsManager.loadBackgroundDrawable(activity);
        if (bg != null) {
            activity.getWindow().setBackgroundDrawable(bg);
        } else {
            activity.getWindow().setBackgroundDrawable(new ColorDrawable(PAPER));
        }
        if (Build.VERSION.SDK_INT >= 21) {
            activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 26) {
                activity.getWindow().setNavigationBarColor(PANEL);
            }
        }
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = activity.getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    // ── 钱迹风分类图标与柔和配色 ──

    static String categoryEmoji(String category) {
        if (category == null) return "📝";
        switch (category) {
            case "三餐": return "🍜";
            case "早餐": return "🥐";
            case "午餐": return "🍱";
            case "晚餐": return "🍲";
            case "夜宵": return "🍢";
            case "零食": return "🍿";
            case "饮品": return "🧋";
            case "洗衣服": return "🧺";
            case "洗澡": return "🚿";
            case "衣服": return "👕";
            case "交通": return "🚇";
            case "旅行": return "✈️";
            case "孩子": return "🧸";
            case "宠物": return "🐾";
            case "话费网费": return "📱";
            case "烟酒": return "🍷";
            case "学习": return "📚";
            case "日用品": return "🧴";
            case "住房": return "🏠";
            case "美妆": return "💄";
            case "医疗": return "💊";
            case "发红包": return "🧧";
            case "收红包": return "🧧";
            case "汽车/加油": return "⛽";
            case "娱乐": return "🎮";
            case "请客送礼": return "🎁";
            case "电器数码": return "💻";
            case "运动": return "🏃";
            case "水电煤": return "💡";
            case "工资": return "💼";
            case "生活费": return "💰";
            case "外快": return "✨";
            case "股票基金": return "📈";
            case "黄金收益": case "买金": case "卖金": case "卖金收益": case "卖金亏损": return "🪙";
            case "转账": return "⇄";
            case "退款": return "↩️";
            case "平账": return "⚖️";
            default:
                if (category.startsWith("买金") || category.startsWith("卖金")) return "🪙";
                return "🏷️";
        }
    }

    static int categoryPastelBg(String category) {
        if (category == null) return CHIP_BG;
        if (category.startsWith("买金") || category.startsWith("卖金")) return PENDING_BG;
        switch (category) {
            case "三餐": case "早餐": case "午餐": case "晚餐": case "夜宵":
                return Color.rgb(255, 243, 224); // warm peach
            case "零食": case "饮品":
                return Color.rgb(254, 243, 199); // soft amber
            case "洗衣服": case "洗澡": case "日用品": case "水电煤":
                return Color.rgb(224, 242, 254); // fresh sky
            case "交通": case "汽车/加油": case "旅行":
                return Color.rgb(235, 243, 255); // soft azure
            case "衣服": case "美妆": case "娱乐":
                return Color.rgb(252, 231, 243); // soft rose
            case "医疗": case "运动":
                return Color.rgb(220, 252, 231); // mint green
            case "学习": case "电器数码":
                return Color.rgb(237, 233, 254); // lavender
            case "工资": case "生活费": case "收红包": case "外快": case "股票基金": case "黄金收益": case "卖金收益": case "退款":
                return INCOME_BG;
            case "卖金亏损":
                return EXPENSE_BG;
            case "发红包": case "请客送礼":
                return EXPENSE_BG;
            case "转账":
                return TRANSFER_BG;
            default:
                return CHIP_BG;
        }
    }
}
