package com.personal.xiaomiledger;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

public class CategoryManageActivity extends Activity {
    private TransactionStore store;
    private LinearLayout root;
    private Spinner typeSpinner;
    private EditText nameInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        store = new TransactionStore(this);
        buildShell();
        render();
    }

    @Override
    protected void onDestroy() {
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }

    private void buildShell() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.pageBgColor(this));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.statusBarHeight(this) + Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 30));
        Ui.applyBottomNavInset(root, 30);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void render() {
        root.removeAllViews();
        root.addView(topBar());
        root.addView(Ui.spacer(this, 16));
        root.addView(addForm());
        root.addView(categoryCard("支出分类", "expense"));
        root.addView(categoryCard("收入分类", "income"));
    }

    private LinearLayout topBar() {
        LinearLayout top = Ui.row(this);
        TextView back = Ui.text(this, "‹", 38, Ui.INK, Typeface.NORMAL);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
        top.addView(Ui.text(this, "分类管理", 25, Ui.INK, Typeface.BOLD), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return top;
    }

    private LinearLayout addForm() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, "新增分类", 20, Ui.INK, Typeface.BOLD));
        card.addView(Ui.spacer(this, 10));
        typeSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[]{"支出", "收入"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        typeSpinner.setAdapter(adapter);
        typeSpinner.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        card.addView(typeSpinner);
        card.addView(Ui.spacer(this, 10));
        nameInput = new EditText(this);
        nameInput.setHint("分类名称");
        nameInput.setSingleLine(true);
        nameInput.setTextColor(Ui.INK);
        nameInput.setHintTextColor(Ui.MUTED);
        nameInput.setBackground(Ui.strokeBg(this, Color.WHITE, 12, Ui.LINE));
        nameInput.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        nameInput.setMinHeight(Ui.dp(this, 48));
        card.addView(nameInput);
        card.addView(Ui.spacer(this, 12));
        Button add = new Button(this);
        add.setText("添加");
        add.setAllCaps(false);
        add.setTextColor(Color.WHITE);
        add.setBackground(Ui.bg(this, Ui.ACCENT, 14));
        add.setOnClickListener(v -> addCategory());
        card.addView(add, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 50)));
        return card;
    }

    private LinearLayout categoryCard(String title, String type) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, title, 20, Ui.INK, Typeface.BOLD));
        card.addView(Ui.spacer(this, 12));
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        PurposeCatalog catalog = store.catalog(type);
        for (String category : catalog.categories) grid.addView(categoryChip(category));
        card.addView(grid);
        for (Purpose purpose : catalog.custom) {
            if (!purpose.isDetail()) continue;
            card.addView(Ui.spacer(this, 6));
            card.addView(Ui.text(this, purpose.category + "  ›  " + purpose.tag, 13, Ui.INK_SUB, Typeface.NORMAL));
        }
        return card;
    }

    private TextView categoryChip(String name) {
        TextView chip = Ui.text(this, name, 15, Ui.INK, Typeface.BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setBackground(Ui.bg(this, Ui.CHIP_BG, 999));
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = Ui.dp(this, 44);
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4));
        chip.setLayoutParams(lp);
        return chip;
    }

    private void addCategory() {
        String name = nameInput.getText().toString().trim();
        if (name.length() == 0) {
            Toast.makeText(this, "请输入分类名称", Toast.LENGTH_SHORT).show();
            return;
        }
        String type = typeSpinner.getSelectedItemPosition() == 1 ? "income" : "expense";
        PurposeCatalog catalog = store.catalog(type);
        try {
            Purpose item = catalog.resolve(name, "");
            if (catalog.options.contains(item) || !store.addPurpose(type, item)) {
                nameInput.setError("同名分类或用途已存在");
                return;
            }
        } catch (IllegalArgumentException e) {
            nameInput.setError(e.getMessage());
            return;
        }
        Toast.makeText(this, "已添加分类", Toast.LENGTH_SHORT).show();
        render();
    }
}
