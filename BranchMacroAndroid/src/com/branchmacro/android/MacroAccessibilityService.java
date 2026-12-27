package com.branchmacro.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class MacroAccessibilityService extends AccessibilityService {
    public static volatile MacroAccessibilityService instance;

    private WindowManager wm;
    private Handler mainHandler;
    private View overlayBar;
    private WindowManager.LayoutParams barParams;
    private Button btnPlayStop;
    private TextView txtStepBadge;
    private TextView txtStatus;
    private View pickerOverlay;

    private volatile Thread runnerThread;
    private volatile AtomicBoolean currentCancel = new AtomicBoolean(false);
    private MediaProjection mediaProjection;
    private final ExecutorService screenshotExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean overlayUpdatePending = new AtomicBoolean(false);

    public void setMediaProjection(int resultCode, Intent data) {
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Exception ignored) {}
            mediaProjection = null;
        }
        try { stopService(new Intent(this, CaptureForegroundService.class)); } catch (Exception ignored) {}
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm != null) {
            mediaProjection = mpm.getMediaProjection(resultCode, data);
        }
        MacroStore.notifyChanged();
    }

    public boolean hasScreenshotCapability() {
        return Build.VERSION.SDK_INT >= 30 || mediaProjection != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        MacroStore.installCrashHandler(this);
        MacroStore.log(this, "onServiceConnected (SDK " + Build.VERSION.SDK_INT + ")");
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        MacroStore.notifyChanged();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
        stopPlayback();
    }

    @Override
    public void onDestroy() {
        stopPlayback();
        hideOverlay();
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Exception ignored) {}
            mediaProjection = null;
        }
        try { stopService(new Intent(this, CaptureForegroundService.class)); } catch (Exception ignored) {}
        screenshotExecutor.shutdownNow();
        if (instance == this) instance = null;
        MacroStore.notifyChanged();
        super.onDestroy();
    }

    public boolean isOverlayVisible() {
        return overlayBar != null;
    }

    public void showOverlay() {
        mainHandler.post(() -> {
            if (overlayBar != null || wm == null) return;
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(232, 20, 28, 42));
            bg.setCornerRadius(dp(12));
            bg.setStroke(dp(1), Color.argb(60, 255, 255, 255));
            root.setBackground(bg);
            root.setElevation(dp(8));
            int pad = dp(6);
            root.setPadding(pad, pad, pad, pad);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView handle = new TextView(this);
            handle.setText("≡");
            handle.setTextColor(Color.WHITE);
            handle.setTextSize(14);
            handle.setPadding(dp(2), dp(0), dp(5), dp(0));
            row.addView(handle);

            btnPlayStop = makeSmallButton("再生", Color.rgb(0, 120, 121));
            btnPlayStop.setOnClickListener(v -> {
                if (MacroStore.running) stopPlayback();
                else startPlayback();
            });
            row.addView(btnPlayStop);

            Button btnPick = makeSmallButton("座標", Color.rgb(55, 74, 94));
            btnPick.setOnClickListener(v -> beginCoordinatePick());
            row.addView(btnPick);

            Button btnCrop = makeSmallButton("範囲", Color.rgb(55, 74, 94));
            btnCrop.setOnClickListener(v -> beginImageCrop());
            row.addView(btnCrop);

            Button btnApp = makeSmallButton("編集", Color.rgb(55, 74, 94));
            btnApp.setOnClickListener(v -> {
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(i);
            });
            row.addView(btnApp);

            Button btnClose = makeSmallButton("×", Color.rgb(120, 45, 45));
            btnClose.setOnClickListener(v -> hideOverlay());
            row.addView(btnClose);

            root.addView(row);

            LinearLayout statusRow = new LinearLayout(this);
            statusRow.setOrientation(LinearLayout.HORIZONTAL);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            statusRow.setPadding(dp(3), dp(3), dp(3), 0);

            txtStepBadge = new TextView(this);
            txtStepBadge.setTextColor(Color.WHITE);
            txtStepBadge.setTextSize(10);
            txtStepBadge.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(Color.rgb(0, 150, 136));
            badgeBg.setCornerRadius(dp(8));
            txtStepBadge.setBackground(badgeBg);
            txtStepBadge.setPadding(dp(5), dp(1), dp(5), dp(1));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            badgeLp.setMargins(0, 0, dp(6), 0);
            txtStepBadge.setLayoutParams(badgeLp);
            txtStepBadge.setVisibility(View.GONE);
            statusRow.addView(txtStepBadge);

            txtStatus = new TextView(this);
            txtStatus.setTextColor(Color.rgb(210, 230, 235));
            txtStatus.setTextSize(11);
            txtStatus.setTypeface(Typeface.DEFAULT_BOLD);
            txtStatus.setSingleLine(true);
            txtStatus.setEllipsize(TextUtils.TruncateAt.END);
            txtStatus.setText(MacroStore.statusText);
            statusRow.addView(txtStatus, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            root.addView(statusRow);

            barParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            barParams.gravity = Gravity.TOP | Gravity.START;
            barParams.x = dp(12);
            barParams.y = dp(90);

            handle.setOnTouchListener(new View.OnTouchListener() {
                int initX, initY;
                float downX, downY;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    if (e.getAction() == MotionEvent.ACTION_DOWN) {
                        initX = barParams.x;
                        initY = barParams.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        return true;
                    } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                        int maxX = Math.max(0, dm.widthPixels - (overlayBar != null ? overlayBar.getWidth() : 0));
                        int maxY = Math.max(0, dm.heightPixels - (overlayBar != null ? overlayBar.getHeight() : 0));
                        barParams.x = Math.max(0, Math.min(maxX, initX + (int) (e.getRawX() - downX)));
                        barParams.y = Math.max(0, Math.min(maxY, initY + (int) (e.getRawY() - downY)));
                        try {
                            if (overlayBar != null && wm != null) wm.updateViewLayout(overlayBar, barParams);
                        } catch (Exception ignored) {
                        }
                        return true;
                    }
                    return false;
                }
            });

            overlayBar = root;
            wm.addView(overlayBar, barParams);
            updateOverlayUi();
            MacroStore.notifyChanged();
        });
    }

    public void hideOverlay() {
        mainHandler.post(() -> {
            removePickerOverlay();
            if (overlayBar != null && wm != null) {
                try {
                    wm.removeView(overlayBar);
                } catch (Exception ignored) {
                }
                overlayBar = null;
                btnPlayStop = null;
                txtStepBadge = null;
                txtStatus = null;
                MacroStore.notifyChanged();
            }
        });
    }

    private void updateOverlayUi() {
        if (overlayUpdatePending.compareAndSet(false, true)) {
            mainHandler.post(() -> {
                overlayUpdatePending.set(false);
                if (btnPlayStop != null) {
                    btnPlayStop.setText(MacroStore.running ? "停止" : "再生");
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(MacroStore.running ? Color.rgb(210, 58, 58) : Color.rgb(0, 137, 123));
                    bg.setCornerRadius(dp(10));
                    btnPlayStop.setBackground(bg);
                }
                if (txtStepBadge != null) {
                    if (MacroStore.running && MacroStore.currentStepIndex > 0) {
                        txtStepBadge.setText("#" + MacroStore.currentStepIndex + "/" + MacroStore.totalSteps);
                        txtStepBadge.setVisibility(View.VISIBLE);
                    } else {
                        txtStepBadge.setVisibility(View.GONE);
                    }
                }
                if (txtStatus != null) {
                    txtStatus.setTextColor(MacroStore.running && MacroStore.currentStepIndex > 0
                            ? Color.rgb(128, 222, 234)
                            : Color.rgb(210, 230, 235));
                    txtStatus.setText(MacroStore.statusText);
                }
            });
        }
    }

    private void removePickerOverlay() {
        if (pickerOverlay != null && wm != null) {
            try {
                wm.removeView(pickerOverlay);
            } catch (Exception ignored) {
            }
            pickerOverlay = null;
        }
        if (overlayBar != null) {
            overlayBar.setVisibility(View.VISIBLE);
        }
    }

    private void beginCoordinatePick() {
        if (MacroStore.running || wm == null) return;
        removePickerOverlay();
        View view = new View(this) {
            float sx, sy, ex, ey;
            boolean dragging;
            final Paint paint = new Paint();
            {
                paint.setColor(Color.rgb(0, 210, 200));
                paint.setStrokeWidth(6f);
                paint.setStyle(Paint.Style.STROKE);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                canvas.drawColor(Color.argb(60, 0, 0, 0));
                if (dragging) {
                    canvas.drawLine(sx, sy, ex, ey, paint);
                    canvas.drawCircle(sx, sy, 14f, paint);
                    canvas.drawCircle(ex, ey, 14f, paint);
                }
            }

            @Override
            public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    removePickerOverlay();
                    return true;
                }
                return super.onKeyDown(keyCode, event);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    sx = ex = e.getRawX();
                    sy = ey = e.getRawY();
                    dragging = true;
                    invalidate();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    ex = e.getRawX();
                    ey = e.getRawY();
                    invalidate();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_CANCEL) {
                    removePickerOverlay();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    int x1 = Math.round(sx), y1 = Math.round(sy);
                    int x2 = Math.round(e.getRawX()), y2 = Math.round(e.getRawY());
                    boolean moved = Math.abs(x1 - x2) + Math.abs(y1 - y2) >= 12;
                    MacroStore.pickedStart = new Point(x1, y1);
                    MacroStore.pickedEnd = moved ? new Point(x2, y2) : new Point(x1, y1);
                    removePickerOverlay();
                    String msg = moved
                            ? "座標取得: (" + x1 + "," + y1 + ") → (" + x2 + "," + y2 + ")"
                            : "座標取得: (" + x1 + "," + y1 + ")";
                    MacroStore.setStatus(msg);
                    updateOverlayUi();
                    Toast.makeText(MacroAccessibilityService.this, msg, Toast.LENGTH_SHORT).show();
                    return true;
                }
                return false;
            }
        };
        FrameLayout container = buildPickerContainer(view, "タップ/ドラッグで座標取得", () -> removePickerOverlay());
        pickerOverlay = container;
        try {
            wm.addView(container, fullScreenParams());
        } catch (Exception ex) {
            pickerOverlay = null;
            MacroStore.log(this, "beginCoordinatePick addView failed: " + ex);
            Toast.makeText(this, "座標取得オーバーレイの表示に失敗しました。", Toast.LENGTH_SHORT).show();
        }
    }

    private void beginImageCrop() {
        if (MacroStore.running || wm == null) return;
        removePickerOverlay();
        MacroStore.log(this, "beginImageCrop started");
        if (overlayBar != null) overlayBar.setVisibility(View.INVISIBLE);
        mainHandler.postDelayed(() -> {
            new Thread(() -> {
                Bitmap shot = null;
                Throwable err = null;
                try {
                    shot = captureScreen();
                } catch (Throwable t) {
                    err = t;
                }
                final Bitmap captured = shot;
                final Throwable failure = err;
                mainHandler.post(() -> {
                    try {
                        if (overlayBar != null) overlayBar.setVisibility(View.VISIBLE);
                        if (captured == null) {
                            String msg = failure != null
                                    ? "スクリーンショット取得エラー: " + failure.getMessage()
                                    : "スクリーンショットの取得に失敗しました。";
                            MacroStore.log(this, "beginImageCrop failed: " + msg);
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        MacroStore.log(this, "beginImageCrop captured " + captured.getWidth() + "x" + captured.getHeight());
                        if (instance != this || wm == null) {
                            captured.recycle();
                            return;
                        }
                        showCropOverlay(captured);
                    } catch (Throwable t) {
                        MacroStore.log(this, "beginImageCrop UI error: " + t);
                        if (overlayBar != null) overlayBar.setVisibility(View.VISIBLE);
                        Toast.makeText(this, "範囲選択の表示に失敗しました。", Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        }, 120);
    }

    private void showCropOverlay(Bitmap shot) {
        View view = new View(this) {
            float sx, sy, ex, ey;
            boolean dragging;
            final Paint border = new Paint();
            {
                border.setColor(Color.rgb(0, 220, 200));
                border.setStrokeWidth(5f);
                border.setStyle(Paint.Style.STROKE);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                if (shot.isRecycled()) return;
                int vw = getWidth();
                int vh = getHeight();
                if (vw <= 0 || vh <= 0) return;
                Rect fullDst = new Rect(0, 0, vw, vh);
                canvas.drawBitmap(shot, null, fullDst, null);
                canvas.drawColor(Color.argb(90, 0, 0, 0));
                if (dragging) {
                    int dl = Math.max(0, Math.min(vw, Math.round(Math.min(sx, ex))));
                    int dt = Math.max(0, Math.min(vh, Math.round(Math.min(sy, ey))));
                    int dr = Math.max(dl + 1, Math.min(vw, Math.round(Math.max(sx, ex))));
                    int db = Math.max(dt + 1, Math.min(vh, Math.round(Math.max(sy, ey))));
                    Rect dst = new Rect(dl, dt, dr, db);
                    int sl = dl * shot.getWidth() / vw;
                    int st = dt * shot.getHeight() / vh;
                    int sr = Math.max(sl + 1, Math.min(shot.getWidth(), dr * shot.getWidth() / vw));
                    int sb = Math.max(st + 1, Math.min(shot.getHeight(), db * shot.getHeight() / vh));
                    Rect src = new Rect(sl, st, sr, sb);
                    canvas.drawBitmap(shot, src, dst, null);
                    canvas.drawRect(dst, border);
                }
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    sx = ex = e.getX();
                    sy = ey = e.getY();
                    dragging = true;
                    invalidate();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    ex = e.getX();
                    ey = e.getY();
                    invalidate();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_CANCEL) {
                    removePickerOverlay();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    int vw = Math.max(1, getWidth());
                    int vh = Math.max(1, getHeight());
                    float ux = e.getX();
                    float uy = e.getY();
                    removePickerOverlay();
                    try {
                        int rawL = Math.round(Math.min(sx, ux) * shot.getWidth() / vw);
                        int rawT = Math.round(Math.min(sy, uy) * shot.getHeight() / vh);
                        int rawR = Math.round(Math.max(sx, ux) * shot.getWidth() / vw);
                        int rawB = Math.round(Math.max(sy, uy) * shot.getHeight() / vh);
                        int left = Math.max(0, Math.min(shot.getWidth() - 1, rawL));
                        int top = Math.max(0, Math.min(shot.getHeight() - 1, rawT));
                        int right = Math.max(left + 1, Math.min(shot.getWidth(), rawR));
                        int bottom = Math.max(top + 1, Math.min(shot.getHeight(), rawB));
                        int w = right - left;
                        int h = bottom - top;
                        if (w < 4 || h < 4 || w > 2048 || h > 2048) {
                            MacroStore.log(MacroAccessibilityService.this, "crop rejected size: " + w + "x" + h);
                            Toast.makeText(MacroAccessibilityService.this, "画像範囲は各辺4〜2048pxにしてください。(" + w + "×" + h + ")", Toast.LENGTH_SHORT).show();
                            return true;
                        }
                        Bitmap cropped = Bitmap.createBitmap(shot, left, top, w, h);
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        cropped.compress(Bitmap.CompressFormat.PNG, 100, out);
                        cropped.recycle();
                        MacroStore.croppedTemplate = out.toByteArray();
                        MacroStore.saveCrop(MacroAccessibilityService.this);
                        String msg = "画像範囲取得: " + w + "×" + h + " px";
                        MacroStore.log(MacroAccessibilityService.this, "crop saved: " + w + "x" + h + " (" + MacroStore.croppedTemplate.length + " bytes)");
                        MacroStore.setStatus(msg);
                        updateOverlayUi();
                        Toast.makeText(MacroAccessibilityService.this, msg, Toast.LENGTH_SHORT).show();
                    } catch (Throwable t) {
                        MacroStore.log(MacroAccessibilityService.this, "crop error: " + t);
                        Toast.makeText(MacroAccessibilityService.this, "範囲の切り抜きに失敗しました: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                    return true;
                }
                return false;
            }
        };
        FrameLayout container = buildPickerContainer(view, "ドラッグで画像範囲を選択", () -> removePickerOverlay());
        pickerOverlay = container;
        try {
            wm.addView(container, fullScreenParams());
        } catch (Exception ex) {
            pickerOverlay = null;
            MacroStore.log(this, "showCropOverlay addView failed: " + ex);
            Toast.makeText(this, "範囲選択オーバーレイの表示に失敗しました。", Toast.LENGTH_SHORT).show();
        }
    }

    private FrameLayout buildPickerContainer(View canvasView, String hint, Runnable onCancel) {
        FrameLayout container = new FrameLayout(this);
        container.addView(canvasView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.argb(220, 20, 28, 42));
        pillBg.setCornerRadius(dp(16));
        pillBg.setStroke(dp(1), Color.argb(80, 255, 255, 255));
        header.setBackground(pillBg);
        header.setPadding(dp(12), dp(6), dp(8), dp(6));

        TextView label = new TextView(this);
        label.setText(hint);
        label.setTextColor(Color.WHITE);
        label.setTextSize(12);
        label.setPadding(0, 0, dp(10), 0);
        header.addView(label);

        Button btnCancel = makeSmallButton("キャンセル", Color.rgb(210, 58, 58));
        btnCancel.setOnClickListener(v -> onCancel.run());
        header.addView(btnCancel);

        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hlp.topMargin = dp(42);
        container.addView(header, hlp);
        return container;
    }

    public void startPlayback() {
        if (MacroStore.running) return;
        MacroModel.Macro snapshot = MacroStore.current.copy();
        try {
            snapshot.validate();
        } catch (Exception ex) {
            MacroStore.setStatus("エラー: " + ex.getMessage());
            updateOverlayUi();
            Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        final AtomicBoolean runCancel = new AtomicBoolean(false);
        currentCancel = runCancel;
        MacroStore.running = true;
        MacroStore.setStatus("再生開始…");
        updateOverlayUi();

        Thread t = new Thread(() -> {
            try {
                runMacro(snapshot, runCancel);
                if (currentCancel == runCancel) {
                    MacroStore.setStatus(runCancel.get() ? "停止しました。" : "再生が完了しました。");
                }
            } catch (Exception ex) {
                if (currentCancel == runCancel) {
                    MacroStore.setStatus(runCancel.get() ? "停止しました。" : "停止: " + ex.getMessage());
                }
            } finally {
                if (currentCancel == runCancel) {
                    MacroStore.running = false;
                    MacroStore.currentStepIndex = 0;
                    runnerThread = null;
                    updateOverlayUi();
                }
            }
        }, "BranchMacro-Runner");
        runnerThread = t;
        t.start();
    }

    public void stopPlayback() {
        currentCancel.set(true);
        Thread t = runnerThread;
        if (t != null) t.interrupt();
        MacroStore.running = false;
        MacroStore.currentStepIndex = 0;
        MacroStore.setStatus("停止しました。");
        updateOverlayUi();
    }

    private void runMacro(MacroModel.Macro macro, AtomicBoolean cancel) throws InterruptedException {
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < macro.steps.size(); i++) {
            positions.put(macro.steps.get(i).id, i);
        }
        for (long loop = 1; macro.loops == 0 || loop <= macro.loops; loop++) {
            Point matchedCenter = null;
            for (int index = 0; index < macro.steps.size(); ) {
                if (cancel.get()) return;
                MacroModel.Step s = macro.steps.get(index);
                MacroStore.currentStepIndex = index + 1;
                MacroStore.totalSteps = macro.steps.size();
                String label = (s.name != null && !s.name.isEmpty()) ? s.name : MacroModel.KIND_NAMES[s.kind.ordinal()];
                MacroStore.setStatus("実行中: " + (index + 1) + " / " + macro.steps.size() + " 番目  (" + label + ")  ·  " + loop + "周目");
                updateOverlayUi();
                if (s.delay > 0) sleepInterruptible(s.delay, cancel);
                if (cancel.get()) return;

                if (s.kind != MacroModel.Kind.Image) {
                    int tx = s.x;
                    int ty = s.y;
                    if (s.kind == MacroModel.Kind.Tap && s.tapCenter) {
                        if (matchedCenter == null) {
                            throw new IllegalStateException("一致した画像の座標がありません。先に画像条件で一致させてください。");
                        }
                        tx = matchedCenter.x;
                        ty = matchedCenter.y;
                    }
                    performGesture(s.kind, tx, ty, s.endX, s.endY, s.duration, s.count, s.interval, cancel);
                    index++;
                    continue;
                }

                Bitmap screen = captureScreen(cancel);
                if (cancel.get()) {
                    if (screen != null) screen.recycle();
                    return;
                }
                if (screen == null) throw new IllegalStateException("スクリーンショットの取得に失敗しました。");
                Point found;
                try {
                    found = ImageMatcher.find(screen, s.template, s.similarity, cancel);
                } finally {
                    screen.recycle();
                }
                if (cancel.get()) return;
                if (found != null) {
                    matchedCenter = found;
                }
                String target = found != null ? s.yes : s.no;
                if (MacroModel.END_ID.equals(target)) {
                    index = macro.steps.size();
                } else if (target == null || MacroModel.EMPTY_ID.equals(target)) {
                    index++;
                } else {
                    Integer next = positions.get(target);
                    index = next == null ? macro.steps.size() : next;
                }
            }
        }
    }

    private void performGesture(MacroModel.Kind kind, int x, int y, int endX, int endY, int duration, int count, int interval, AtomicBoolean cancel) throws InterruptedException {
        int repeat = kind == MacroModel.Kind.Repeat ? count : 1;
        int sx = Math.max(0, x);
        int sy = Math.max(0, y);
        int ex = Math.max(0, endX);
        int ey = Math.max(0, endY);
        for (int i = 0; i < repeat; i++) {
            if (cancel.get()) return;
            Path path = new Path();
            path.moveTo(sx, sy);
            long dur;
            if (kind == MacroModel.Kind.Swipe) {
                path.lineTo(ex, ey);
                dur = Math.max(50, duration);
            } else if (kind == MacroModel.Kind.Hold) {
                dur = Math.max(50, duration);
            } else {
                dur = 50;
            }
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, dur))
                    .build();
            CountDownLatch latch = new CountDownLatch(1);
            boolean ok = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    latch.countDown();
                }
            }, mainHandler);
            if (!ok) throw new IllegalStateException("ジェスチャー送信に失敗しました。");
            latch.await(dur + 3000, TimeUnit.MILLISECONDS);
            if (i + 1 < repeat && interval > 0) sleepInterruptible(interval, cancel);
        }
    }

    private Bitmap captureScreen() {
        return captureScreen(new AtomicBoolean(false));
    }

    private Bitmap captureScreen(AtomicBoolean cancel) {
        if (Build.VERSION.SDK_INT >= 30) {
            return captureScreenApi30(cancel);
        }
        return captureScreenLegacy();
    }

    private Bitmap captureScreenApi30(AtomicBoolean cancel) {
        for (int attempt = 0; attempt < 5; attempt++) {
            if (cancel.get()) return null;
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Bitmap> result = new AtomicReference<>();
            AtomicReference<Integer> errCode = new AtomicReference<>(0);
            takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult screenshot) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(screenshot.getHardwareBuffer(), screenshot.getColorSpace());
                        if (hw != null) {
                            result.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                            hw.recycle();
                        } else {
                            MacroStore.log(MacroAccessibilityService.this, "wrapHardwareBuffer returned null");
                        }
                    } catch (Throwable t) {
                        MacroStore.log(MacroAccessibilityService.this, "captureScreenApi30 onSuccess error: " + t);
                    } finally {
                        try {
                            screenshot.getHardwareBuffer().close();
                        } catch (Throwable ignored) {
                        }
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    errCode.set(errorCode);
                    MacroStore.log(MacroAccessibilityService.this, "takeScreenshot onFailure code=" + errorCode);
                    latch.countDown();
                }
            });
            try {
                latch.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return null;
            }
            Bitmap bmp = result.get();
            if (bmp != null) return bmp;
            // ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT == 3
            if (errCode.get() == 3 && !cancel.get()) {
                try {
                    sleepInterruptible(350, cancel);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                continue;
            }
            return null;
        }
        return null;
    }

    private Bitmap captureScreenLegacy() {
        MediaProjection mp = mediaProjection;
        if (mp == null || wm == null) return null;
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        int dpi = dm.densityDpi;
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        VirtualDisplay vd = null;
        try {
            vd = mp.createVirtualDisplay("BranchMacroCap", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, mainHandler);
            for (int attempt = 0; attempt < 25; attempt++) {
                Image img = reader.acquireLatestImage();
                if (img != null) {
                    try {
                        Image.Plane plane = img.getPlanes()[0];
                        int pixelStride = plane.getPixelStride();
                        int rowStride = plane.getRowStride();
                        int rowPadding = rowStride - pixelStride * w;
                        Bitmap raw = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
                        raw.copyPixelsFromBuffer(plane.getBuffer());
                        Bitmap cropped = Bitmap.createBitmap(raw, 0, 0, w, h);
                        raw.recycle();
                        return cropped;
                    } finally {
                        img.close();
                    }
                }
                Thread.sleep(40);
            }
        } catch (Exception ignored) {
        } finally {
            if (vd != null) vd.release();
            reader.close();
        }
        return null;
    }

    private void sleepInterruptible(int ms, AtomicBoolean cancel) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (!cancel.get()) {
            long rem = end - System.currentTimeMillis();
            if (rem <= 0) return;
            Thread.sleep(Math.min(rem, 50));
        }
    }

    private Button makeSmallButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setTextSize(11);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        int h = dp(7);
        int v = dp(4);
        b.setPadding(h, v, h, v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private WindowManager.LayoutParams fullScreenParams() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
