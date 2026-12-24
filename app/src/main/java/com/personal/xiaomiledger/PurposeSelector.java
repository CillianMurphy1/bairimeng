package com.personal.xiaomiledger;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Linked selectors keep the accounting category separate from its display tag. */
final class PurposeSelector extends LinearLayout {
    private TransactionStore store;
    private final TextView heading;
    private final TextView add;
    private final Spinner category;
    private final Spinner detail;
    private final TextView detailLabel;
    private String type;
    private PurposeCatalog catalog;
    private Purpose preferred;
    private List<String> parents;
    private String shownParent;

    PurposeSelector(Context context) {
        super(context);
        setOrientation(VERTICAL);
        LinearLayout row = Ui.row(context);
        heading = Ui.text(context, "分类", 13, Ui.MUTED, Typeface.BOLD);
        row.addView(heading, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        add = Ui.text(context, "＋ 自定义", 13, Ui.ACCENT, Typeface.BOLD);
        add.setGravity(Gravity.CENTER);
        add.setOnClickListener(v -> addPurpose());
        row.addView(add, new LayoutParams(Ui.dp(context, 90), Ui.dp(context, 44)));
        addView(row);
        category = spinner();
        detailLabel = Ui.text(context, "细用途", 13, Ui.MUTED, Typeface.BOLD);
        detailLabel.setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 4));
        addView(detailLabel);
        detail = spinner();
        category.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> adapter, View v, int pos, long id) {
                refreshDetails();
            }
            @Override public void onNothingSelected(AdapterView<?> adapter) {}
        });
    }

    private Spinner spinner() {
        Spinner field = new Spinner(getContext());
        field.setBackground(Ui.strokeBg(getContext(), Ui.PANEL, 12, Ui.LINE));
        field.setMinimumHeight(Ui.dp(getContext(), 46));
        addView(field);
        return field;
    }

    private void fill(Spinner spinner, List<String> names, int index) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, index));
    }

    void show(TransactionStore source, String direction, Purpose selected, boolean editable) {
        store = source;
        type = direction;
        preferred = selected;
        catalog = store.catalog(type);
        boolean refund = "refund".equals(type);
        heading.setText(refund ? "冲减的支出分类" : "分类");
        add.setVisibility(editable && !refund ? VISIBLE : GONE);
        category.setEnabled(editable);
        detail.setEnabled(editable);
        parents = new ArrayList<>(catalog.categories);
        if (preferred != null && !parents.contains(preferred.category)) parents.add(preferred.category);
        List<String> labels = new ArrayList<>(parents);
        if (labels.contains("")) labels.set(labels.indexOf(""), "未分类（保留原值）");
        shownParent = null;
        fill(category, labels, preferred == null ? 0 : parents.indexOf(preferred.category));
        refreshDetails();
    }

    void switchType(String direction) {
        if (store != null && !direction.equals(type)) show(store, direction, null, true);
    }

    private String parentName() {
        int index = category.getSelectedItemPosition();
        return index < 0 || index >= parents.size() ? "" : parents.get(index);
    }

    private void refreshDetails() {
        String parent = parentName();
        if (parent.equals(shownParent)) return;
        shownParent = parent;
        List<String> tags = catalog.tags(parent);
        if (tags.isEmpty()) tags.add(parent);
        String tag = preferred != null && parent.equals(preferred.category) ? preferred.tag : parent;
        if (!tags.contains(tag)) tags.add(tag);
        boolean visible = tags.size() > 1 && !"refund".equals(type);
        detailLabel.setVisibility(visible ? VISIBLE : GONE);
        detail.setVisibility(visible ? VISIBLE : GONE);
        if (visible) fill(detail, tags, tags.indexOf(tag));
    }

    Purpose selected() {
        refreshDetails();
        String parent = parentName();
        if ("refund".equals(type)) return new Purpose(parent, "退款");
        String tag = detail.getVisibility() == VISIBLE ? (String) detail.getSelectedItem() : parent;
        return new Purpose(parent, tag);
    }

    private void addPurpose() {
        PurposeDialog.show(getContext(), catalog, "保存并选用", (item, create) -> {
            if (create && !store.addPurpose(type, item)) {
                Toast.makeText(getContext(), "保存失败，请检查是否重名", Toast.LENGTH_SHORT).show();
                return false;
            }
            show(store, type, item, true);
            return true;
        });
    }
}
