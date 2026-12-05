package io.github.klark231.mhrport.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * MH Rise textures (.tex.28): the PC (STM) layout to the Switch (NSW) one. The Switch stores each mip in the Tegra
 * block-linear layout (GOBs of 64 bytes, 8 rows of 4 "packets" of 16 bytes, stacked in blocks 2^sy GOBs high) and
 * leaves the trailing zeros of each mip out of the file; the header says the swizzle is on (1) and keeps sy of mip 0.
 * Bit for bit what Silver KA's MHR Port Tool writes (checked against it).
 */
public final class Tex {
    private Tex() {}

    static final int PACKET = 16, GOB_W = 4, GOB_H = 8;
    /** 4K textures made the Switch (and its emulators) close in battles (memory): bigger ones lose their top mips. */
    public static final int MAX_DIM = 2048;

    private static final int[][] INNER = new int[GOB_H][GOB_W];
    private static final int[] BPP = new int[256];

    static {
        for (int y = 0; y < GOB_H; y++)
            for (int px = 0; px < GOB_W; px++)
                INNER[y][px] = (px / 2) * 256 + (y / 2) * 64 + (px % 2) * 32 + (y % 2) * 16;
        int[][] groups = {
            {27, 28, 29, 30, 31, 32, 87, 88, 89, 90, 91, 92, 93, 23, 24, 25, 26, 33, 34, 35, 36, 37, 38, 40, 41, 42, 43,
                39, 45, 44, 46, 20, 67, 68, 69},
            {48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 85, 86},
            {60, 61, 62, 63, 64, 65},
            {9, 10, 11, 12, 13, 14, 15, 16, 17, 18},
            {1, 2, 3, 4},
            {5, 6, 7, 8},
        };
        int[] bytes = {4, 2, 1, 8, 16, 12};
        for (int g = 0; g < groups.length; g++)
            for (int id : groups[g]) BPP[id] = bytes[g];
    }

    /** {texel width, texel height, bytes} of one source block of a DXGI format; null if it isn't supported. */
    static int[] layout(int fmt) {
        switch (fmt) {
            case 70: case 71: case 72: case 79: case 80: case 81: return new int[] {4, 4, 8};  // BC1, BC4
            case 73: case 74: case 75: case 76: case 77: case 78: case 82: case 83: case 84: case 94: case 95: case 96:
            case 97: case 98: case 99: return new int[] {4, 4, 16};
            default:
                if (fmt >= 0 && fmt < BPP.length && BPP[fmt] != 0) return new int[] {1, 1, BPP[fmt]};
                return null;
        }
    }

    static int ruDiv(int x, int y) { return (x + y - 1) / y; }

    static int ulog2(int x) {
        if (x <= 1) return 0;
        return 32 - Integer.numberOfLeadingZeros(x - 1);  // ceil(log2(x))
    }

    static int swizzleHeightLog(int rows) { return Math.max(0, Math.min(4, ulog2(rows) - 3)); }

    static byte[] swizzle(byte[] lin, int wp, int hp, int sy) {
        final int bh = 1 << sy, rpb = GOB_H * bh;
        final int hyperW = ruDiv(wp, GOB_W), hyperH = ruDiv(hp, rpb), blk = 512 * bh;
        byte[] out = new byte[hyperW * hyperH * blk];
        for (int y = 0; y < hp; y++) {
            int baseY = (y / rpb) * hyperW * blk + ((y / GOB_H) % bh) * 512;
            int[] inner = INNER[y % GOB_H];
            int src = y * wp * PACKET;
            for (int x = 0; x < wp; x++)
                System.arraycopy(lin, src + x * PACKET, out, baseY + (x / GOB_W) * blk + inner[x % GOB_W], PACKET);
        }
        return out;
    }

    /** A mip's rows as whole 16-byte packets: {data, wp, hp} (pitch padding dropped, rows padded to a packet). */
    static Object[] linearPackets(byte[] data, int pitch, int w, int h, int fmt) {
        int[] l = layout(fmt);
        int wb = ruDiv(w, l[0]), hb = ruDiv(h, l[1]);
        int row = wb * l[2];
        int wp = ruDiv(row, PACKET);
        byte[] rows = new byte[row * hb];
        if (pitch != 0 && pitch >= row && pitch != row) {
            for (int r = 0; r < hb; r++) copyClamped(data, r * pitch, rows, r * row, row);
        } else {
            copyClamped(data, 0, rows, 0, rows.length);
        }
        if (row == wp * PACKET) return new Object[] {rows, wp, hb};
        byte[] padded = new byte[wp * PACKET * hb];
        for (int r = 0; r < hb; r++) System.arraycopy(rows, r * row, padded, r * wp * PACKET, row);
        return new Object[] {padded, wp, hb};
    }

    private static void copyClamped(byte[] src, int at, byte[] dst, int to, int n) {
        int avail = Math.max(0, Math.min(n, src.length - at));
        if (avail > 0) System.arraycopy(src, at, dst, to, avail);
    }

    public static boolean isTex(byte[] buf) {
        return buf.length >= 0x28 && buf[0] == 'T' && buf[1] == 'E' && buf[2] == 'X' && buf[3] == 0;
    }

    /** PC .tex.28 -> Switch .tex.28 (mips over {@code maxDim} dropped, as the original tool does). */
    public static byte[] pcToSwitch(byte[] buf, int maxDim) {
        if (!isTex(buf)) throw new PortException("err_not_tex");
        ByteBuffer b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        int version = b.getInt(4);
        int width = b.getShort(8) & 0xFFFF, height = b.getShort(10) & 0xFFFF, depth = b.getShort(12) & 0xFFFF;
        int counts = b.getShort(14) & 0xFFFF;
        int format = b.getInt(16), swizzleCtl = b.getInt(20), cubemapMarker = b.getInt(24);
        if (version != 28) throw new PortException("err_tex_version", version);
        int mipCount = counts >>> 12;
        int imageCount = (counts >>> 8) & 0xF;
        if (imageCount == 0) imageCount = 1;
        if (swizzleCtl == 1) throw new PortException("err_tex_swizzled");
        int cubemap = Integer.divideUnsigned(cubemapMarker, 4);
        int[] l = layout(format);
        if (l == null) throw new PortException("err_tex_format", format);
        List<List<Object[]>> images = new ArrayList<>();
        int pos = 0x28;
        for (int i = 0; i < imageCount; i++) {
            List<Object[]> mips = new ArrayList<>();
            for (int m = 0; m < mipCount; m++) {
                long off = b.getLong(pos);
                int pitch = b.getInt(pos + 8), size = b.getInt(pos + 12);
                pos += 16;
                byte[] d = new byte[0];
                if (size != 0) {
                    int from = (int) Math.min(off, buf.length), to = (int) Math.min(off + (size & 0xFFFFFFFFL), buf.length);
                    d = java.util.Arrays.copyOfRange(buf, from, Math.max(from, to));
                }
                mips.add(new Object[] {d, pitch});
            }
            images.add(mips);
        }
        // the biggest mips go when the texture is over maxDim (no decoding: the smaller mips are already there)
        int k = 0;
        while (maxDim > 0 && cubemap == 0 && (Math.max(width, height) >> k) > maxDim && mipCount - k > 1) k++;
        if (k > 0) {
            width = Math.max(1, width >> k);
            height = Math.max(1, height >> k);
            mipCount -= k;
            for (int i = 0; i < images.size(); i++) images.set(i, new ArrayList<>(images.get(i).subList(k, images.get(i).size())));
        }
        int wp0 = ruDiv(ruDiv(width, l[0]) * l[2], PACKET);
        int hp0 = ruDiv(height, l[1]);
        int sy0 = swizzleHeightLog(hp0);
        long base = 0x28 + 16L * imageCount * mipCount;
        ByteBuffer heads = ByteBuffer.allocate(16 * imageCount * mipCount).order(ByteOrder.LITTLE_ENDIAN);
        ByteArrayOutputStream blobs = new ByteArrayOutputStream();
        for (List<Object[]> img : images) {
            for (int m = 0; m < img.size(); m++) {
                byte[] data = (byte[]) img.get(m)[0];
                int pitch = (Integer) img.get(m)[1];
                int w = Math.max(1, width >> m), h = Math.max(1, height >> m);
                Object[] lin = linearPackets(data, pitch, w, h, format);
                int wp = (Integer) lin[1], hp = (Integer) lin[2];
                byte[] sw = swizzle((byte[]) lin[0], wp, hp, swizzleHeightLog(hp));
                int comp = sw.length;
                while (comp > 0 && sw[comp - 1] == 0) comp--;  // (the trailing zeros stay out of the file)
                heads.putLong(base).putInt(comp).putInt(sw.length);
                blobs.write(sw, 0, comp);
                base += comp;
            }
        }
        ByteBuffer head = ByteBuffer.allocate(0x28).order(ByteOrder.LITTLE_ENDIAN);
        head.put(new byte[] {'T', 'E', 'X', 0}).putInt(28).putShort((short) width).putShort((short) height)
                .putShort((short) depth).putShort((short) ((mipCount << 12) | imageCount)).putInt(format).putInt(1)
                .putInt(cubemap * 4).putInt(0);
        head.put((byte) sy0).put((byte) 0).putShort((short) 0).putShort((short) 7).putShort((short) 1);
        ByteArrayOutputStream out = new ByteArrayOutputStream(0x28 + heads.capacity() + blobs.size());
        out.write(head.array(), 0, 0x28);
        out.write(heads.array(), 0, heads.capacity());
        out.write(blobs.toByteArray(), 0, blobs.size());
        return out.toByteArray();
    }
}
