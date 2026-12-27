package com.branchmacro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity implements MacroStore.Listener {
    private static final int REQ_IMPORT_JSON = 1001;
    private static final int REQ_EXPORT_JSON = 1002;
    private static final int REQ_PICK_PNG = 1003;
    private static final int REQ_CAPTURE_PERM = 1004;

    private static final String PREFS_NAME = "branchmacro_prefs";
    private static final String KEY_HIDE_GUIDE = "hide_usage_guide";

    private static final String KEY_DARK = "dark_theme";

    private static int COL_BG, COL_CARD, COL_INK, COL_MUTED, COL_PRIMARY, COL_PRIMARY_SOFT, COL_DANGER, COL_SLATE, COL_BORDER, COL_DANGER_SOFT;

    private static void applyPalette(boolean dark) {
        if (dark) {
            COL_BG = Color.rgb(15, 20, 28);
            COL_CARD = Color.rgb(28, 36, 48);
            COL_INK = Color.rgb(230, 237, 245);
            COL_MUTED = Color.rgb(148, 163, 184);
            COL_PRIMARY = Color.rgb(0, 150, 136);
            COL_PRIMARY_SOFT = Color.rgb(20, 70, 66);
            COL_DANGER = Color.rgb(239, 83, 80);
            COL_SLATE = Color.rgb(71, 85, 105);
            COL_BORDER = Color.rgb(51, 65, 85);
            COL_DANGER_SOFT = Color.rgb(90, 35, 35);
        } else {
            COL_BG = Color.rgb(242, 245, 249);
            COL_CARD = Color.WHITE;
            COL_INK = Color.rgb(20, 30, 45);
            COL_MUTED = Color.rgb(100, 116, 139);
            COL_PRIMARY = Color.rgb(0, 137, 123);
            COL_PRIMARY_SOFT = Color.rgb(224, 242, 241);
            COL_DANGER = Color.rgb(211, 47, 47);
            COL_SLATE = Color.rgb(71, 85, 105);
            COL_BORDER = Color.rgb(226, 232, 240);
            COL_DANGER_SOFT = COL_DANGER_SOFT;
        }
    }

    private TextView txtServicePill;
    private TextView txtResolution;
    private TextView txtMacroStatus;
    private Button btnOverlay;
    private Button btnPlay;
    private EditText editLoops;
    private Switch swInfinite;
    private ListView listView;
    private StepListAdapter adapter;
    private int selectedIndex = -1;

    private byte[] pendingDialogTemplate;
    private TextView pendingDialogImageLabel;
    private final java.util.concurrent.atomic.AtomicBoolean refreshPending = new java.util.concurrent.atomic.AtomicBoolean(false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        final boolean dark = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_DARK, false);
        applyPalette(dark);
        setTheme(dark ? android.R.style.Theme_DeviceDefault_NoActionBar : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(savedInstanceState);
        android.view.Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(COL_BG);
            win.setNavigationBarColor(COL_BG);
            View decor = win.getDecorView();
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController ctrl = win.getInsetsController();
                if (ctrl != null) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(dark ? 0 : mask, mask);
                }
            } else if (decor != null) {
                int flags = decor.getSystemUiVisibility();
                if (!dark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
        MacroStore.installCrashHandler(this);
        MacroStore.loadLocal(this);
        ensureScreenDimensions();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        int p = dp(14);
        root.setPadding(p, p, p, p);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                l = p + sys.left;
                t = p + sys.top;
                r = p + sys.right;
                b = p + sys.bottom;
            } else {
                l = p + insets.getSystemWindowInsetLeft();
                t = p + insets.getSystemWindowInsetTop();
                r = p + insets.getSystemWindowInsetRight();
                b = p + insets.getSystemWindowInsetBottom();
            }
            if (v.getPaddingLeft() != l || v.getPaddingTop() != t
                    || v.getPaddingRight() != r || v.getPaddingBottom() != b) {
                v.setPadding(l, t, r, b);
            }
            return Build.VERSION.SDK_INT >= 30 ? android.view.WindowInsets.CONSUMED : insets;
        });

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.setMargins(0, 0, 0, dp(10));
        header.setLayoutParams(headerLp);

        android.widget.ImageView brandIcon = new android.widget.ImageView(this);
        brandIcon.setImageResource(R.drawable.ic_brand_mark);
        brandIcon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        brandIcon.setColorFilter(COL_INK, android.graphics.PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        iconLp.setMargins(0, 0, dp(8), 0);
        header.addView(brandIcon, iconLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("BranchMacro");
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COL_INK);
        titleCol.addView(title);

        txtResolution = new TextView(this);
        txtResolution.setTextSize(12);
        txtResolution.setTextColor(COL_MUTED);
        titleCol.addView(txtResolution);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtServicePill = new TextView(this);
        txtServicePill.setTextSize(12);
        txtServicePill.setTypeface(Typeface.DEFAULT_BOLD);
        txtServicePill.setPadding(dp(10), dp(5), dp(10), dp(5));
        header.addView(txtServicePill);

        Button btnGuide = makePillButton("?", COL_SLATE, Color.WHITE);
        btnGuide.setOnClickListener(v -> showUsageGuide());
        LinearLayout.LayoutParams guideLp = (LinearLayout.LayoutParams) btnGuide.getLayoutParams();
        guideLp.setMargins(dp(8), 0, 0, 0);
        header.addView(btnGuide);
        Button btnTheme = makePillButton(dark ? "☀" : "🌙", COL_SLATE, Color.WHITE);
        btnTheme.setOnClickListener(v -> {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putBoolean(KEY_DARK, !dark).apply();
            recreate();
        });
        ((LinearLayout.LayoutParams) btnTheme.getLayoutParams()).setMargins(dp(8), 0, 0, 0);
        header.addView(btnTheme);
        root.addView(header);

        // Control Card
        LinearLayout controlCard = makeCard();
        LinearLayout primaryRow = row(0, 0);
        btnOverlay = makePillButton("オーバーレイ表示", COL_PRIMARY, Color.WHITE);
        btnOverlay.setOnClickListener(v -> {
            MacroAccessibilityService svc = MacroAccessibilityService.instance;
            if (svc == null) {
                Toast.makeText(this, "先にユーザー補助で「BranchMacro」を有効にしてください。", Toast.LENGTH_LONG).show();
                return;
            }
            if (svc.isOverlayVisible()) svc.hideOverlay();
            else svc.showOverlay();
        });
        primaryRow.addView(btnOverlay, weightLp(1f, 0, dp(6)));

        btnPlay = makePillButton("再生", COL_PRIMARY, Color.WHITE);
        btnPlay.setOnClickListener(v -> {
            MacroAccessibilityService svc = MacroAccessibilityService.instance;
            if (svc == null) {
                Toast.makeText(this, "先にユーザー補助で「BranchMacro」を有効にしてください。", Toast.LENGTH_LONG).show();
                return;
            }
            applyLoopSettings();
            if (MacroStore.running) svc.stopPlayback();
            else svc.startPlayback();
        });
        primaryRow.addView(btnPlay, weightLp(1f, dp(6), 0));
        controlCard.addView(primaryRow);

        LinearLayout setupRow = row(dp(8), 0);
        Button btnSettings = makeOutlineButton("ユーザー補助設定");
        btnSettings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        setupRow.addView(btnSettings, weightLp(1f, 0, dp(4)));

        if (Build.VERSION.SDK_INT < 30) {
            Button btnCap = makeOutlineButton("画面許可");
            btnCap.setOnClickListener(v -> {
                android.media.projection.MediaProjectionManager mpm =
                        (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null) startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE_PERM);
            });
            setupRow.addView(btnCap, weightLp(1f, dp(4), dp(4)));
        }

        Button btnImport = makeOutlineButton("読込");
        btnImport.setOnClickListener(v -> {
            showLoadScriptDialog();
        });
        setupRow.addView(btnImport, weightLp(0.6f, dp(4), dp(4)));

        Button btnExport = makeOutlineButton("保存");
        btnExport.setOnClickListener(v -> {
            applyLoopSettings();
            try {
                MacroStore.current.validate();
            } catch (Exception ex) {
                Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            showSaveScriptDialog();
        });
        setupRow.addView(btnExport, weightLp(0.6f, dp(4), dp(4)));

        Button btnLog = makeOutlineButton("ログ");
        btnLog.setOnClickListener(v -> showLogDialog());
        setupRow.addView(btnLog, weightLp(0.6f, 0, dp(4)));

        Button btnUpdate = makeOutlineButton("更新");
        btnUpdate.setOnClickListener(v -> showUpdateDialog());
        setupRow.addView(btnUpdate, weightLp(0.6f, 0, 0));
        controlCard.addView(setupRow);
        root.addView(controlCard);

        // Loop Card
        LinearLayout loopCard = makeCard();
        LinearLayout loopRow = row(0, 0);
        TextView lblLoop = new TextView(this);
        lblLoop.setText("再生回数");
        lblLoop.setTextSize(13);
        lblLoop.setTypeface(Typeface.DEFAULT_BOLD);
        lblLoop.setTextColor(COL_INK);
        loopRow.addView(lblLoop);

        editLoops = new EditText(this);
        editLoops.setInputType(InputType.TYPE_CLASS_NUMBER);
        editLoops.setText(String.valueOf(Math.max(1, MacroStore.current.loops)));
        editLoops.setTextSize(14);
        editLoops.setTextColor(COL_INK);
        editLoops.setGravity(Gravity.CENTER);
        editLoops.setBackground(roundedRect(COL_BG, dp(8), COL_BORDER));
        editLoops.setPadding(dp(8), dp(6), dp(8), dp(6));
        editLoops.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                if (swInfinite != null && !swInfinite.isChecked()) applyLoopSettings();
            }
        });
        LinearLayout.LayoutParams loopEditLp = new LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT);
        loopEditLp.setMargins(dp(10), 0, dp(16), 0);
        loopRow.addView(editLoops, loopEditLp);

        swInfinite = new Switch(this);
        swInfinite.setText("無限ループ  ");
        swInfinite.setTextSize(13);
        swInfinite.setTextColor(COL_INK);
        swInfinite.setChecked(MacroStore.current.loops == 0);
        editLoops.setEnabled(!swInfinite.isChecked());
        swInfinite.setOnCheckedChangeListener((b, checked) -> {
            editLoops.setEnabled(!checked);
            applyLoopSettings();
        });
        loopRow.addView(swInfinite);
        loopCard.addView(loopRow);
        root.addView(loopCard);

        // Section Label
        LinearLayout listHeader = row(dp(4), dp(4));
        TextView lblSteps = new TextView(this);
        lblSteps.setText("操作リスト");
        lblSteps.setTextSize(14);
        lblSteps.setTypeface(Typeface.DEFAULT_BOLD);
        lblSteps.setTextColor(COL_INK);
        listHeader.addView(lblSteps, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtMacroStatus = new TextView(this);
        txtMacroStatus.setTextSize(12);
        txtMacroStatus.setTextColor(COL_MUTED);
        listHeader.addView(txtMacroStatus);
        root.addView(listHeader);

        // Step List
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(dp(8));
        listView.setBackgroundColor(Color.TRANSPARENT);
        adapter = new StepListAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            selectedIndex = position;
            adapter.notifyDataSetChanged();
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            selectedIndex = position;
            adapter.notifyDataSetChanged();
            openStepEditor(position);
            return true;
        });
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.setMargins(0, dp(4), 0, dp(10));
        root.addView(listView, listLp);

        // Bottom Action Bar
        LinearLayout bottomBar = row(0, 0);
        Button btnAdd = makePillButton("+ 操作を追加", COL_PRIMARY, Color.WHITE);
        btnAdd.setOnClickListener(v -> openStepEditor(-1));
        bottomBar.addView(btnAdd, weightLp(1.5f, 0, dp(6)));

        Button btnEdit = makeOutlineButton("編集");
        btnEdit.setOnClickListener(v -> {
            if (selectedIndex >= 0 && selectedIndex < MacroStore.current.steps.size()) {
                openStepEditor(selectedIndex);
            }
        });
        bottomBar.addView(btnEdit, weightLp(0.8f, 0, dp(6)));

        Button btnDel = makePillButton("削除", COL_DANGER_SOFT, COL_DANGER);
        btnDel.setOnClickListener(v -> deleteSelected());
        bottomBar.addView(btnDel, weightLp(0.8f, 0, dp(6)));

        Button btnUp = makeOutlineButton("↑");
        btnUp.setOnClickListener(v -> moveSelected(-1));
        bottomBar.addView(btnUp, weightLp(0.55f, 0, dp(6)));

        Button btnDown = makeOutlineButton("↓");
        btnDown.setOnClickListener(v -> moveSelected(1));
        bottomBar.addView(btnDown, weightLp(0.55f, 0, 0));
        root.addView(bottomBar);

        setContentView(root);
        MacroStore.addListener(this);
        refreshUi();

        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_HIDE_GUIDE, false)) {
            showUsageGuide();
        }
        if (!AppUpdater.getRepo(this).isEmpty()) {
            AppUpdater.checkForUpdate(this, true);
        }
    }

    private void showUsageGuide() {
        String guide =
                "1. 初期設定\n"
                + "「ユーザー補助設定」を開き、「BranchMacro 操作サービス」をONにしてください。\n"
                + "※ Android 13以降で「制限付き設定」と出た場合は、アプリ情報画面の右上メニューから「制限付き設定を許可」を有効にしてください。\n"
                + "※ Android 10以下の端末で画像条件を使う場合は「画面許可」もONにしてください。\n\n"
                + "2. 座標・画像の取得\n"
                + "「オーバーレイ表示」を押すと操作バーが出ます。\n"
                + "・座標: タップまたはドラッグで座標を取得\n"
                + "・範囲: 画面上をドラッグして条件画像を切り抜き\n\n"
                + "3. 操作の登録と画像一致タップ\n"
                + "「+ 操作を追加」からタップ・連打・長押し・スワイプ・画像条件を登録します。\n"
                + "画像条件で一致した位置をタップしたい場合は、一致時の分岐先となる「タップ」操作で「一致画像の中心をタップ」をONにしてください。\n\n"
                + "4. 再生・停止\n"
                + "オーバーレイまたはアプリ内の「再生 / 停止」で実行できます。";

        new AlertDialog.Builder(this)
                .setTitle("BranchMacroの使い方")
                .setMessage(guide)
                .setPositiveButton("閉じる", null)
                .setNegativeButton("次回から表示しない", (d, w) ->
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                .edit()
                                .putBoolean(KEY_HIDE_GUIDE, true)
                                .apply())
                .show();
    }

    private void showLogDialog() {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(MacroStore.readLog(this));
        tv.setTextSize(11);
        tv.setTextColor(COL_INK);
        tv.setTextIsSelectable(true);
        int pad = dp(14);
        tv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("動作ログ")
                .setView(sv)
                .setPositiveButton("閉じる", null)
                .show();
    }

    private void showUpdateDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);

        TextView ver = new TextView(this);
        ver.setText("現在のバージョン: v" + AppUpdater.getCurrentVersion(this));
        ver.setTextSize(13);
        ver.setTypeface(Typeface.DEFAULT_BOLD);
        ver.setTextColor(COL_INK);
        box.addView(ver);

        EditText edRepo = new EditText(this);
        edRepo.setSingleLine(true);
        edRepo.setHint("例: username/BranchMacro");
        edRepo.setText(AppUpdater.getRepo(this));
        box.addView(labeled("GitHub リポジトリ (owner/repo)", edRepo));

        new AlertDialog.Builder(this)
                .setTitle("アップデート")
                .setView(box)
                .setPositiveButton("保存して更新確認", (d, w) -> {
                    AppUpdater.setRepo(this, edRepo.getText().toString().trim());
                    AppUpdater.checkForUpdate(this, false);
                })
                .setNegativeButton("閉じる", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MacroStore.loadCrop(this);
        ensureScreenDimensions();
        refreshUi();
    }

    @Override
    protected void onDestroy() {
        MacroStore.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onStateChanged() {
        if (refreshPending.compareAndSet(false, true)) {
            runOnUiThread(() -> {
                refreshPending.set(false);
                refreshUi();
            });
        }
    }

    private void ensureScreenDimensions() {
        int w, h;
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowMetrics metrics = getWindowManager().getMaximumWindowMetrics();
            w = metrics.getBounds().width();
            h = metrics.getBounds().height();
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        if (MacroStore.current.width <= 0 || MacroStore.current.height <= 0 || MacroStore.current.steps.isEmpty()) {
            MacroStore.current.width = w;
            MacroStore.current.height = h;
        }
    }

    private void applyLoopSettings() {
        if (swInfinite.isChecked()) {
            MacroStore.current.loops = 0;
        } else {
            int val = parseInt(editLoops.getText().toString(), 1);
            MacroStore.current.loops = Math.max(1, Math.min(1000000, val));
        }
        MacroStore.saveLocal(this);
    }

    private void refreshUi() {
        MacroAccessibilityService svc = MacroAccessibilityService.instance;
        boolean enabled = svc != null;
        txtServicePill.setText(enabled ? "● サービス有効" : "● サービス無効");
        txtServicePill.setTextColor(enabled ? COL_PRIMARY : COL_DANGER);
        txtServicePill.setBackground(roundedRect(enabled ? COL_PRIMARY_SOFT : COL_DANGER_SOFT, dp(20), Color.TRANSPARENT));

        txtResolution.setText("画面サイズ " + MacroStore.current.width + " × " + MacroStore.current.height + " px");
        btnOverlay.setText(enabled && svc.isOverlayVisible() ? "オーバーレイ非表示" : "オーバーレイ表示");
        btnPlay.setText(MacroStore.running ? "停止" : "再生");
        btnPlay.setBackground(roundedRect(MacroStore.running ? COL_DANGER : COL_PRIMARY, dp(12), Color.TRANSPARENT));
        txtMacroStatus.setText(MacroStore.statusText);

        if (selectedIndex >= MacroStore.current.steps.size()) selectedIndex = MacroStore.current.steps.size() - 1;
        adapter.notifyDataSetChanged();
    }

    private final class StepListAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return MacroStore.current.steps.size();
        }

        @Override
        public Object getItem(int position) {
            return MacroStore.current.steps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            MacroModel.Step s = MacroStore.current.steps.get(position);
            boolean selected = position == selectedIndex;

            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(roundedRect(
                    selected ? COL_PRIMARY_SOFT : COL_CARD,
                    dp(12),
                    selected ? COL_PRIMARY : COL_BORDER));

            TextView badge = new TextView(MainActivity.this);
            badge.setText(String.valueOf(position + 1));
            badge.setTextSize(12);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setTextColor(Color.WHITE);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(roundedRect(kindColor(s.kind), dp(8), Color.TRANSPARENT));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            badgeLp.setMargins(0, 0, dp(10), 0);
            card.addView(badge, badgeLp);

            LinearLayout body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);

            TextView top = new TextView(MainActivity.this);
            String kindName = MacroModel.KIND_NAMES[s.kind.ordinal()];
            top.setText(s.name != null && !s.name.isEmpty() ? s.name + "  ·  " + kindName : kindName);
            top.setTextSize(13);
            top.setTypeface(Typeface.DEFAULT_BOLD);
            top.setTextColor(COL_INK);
            body.addView(top);

            TextView sub = new TextView(MainActivity.this);
            sub.setText(formatDetail(s));
            sub.setTextSize(12);
            sub.setTextColor(COL_MUTED);
            body.addView(sub);

            card.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView delayChip = new TextView(MainActivity.this);
            delayChip.setText(s.delay + "ms");
            delayChip.setTextSize(11);
            delayChip.setTextColor(COL_MUTED);
            delayChip.setPadding(dp(8), dp(4), dp(8), dp(4));
            delayChip.setBackground(roundedRect(COL_BG, dp(8), COL_BORDER));
            card.addView(delayChip);

            return card;
        }
    }

    private int kindColor(MacroModel.Kind kind) {
        switch (kind) {
            case Tap: return Color.rgb(0, 137, 123);
            case Repeat: return Color.rgb(2, 132, 199);
            case Hold: return Color.rgb(124, 58, 237);
            case Swipe: return Color.rgb(217, 119, 6);
            default: return Color.rgb(219, 39, 119);
        }
    }

    private String formatDetail(MacroModel.Step s) {
        String at = "(" + s.x + ", " + s.y + ")";
        switch (s.kind) {
            case Tap:
                return s.tapCenter ? "一致画像の中心をタップ" : at;
            case Repeat:
                return at + " ×" + s.count + " / " + s.interval + "ms";
            case Hold:
                return at + " / " + s.duration + "ms";
            case Swipe:
                return at + " → (" + s.endX + ", " + s.endY + ") / " + s.duration + "ms";
            default:
                return s.similarity + "%  一致→" + nextLabel(s.yes) + " / 不一致→" + nextLabel(s.no);
        }
    }

    private String nextLabel(String id) {
        if (id == null || MacroModel.EMPTY_ID.equals(id)) return "次";
        if (MacroModel.END_ID.equals(id)) return "周回終了";
        for (int i = 0; i < MacroStore.current.steps.size(); i++) {
            MacroModel.Step t = MacroStore.current.steps.get(i);
            if (t.id.equals(id)) {
                return t.name != null && !t.name.isEmpty()
                        ? (i + 1) + "行目(" + t.name + ")"
                        : (i + 1) + "行目";
            }
        }
        return "次";
    }

    private void deleteSelected() {
        if (selectedIndex < 0 || selectedIndex >= MacroStore.current.steps.size()) return;
        String deletedId = MacroStore.current.steps.get(selectedIndex).id;
        for (MacroModel.Step s : MacroStore.current.steps) {
            if (deletedId.equals(s.yes) || deletedId.equals(s.no)) {
                Toast.makeText(this, "この操作を参照している画像条件の分岐先を変更してください。", Toast.LENGTH_LONG).show();
                return;
            }
        }
        MacroStore.current.steps.remove(selectedIndex);
        if (MacroStore.current.steps.isEmpty()) ensureScreenDimensions();
        MacroStore.saveLocal(this);
        refreshUi();
    }

    private void moveSelected(int offset) {
        int i = selectedIndex;
        int next = i + offset;
        List<MacroModel.Step> steps = MacroStore.current.steps;
        if (i < 0 || next < 0 || next >= steps.size()) return;
        MacroModel.Step a = steps.get(i);
        MacroModel.Step b = steps.get(next);
        steps.set(i, b);
        steps.set(next, a);
        try {
            MacroStore.current.validate();
            selectedIndex = next;
            MacroStore.saveLocal(this);
            refreshUi();
        } catch (Exception ex) {
            steps.set(i, a);
            steps.set(next, b);
            Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openStepEditor(int index) {
        boolean isNew = index < 0;
        MacroModel.Step initial = isNew ? new MacroModel.Step() : MacroStore.current.steps.get(index).copy();
        if (isNew && MacroStore.pickedStart != null) {
            initial.x = MacroStore.pickedStart.x;
            initial.y = MacroStore.pickedStart.y;
            Point end = MacroStore.pickedEnd != null ? MacroStore.pickedEnd : MacroStore.pickedStart;
            initial.endX = end.x;
            initial.endY = end.y;
        }
        int stepPos = isNew ? MacroStore.current.steps.size() : index;

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        scroll.addView(box);

        EditText edName = new EditText(this);
        edName.setSingleLine(true);
        edName.setHint("例: OKボタンをタップ");
        edName.setText(initial.name == null ? "" : initial.name);
        box.addView(labeled("操作名（任意）", edName));

        Spinner spKind = new Spinner(this);
        spKind.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, MacroModel.KIND_NAMES));
        spKind.setSelection(initial.kind.ordinal());
        box.addView(labeled("操作の種類", spKind));

        EditText edDelay = numEdit(initial.delay);
        box.addView(labeled("前の操作からの待機 (ms)", edDelay));

        LinearLayout coordSection = new LinearLayout(this);
        coordSection.setOrientation(LinearLayout.VERTICAL);
        EditText edX = numEdit(initial.x);
        EditText edY = numEdit(initial.y);
        coordSection.addView(labeled("始点 X", edX));
        coordSection.addView(labeled("始点 Y", edY));
        Button btnUsePicked = makeOutlineButton("取得座標を使用");
        btnUsePicked.setEnabled(MacroStore.pickedStart != null);
        coordSection.addView(btnUsePicked);
        box.addView(coordSection);

        CheckBox chkTapMatched = new CheckBox(this);
        chkTapMatched.setText("一致画像の中心をタップ");
        chkTapMatched.setChecked(initial.kind == MacroModel.Kind.Tap && initial.tapCenter);
        box.addView(chkTapMatched);

        LinearLayout endSection = new LinearLayout(this);
        endSection.setOrientation(LinearLayout.VERTICAL);
        EditText edEndX = numEdit(initial.endX);
        EditText edEndY = numEdit(initial.endY);
        endSection.addView(labeled("終点 X", edEndX));
        endSection.addView(labeled("終点 Y", edEndY));
        box.addView(endSection);

        btnUsePicked.setOnClickListener(v -> {
            if (MacroStore.pickedStart == null) return;
            Point a = MacroStore.pickedStart;
            Point b = MacroStore.pickedEnd != null ? MacroStore.pickedEnd : a;
            edX.setText(String.valueOf(a.x));
            edY.setText(String.valueOf(a.y));
            edEndX.setText(String.valueOf(b.x));
            edEndY.setText(String.valueOf(b.y));
        });

        LinearLayout durSection = new LinearLayout(this);
        durSection.setOrientation(LinearLayout.VERTICAL);
        EditText edDuration = numEdit(initial.duration);
        durSection.addView(labeled("保持 / 移動時間 (ms)", edDuration));
        box.addView(durSection);

        LinearLayout repSection = new LinearLayout(this);
        repSection.setOrientation(LinearLayout.VERTICAL);
        EditText edCount = numEdit(initial.count);
        EditText edInterval = numEdit(initial.interval);
        repSection.addView(labeled("連打回数", edCount));
        repSection.addView(labeled("連打間隔 (ms)", edInterval));
        box.addView(repSection);

        LinearLayout imgSection = new LinearLayout(this);
        imgSection.setOrientation(LinearLayout.VERTICAL);
        pendingDialogTemplate = initial.template;
        pendingDialogImageLabel = new TextView(this);
        if (pendingDialogTemplate != null) {
            Bitmap b = BitmapFactory.decodeByteArray(pendingDialogTemplate, 0, pendingDialogTemplate.length);
            if (b != null) {
                pendingDialogImageLabel.setText(b.getWidth() + " × " + b.getHeight() + " px");
                b.recycle();
            } else {
                pendingDialogImageLabel.setText("画像設定済み");
            }
        } else {
            pendingDialogImageLabel.setText("画像未設定");
        }
        pendingDialogImageLabel.setTextColor(COL_MUTED);
        imgSection.addView(pendingDialogImageLabel);

        LinearLayout imgBtns = row(dp(6), dp(6));
        Button btnUseCrop = makePillButton("取得範囲を使用", COL_PRIMARY, Color.WHITE);
        btnUseCrop.setOnClickListener(v -> {
            if (MacroStore.croppedTemplate == null) {
                Toast.makeText(this, "先にオーバーレイの「範囲」で画像を取得してください。", Toast.LENGTH_SHORT).show();
                return;
            }
            setDialogTemplate(MacroStore.croppedTemplate);
        });
        imgBtns.addView(btnUseCrop, weightLp(1f, 0, dp(6)));

        Button btnPickPng = makeOutlineButton("PNGを選択");
        btnPickPng.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/png");
            startActivityForResult(i, REQ_PICK_PNG);
        });
        imgBtns.addView(btnPickPng, weightLp(1f, 0, 0));
        imgSection.addView(imgBtns);

        EditText edSim = numEdit(initial.similarity);
        imgSection.addView(labeled("一致しきい値 (70〜100%)", edSim));

        List<String> destIds = new ArrayList<>();
        List<String> destNames = new ArrayList<>();
        destIds.add(MacroModel.EMPTY_ID);
        destNames.add("次の行");
        destIds.add(MacroModel.END_ID);
        destNames.add("この周回を終了");
        for (int i = 0; i < MacroStore.current.steps.size(); i++) {
            MacroModel.Step t = MacroStore.current.steps.get(i);
            destIds.add(t.id);
            String label = t.name != null && !t.name.isEmpty() ? t.name : MacroModel.KIND_NAMES[t.kind.ordinal()];
            String suffix = (!isNew && i == stepPos) ? " (この行)" : "";
            destNames.add((i + 1) + " 行目" + suffix + " · " + label);
        }

        Spinner spYes = new Spinner(this);
        spYes.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, destNames));
        spYes.setSelection(Math.max(0, destIds.indexOf(initial.yes)));
        imgSection.addView(labeled("一致したとき", spYes));

        Spinner spNo = new Spinner(this);
        spNo.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, destNames));
        spNo.setSelection(Math.max(0, destIds.indexOf(initial.no)));
        imgSection.addView(labeled("一致しなかったとき", spNo));
        box.addView(imgSection);

        Runnable updateVisibility = () -> {
            MacroModel.Kind k = MacroModel.Kind.values()[spKind.getSelectedItemPosition()];
            coordSection.setVisibility(k != MacroModel.Kind.Image ? View.VISIBLE : View.GONE);
            chkTapMatched.setVisibility(k == MacroModel.Kind.Tap ? View.VISIBLE : View.GONE);
            endSection.setVisibility(k == MacroModel.Kind.Swipe ? View.VISIBLE : View.GONE);
            durSection.setVisibility(k == MacroModel.Kind.Hold || k == MacroModel.Kind.Swipe ? View.VISIBLE : View.GONE);
            repSection.setVisibility(k == MacroModel.Kind.Repeat ? View.VISIBLE : View.GONE);
            imgSection.setVisibility(k == MacroModel.Kind.Image ? View.VISIBLE : View.GONE);
            boolean useMatched = k == MacroModel.Kind.Tap && chkTapMatched.isChecked();
            edX.setEnabled(!useMatched);
            edY.setEnabled(!useMatched);
            btnUsePicked.setEnabled(MacroStore.pickedStart != null && !useMatched);
        };
        spKind.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                updateVisibility.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        chkTapMatched.setOnCheckedChangeListener((b, checked) -> updateVisibility.run());
        updateVisibility.run();

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isNew ? "操作を追加" : "操作を編集 · " + (index + 1) + " 行目")
                .setView(scroll)
                .setPositiveButton("適用", null)
                .setNegativeButton("キャンセル", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            MacroModel.Kind k = MacroModel.Kind.values()[spKind.getSelectedItemPosition()];
            if (k == MacroModel.Kind.Image && pendingDialogTemplate == null) {
                Toast.makeText(this, "条件画像を設定してください。", Toast.LENGTH_SHORT).show();
                return;
            }
            MacroModel.Step s = initial.copy();
            s.name = edName.getText().toString().trim();
            s.kind = k;
            s.delay = parseInt(edDelay.getText().toString(), 0);
            s.x = parseInt(edX.getText().toString(), 0);
            s.y = parseInt(edY.getText().toString(), 0);
            s.endX = parseInt(edEndX.getText().toString(), 0);
            s.endY = parseInt(edEndY.getText().toString(), 0);
            s.duration = parseInt(edDuration.getText().toString(), 500);
            s.count = parseInt(edCount.getText().toString(), 3);
            s.interval = parseInt(edInterval.getText().toString(), 80);
            s.similarity = parseInt(edSim.getText().toString(), 95);
            s.tapCenter = k == MacroModel.Kind.Tap && chkTapMatched.isChecked();
            s.template = k == MacroModel.Kind.Image ? pendingDialogTemplate : null;
            s.yes = k == MacroModel.Kind.Image ? destIds.get(spYes.getSelectedItemPosition()) : MacroModel.EMPTY_ID;
            s.no = k == MacroModel.Kind.Image ? destIds.get(spNo.getSelectedItemPosition()) : MacroModel.EMPTY_ID;

            if (isNew) MacroStore.current.steps.add(s);
            else MacroStore.current.steps.set(index, s);
            try {
                MacroStore.current.validate();
            } catch (Exception ex) {
                if (isNew) MacroStore.current.steps.remove(MacroStore.current.steps.size() - 1);
                else MacroStore.current.steps.set(index, initial);
                Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            selectedIndex = isNew ? MacroStore.current.steps.size() - 1 : index;
            MacroStore.saveLocal(this);
            refreshUi();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void setDialogTemplate(byte[] png) {
        try {
            MacroModel.validateTemplate(png, MacroStore.current.width, MacroStore.current.height);
            Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
            String label = bmp.getWidth() + " × " + bmp.getHeight() + " px";
            bmp.recycle();
            pendingDialogTemplate = png;
            if (pendingDialogImageLabel != null) pendingDialogImageLabel.setText(label);
        } catch (Exception ex) {
            Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_CAPTURE_PERM) {
            MacroAccessibilityService svc = MacroAccessibilityService.instance;
            if (svc != null) {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForegroundService(new Intent(this, CaptureForegroundService.class));
                }
                svc.setMediaProjection(resultCode, data);
                Toast.makeText(this, "画面キャプチャを許可しました。", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "先にユーザー補助で「BranchMacro」を有効にしてください。", Toast.LENGTH_LONG).show();
            }
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            if (requestCode == REQ_IMPORT_JSON) {
                byte[] bytes = readUriBytes(uri);
                MacroModel.Macro loaded = MacroModel.Macro.fromJsonString(new String(bytes, StandardCharsets.UTF_8));
                MacroStore.current.version = loaded.version;
                MacroStore.current.width = loaded.width;
                MacroStore.current.height = loaded.height;
                MacroStore.current.loops = loaded.loops;
                MacroStore.current.steps.clear();
                MacroStore.current.steps.addAll(loaded.steps);
                swInfinite.setChecked(loaded.loops == 0);
                editLoops.setText(String.valueOf(Math.max(1, loaded.loops)));
                MacroStore.saveLocal(this);
                refreshUi();
                Toast.makeText(this, "マクロを読み込みました。", Toast.LENGTH_SHORT).show();
            } else if (requestCode == REQ_EXPORT_JSON) {
                byte[] bytes = MacroStore.current.toJsonString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) out.write(bytes);
                }
                Toast.makeText(this, "マクロを保存しました。", Toast.LENGTH_SHORT).show();
            } else if (requestCode == REQ_PICK_PNG) {
                setDialogTemplate(readUriBytes(uri));
            }
        } catch (Exception ex) {
            Toast.makeText(this, "エラー: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showSaveScriptDialog() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("スクリプト名");
        et.setSingleLine(true);
        new android.app.AlertDialog.Builder(this)
                .setTitle("スクリプトを保存")
                .setView(et)
                .setNegativeButton("キャンセル", null)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        String name = et.getText().toString();
                        if (MacroStore.scriptExists(this, name)) {
                            new android.app.AlertDialog.Builder(this)
                                    .setTitle("上書き確認")
                                    .setMessage("「" + name.trim() + "」は既にあります。上書きしますか？")
                                    .setNegativeButton("キャンセル", null)
                                    .setPositiveButton("上書き", (d2, w2) -> doSaveScript(name))
                                    .show();
                        } else {
                            doSaveScript(name);
                        }
                    } catch (Exception ex) {
                        Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    private void doSaveScript(String name) {
        try {
            MacroStore.saveScript(this, name);
            Toast.makeText(this, "「" + name.trim() + "」を保存しました。", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "エラー: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showLoadScriptDialog() {
        final java.util.List<String> names = MacroStore.listScripts(this);
        if (names.isEmpty()) {
            Toast.makeText(this, "保存されたスクリプトはありません。", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] arr = names.toArray(new String[0]);
        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                .setTitle("スクリプトを読込（長押しで削除）")
                .setItems(arr, (d, which) -> {
                    try {
                        MacroModel.Macro loaded = MacroStore.readScript(this, arr[which]);
                        MacroStore.current.version = loaded.version;
                        MacroStore.current.width = loaded.width;
                        MacroStore.current.height = loaded.height;
                        MacroStore.current.loops = loaded.loops;
                        MacroStore.current.steps.clear();
                        MacroStore.current.steps.addAll(loaded.steps);
                        swInfinite.setChecked(loaded.loops == 0);
                        editLoops.setText(String.valueOf(Math.max(1, loaded.loops)));
                        MacroStore.saveLocal(this);
                        refreshUi();
                        Toast.makeText(this, "「" + arr[which] + "」を読み込みました。", Toast.LENGTH_SHORT).show();
                    } catch (Exception ex) {
                        Toast.makeText(this, "エラー: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("閉じる", null)
                .create();
        dlg.getListView().setOnItemLongClickListener((p, v, pos, id) -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("削除確認")
                    .setMessage("「" + arr[pos] + "」を削除しますか？")
                    .setNegativeButton("キャンセル", null)
                    .setPositiveButton("削除", (d2, w2) -> {
                        MacroStore.deleteScript(this, arr[pos]);
                        dlg.dismiss();
                        showLoadScriptDialog();
                    })
                    .show();
            return true;
        });
        dlg.show();
    }

    private byte[] readUriBytes(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("ファイルを開けませんでした。");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(COL_CARD, dp(14), COL_BORDER));
        card.setElevation(dp(2));
        int pad = dp(12);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        card.setLayoutParams(lp);
        return card;
    }

    private GradientDrawable roundedRect(int fillColor, int radiusPx, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokeColor != Color.TRANSPARENT) d.setStroke(dp(1), strokeColor);
        return d;
    }

    private LinearLayout row(int topMargin, int bottomMargin) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, topMargin, 0, bottomMargin);
        l.setLayoutParams(lp);
        return l;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(left, 0, right, 0);
        return lp;
    }

    private LinearLayout labeled(String title, View control) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(COL_MUTED);
        tv.setPadding(0, dp(6), 0, dp(2));
        l.addView(tv);
        l.addView(control);
        return l;
    }

    private EditText numEdit(int value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(value));
        return e;
    }

    private Button makePillButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedRect(bgColor, dp(12), Color.TRANSPARENT));
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private Button makeOutlineButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(COL_INK);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundedRect(COL_BG, dp(12), COL_BORDER));
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(38));
        b.setMinimumHeight(dp(38));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
