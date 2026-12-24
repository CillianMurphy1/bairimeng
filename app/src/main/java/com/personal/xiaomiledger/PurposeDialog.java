package com.personal.xiaomiledger;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

/** Both entry points validate names and resolve existing uses identically. */
final class PurposeDialog {
    interface Save {
        boolean apply(Purpose item, boolean create);
    }

    private PurposeDialog() {}

    static void show(Context context, PurposeCatalog catalog, String action, Save save) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int side = Ui.dp(context, 22);
        content.setPadding(side, Ui.dp(context, 10), side, 0);
        EditText name = new EditText(context);
        name.setSingleLine(true);
        name.setHint("用途名称，如 AI");
        content.addView(name);
        content.addView(Ui.spacer(context, 12));
        Spinner parent = new Spinner(context);
        ArrayAdapter<String> choices = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        choices.add("作为独立分类");
        for (String category : catalog.categories) choices.add("归入「" + category + "」");
        parent.setAdapter(choices);
        parent.setMinimumHeight(Ui.dp(context, 48));
        content.addView(parent);
        content.addView(Ui.text(context, "已存在的名称会直接复用。选定大类后，统计和预算归入该类。", 12,
                Ui.MUTED, android.graphics.Typeface.NORMAL));

        AlertDialog dialog = new AlertDialog.Builder(context).setTitle("自定义用途").setView(content)
                .setNegativeButton("取消", null).setPositiveButton(action, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int position = parent.getSelectedItemPosition();
            String category = position <= 0 ? "" : catalog.categories.get(position - 1);
            try {
                Purpose item = catalog.resolve(name.getText().toString(), category);
                if (save.apply(item, !catalog.options.contains(item))) dialog.dismiss();
            } catch (IllegalArgumentException invalid) {
                name.setError(invalid.getMessage());
            }
        });
    }
}
