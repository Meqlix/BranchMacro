package com.branchmacro.android;

import android.content.Context;
import android.graphics.Point;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MacroStore {
    public interface Listener {
        void onStateChanged();
    }

    public static final MacroModel.Macro current = new MacroModel.Macro();
    public static volatile Point pickedStart;
    public static volatile Point pickedEnd;
    public static volatile byte[] croppedTemplate;
    public static volatile boolean running;
    public static volatile int currentStepIndex = 0;
    public static volatile int totalSteps = 0;
    public static volatile String statusText = "待機中";

    private static final List<Listener> listeners = new ArrayList<>();
    private static final AtomicBoolean crashHandlerInstalled = new AtomicBoolean(false);

    public static synchronized void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public static synchronized void removeListener(Listener l) {
        listeners.remove(l);
    }

    public static void notifyChanged() {
        List<Listener> copy;
        synchronized (MacroStore.class) {
            copy = new ArrayList<>(listeners);
        }
        for (Listener l : copy) l.onStateChanged();
    }

    public static void setStatus(String text) {
        statusText = text;
        notifyChanged();
    }

    public static void saveLocal(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), "autosave_macro.json");
            byte[] data = current.toJsonString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(data);
            }
        } catch (Exception ignored) {
        }
    }

    private static File scriptsDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "scripts");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String safeName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (n.isEmpty()) throw new IllegalArgumentException("スクリプト名を入力してください。");
        return n;
    }

    public static List<String> listScripts(Context ctx) {
        List<String> names = new ArrayList<>();
        File[] files = scriptsDir(ctx).listFiles();
        if (files != null) {
            java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(".json")) names.add(n.substring(0, n.length() - 5));
            }
        }
        return names;
    }

    public static void saveScript(Context ctx, String name) throws Exception {
        File f = new File(scriptsDir(ctx), safeName(name) + ".json");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(current.toJsonString().getBytes(StandardCharsets.UTF_8));
        }
    }

    public static boolean scriptExists(Context ctx, String name) {
        return new File(scriptsDir(ctx), safeName(name) + ".json").exists();
    }

    public static MacroModel.Macro readScript(Context ctx, String name) throws Exception {
        File f = new File(scriptsDir(ctx), safeName(name) + ".json");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
        return MacroModel.Macro.fromJsonString(new String(out.toByteArray(), StandardCharsets.UTF_8));
    }

    public static void deleteScript(Context ctx, String name) {
        new File(scriptsDir(ctx), safeName(name) + ".json").delete();
    }

    public static void loadLocal(Context ctx) {
        loadCrop(ctx);
        try {
            File f = new File(ctx.getFilesDir(), "autosave_macro.json");
            if (!f.exists()) return;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            }
            byte[] data = out.toByteArray();
            if (data.length == 0) return;
            MacroModel.Macro loaded = MacroModel.Macro.fromJsonString(new String(data, StandardCharsets.UTF_8));
            current.version = loaded.version;
            current.width = loaded.width;
            current.height = loaded.height;
            current.loops = loaded.loops;
            current.steps.clear();
            current.steps.addAll(loaded.steps);
        } catch (Exception ignored) {
        }
    }

    public static void saveCrop(Context ctx) {
        byte[] data = croppedTemplate;
        if (data == null || data.length == 0) return;
        try {
            File f = new File(ctx.getFilesDir(), "last_crop.png");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(data);
            }
        } catch (Exception ignored) {
        }
    }

    public static void loadCrop(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), "last_crop.png");
            if (!f.exists()) return;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            }
            byte[] data = out.toByteArray();
            if (data.length > 0) croppedTemplate = data;
        } catch (Exception ignored) {
        }
    }

    public static void installCrashHandler(Context ctx) {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return;
        final Context appCtx = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            log(appCtx, "CRASH [" + t.getName() + "]: " + sw);
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    public static synchronized void log(Context ctx, String msg) {
        if (ctx == null) return;
        try {
            File f = new File(ctx.getFilesDir(), "branchmacro_log.txt");
            String prev = "";
            if (f.exists()) {
                java.io.ByteArrayOutputStream bufOut = new java.io.ByteArrayOutputStream();
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) >= 0) bufOut.write(buf, 0, n);
                }
                prev = new String(bufOut.toByteArray(), StandardCharsets.UTF_8);
            }
            String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
            String combined = prev + "[" + ts + "] " + msg + "\n";
            byte[] bytes = combined.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 8192) {
                combined = new String(bytes, bytes.length - 8192, 8192, StandardCharsets.UTF_8);
                int nl = combined.indexOf('\n');
                if (nl >= 0) combined = combined.substring(nl + 1);
                bytes = combined.getBytes(StandardCharsets.UTF_8);
            }
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(bytes);
            }
        } catch (Exception ignored) {
        }
    }

    public static synchronized String readLog(Context ctx) {
        if (ctx == null) return "";
        try {
            File f = new File(ctx.getFilesDir(), "branchmacro_log.txt");
            if (!f.exists()) return "ログはまだありません。";
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            }
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? "ログはまだありません。" : text;
        } catch (Exception ex) {
            return "ログ読み込みエラー: " + ex.getMessage();
        }
    }
}
