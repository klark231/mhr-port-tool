package io.github.klark231.mhrport.core;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * RE Engine .pak (KPKA version 4, uncompressed): a 16-byte header, a 48-byte entry per file (the murmur3 of its path
 * lowercased and uppercased, as UTF-16LE, offset, size twice), then the files. A patch pak named
 * re_chunk_000.pak.patch_NNN.pak loads over the game's own.
 */
public final class Pak {
    private Pak() {}

    public static final class Entry {
        public final String path;  // "natives/NSW/..."
        public final File file;    // its data (written once, on disk: a big mod doesn't have to fit in memory)

        public Entry(String path, File file) {
            this.path = path;
            this.file = file;
        }
    }

    public static int murmur3(byte[] data) {
        final int c1 = 0xCC9E2D51, c2 = 0x1B873593;
        int h = 0xFFFFFFFF;
        int n = data.length / 4 * 4;
        for (int i = 0; i < n; i += 4) {
            int k = (data[i] & 0xFF) | (data[i + 1] & 0xFF) << 8 | (data[i + 2] & 0xFF) << 16 | (data[i + 3] & 0xFF) << 24;
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
            h = Integer.rotateLeft(h, 13);
            h = h * 5 + 0xE6546B64;
        }
        int k = 0, t = data.length - n;
        if (t >= 3) k ^= (data[n + 2] & 0xFF) << 16;
        if (t >= 2) k ^= (data[n + 1] & 0xFF) << 8;
        if (t >= 1) {
            k ^= data[n] & 0xFF;
            k *= c1;
            k = Integer.rotateLeft(k, 15);
            k *= c2;
            h ^= k;
        }
        h ^= data.length;
        h ^= h >>> 16;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        h *= 0xC2B2AE35;
        h ^= h >>> 16;
        return h;
    }

    public static int pathHash(String path, boolean upper) {
        String p = upper ? path.toUpperCase(Locale.ROOT) : path.toLowerCase(Locale.ROOT);
        return murmur3(p.getBytes(StandardCharsets.UTF_16LE));
    }

    public static void write(List<Entry> entries, File out) throws IOException {
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
            write(entries, o);
        }
    }

    public static void write(List<Entry> entries, OutputStream o) throws IOException {
        int n = entries.size();
        ByteBuffer head = ByteBuffer.allocate(16 + 48 * n).order(ByteOrder.LITTLE_ENDIAN);
        head.put(new byte[] {'K', 'P', 'K', 'A'}).put((byte) 4).put((byte) 0).putShort((short) 0).putInt(n).putInt(0);
        long off = 16 + 48L * n;
        for (Entry e : entries) {
            long size = e.file.length();
            head.putInt(pathHash(e.path, false)).putInt(pathHash(e.path, true)).putLong(off).putLong(size).putLong(size)
                    .putLong(0).putLong(0);
            off += size;
        }
        o.write(head.array());
        byte[] buf = new byte[1 << 16];
        for (Entry e : entries) {
            try (java.io.InputStream in = new java.io.FileInputStream(e.file)) {
                for (int r; (r = in.read(buf)) > 0; ) o.write(buf, 0, r);
            }
        }
    }
}
