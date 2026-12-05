package io.github.klark231.mhrport.core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** ZIP extraction that refuses paths leaving the destination, with names in UTF-8 or (older archivers) CP437. */
public final class Zip {
    private Zip() {}

    /** dest/name, or an error for a name that would leave dest ("../", absolute) */
    static File safeJoin(File dest, String name) throws IOException {
        String n = name.replace('\\', '/');
        while (n.startsWith("/")) n = n.substring(1);
        StringBuilder clean = new StringBuilder();
        for (String part : n.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) throw new PortException("err_unsafe_path", name);
            if (clean.length() > 0) clean.append('/');
            clean.append(part);
        }
        File root = dest.getCanonicalFile();
        File target = clean.length() == 0 ? root : new File(root, clean.toString()).getCanonicalFile();
        if (!target.equals(root) && !target.getPath().startsWith(root.getPath() + File.separator))
            throw new PortException("err_unsafe_path", name);
        return target;
    }

    public static void extract(File archive, File dest) throws IOException {
        try {
            extract(archive, dest, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | ZipException e) {
            // (names that aren't UTF-8: an archiver that wrote them in the DOS code page)
            extract(archive, dest, Charset.forName("IBM437"));
        }
    }

    private static void extract(File archive, File dest, Charset names) throws IOException {
        try (ZipFile z = new ZipFile(archive, names)) {
            byte[] buf = new byte[1 << 16];
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                File target = safeJoin(dest, e.getName());
                if (e.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null) parent.mkdirs();
                try (InputStream in = z.getInputStream(e); OutputStream o = new FileOutputStream(target)) {
                    for (int r; (r = in.read(buf)) > 0; ) o.write(buf, 0, r);
                }
            }
        }
    }
}
