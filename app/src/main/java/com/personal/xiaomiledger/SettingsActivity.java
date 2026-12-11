package com.personal.xiaomiledger;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 钱迹风设置与数据导出页
 */
public class SettingsActivity extends Activity {
    private static final int REQ_BG = 1;
    private static final int REQ_AVATAR = 2;
    private static final int REQ_EXPORT_CSV = 3;

    private ImageView bgPreview;
    private ImageView avatarPreview;
    private EditText displayNameInput;
    private EditText signatureInput;
    private LinearLayout pageView;
    private EditText notifyNameInput;
    private Button notificationPermBtn;
    private Button accessibilityPermBtn;
    private TextView permStatusHint;
    private int bgOpSeq;
    private int avatarOpSeq;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.applyBackground(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Ui.applyBackground(this);
        if (pageView != null) {
            pageView.setBackgroundColor(Ui.pageBgColor(this));
        }
        refreshPermissionStatus();
    }

    private void buildUi() {
        pageView = new LinearLayout(this);
        LinearLayout page = pageView;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Ui.pageBgColor(this));
        page.addView(Ui.topBar(this, "设置与数据", null));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 30));
        Ui.applyBottomNavInset(root, 30);
        scroll.addView(root);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ── 自动记账权限 ──
        root.addView(sectionTitle("自动记账与智能确认"));
        LinearLayout permCard = Ui.card(this);

        notificationPermBtn = actionButton("通知读取权限（银行 / 微信 / 支付宝）", Ui.ACCENT, Color.WHITE);
        notificationPermBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        permCard.addView(notificationPermBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        permCard.addView(Ui.spacer(this, 10));

        accessibilityPermBtn = actionButton("无障碍识别权限（支付宝转入余额宝 + 支付页融合）", Ui.ACCENT_DARK, Color.WHITE);
        accessibilityPermBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        permCard.addView(accessibilityPermBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        permCard.addView(Ui.spacer(this, 6));
        permStatusHint = Ui.text(this, "", 12, Ui.MUTED, Typeface.NORMAL);
        permCard.addView(permStatusHint);
        permCard.addView(Ui.spacer(this, 10));
        refreshPermissionStatus();

        Switch autoSave = new Switch(this);
        autoSave.setText("高置信度免确认直接入账");
        autoSave.setTextSize(15);
        autoSave.setTextColor(Ui.INK);
        autoSave.setChecked(AutoSaveManager.isAutoSaveEnabled(this));
        autoSave.setOnCheckedChangeListener((buttonView, isChecked) -> AutoSaveManager.setAutoSaveEnabled(this, isChecked));
        permCard.addView(autoSave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        permCard.addView(Ui.text(this, "银行卡/模糊扣款会先后台入账并弹出智能确认（早餐/午餐/晚餐/零食/洗衣/洗澡等），一键点选即学习习惯。", 12, Ui.MUTED, Typeface.NORMAL));
        permCard.addView(Ui.spacer(this, 8));

        Switch keepAlive = new Switch(this);
        keepAlive.setText("后台防杀保活通知（防漏记买金/银行动账）");
        keepAlive.setTextSize(15);
        keepAlive.setTextColor(Ui.INK);
        keepAlive.setChecked(LedgerKeepAliveService.isEnabled(this));
        keepAlive.setOnCheckedChangeListener((buttonView, isChecked) -> {
            LedgerKeepAliveService.setEnabled(this, isChecked);
            Toast.makeText(this, isChecked ? "已开启静默后台保活守护" : "已关闭后台保活通知", Toast.LENGTH_SHORT).show();
        });
        permCard.addView(keepAlive, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        permCard.addView(Ui.text(this, "在通知栏保持低优先级静默常驻，防止小米 HyperOS 夜间/锁屏冻结导致漏收黄金与银行通知。", 12, Ui.MUTED, Typeface.NORMAL));
        permCard.addView(Ui.spacer(this, 12));

        Button smartCenter = actionButton("🧠 智能中心（消费洞察 / 自动规则 / 屏蔽名单）", Ui.ACCENT_SOFT, Ui.ACCENT_DARK);
        smartCenter.setOnClickListener(v -> startActivity(new Intent(this, SmartCenterActivity.class)));
        permCard.addView(smartCenter, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        permCard.addView(Ui.spacer(this, 10));

        Button logs = new Button(this);
        logs.setText("查看自动记账日志");
        logs.setAllCaps(false);
        logs.setTextColor(Ui.INK);
        logs.setBackground(Ui.strokeBg(this, Ui.PAPER_LIGHT, 12, Ui.BORDER));
        logs.setOnClickListener(v -> startActivity(new Intent(this, AutoLogActivity.class)));
        permCard.addView(logs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        root.addView(permCard);

        // ── 数据导出与备份 ──
        root.addView(sectionTitle("数据导出"));
        LinearLayout dataCard = Ui.card(this);
        Button exportBtn = actionButton("导出全部账单为 CSV 表格（Excel 可直接打开）", Ui.SUCCESS, Color.WHITE);
        exportBtn.setOnClickListener(v -> startCsvExport());
        dataCard.addView(exportBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46)));
        dataCard.addView(Ui.spacer(this, 6));
        dataCard.addView(Ui.text(this, "UTF-8 带 BOM 格式，本地导出不上传云端，已忽略账单自动过滤。", 12, Ui.MUTED, Typeface.NORMAL));
        root.addView(dataCard);

        // ── 外观卡片 ──
        root.addView(sectionTitle("外观与个性化"));
        LinearLayout lookCard = Ui.card(this);
        lookCard.addView(bgRow());
        lookCard.addView(Ui.spacer(this, 12));
        lookCard.addView(Ui.line(this));
        lookCard.addView(Ui.spacer(this, 12));
        lookCard.addView(avatarRow());
        lookCard.addView(Ui.spacer(this, 12));
        lookCard.addView(Ui.line(this));
        lookCard.addView(Ui.spacer(this, 8));
        lookCard.addView(editRow("昵称", displayNameInput = editField(PrefsManager.getDisplayName(this))));
        lookCard.addView(Ui.line(this));
        lookCard.addView(editRow("签名", signatureInput = editField(PrefsManager.getSignature(this))));
        lookCard.addView(Ui.line(this));
        lookCard.addView(editRow("提醒名称", notifyNameInput = editField(PrefsManager.getNotifyName(this))));
        root.addView(lookCard);

        setContentView(page);
    }

    private Button actionButton(String text, int bgColor, int textColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(14);
        btn.setTextColor(textColor);
        btn.setBackground(Ui.bg(this, bgColor, 12));
        return btn;
    }

    private void refreshPermissionStatus() {
        boolean notifyOn = isNotificationListenerEnabled();
        boolean accessOn = isAccessibilityEnabled();
        if (notificationPermBtn != null) {
            notificationPermBtn.setText(notifyOn
                    ? "通知读取权限：已开启 ✅（点此管理）"
                    : "通知读取权限：未开启 ⚠️（点此开启）");
            notificationPermBtn.setBackground(Ui.bg(this, notifyOn ? Ui.SUCCESS : Ui.WARNING, 12));
        }
        if (accessibilityPermBtn != null) {
            accessibilityPermBtn.setText(accessOn
                    ? "无障碍识别权限：已开启 ✅（点此管理）"
                    : "无障碍识别权限：未开启 ⚠️（点此开启）");
            accessibilityPermBtn.setBackground(Ui.bg(this, accessOn ? Ui.ACCENT_DARK : Ui.WARNING, 12));
        }
        if (permStatusHint != null) {
            permStatusHint.setText(accessOn
                    ? "提示：支付宝转入余额宝默认不发系统通知栏消息，无障碍已开启，转入成功页可自动同步扣除银行卡并计入支付宝余额。"
                    : "⚠️ 无障碍权限未开启：支付宝前台转入余额宝时不会发通知栏推送，请点上方开启「白日夢新版」无障碍服务以自动识别。");
            permStatusHint.setTextColor(accessOn ? Ui.MUTED : Ui.WARNING);
        }
    }

    private boolean isNotificationListenerEnabled() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    return nm.isNotificationListenerAccessGranted(
                            new ComponentName(this, PaymentNotificationListener.class));
                }
            }
            return isServiceInSecureSetting("enabled_notification_listeners",
                    PaymentNotificationListener.class.getName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean isAccessibilityEnabled() {
        try {
            AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (am != null) {
                String expectedPkg = getPackageName();
                String expectedCls = PaymentAccessibilityService.class.getName();
                for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                    if (info != null && info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null) {
                        String pkg = info.getResolveInfo().serviceInfo.packageName;
                        String name = info.getResolveInfo().serviceInfo.name;
                        if (expectedPkg.equals(pkg) && expectedCls.equals(name)) {
                            return true;
                        }
                    }
                }
            }
            return isServiceInSecureSetting(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    PaymentAccessibilityService.class.getName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean isServiceInSecureSetting(String settingKey, String serviceClassName) {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(), settingKey);
            if (enabled == null || enabled.isEmpty()) return false;
            String pkg = getPackageName();
            String full = pkg + "/" + serviceClassName;
            String shortName = serviceClassName.startsWith(pkg)
                    ? pkg + "/" + serviceClassName.substring(pkg.length()) : full;
            for (String entry : enabled.split(":")) {
                if (full.equals(entry) || shortName.equals(entry)) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    private void startCsvExport() {
        String date = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/csv");
        intent.putExtra(Intent.EXTRA_TITLE, "白日夢账单_" + date + ".csv");
        try {
            startActivityForResult(intent, REQ_EXPORT_CSV);
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView sectionTitle(String title) {
        TextView tv = Ui.text(this, title, 12, Ui.MUTED, Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), 0, Ui.dp(this, 8));
        return tv;
    }

    private LinearLayout bgRow() {
        LinearLayout row = Ui.row(this);
        row.addView(Ui.text(this, "自定义背景", 15, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        bgPreview = new ImageView(this);
        updateBgPreview();
        bgPreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgPreview.setClipToOutline(true);
        bgPreview.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dp(SettingsActivity.this, 8));
            }
        });
        int ps = Ui.dp(this, 38);
        row.addView(bgPreview, new LinearLayout.LayoutParams(ps, ps));

        TextView sel = Ui.text(this, "选择", 13, Ui.ACCENT, Typeface.BOLD);
        sel.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        sel.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_BG);
        });
        row.addView(sel);

        TextView resetBg = Ui.text(this, "纯色", 13, Ui.MUTED, Typeface.NORMAL);
        resetBg.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        resetBg.setOnClickListener(v -> {
            bgOpSeq++;
            PrefsManager.clearBackground(this);
            updateBgPreview();
            Ui.applyBackground(this);
            if (pageView != null) {
                pageView.setBackgroundColor(Ui.pageBgColor(this));
            }
            Toast.makeText(this, "已恢复清新浅灰画布", Toast.LENGTH_SHORT).show();
        });
        row.addView(resetBg);
        return row;
    }

    private LinearLayout avatarRow() {
        LinearLayout row = Ui.row(this);
        row.addView(Ui.text(this, "个人头像", 15, Ui.INK, Typeface.BOLD),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        avatarPreview = new ImageView(this);
        updateAvatarPreview();
        avatarPreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarPreview.setClipToOutline(true);
        avatarPreview.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline outline) {
                outline.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        int as = Ui.dp(this, 38);
        row.addView(avatarPreview, new LinearLayout.LayoutParams(as, as));

        TextView sel = Ui.text(this, "选择", 13, Ui.ACCENT, Typeface.BOLD);
        sel.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        sel.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_AVATAR);
        });
        row.addView(sel);

        TextView resetAv = Ui.text(this, "默认", 13, Ui.MUTED, Typeface.NORMAL);
        resetAv.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        resetAv.setOnClickListener(v -> {
            avatarOpSeq++;
            PrefsManager.clearAvatar(this);
            updateAvatarPreview();
        });
        row.addView(resetAv);
        return row;
    }

    private void updateBgPreview() {
        Drawable d = PrefsManager.hasCustomBackground(this)
                ? PrefsManager.loadBackgroundDrawable(this)
                : null;
        if (d != null) {
            bgPreview.setImageDrawable(d);
            bgPreview.setBackground(null);
        } else {
            bgPreview.setImageDrawable(null);
            bgPreview.setBackground(Ui.strokeBg(this, Ui.PAPER, 8, Ui.BORDER));
        }
    }

    private void updateAvatarPreview() {
        Drawable d = PrefsManager.loadAvatarDrawable(this, 38);
        if (d != null) {
            avatarPreview.setImageDrawable(d);
            avatarPreview.setBackground(null);
        } else {
            avatarPreview.setImageDrawable(null);
            avatarPreview.setBackground(Ui.gradientBg(this, Ui.ACCENT_LIGHT, Ui.ACCENT, 999));
        }
    }

    private LinearLayout editRow(String label, EditText input) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        TextView lbl = Ui.text(this, label, 14, Ui.INK, Typeface.BOLD);
        lbl.setMinWidth(Ui.dp(this, 76));
        row.addView(lbl);
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private EditText editField(String initial) {
        EditText et = new EditText(this);
        et.setText(initial);
        et.setTextSize(14);
        et.setTextColor(Ui.INK);
        et.setHintTextColor(Ui.MUTED);
        et.setSingleLine(true);
        et.setBackgroundColor(Color.TRANSPARENT);
        et.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        return et;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_BG) {
            final int seq = ++bgOpSeq;
            final String bgName = "custom_bg_" + System.currentTimeMillis() + "_" + seq + ".jpg";
            new Thread(() -> {
                String path = PrefsManager.saveImageToPrivate(getApplicationContext(), uri, bgName);
                runOnUiThread(() -> {
                    if (seq != bgOpSeq) {
                        if (path != null) new java.io.File(path).delete();
                        return;
                    }
                    if (isFinishing() || isDestroyed()) return;
                    if (path != null) {
                        String oldPath = PrefsManager.getBackgroundPath(this);
                        PrefsManager.setBackgroundPath(this, path);
                        if (!oldPath.isEmpty() && !oldPath.equals(path)) new java.io.File(oldPath).delete();
                        updateBgPreview();
                        Ui.applyBackground(this);
                        if (pageView != null) {
                            pageView.setBackgroundColor(Ui.pageBgColor(this));
                        }
                        Toast.makeText(this, "已更新自定义背景", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "背景图片读取失败", Toast.LENGTH_SHORT).show();
                    }
                });
            }, "save-bg").start();
        } else if (requestCode == REQ_AVATAR) {
            final int seq = ++avatarOpSeq;
            final String avatarName = "custom_avatar_" + System.currentTimeMillis() + "_" + seq + ".jpg";
            new Thread(() -> {
                String path = PrefsManager.saveImageToPrivate(getApplicationContext(), uri, avatarName);
                runOnUiThread(() -> {
                    if (seq != avatarOpSeq) {
                        if (path != null) new java.io.File(path).delete();
                        return;
                    }
                    if (isFinishing() || isDestroyed()) return;
                    if (path != null) {
                        String oldPath = PrefsManager.getAvatarPath(this);
                        PrefsManager.setAvatarPath(this, path);
                        if (!oldPath.isEmpty() && !oldPath.equals(path)) new java.io.File(oldPath).delete();
                        updateAvatarPreview();
                        Toast.makeText(this, "已更新个人头像", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "头像图片读取失败", Toast.LENGTH_SHORT).show();
                    }
                });
            }, "save-avatar").start();
        } else if (requestCode == REQ_EXPORT_CSV) {
            new Thread(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri);
                     TransactionStore exportStore = new TransactionStore(getApplicationContext())) {
                    if (out != null) {
                        int rows = exportStore.exportCsv(out, 0L, Long.MAX_VALUE);
                        runOnUiThread(() -> Toast.makeText(getApplicationContext(),
                                "导出成功，共 " + rows + " 条账单", Toast.LENGTH_LONG).show());
                    }
                } catch (Exception e) {
                    String msg = e.getMessage();
                    runOnUiThread(() -> Toast.makeText(getApplicationContext(),
                            "导出失败：" + (msg == null ? "未知错误" : msg), Toast.LENGTH_LONG).show());
                }
            }, "export-csv").start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        String name = displayNameInput.getText().toString().trim();
        String sig = signatureInput.getText().toString().trim();
        String notify = notifyNameInput.getText().toString().trim();
        if (!name.isEmpty()) PrefsManager.setDisplayName(this, name);
        PrefsManager.setSignature(this, sig);
        if (!notify.isEmpty()) PrefsManager.setNotifyName(this, notify);
    }
}
