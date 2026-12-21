package com.emolink.app;

import android.graphics.Bitmap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

/**
 * Median-cut 调色板量化：从若干帧中采样颜色生成 256 色调色板，并把每帧像素映射为索引。
 */
public class Quantizer {

    public static final class Result {
        public int[] palette = new int[256];
        public byte[][] frames;
    }

    private static final class Box {
        int[] pixels; // 0xRRGGBB
        int rMin, rMax, gMin, gMax, bMin, bMax;

        Box(int[] pixels) {
            this.pixels = pixels;
            computeRanges();
        }

        void computeRanges() {
            rMin = gMin = bMin = 255;
            rMax = gMax = bMax = 0;
            for (int p : pixels) {
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                if (r < rMin) rMin = r; if (r > rMax) rMax = r;
                if (g < gMin) gMin = g; if (g > gMax) gMax = g;
                if (b < bMin) bMin = b; if (b > bMax) bMax = b;
            }
        }

        int largestRange() {
            return Math.max(rMax - rMin, Math.max(gMax - gMin, bMax - bMin));
        }

        int longestChannel() {
            int r = rMax - rMin, g = gMax - gMin, b = bMax - bMin;
            if (r >= g && r >= b) return 0;
            if (g >= b) return 1;
            return 2;
        }
    }

    /** 颜色降到 5bit/通道，减少唯一色数量（录屏画面可能有几十万种颜色） */
    static int reduce(int p) {
        return p & 0x00F8F8F8;
    }

    public static Result quantize(List<int[]> frames, int width, int height) {
        // 1. 采样：每帧最多取 4000 个像素
        List<Integer> samples = new ArrayList<>();
        int total = width * height;
        int stride = Math.max(1, total / 4000);
        for (int[] f : frames) {
            for (int i = 0; i < total; i += stride) samples.add(reduce(f[i]));
        }
        int[] sampleArr = new int[samples.size()];
        for (int i = 0; i < sampleArr.length; i++) sampleArr[i] = samples.get(i);

        // 2. 去重后做 median cut
        HashMap<Integer, Boolean> uniq = new HashMap<>();
        for (int p : sampleArr) uniq.put(p, true);
        int[] uniqArr = new int[uniq.size()];
        int k = 0;
        for (int p : uniq.keySet()) uniqArr[k++] = p;

        List<Box> boxes = new ArrayList<>();
        if (uniqArr.length > 0) boxes.add(new Box(uniqArr));
        while (boxes.size() < 256) {
            int best = -1, bestRange = -1;
            for (int i = 0; i < boxes.size(); i++) {
                Box b = boxes.get(i);
                if (b.pixels.length < 2) continue;
                int range = b.largestRange();
                if (range > bestRange) {
                    bestRange = range;
                    best = i;
                }
            }
            if (best < 0) break;
            Box b = boxes.remove(best);
            final int ch = b.longestChannel();
            int shift = ch == 0 ? 16 : ch == 1 ? 8 : 0;
            Integer[] sorted = new Integer[b.pixels.length];
            for (int i = 0; i < sorted.length; i++) sorted[i] = b.pixels[i];
            Collections.sort(Arrays.asList(sorted), Comparator.comparingInt(p -> (p >> shift) & 0xFF));
            int mid = sorted.length / 2;
            int[] left = new int[mid], right = new int[sorted.length - mid];
            for (int i = 0; i < mid; i++) left[i] = sorted[i];
            for (int i = mid; i < sorted.length; i++) right[i - mid] = sorted[i];
            boxes.add(new Box(left));
            boxes.add(new Box(right));
        }

        Result res = new Result();
        // 3. 每个盒子取平均色
        for (int i = 0; i < boxes.size() && i < 256; i++) {
            Box b = boxes.get(i);
            long r = 0, g = 0, bl = 0;
            for (int p : b.pixels) {
                r += (p >> 16) & 0xFF;
                g += (p >> 8) & 0xFF;
                bl += p & 0xFF;
            }
            int n = Math.max(1, b.pixels.length);
            res.palette[i] = ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (bl / n);
        }
        // 调色板填充为 256 项（补 0）
        int colors = boxes.size();

        // 4. 映射像素（带缓存）
        HashMap<Integer, Byte> cache = new HashMap<>();
        res.frames = new byte[frames.size()][];
        for (int fi = 0; fi < frames.size(); fi++) {
            int[] f = frames.get(fi);
            byte[] idx = new byte[total];
            for (int i = 0; i < total; i++) {
                int p = reduce(f[i]);
                Byte c = cache.get(p);
                if (c == null) {
                    int best = 0, bestD = Integer.MAX_VALUE;
                    int pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
                    for (int ci = 0; ci < colors; ci++) {
                        int q = res.palette[ci];
                        int dr = pr - ((q >> 16) & 0xFF), dg = pg - ((q >> 8) & 0xFF), db = pb - (q & 0xFF);
                        int d = dr * dr * 2 + dg * dg * 4 + db * db * 3;
                        if (d < bestD) {
                            bestD = d;
                            best = ci;
                        }
                    }
                    c = (byte) best;
                    cache.put(p, c);
                }
                idx[i] = c;
            }
            res.frames[fi] = idx;
        }
        return res;
    }

    /** 把 Bitmap 裁剪并转换为 int[] 像素 */
    public static int[] pixels(Bitmap src, int left, int top, int w, int h) {
        int[] out = new int[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            src.getPixels(row, 0, w, left, top + y, w, 1);
            System.arraycopy(row, 0, out, y * w, w);
        }
        return out;
    }
}
