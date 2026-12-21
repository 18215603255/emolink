package com.emolink.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * 屏幕抓取前台服务：
 * - 用 MediaProjection 把屏幕镜像到 ImageReader（长边缩放到 720，省内存）
 * - 悬浮球：📷 截一张图；🎞 录 5 秒（约 8fps 的 JPEG 帧）；长按悬浮球 = 停止抓屏
 * - 截图 / 录制完成后把结果 id 交给 MainActivity，由 JS 层跳到裁剪页
 */
public class CaptureService extends Service {

    static final String ACTION_START = "com.emolink.app.CAPTURE_START";
    static final String ACTION_STOP = "com.emolink.app.CAPTURE_STOP";
    static final String EXTRA_RESULT_CODE = "result_code";
    static final String EXTRA_RESULT_DATA = "result_data";
    static final String EXTRA_CAPTURE_ID = "capture_id";
    static final String EXTRA_CAPTURE_KIND = "capture_kind";

    /** 抓取结果待领取（service → plugin → JS） */
    static final class Pending {
        String id;
        String kind; // still | video
        int frames;
    }

    static volatile Pending pending = null;
    static volatile boolean running = false;

    private static final long MAX_RECORD_MS = 5000;
    private static final long FRAME_INTERVAL_MS = 125; // 8fps
    private static final int MAX_LONG_SIDE = 720;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler h;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int vw, vh;
    private File capturesDir;

    private WindowManager wm;
    private LinearLayout pill;
    private TextView tvShot, tvRec;

    private boolean recording;
    private long recStart, nextFrameAt;
    private File recDir;
    private String recId;
    private int frameIdx;

    private boolean shotPending;
    private long shotNotBefore, shotDeadline;
    private String shotId;

    private final Runnable drain = this::drainLoop;
    private final Runnable longPress = this::onLongPress;

    private final MediaProjection.Callback projectionCb = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            main.post(() -> {
                removeOverlay();
                releaseCapture();
                stopSelf();
            });
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        int code = intent != null ? intent.getIntExtra(EXTRA_RESULT_CODE, 0) : 0;
        Intent data = intent != null ? intent.getParcelableExtra(EXTRA_RESULT_DATA) : null;
        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        createChannel();
        Notification n = notification("抓屏中 · 点此返回 Emolink");
        // Android 14+ 要求：先 startForeground(mediaProjection 类型)，再 getMediaProjection
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        if (thread == null) {
            thread = new HandlerThread("emolink-capture");
            thread.start();
            h = new Handler(thread.getLooper());
        }
        if (projection != null) releaseCapture();

        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        projection = mpm.getMediaProjection(code, data);
        projection.registerCallback(projectionCb, h);

        // 目标尺寸：长边缩到 720，宽高取偶数
        DisplayMetrics dm = new DisplayMetrics();
        wm = getSystemService(WindowManager.class);
        wm.getDefaultDisplay().getRealMetrics(dm);
        float scale = Math.min(1f, (float) MAX_LONG_SIDE / Math.max(dm.widthPixels, dm.heightPixels));
        vw = Math.max(2, ((int) (dm.widthPixels * scale)) & ~1);
        vh = Math.max(2, ((int) (dm.heightPixels * scale)) & ~1);

        reader = ImageReader.newInstance(vw, vh, PixelFormat.RGBA_8888, 3);
        display = projection.createVirtualDisplay("Emolink", vw, vh, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);

        capturesDir = new File(getFilesDir(), "captures");
        if (!capturesDir.exists()) capturesDir.mkdirs();
        cleanOldCaptures();

        showOverlay();
        running = true;
        h.removeCallbacks(drain);
        h.postDelayed(drain, 100);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        running = false;
        recording = false;
        shotPending = false;
        main.post(this::removeOverlay);
        if (h != null) h.removeCallbacks(drain);
        releaseCapture();
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            h = null;
        }
        stopForeground(true);
    }

    private void releaseCapture() {
        if (display != null) {
            try { display.release(); } catch (Exception ignored) {}
            display = null;
        }
        if (reader != null) {
            try { reader.close(); } catch (Exception ignored) {}
            reader = null;
        }
        if (projection != null) {
            try {
                projection.unregisterCallback(projectionCb);
                projection.stop();
            } catch (Exception ignored) {}
            projection = null;
        }
    }

    // ---------------- 采集循环（后台线程） ----------------

    private void drainLoop() {
        if (reader == null || !running) return;
        long now = SystemClock.elapsedRealtime();
        try {
            Image img = reader.acquireLatestImage();
            while (img != null) {
                boolean use = false;
                now = SystemClock.elapsedRealtime();
                if (shotPending && now >= shotNotBefore) {
                    use = true;
                    shotPending = false;
                } else if (recording && now >= nextFrameAt) {
                    use = true;
                    nextFrameAt = now + FRAME_INTERVAL_MS;
                }
                if (use) {
                    Bitmap bmp = toBitmap(img);
                    if (shotId != null && !shotId.isEmpty()) finishShot(bmp);
                    else if (recording) saveFrame(bmp);
                    if (bmp != null) bmp.recycle();
                }
                img.close();
                img = reader.acquireLatestImage();
            }
        } catch (Exception e) {
            android.util.Log.e("CaptureService", "drain", e);
        }
        if (shotPending && now > shotDeadline) {
            shotPending = false;
            String failed = shotId;
            shotId = null;
            main.post(this::restoreOverlay);
            if (failed != null) {
                File f = new File(capturesDir, failed + ".png");
                // noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        if (recording && now - recStart >= MAX_RECORD_MS) {
            finishRecording();
            return;
        }
        h.postDelayed(drain, 60);
    }

    private Bitmap toBitmap(Image img) {
        Image.Plane pl = img.getPlanes()[0];
        ByteBuffer b = pl.getBuffer();
        int w = img.getWidth(), hgt = img.getHeight();
        int stride = pl.getRowStride();
        Bitmap bmp = Bitmap.createBitmap(w, hgt, Bitmap.Config.ARGB_8888);
        b.rewind();
        if (stride == w * 4 && pl.getPixelStride() == 4) {
            bmp.copyPixelsFromBuffer(b);
        } else {
            byte[] out = new byte[w * hgt * 4];
            byte[] row = new byte[stride];
            for (int y = 0; y < hgt; y++) {
                b.position(y * stride);
                b.get(row, 0, w * 4);
                System.arraycopy(row, 0, out, y * w * 4, w * 4);
            }
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(out));
        }
        return bmp;
    }

    private static String newId() {
        return Long.toString(System.currentTimeMillis(), 36);
    }

    // ---------------- 截图 ----------------

    private void startShot() {
        if (recording || shotPending) return;
        shotId = newId();
        shotPending = true;
        long now = SystemClock.elapsedRealtime();
        shotNotBefore = now + 180; // 等悬浮球消失后的下一帧
        shotDeadline = now + 1500;
        pill.setVisibility(View.INVISIBLE);
        vibrate(30);
    }

    private void finishShot(Bitmap bmp) {
        String id = shotId;
        shotId = null;
        boolean ok = false;
        try (FileOutputStream fo = new FileOutputStream(new File(capturesDir, id + ".png"))) {
            ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.flush();
        } catch (IOException e) {
            android.util.Log.e("CaptureService", "save shot", e);
        }
        main.post(this::restoreOverlay);
        if (ok) {
            Pending p = new Pending();
            p.id = id;
            p.kind = "still";
            p.frames = 1;
            pending = p;
            openApp(id, "still");
        }
    }

    // ---------------- 录制 ----------------

    private void startRecording() {
        if (recording || shotPending) return;
        recId = newId();
        recDir = new File(capturesDir, recId);
        if (recDir.exists()) deleteRec(recDir);
        recDir.mkdirs();
        frameIdx = 0;
        recording = true;
        recStart = SystemClock.elapsedRealtime();
        nextFrameAt = recStart + 180;
        pill.setVisibility(View.INVISIBLE);
        vibrate(60);
    }

    private void saveFrame(Bitmap bmp) {
        File f = new File(recDir, String.format(java.util.Locale.US, "f_%03d.jpg", frameIdx));
        try (FileOutputStream fo = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, fo);
            fo.flush();
            frameIdx++;
        } catch (IOException e) {
            android.util.Log.e("CaptureService", "save frame", e);
        }
    }

    private void finishRecording() {
        if (!recording) return;
        recording = false;
        vibrate(60);
        main.post(this::restoreOverlay);
        if (frameIdx < 2) {
            deleteRec(recDir);
            return;
        }
        Pending p = new Pending();
        p.id = recId;
        p.kind = "video";
        p.frames = frameIdx;
        pending = p;
        openApp(recId, "video");
    }

    /** 清理 24 小时前遗留的临时截图 / 录制帧 */
    private void cleanOldCaptures() {
        File[] fs = capturesDir.listFiles();
        if (fs == null) return;
        long cutoff = System.currentTimeMillis() - 24L * 3600 * 1000;
        for (File f : fs) if (f.lastModified() < cutoff) {
            if (f.isDirectory()) deleteRec(f);
            else // noinspection ResultOfMethodCallIgnored
                f.delete();
        }
    }

    private static void deleteRec(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) // noinspection ResultOfMethodCallIgnored
            f.delete();
        // noinspection ResultOfMethodCallIgnored
        dir.delete();
    }

    // ---------------- 悬浮球 ----------------

    private void showOverlay() {
        if (pill != null) return;
        int pad = dp(4), size = dp(48);
        pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD9222222);
        bg.setCornerRadius(dp(28));
        pill.setBackground(bg);
        pill.setPadding(pad, pad, pad, pad);
        pill.setClickable(true);

        tvShot = makeButton("📷", size);
        tvRec = makeButton("🎞", size);
        pill.addView(tvShot);
        pill.addView(tvRec);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = dp(160);

        pill.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = e.getRawX() - lp.x;
                        dy = e.getRawY() - lp.y;
                        moved = false;
                        main.postDelayed(longPress, 800);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float nx = e.getRawX() - dx, ny = e.getRawY() - dy;
                        if (Math.abs(nx - lp.x) + Math.abs(ny - lp.y) > dp(8)) {
                            moved = true;
                            main.removeCallbacks(longPress);
                        }
                        if (moved) {
                            lp.x = (int) nx;
                            lp.y = (int) ny;
                            wm.updateViewLayout(pill, lp);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        main.removeCallbacks(longPress);
                        if (!moved) onTap(e.getX());
                        return true;
                    default:
                        return false;
                }
            }
        });
        wm.addView(pill, lp);
    }

    private TextView makeButton(String text, int size) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(20);
        tv.setGravity(Gravity.CENTER);
        tv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return tv;
    }

    private void onTap(float x) {
        if (pill == null) return;
        boolean rec = x > pill.getWidth() / 2f;
        if (rec) startRecording();
        else startShot();
    }

    private void onLongPress() {
        vibrate(120);
        shutdown();
        stopSelf();
    }

    private void restoreOverlay() {
        if (pill != null && !recording) pill.setVisibility(View.VISIBLE);
    }

    private void removeOverlay() {
        if (pill != null) {
            try { wm.removeView(pill); } catch (Exception ignored) {}
            pill = null;
        }
    }

    private void openApp(String id, String kind) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(EXTRA_CAPTURE_ID, id);
        i.putExtra(EXTRA_CAPTURE_KIND, kind);
        startActivity(i);
    }

    // ---------------- 通知 / 工具 ----------------

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel("capture") == null) {
            NotificationChannel ch = new NotificationChannel("capture", "抓屏", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Emolink 抓屏时显示");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification notification(String text) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, "capture")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("Emolink")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    private void vibrate(int ms) {
        try {
            Vibrator v = getSystemService(Vibrator.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                // noinspection deprecation
                v.vibrate(ms);
            }
        } catch (Exception ignored) {}
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
