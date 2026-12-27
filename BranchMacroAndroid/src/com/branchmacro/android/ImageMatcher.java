package com.branchmacro.android;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Point;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ImageMatcher {
    private static final int MAX_CACHE_ENTRIES = 32;

    private static final ThreadLocal<int[]> SCREEN_BUFFER = new ThreadLocal<>();

    private static final class TemplateKey {
        final byte[] bytes;
        final int hash;

        TemplateKey(byte[] bytes) {
            this.bytes = bytes.clone();
            this.hash = Arrays.hashCode(this.bytes);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof TemplateKey)) return false;
            return Arrays.equals(bytes, ((TemplateKey) o).bytes);
        }
    }

    private static final class CompiledTemplate {
        final int width;
        final int height;
        final int sampleCount;
        final int[] sx, sy, sr, sg, sb;
        final int anchorCount;
        final int[] ax, ay, ar, ag, ab;

        CompiledTemplate(int width, int height,
                         int[] sx, int[] sy, int[] sr, int[] sg, int[] sb,
                         int[] ax, int[] ay, int[] ar, int[] ag, int[] ab) {
            this.width = width;
            this.height = height;
            this.sampleCount = sx.length;
            this.sx = sx;
            this.sy = sy;
            this.sr = sr;
            this.sg = sg;
            this.sb = sb;
            this.anchorCount = ax.length;
            this.ax = ax;
            this.ay = ay;
            this.ar = ar;
            this.ag = ag;
            this.ab = ab;
        }
    }

    private static final Map<TemplateKey, CompiledTemplate> TEMPLATE_CACHE =
            new LinkedHashMap<TemplateKey, CompiledTemplate>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TemplateKey, CompiledTemplate> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    private static CompiledTemplate getTemplate(byte[] templatePng) {
        TemplateKey key = new TemplateKey(templatePng);
        synchronized (TEMPLATE_CACHE) {
            CompiledTemplate cached = TEMPLATE_CACHE.get(key);
            if (cached != null) return cached;
        }

        Bitmap template = BitmapFactory.decodeByteArray(templatePng, 0, templatePng.length);
        if (template == null) throw new IllegalArgumentException("条件画像をデコードできませんでした。");
        CompiledTemplate compiled;
        try {
            int tw = template.getWidth();
            int th = template.getHeight();
            int[] pixels = new int[tw * th];
            template.getPixels(pixels, 0, tw, 0, 0, tw, th);

            int strideX = Math.max(1, tw / 32);
            int strideY = Math.max(1, th / 24);
            List<int[]> raw = new ArrayList<>();
            long sumR = 0, sumG = 0, sumB = 0;
            for (int y = 0; y < th; y += strideY) {
                int row = y * tw;
                for (int x = 0; x < tw; x += strideX) {
                    int color = pixels[row + x];
                    if (((color >>> 24) & 0xFF) >= 128) {
                        int r = (color >> 16) & 0xFF;
                        int g = (color >> 8) & 0xFF;
                        int b = color & 0xFF;
                        int grad = 0;
                        if (x > 0) {
                            int lc = pixels[row + x - 1];
                            grad += Math.abs(r - ((lc >> 16) & 0xFF))
                                    + Math.abs(g - ((lc >> 8) & 0xFF))
                                    + Math.abs(b - (lc & 0xFF));
                        }
                        if (y > 0) {
                            int tc = pixels[(y - 1) * tw + x];
                            grad += Math.abs(r - ((tc >> 16) & 0xFF))
                                    + Math.abs(g - ((tc >> 8) & 0xFF))
                                    + Math.abs(b - (tc & 0xFF));
                        }
                        raw.add(new int[]{x, y, r, g, b, grad});
                        sumR += r;
                        sumG += g;
                        sumB += b;
                    }
                }
            }
            if (raw.isEmpty()) throw new IllegalArgumentException("条件画像に不透明なサンプルがありません。");

            int n = raw.size();
            int meanR = (int) (sumR / n);
            int meanG = (int) (sumG / n);
            int meanB = (int) (sumB / n);

            int[] sx = new int[n], sy = new int[n], sr = new int[n], sg = new int[n], sb = new int[n];
            int[] contrast = new int[n];
            for (int i = 0; i < n; i++) {
                int[] p = raw.get(i);
                sx[i] = p[0];
                sy[i] = p[1];
                sr[i] = p[2];
                sg[i] = p[3];
                sb[i] = p[4];
                int fromMean = Math.abs(p[2] - meanR) + Math.abs(p[3] - meanG) + Math.abs(p[4] - meanB);
                contrast[i] = fromMean + p[5];
            }

            // Pick up to 12 spatially distributed, high-contrast anchors.
            int anchorCount = Math.min(12, n);
            int[] ax = new int[anchorCount], ay = new int[anchorCount];
            int[] ar = new int[anchorCount], ag = new int[anchorCount], ab = new int[anchorCount];
            boolean[] used = new boolean[n];
            int minDistSq = Math.max(1, (Math.min(tw, th) / 6) * (Math.min(tw, th) / 6));

            for (int k = 0; k < anchorCount; k++) {
                int bestIdx = -1;
                int bestScore = -1;
                for (int i = 0; i < n; i++) {
                    if (used[i]) continue;
                    boolean tooClose = false;
                    for (int prev = 0; prev < k; prev++) {
                        int dx = sx[i] - ax[prev];
                        int dy = sy[i] - ay[prev];
                        if (dx * dx + dy * dy < minDistSq) {
                            tooClose = true;
                            break;
                        }
                    }
                    if (!tooClose && contrast[i] > bestScore) {
                        bestScore = contrast[i];
                        bestIdx = i;
                    }
                }
                if (bestIdx < 0) {
                    for (int i = 0; i < n; i++) {
                        if (!used[i] && contrast[i] > bestScore) {
                            bestScore = contrast[i];
                            bestIdx = i;
                        }
                    }
                }
                if (bestIdx < 0) {
                    bestIdx = k * n / anchorCount;
                }
                used[bestIdx] = true;
                ax[k] = sx[bestIdx];
                ay[k] = sy[bestIdx];
                ar[k] = sr[bestIdx];
                ag[k] = sg[bestIdx];
                ab[k] = sb[bestIdx];
            }

            compiled = new CompiledTemplate(tw, th, sx, sy, sr, sg, sb, ax, ay, ar, ag, ab);
        } finally {
            template.recycle();
        }

        synchronized (TEMPLATE_CACHE) {
            TEMPLATE_CACHE.put(key, compiled);
        }
        return compiled;
    }

    private static int[] getScreenBuffer(int size) {
        int[] buf = SCREEN_BUFFER.get();
        if (buf == null || buf.length < size) {
            buf = new int[size];
            SCREEN_BUFFER.set(buf);
        }
        return buf;
    }

    public static Point find(Bitmap screen, byte[] templatePng, int similarity, AtomicBoolean cancelled) {
        CompiledTemplate t = getTemplate(templatePng);
        int sw = screen.getWidth();
        int sh = screen.getHeight();
        int tw = t.width;
        int th = t.height;
        if (tw > sw || th > sh) return null;

        int pixelCount = sw * sh;
        int[] screenPixels = getScreenBuffer(pixelCount);
        screen.getPixels(screenPixels, 0, sw, 0, 0, sw, sh);

        int n = t.sampleCount;
        int an = t.anchorCount;
        int[] sOff = new int[n];
        for (int i = 0; i < n; i++) sOff[i] = t.sy[i] * sw + t.sx[i];
        int[] aOff = new int[an];
        for (int i = 0; i < an; i++) aOff[i] = t.ay[i] * sw + t.ax[i];

        int[] sr = t.sr, sg = t.sg, sb = t.sb;
        int[] ar = t.ar, ag = t.ag, ab = t.ab;

        long budget = (long) (100 - similarity) * 765L * n / 100L;
        long exactEarlyStop = budget / 4L;
        int deadzone = similarity < 100 ? 15 : 0;
        int maxY = sh - th;
        int maxX = sw - tw;

        long bestError = budget + 1;
        int bestX = -1;
        int bestY = -1;

        boolean twoStage = tw >= 16 && th >= 16;
        if (twoStage) {
            // Allow modest slack in coarse stage so 1px misalignment doesn't miss valid candidates.
            long coarseBudget = budget + (long) an * 48L + budget / 2L;
            for (int cy = 0; cy <= maxY; cy += 2) {
                if (cancelled.get()) return null;
                int rowBase = cy * sw;
                for (int cx = 0; cx <= maxX; cx += 2) {
                    int origin = rowBase + cx;
                    long coarse = 0;
                    for (int k = 0; k < an; k++) {
                        int c = screenPixels[origin + aOff[k]];
                        int d = Math.abs(ar[k] - ((c >> 16) & 0xFF))
                                + Math.abs(ag[k] - ((c >> 8) & 0xFF))
                                + Math.abs(ab[k] - (c & 0xFF)) - deadzone;
                        if (d > 0) coarse += d;
                        if (coarse > coarseBudget) break;
                    }
                    if (coarse > coarseBudget) continue;

                    int y0 = Math.max(0, cy - 1);
                    int y1 = Math.min(maxY, cy + 1);
                    int x0 = Math.max(0, cx - 1);
                    int x1 = Math.min(maxX, cx + 1);
                    for (int y = y0; y <= y1; y++) {
                        int rBase = y * sw;
                        for (int x = x0; x <= x1; x++) {
                            int o = rBase + x;
                            long limit = Math.min(budget, bestError - 1);
                            if (limit < 0) return new Point(bestX + tw / 2, bestY + th / 2);

                            long aErr = 0;
                            for (int k = 0; k < an; k++) {
                                int c = screenPixels[o + aOff[k]];
                                int d = Math.abs(ar[k] - ((c >> 16) & 0xFF))
                                        + Math.abs(ag[k] - ((c >> 8) & 0xFF))
                                        + Math.abs(ab[k] - (c & 0xFF)) - deadzone;
                                if (d > 0) aErr += d;
                                if (aErr > limit) break;
                            }
                            if (aErr > limit) continue;

                            long total = 0;
                            for (int i = 0; i < n; i++) {
                                int c = screenPixels[o + sOff[i]];
                                int d = Math.abs(sr[i] - ((c >> 16) & 0xFF))
                                        + Math.abs(sg[i] - ((c >> 8) & 0xFF))
                                        + Math.abs(sb[i] - (c & 0xFF)) - deadzone;
                                if (d > 0) total += d;
                                if (total > limit) break;
                            }
                            if (total <= limit) {
                                bestError = total;
                                bestX = x;
                                bestY = y;
                                if (bestError <= exactEarlyStop) {
                                    return new Point(bestX + tw / 2, bestY + th / 2);
                                }
                            }
                        }
                    }
                }
            }
        } else {
            for (int y = 0; y <= maxY; y++) {
                if (cancelled.get()) return null;
                int rowBase = y * sw;
                for (int x = 0; x <= maxX; x++) {
                    int origin = rowBase + x;
                    long limit = Math.min(budget, bestError - 1);
                    if (limit < 0) return new Point(bestX + tw / 2, bestY + th / 2);

                    long aErr = 0;
                    for (int k = 0; k < an; k++) {
                        int c = screenPixels[origin + aOff[k]];
                        int d = Math.abs(ar[k] - ((c >> 16) & 0xFF))
                                + Math.abs(ag[k] - ((c >> 8) & 0xFF))
                                + Math.abs(ab[k] - (c & 0xFF)) - deadzone;
                        if (d > 0) aErr += d;
                        if (aErr > limit) break;
                    }
                    if (aErr > limit) continue;

                    long total = 0;
                    for (int i = 0; i < n; i++) {
                        int c = screenPixels[origin + sOff[i]];
                        int d = Math.abs(sr[i] - ((c >> 16) & 0xFF))
                                + Math.abs(sg[i] - ((c >> 8) & 0xFF))
                                + Math.abs(sb[i] - (c & 0xFF)) - deadzone;
                        if (d > 0) total += d;
                        if (total > limit) break;
                    }
                    if (total <= limit) {
                        bestError = total;
                        bestX = x;
                        bestY = y;
                        if (bestError <= exactEarlyStop) {
                            return new Point(bestX + tw / 2, bestY + th / 2);
                        }
                    }
                }
            }
        }

        if (bestX >= 0) {
            return new Point(bestX + tw / 2, bestY + th / 2);
        }
        return null;
    }
}
