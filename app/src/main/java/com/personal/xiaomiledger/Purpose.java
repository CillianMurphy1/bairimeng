package com.personal.xiaomiledger;

import java.util.Objects;

/** category is the budget/statistics key. tag is the finer label shown on a bill. */
final class Purpose {
    final String category;
    final String tag;

    Purpose(String category, String tag) {
        this.category = clean(category);
        String fine = clean(tag);
        this.tag = fine.isEmpty() ? this.category : fine;
    }

    static Purpose of(Transaction tx) {
        return new Purpose(tx.category, "refund".equals(tx.type) ? "退款" : tx.confirmTag);
    }

    static String clean(String value) {
        if (value == null) return "";
        return value.replace('\u3000', ' ').replace('\u00a0', ' ').trim();
    }

    boolean isDetail() {
        return !category.equals(tag);
    }

    String label() {
        if (category.isEmpty()) return tag.isEmpty() ? "其它" : tag;
        return isDetail() ? tag + " · " + category : category;
    }

    void applyTo(Transaction tx, Transaction previous) {
        boolean unchanged = previous != null && tx.type.equals(previous.type) && equals(of(previous));
        tx.category = unchanged ? previous.category : category;
        tx.confirmTag = "refund".equals(tx.type) ? "退款" : unchanged ? previous.confirmTag : tag;
        String oldTags = previous == null ? null : previous.tags;
        // Preserve separately entered tags and legacy empty fields on a note-only edit.
        tx.tags = unchanged || (oldTags != null && !oldTags.isEmpty() && !oldTags.equals(previous.confirmTag))
                ? oldTags : tx.confirmTag;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Purpose)) return false;
        Purpose other = (Purpose) o;
        return category.equals(other.category) && tag.equals(other.tag);
    }

    @Override public int hashCode() {
        return Objects.hash(category, tag);
    }
}
