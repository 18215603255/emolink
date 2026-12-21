package com.emolink.app;

import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 接收系统「分享」菜单发来的图片 / 视频：
 * 把内容复制到 App 私有目录 stickers/<sha256>.<ext>，并把结果交给 JS 层登记到图库。
 */
@CapacitorPlugin(name = "ShareReceiver")
public class ShareReceiverPlugin extends Plugin {

    private final List<JSObject> pending = new ArrayList<>();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    @Override
    public void load() {
        handleIntent(bridge.getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent intent) {
        handleIntent(intent);
    }

    @PluginMethod
    public void getPending(PluginCall call) {
        JSArray arr = new JSArray();
        synchronized (pending) {
            for (JSObject o : pending) arr.put(o);
            pending.clear();
        }
        JSObject ret = new JSObject();
        ret.put("files", arr);
        call.resolve(ret);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean single = Intent.ACTION_SEND.equals(action);
        boolean multi = Intent.ACTION_SEND_MULTIPLE.equals(action);
        if (!single && !multi) return;

        List<Uri> uris = new ArrayList<>();
        if (single) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        }
        // 标记为已处理，避免重复（例如旋转屏幕 / 从后台回到 App）
        intent.setAction(Intent.ACTION_MAIN);
        intent.removeExtra(Intent.EXTRA_STREAM);
        if (uris.isEmpty()) return;

        IO.execute(() -> {
            List<JSObject> saved = new ArrayList<>();
            for (Uri uri : uris) {
                JSObject f = saveToApp(uri);
                if (f != null) saved.add(f);
            }
            if (saved.isEmpty()) return;
            synchronized (pending) {
                pending.addAll(saved);
            }
            JSArray files = new JSArray();
            for (JSObject f : saved) files.put(f);
            JSObject ret = new JSObject();
            ret.put("files", files);
            bridge.executeOnMainThread(() -> notifyListeners("shared", ret));
        });
    }

    private JSObject saveToApp(Uri uri) {
        try {
            String mime = bridge.getContext().getContentResolver().getType(uri);
            File dir = new File(bridge.getContext().getFilesDir(), "stickers");
            if (!dir.exists() && !dir.mkdirs()) return null;

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            File tmp = new File(dir, "tmp_" + System.nanoTime());
            byte[] head = new byte[16];
            int headLen = 0;
            long size = 0;
            try (InputStream in = bridge.getContext().getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                    if (headLen < head.length) {
                        int c = Math.min(n, head.length - headLen);
                        System.arraycopy(buf, 0, head, headLen, c);
                        headLen += c;
                    }
                    size += n;
                }
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            String hash = sb.toString();

            String ext = extFor(mime, head);
            File dest = new File(dir, hash + "." + ext);
            if (!dest.exists() && !tmp.renameTo(dest)) {
                tmp.delete();
                return null;
            }
            if (dest.exists()) tmp.delete();

            JSObject f = new JSObject();
            f.put("file", "stickers/" + dest.getName());
            f.put("hash", hash);
            f.put("size", size);
            return f;
        } catch (Exception e) {
            Log.e("ShareReceiver", "save failed", e);
            return null;
        }
    }

    private static String extFor(String mime, byte[] head) {
        if (mime != null) {
            String m = mime.toLowerCase();
            if (m.contains("gif")) return "gif";
            if (m.contains("png")) return "png";
            if (m.contains("webp")) return "webp";
            if (m.contains("jpeg") || m.contains("jpg")) return "jpg";
            if (m.contains("mp4")) return "mp4";
            if (m.contains("webm")) return "webm";
        }
        if (head.length >= 3 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F') return "gif";
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) return "jpg";
        if (head.length >= 12 && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') return "webp";
        if (head.length >= 12 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') return "mp4";
        return "png";
    }
}
