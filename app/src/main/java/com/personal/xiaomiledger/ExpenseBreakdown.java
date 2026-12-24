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
    final int positiveCount;
    final int count;

    ExpenseBreakdown(List<Group> groups) {
        this.groups = groups;
        long net = 0, refunds = 0, positive = 0;
        int sectors = 0, entries = 0;
        for (Group group : groups) {
            net += group.netCents;
            refunds += group.refundCents;
            entries += group.count;
            if (group.netCents > 0) {
                positive += group.netCents;
                sectors++;
            }
        }
        netCents = net;
        refundCents = refunds;
        positiveCents = positive;
        positiveCount = sectors;
        count = entries;
    }

    // 首尾扇区也是相邻的，列表色条和圆环必须使用相同的颜色序号。
    int paletteIndex(int sector, int paletteSize) {
        int index = sector % paletteSize;
        return sector > 0 && sector == positiveCount - 1 && index == 0 ? 1 : index;
    }

    Group forCategory(String category) {
        if (category == null) return count == 0 ? null : new Group("", netCents, refundCents, count);
        for (Group group : groups) {
            if (group.name.equals(category)) return group;
        }
        return null;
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
