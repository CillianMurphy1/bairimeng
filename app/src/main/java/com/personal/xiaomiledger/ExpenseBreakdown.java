package com.personal.xiaomiledger;

import java.util.List;

/** 分类列表保留全部发生额，只有净支出为正的分类才占用环图面积。 */
final class ExpenseBreakdown {
    static final class Group {
        final String name;
        final long netCents;
        final long refundCents;
        final int count;

        Group(String name, long netCents, long refundCents, int count) {
            this.name = name;
            this.netCents = netCents;
            this.refundCents = refundCents;
            this.count = count;
        }

        long expenseCents() {
            return netCents + refundCents;
        }
    }

    final List<Group> groups;
    final long netCents;
    final long refundCents;
    final long positiveCents;

    ExpenseBreakdown(List<Group> groups) {
        this.groups = groups;
        long net = 0, refunds = 0, positive = 0;
        for (Group group : groups) {
            net += group.netCents;
            refunds += group.refundCents;
            if (group.netCents > 0) positive += group.netCents;
        }
        netCents = net;
        refundCents = refunds;
        positiveCents = positive;
    }

    // 绘制和点击均以正上方为起点，顺时针按累计金额定位边界。
    float degrees(long cumulativeCents) {
        return positiveCents == 0 ? 0f : (float) (360.0 * cumulativeCents / positiveCents);
    }

    Group sectorAt(double dx, double dy, float radius, float stroke) {
        if (Math.abs(Math.hypot(dx, dy) - radius) > stroke / 2f) return null;
        double angle = Math.toDegrees(Math.atan2(dx, -dy));
        if (angle < 0) angle += 360;
        long cumulative = 0;
        for (Group group : groups) {
            if (group.netCents <= 0) continue;
            cumulative += group.netCents;
            if (angle < degrees(cumulative)) return group;
        }
        return null;
    }
}
