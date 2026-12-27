package com.branchmacro.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class AppUpdater {
    public static final String PREFS_NAME = "branchmacro_prefs";
    public static final String KEY_REPO = "github_repo";
    public static final String DEFAULT_REPO = "Meqlix/BranchMacro";

    public static String getRepo(Context ctx) {
        String repo = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_REPO, DEFAULT_REPO)
                .trim();
        if (repo.isEmpty() || repo.equalsIgnoreCase("Meqlix/SuperHyperUltraUltimateParfectMacro")) {
            return DEFAULT_REPO;
        }
        return repo;
    }

    public static void setRepo(Context ctx, String repo) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_REPO, repo == null ? "" : repo.trim())
                .apply();
    }

    public static String getCurrentVersion(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "0.0.0";
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    public static boolean isNewer(String remote, String local) {
        int[] r = parseVersion(remote);
        int[] l = parseVersion(local);
        int len = Math.max(r.length, l.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? r[i] : 0;
            int lv = i < l.length ? l[i] : 0;
            if (rv != lv) return rv > lv;
        }
        return false;
    }

    private static int[] parseVersion(String ver) {
        if (ver == null) return new int[]{0};
        String v = ver.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        String[] parts = v.split("\\.");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9].*$", "");
            try {
                nums[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
            } catch (NumberFormatException e) {
                nums[i] = 0;
            }
        }
        return nums;
    }

    public static void checkForUpdate(Activity activity, boolean silent) {
        String repo = getRepo(activity);
        if (repo.isEmpty()) {
            if (!silent) {
                Toast.makeText(activity, "GitHub リポジトリ（owner/repo）を設定してください。", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        String current = getCurrentVersion(activity);
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL("https://api.github.com/repos/" + repo + "/releases/latest");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "BranchMacro-Android");
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);

                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new IllegalStateException("HTTP " + code);
                }
                String bodyText = readAll(conn.getInputStream());
                JSONObject json = new JSONObject(bodyText);
                String tagName = json.optString("tag_name", "").trim();
                String notes = json.optString("body", "").trim();
                JSONArray assets = json.optJSONArray("assets");
                String apkUrl = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        String name = asset.optString("name", "");
                        String dl = asset.optString("browser_download_url", "");
                        if (name.equalsIgnoreCase("BranchMacro.apk") && !dl.isEmpty()) {
                            apkUrl = dl;
                            break;
                        }
                        if (apkUrl == null && name.toLowerCase().endsWith(".apk") && !dl.isEmpty()) {
                            apkUrl = dl;
                        }
                    }
                }

                if (tagName.isEmpty() || apkUrl == null) {
                    if (!silent) {
                        activity.runOnUiThread(() ->
                                Toast.makeText(activity, "最新リリースに APK が見つかりませんでした。", Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                final String finalUrl = apkUrl;
                if (isNewer(tagName, current)) {
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing()) return;
                        String message = "現在: v" + current + " → 最新: " + tagName
                                + (notes.isEmpty() ? "" : "\n\n" + notes);
                        new AlertDialog.Builder(activity)
                                .setTitle("アップデートがあります")
                                .setMessage(message)
                                .setPositiveButton("今すぐ更新", (d, w) -> downloadAndInstall(activity, finalUrl))
                                .setNegativeButton("あとで", null)
                                .show();
                    });
                } else if (!silent) {
                    activity.runOnUiThread(() ->
                            Toast.makeText(activity, "最新バージョンです (v" + current + ")", Toast.LENGTH_SHORT).show());
                }
            } catch (Exception ex) {
                MacroStore.log(activity, "update check failed: " + ex);
                if (!silent) {
                    activity.runOnUiThread(() ->
                            Toast.makeText(activity, "更新確認に失敗しました: " + ex.getMessage(), Toast.LENGTH_LONG).show());
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "BranchMacro-UpdateCheck").start();
    }

    public static void downloadAndInstall(Activity activity, String urlStr) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, "「この提供元のアプリを許可」をONにしてから再度更新してください", Toast.LENGTH_LONG).show();
            try {
                Intent permIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(permIntent);
            } catch (Exception ex) {
                MacroStore.log(activity, "open install permission failed: " + ex);
            }
            return;
        }

        Toast.makeText(activity, "アップデートをダウンロード中…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File target = new File(activity.getCacheDir(), "update.apk");
            File temp = new File(activity.getCacheDir(), "update.apk.tmp");
            try {
                String currentUrl = urlStr;
                HttpURLConnection conn = null;
                for (int redirects = 0; redirects < 6; redirects++) {
                    URL url = new URL(currentUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestProperty("User-Agent", "BranchMacro-Android");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setInstanceFollowRedirects(true);
                    int code = conn.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (loc == null || loc.isEmpty()) throw new IllegalStateException("リダイレクト先が空です。");
                        currentUrl = loc;
                        continue;
                    }
                    if (code != 200) {
                        conn.disconnect();
                        throw new IllegalStateException("HTTP " + code);
                    }
                    break;
                }
                if (conn == null) throw new IllegalStateException("接続に失敗しました。");
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        out.write(buf, 0, n);
                    }
                } finally {
                    conn.disconnect();
                }
                if (target.exists()) target.delete();
                if (!temp.renameTo(target)) {
                    throw new IllegalStateException("APK ファイルの配置に失敗しました。");
                }

                activity.runOnUiThread(() -> {
                    try {
                        Uri apkUri = Uri.parse("content://" + ApkFileProvider.AUTHORITY + "/update.apk");
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(apkUri, "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(install);
                    } catch (Exception ex) {
                        MacroStore.log(activity, "launch installer failed: " + ex);
                        Toast.makeText(activity, "インストーラーの起動に失敗しました: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception ex) {
                if (temp.exists()) temp.delete();
                MacroStore.log(activity, "update download failed: " + ex);
                activity.runOnUiThread(() ->
                        Toast.makeText(activity, "ダウンロードに失敗しました: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "BranchMacro-UpdateDownload").start();
    }

    private static String readAll(InputStream in) throws Exception {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) >= 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
