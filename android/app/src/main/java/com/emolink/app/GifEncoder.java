package com.emolink.app;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 极简 GIF89a 动图编码器（固定 256 色全局调色板 + LZW）。
 * 用法：start → addFrame(索引图, 调色板) ... → finish。
 */
public class GifEncoder {

    private static final int BITS = 12;
    private static final int HSIZE = 5003;
    private static final int[] MASKS = {
        0x1, 0x3, 0x7, 0xF, 0x1F, 0x3F, 0x7F, 0xFF,
        0x1FF, 0x3FF, 0x7FF, 0xFFF, 0x1FFF, 0x3FFF, 0x7FFF, 0xFFFF
    };

    private final int width;
    private final int height;
    private final int delayCs; // 每帧延迟，1/100 秒
    private OutputStream out;
    private boolean started = false;
    private boolean finished = false;

    public GifEncoder(int width, int height, int delayCs) {
        this.width = width;
        this.height = height;
        this.delayCs = delayCs;
    }

    public void start(OutputStream os) throws IOException {
        if (started) throw new IllegalStateException("already started");
        out = os;
        started = true;
        write("GIF89a");
        writeShort(width);
        writeShort(height);
        out.write(0xF7); // 全局色表, 8 位色深, 256 色
        out.write(0);    // 背景色索引
        out.write(0);    // 宽高比
    }

    /** palette: 256 个 0xRRGGBB；indexed: width*height 个调色板索引 */
    public void addFrame(byte[] indexed, int[] palette) throws IOException {
        if (!started) throw new IllegalStateException("call start() first");
        if (indexed.length != width * height) throw new IllegalArgumentException("pixel count mismatch");
        if (palette.length != 256) throw new IllegalArgumentException("palette must have 256 entries");

        if (!headerWritten) {
            for (int c : palette) {
                out.write((c >> 16) & 0xFF);
                out.write((c >> 8) & 0xFF);
                out.write(c & 0xFF);
            }
            // 无限循环扩展
            out.write(0x21); out.write(0xFF); out.write(11);
            write("NETSCAPE2.0");
            out.write(3); out.write(1); writeShort(0); out.write(0);
            headerWritten = true;
        }

        // 图形控制扩展：不处置上一帧
        out.write(0x21); out.write(0xF9); out.write(4);
        out.write(0x04);
        writeShort(delayCs);
        out.write(0); out.write(0);

        // 图像描述符
        out.write(0x2C);
        writeShort(0); writeShort(0); writeShort(width); writeShort(height);
        out.write(0);

        out.write(8); // LZW 最小码长
        compress(indexed);
        out.write(0); // 数据块结束
    }

    public void finish() throws IOException {
        if (finished) return;
        out.write(0x3B);
        out.flush();
        finished = true;
    }

    private boolean headerWritten = false;

    private void write(String s) throws IOException {
        for (int i = 0; i < s.length(); i++) out.write(s.charAt(i));
    }

    private void writeShort(int v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    // ---------------- LZW ----------------

    private byte[] pixels;
    private int curPixel, maxPixels;
    private int nBits, maxcode, clearCode, eofCode, freeEnt, gInitBits, maxmaxcode;
    private boolean clearFlag;
    private int aCount;
    private final byte[] accum = new byte[256];
    private final int[] htab = new int[HSIZE];
    private final int[] codetab = new int[HSIZE];

    private void compress(byte[] pix) throws IOException {
        pixels = pix;
        maxPixels = width * height;
        gInitBits = 9; // 8位像素：0-255 像素，256=clear，257=EOF，起始 9 位码
        maxmaxcode = 1 << BITS;
        nBits = gInitBits;
        maxcode = maxcode(nBits);
        clearCode = 1 << (gInitBits - 1);
        eofCode = clearCode + 1;
        freeEnt = clearCode + 2;
        clearFlag = false;
        aCount = 0;
        curPixel = 0;
        curAccum = 0;
        curBits = 0;

        int hshift = 0;
        for (int fcode = HSIZE; fcode < 65536; fcode *= 2) hshift++;
        hshift = 8 - hshift;
        for (int i = 0; i < HSIZE; i++) htab[i] = -1;

        output(clearCode);

        int ent = nextPixel();
        outer:
        while (curPixel < maxPixels) {
            int c = nextPixel();
            int fcode = (c << BITS) + ent;
            int i = (c << hshift) ^ ent;

            if (htab[i] == fcode) {
                ent = codetab[i];
                continue;
            } else if (htab[i] >= 0) {
                int disp = HSIZE - i;
                if (i == 0) disp = 1;
                do {
                    i -= disp;
                    if (i < 0) i += HSIZE;
                    if (htab[i] == fcode) {
                        ent = codetab[i];
                        continue outer;
                    }
                } while (htab[i] >= 0);
            }
            output(ent);
            ent = c;
            if (freeEnt < maxmaxcode) {
                codetab[i] = freeEnt++;
                htab[i] = fcode;
            } else {
                clearBlock();
            }
        }
        output(ent);
        output(eofCode);
    }

    private int nextPixel() {
        if (curPixel == maxPixels) return eofCode;
        curPixel++;
        return pixels[curPixel - 1] & 0xFF;
    }

    private void clearBlock() throws IOException {
        for (int i = 0; i < HSIZE; i++) htab[i] = -1;
        clearFlag = true;
        freeEnt = clearCode + 2;
        output(clearCode);
    }

    private int maxcode(int n) {
        return (1 << n) - 1;
    }

    private int curAccum, curBits;

    private void output(int code) throws IOException {
        curAccum &= MASKS[curBits];
        if (curBits > 0) curAccum |= code << curBits;
        else curAccum = code;
        curBits += nBits;

        while (curBits >= 8) {
            charOut((byte) (curAccum & 0xFF));
            curAccum >>= 8;
            curBits -= 8;
        }

        if (freeEnt > maxcode || clearFlag) {
            if (clearFlag) {
                nBits = gInitBits;
                maxcode = maxcode(nBits);
                clearFlag = false;
            } else {
                ++nBits;
                if (nBits == BITS) maxcode = maxmaxcode;
                else maxcode = maxcode(nBits);
            }
        }

        if (code == eofCode) {
            if (curPixel < maxPixels) throw new IllegalStateException("early eof at px " + curPixel + " freeEnt " + freeEnt);
            while (curBits > 0) {
                charOut((byte) (curAccum & 0xFF));
                curAccum >>= 8;
                curBits -= 8;
            }
            flushChar();
        }
    }

    private void charOut(byte c) throws IOException {
        accum[aCount++] = c;
        if (aCount >= 254) flushChar();
    }

    private void flushChar() throws IOException {
        if (aCount > 0) {
            out.write(aCount);
            out.write(accum, 0, aCount);
            aCount = 0;
        }
    }
}
