package com.personal.xiaomiledger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.IntConsumer;

/** 每个月都是独立的点击目标，空月和净额为零的月份共用同一零轴。 */
final class ExpenseTrendChart extends LinearLayout {
    ExpenseTrendChart(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
    }

    ExpenseTrendChart(Context context, ExpenseTrend trend, ExpenseTrend.Series series, IntConsumer select) {
        this(context);
        for (int i = 0; i < trend.months.length; i++) {
            int index = i;
            Column column = new Column(context, trend.months[i], series, i);
            column.setOnClickListener(v -> select.accept(index));
            addView(column, new LayoutParams(0, Ui.dp(context, 124), 1));
        }
    }

    private static String compactAmount(long cents) {
        BigDecimal amount = BigDecimal.valueOf(cents, 2);
        int digits = amount.precision() - amount.scale();
        int shift = digits > 8 ? 8 : digits > 4 ? 4 : 0;
        String suffix = shift == 8 ? "亿" : shift == 4 ? "万" : "";
        if (shift > 0) amount = amount.movePointLeft(shift).setScale(2, RoundingMode.HALF_UP);
        return amount.stripTrailingZeros().toPlainString() + suffix;
    }

    private static final class Column extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;
        private final String label, amount;
        private final boolean selected, present;
        private final long cents;
        private final double zero, fraction;

        Column(Context context, ExpenseTrend.Month month, ExpenseTrend.Series series, int index) {
            super(context);
            dp = getResources().getDisplayMetrics().density;
            label = month.number + "月";
            selected = index == series.values.length - 1;
            ExpenseBreakdown.Group value = series.values[index];
            present = value != null;
            cents = present ? value.netCents : 0;
            amount = present ? compactAmount(cents) : "—";
            double span = (double) series.high - series.low;
            zero = span == 0 ? 0.5 : series.high / span;
            fraction = span == 0 ? 0 : cents / span;
            String description = !present ? "无记录" : (cents < 0 ? "净退款 " : "净支出 ")
                    + PaymentParser.formatMoney(Math.abs(cents)) + " 元，" + value.count + " 笔";
            setContentDescription(month.label() + "，" + description);
            setFocusable(true);
            setSelected(selected);
            if (selected) setBackground(Ui.bg(context, Ui.ACCENT_SOFT, 10));
            Ui.ripple(this);
            paint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float x = getWidth() / 2f;
            float height = getHeight() - 68 * dp;
            float baseline = 23 * dp + (float) (height * zero);
            float tip = baseline - Math.signum((float) fraction) * Math.max(dp, (float) (height * Math.abs(fraction)));
            paint.setColor(Ui.BORDER);
            paint.setStrokeWidth(dp);
            canvas.drawLine(0, baseline, getWidth(), baseline, paint);
            if (cents != 0) {
                float halfWidth = Math.min(x * .49f, 13 * dp);
                paint.setColor(cents < 0 ? Ui.SUCCESS : selected ? Ui.ACCENT_DARK : Ui.ACCENT_LIGHT);
                canvas.drawRoundRect(x - halfWidth, Math.min(tip, baseline), x + halfWidth,
                        Math.max(tip, baseline), 4 * dp, 4 * dp, paint);
            } else if (present) {
                paint.setColor(Ui.INK_SUB);
                canvas.drawCircle(x, baseline, 2.5f * dp, paint);
            }
            paint.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            paint.setColor(!present ? Ui.MUTED : cents < 0 ? 0xff047857 : Ui.INK);
            paint.setTextSize(12 * dp);
            float maxWidth = getWidth() - 3 * dp;
            if (paint.measureText(amount) > maxWidth) {
                paint.setTextSize(paint.getTextSize() * maxWidth / paint.measureText(amount));
            }
            canvas.drawText(amount, x, tip + (cents < 0 ? 15 : -6) * dp, paint);
            paint.setTextSize(12 * dp);
            paint.setColor(selected ? Ui.ACCENT_DARK : Ui.INK_SUB);
            canvas.drawText(label, x, getHeight() - 8 * dp, paint);
        }
    }
}
