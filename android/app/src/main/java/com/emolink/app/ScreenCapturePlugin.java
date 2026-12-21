package com.emolink.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 屏幕抓取：
 * - startCapture：申请录屏授权并启动 CaptureService（悬浮球）
 * - 事件 captured：截图 / 录制完成，带 {id, kind, frames}
 * - saveCrop / encodeGif：按 JS 传入的矩形裁剪，存为 PNG / GIF 到 stickers/，返回给 JS 登记
 */
@CapacitorPlugin(name = "ScreenCapture")
public class ScreenCapturePlugin extends Plugin {

    private static final String CAP_DIR = "captures";
    private static final String STICKER_DIR = "stickers";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    @Override
    public void load() {
        handleIntent(bridge.getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent intent) {
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null || !intent.hasExtra(CaptureService.EXTRA_CAPTURE_ID)) return;
        intent.removeExtra(CaptureService.EXTRA_CAPTURE_ID);
        intent.removeExtra(CaptureService.EXTRA_CAPTURE_KIND);
        deliverPending();
    }

    private void deliverPending() {
        CaptureService.Pending p = CaptureService.pending;
        if (p == null) return;
        CaptureService.pending = null;
        JSObject o = new JSObject();
        o.put("id", p.id);
        o.put("kind", p.kind);
        o.put("frames", p.frames);
        bridge.executeOnMainThread(() -> notifyListeners("captured", o));
    }

    @PluginMethod
    public void hasOverlayPermission(PluginCall call) {
        JSObject o = new JSObject();
        o.put("granted", Settings.canDrawOverlays(getContext()));
        call.resolve(o);
    }

    @PluginMethod
    public void requestOverlayPermission(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getContext().getPackageName()));
            bridge.getActivity().startActivity(i);
        }
        call.resolve();
    }

    @PluginMethod
    public void isCapturing(PluginCall call) {
        JSObject o = new JSObject();
        o.put("capturing", CaptureService.running);
        call.resolve(o);
    }

    @PluginMethod
    public void startCapture(PluginCall call) {
        if (!Settings.canDrawOverlays(getContext())) {
            call.reject("overlay");
            return;
        }
        Intent i = getContext().getSystemService(android.media.projection.MediaProjectionManager.class)
                .createScreenCaptureIntent();
        startActivityForResult(call, i, "projectionResult");
    }

    @ActivityCallback
    private void projectionResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != android.app.Activity.RESULT_OK || result.getData() == null) {
            call.reject("cancel");
            return;
        }
        Intent svc = new Intent(getContext(), CaptureService.class);
        svc.setAction(CaptureService.ACTION_START);
        svc.putExtra(CaptureService.EXTRA_RESULT_CODE, result.getResultCode());
        svc.putExtra(CaptureService.EXTRA_RESULT_DATA, result.getData());
        ContextCompat.startForegroundService(getContext(), svc);
        JSObject o = new JSObject();
        o.put("capturing", true);
        call.resolve(o);
    }

    @PluginMethod
    public void stopCapture(PluginCall call) {
        Intent svc = new Intent(getContext(), CaptureService.class);
        svc.setAction(CaptureService.ACTION_STOP);
        getContext().startService(svc);
        call.resolve();
    }

    /** 冷启动 / 刷新后领取未处理的抓取结果 */
    @PluginMethod
    public void getPendingCapture(PluginCall call) {
        CaptureService.Pending p = CaptureService.pending;
        CaptureService.pending = null;
        if (p == null) {
            call.resolve();
            return;
        }
        JSObject o = new JSObject();
        o.put("id", p.id);
        o.put("kind", p.kind);
        o.put("frames", p.frames);
        call.resolve(o);
    }

    /** 截图或录制帧的尺寸与帧数 */
    @PluginMethod
    public void captureInfo(PluginCall call) {
        String id = call.getString("id");
        String kind = call.getString("kind", "still");
        if (id == null || !id.matches("[a-z0-9]+")) {
            call.reject("bad id");
            return;
        }
        IO.execute(() -> {
            File f = "video".equals(kind) ? firstFrame(id) : new File(capDir(), id + ".png");
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            JSObject r = new JSObject();
            r.put("width", o.outWidth);
            r.put("height", o.outHeight);
            r.put("frames", "video".equals(kind) ? listFrames(id).size() : 1);
            call.resolve(r);
        });
    }

    @PluginMethod
    public void saveCrop(PluginCall call) {
        Crop c = Crop.from(call);
        if (c == null) {
            call.reject("bad rect");
            return;
        }
        IO.execute(() -> {
            try {
                Bitmap src = BitmapFactory.decodeFile(new File(capDir(), c.id + ".png").getPath());
                if (src == null) throw new IOException("截图不存在");
                Bitmap crop = crop(src, c);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                crop.compress(Bitmap.CompressFormat.PNG, 100, bos);
                byte[] bytes = bos.toByteArray();
                int cw = crop.getWidth(), ch = crop.getHeight();
                if (crop != src) crop.recycle();
                src.recycle();
                call.resolve(saveSticker(bytes, "png", cw, ch));
            } catch (Exception e) {
                call.reject("保存失败：" + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void encodeGif(PluginCall call) {
        Crop c = Crop.from(call);
        int fps = call.getInt("fps", 8);
        if (c == null) {
            call.reject("bad rect");
            return;
        }
        IO.execute(() -> {
            try {
                List<File> files = listFrames(c.id);
                if (files.size() < 2) throw new IOException("录制帧不足");
                List<int[]> frames = new ArrayList<>();
                int w = 0, hgt = 0;
                for (File f : files) {
                    Bitmap src = BitmapFactory.decodeFile(f.getPath());
                    if (src == null) continue;
                    Bitmap crop = crop(src, c);
                    w = crop.getWidth();
                    hgt = crop.getHeight();
                    frames.add(Quantizer.pixels(crop, 0, 0, w, hgt));
                    if (crop != src) crop.recycle();
                    src.recycle();
                }
                if (frames.size() < 2) throw new IOException("录制帧不足");
                Quantizer.Result q = Quantizer.quantize(frames, w, hgt);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                GifEncoder enc = new GifEncoder(w, hgt, Math.max(2, Math.round(100f / fps)));
                enc.start(bos);
                for (byte[] fr : q.frames) enc.addFrame(fr, q.palette);
                enc.finish();
                call.resolve(saveSticker(bos.toByteArray(), "gif", w, hgt));
            } catch (Exception e) {
                call.reject("生成 GIF 失败：" + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void discardCapture(PluginCall call) {
        String id = call.getString("id");
        String kind = call.getString("kind", "still");
        if (id == null || !id.matches("[a-z0-9]+")) {
            call.resolve();
            return;
        }
        IO.execute(() -> {
            if ("video".equals(kind)) deleteDir(new File(capDir(), id));
            else // noinspection ResultOfMethodCallIgnored
                new File(capDir(), id + ".png").delete();
            call.resolve();
        });
    }

    // ---------- 内部 ----------

    private static final class Crop {
        String id;
        int x, y, w, h;

        static Crop from(PluginCall call) {
            String id = call.getString("id");
            JSObject r = call.getObject("rect");
            if (id == null || !id.matches("[a-z0-9]+") || r == null) return null;
            Crop c = new Crop();
            c.id = id;
            c.x = r.getInteger("x", 0);
            c.y = r.getInteger("y", 0);
            c.w = r.getInteger("width", 0);
            c.h = r.getInteger("height", 0);
            if (c.w < 2 || c.h < 2) return null;
            return c;
        }
    }

    private File capDir() {
        File d = new File(getContext().getFilesDir(), CAP_DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File firstFrame(String id) {
        List<File> fs = listFrames(id);
        return fs.isEmpty() ? new File(capDir(), "none.jpg") : fs.get(0);
    }

    private List<File> listFrames(String id) {
        List<File> out = new ArrayList<>();
        File dir = new File(capDir(), id);
        File[] fs = dir.listFiles((d, name) -> name.endsWith(".jpg"));
        if (fs != null) {
            Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
            out.addAll(Arrays.asList(fs));
        }
        return out;
    }

    private static Bitmap crop(Bitmap src, Crop c) {
        int x = Math.max(0, Math.min(c.x, src.getWidth() - 2));
        int y = Math.max(0, Math.min(c.y, src.getHeight() - 2));
        int w = Math.min(c.w, src.getWidth() - x);
        int h = Math.min(c.h, src.getHeight() - y);
        return Bitmap.createBitmap(src, x, y, w, h);
    }

    private JSObject saveSticker(byte[] bytes, String ext, int w, int h) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        String hash = sb.toString();
        File dir = new File(getContext().getFilesDir(), STICKER_DIR);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建目录");
        File dest = new File(dir, hash + "." + ext);
        if (!dest.exists()) {
            try (FileOutputStream fo = new FileOutputStream(dest)) {
                fo.write(bytes);
            }
        }
        JSObject o = new JSObject();
        o.put("file", STICKER_DIR + "/" + dest.getName());
        o.put("hash", hash);
        o.put("size", bytes.length);
        o.put("width", w);
        o.put("height", h);
        return o;
    }

    private static void deleteDir(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) // noinspection ResultOfMethodCallIgnored
            f.delete();
        // noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
