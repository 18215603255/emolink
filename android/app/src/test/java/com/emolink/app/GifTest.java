import com.emolink.app.GifEncoder;
import com.emolink.app.Quantizer;
import java.io.*;
import java.util.*;

public class GifTest {
    public static void main(String[] args) throws Exception {
        int w = 240, h = 180;
        List<int[]> frames = new ArrayList<>();
        Random rnd = new Random(1);
        for (int f = 0; f < 4; f++) {
            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int r = x * 255 / w, g = y * 255 / h, b = 40 * f + rnd.nextInt(30);
                    int cx = 40 + f * 50, cy = 90;
                    if ((x - cx) * (x - cx) + (y - cy) * (y - cy) < 900) { r = 255; g = 255; b = 255; }
                    px[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            }
            frames.add(px);
        }
        System.out.println("frames ready " + System.currentTimeMillis());
        Quantizer.Result q = Quantizer.quantize(frames, w, h);
        System.out.println("quantized " + System.currentTimeMillis());
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GifEncoder enc = new GifEncoder(w, h, 12);
        enc.start(bos);
        int n = 0;
        for (byte[] fr : q.frames) { enc.addFrame(fr, q.palette); System.out.println("frame " + (++n) + " " + System.currentTimeMillis()); }
        enc.finish();
        byte[] gif = bos.toByteArray();
        try (FileOutputStream fo = new FileOutputStream(args[0])) { fo.write(gif); }
        System.out.println("gif bytes=" + gif.length + " header=" + new String(gif, 0, 6) + " trailer=0x" + Integer.toHexString(gif[gif.length - 1] & 0xFF));
    }
}
