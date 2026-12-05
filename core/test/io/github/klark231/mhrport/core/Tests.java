package io.github.klark231.mhrport.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Desktop checks for the porter: builds three small synthetic mods from a fixed seed, ports them
 * with different options and compares the .pak files with known hashes (checked against the
 * original tool's output once). Also extracts a compressed RAR5 sample.
 *
 * java ... Tests [--print] [--fixtures dir] [--port mod.zip out.pak dst=105 src=624 type=Long_Sword variant=X prefab]
 */
public final class Tests {
    // case -> sha-256 of the .pak
    static final Map<String, String> EXPECTED = new LinkedHashMap<>();
    static final String RAR_EXPECTED = "9825979a822bc78029ca4ed07e5f8466f84871767c13f547466c60b698cc8770";

    static {
        EXPECTED.put("a0", "771ab313b35523bfc15896bf7343b89d4a173664acadfd11463951436cad43fe");
        EXPECTED.put("a1", "c12aaebda1964df937bd56f54973d88a7668656f740af42ad2f049f8441e313f");
        EXPECTED.put("a2", "93f0410bf93d5a53d8d15870b3fcecf512725e42324a5fad6dee5cfd43c67e60");
        EXPECTED.put("b0", "1e3a32e21717f55e1f2ec74089224ccec93e7405d244c17eb5fc2aad57b85145");
        EXPECTED.put("b1", "72f99231846cbe766220c6fdcd8ac726a5b1a074d8f9a83885264a00f1b3a31e");
        EXPECTED.put("b2", "ff8a3540a73c1f26bd0f2a4bfbf37ad785ad4467d2ec64f9e4529ada3898f4cf");
        EXPECTED.put("c0", "fea8aba7737db3e21e3cdf67b7740d2c5ba1a8a4283aee971aac0f741e51adde");
        EXPECTED.put("c1", "c2f8ac685137773c52717b5c529aa43ce21b29d2211833ad0eb6800fce8b9ead");
        EXPECTED.put("c2", "54e0f09b4917a0eb72d6eb82bc180c707a88c821698d63117caf699f8b266e62");
    }

    static final Object[][] CASES = {
        {"a0", "modA", new String[] {}},
        {"a1", "modA", new String[] {"dst=105"}},
        {"a2", "modA", new String[] {"prefab"}},
        {"b0", "modB", new String[] {"prefab"}},
        {"b1", "modB", new String[] {"prefab", "variant=Option Red"}},
        {"b2", "modB", new String[] {}},
        {"c0", "modC", new String[] {"dst=007", "type=Long Sword"}},
        {"c1", "modC", new String[] {"dst=007", "type=Charge Blade"}},
        {"c2", "modC", new String[] {"dst=052"}},
    };

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("--port")) {
            port(new File(a[1]), new File(a[2]), java.util.Arrays.copyOfRange(a, 3, a.length));
            return;
        }
        if (a.length > 1 && a[0].equals("--fixtures")) {  // just the mods, to look at or to port with other tools
            Fixtures.write(new File(a[1]));
            return;
        }
        boolean print = a.length > 0 && a[0].equals("--print");
        File root = Files.createTempDirectory("mhrport-test").toFile();
        int bad = 0;
        try {
            Fixtures.write(root);
            for (Object[] c : CASES) {
                String name = (String) c[0];
                File out = new File(root, name + ".pak");
                port(new File(root, c[1] + ".zip"), out, (String[]) c[2]);
                String h = sha256(Files.readAllBytes(out.toPath()));
                if (print) System.out.println("        EXPECTED.put(\"" + name + "\", \"" + h + "\");");
                else bad += check(name, h, EXPECTED.get(name));
            }
            if (!print) bad += names();
            File rar = new File(System.getProperty("rar", "core/test/sample.rar"));
            File dest = new File(root, "rar");
            Rar5.extract(rar, dest);
            String h = sha256(tree(dest));
            if (print) System.out.println("rar " + h);
            else bad += check("rar5", h, RAR_EXPECTED);
        } finally {
            Porter.deleteTree(root);
        }
        if (!print) {
            System.out.println(bad == 0 ? "all passed" : bad + " failed");
            if (bad != 0) System.exit(1);
        }
    }

    /** Translated names replace the English ones by enum number, and both can be searched */
    static int names() throws IOException {
        Weapons w;
        try (java.io.InputStream in = new java.io.FileInputStream("app/src/main/assets/weapons.txt")) {
            w = Weapons.load(in);
        }
        String txt = "# test\n@GreatSword\n0\tEspada Cazadora I\tEspada cazadora I\t破坏者大剑Ⅰ\t破壞者大劍Ⅰ\n"
            + "1\tHoja Cazadora\t\t破坏者大刀\t\n@Nothing\n3\tx\ty\tz\tw\n";
        w.loadNames(new java.io.ByteArrayInputStream(txt.getBytes(StandardCharsets.UTF_8)), 2);
        Weapons.Model m = w.model("Great Sword", "024");
        boolean ok = m != null && m.names.contains("Buster Sword I") && m.labels.contains("破坏者大剑Ⅰ")
            && m.labels.contains("破坏者大刀") && m.labels.size() == m.names.size()
            && w.search("Great Sword", "破坏者").contains(m) && w.search("Great Sword", "buster sword").contains(m)
            && w.search("Great Sword", "081").size() > 0;
        // a column left empty keeps the English name
        w.loadNames(new java.io.ByteArrayInputStream(txt.getBytes(StandardCharsets.UTF_8)), 1);
        ok &= m != null && m.labels.contains("Espada cazadora I") && m.labels.contains("Buster Blade");
        System.out.println((ok ? "ok    " : "FAIL  ") + "names" + (ok || m == null ? "" : "  " + m.names + " " + m.labels));
        return ok ? 0 : 1;
    }

    static int check(String name, String got, String want) {
        boolean ok = got.equals(want);
        System.out.println((ok ? "ok    " : "FAIL  ") + name + (ok ? "" : "  got " + got + " want " + want));
        return ok ? 0 : 1;
    }

    static void port(File mod, File out, String[] args) throws IOException {
        Porter.Options o = new Porter.Options();
        for (String s : args) {
            if (s.startsWith("dst=")) o.dstId = s.substring(4);
            else if (s.startsWith("src=")) o.srcId = s.substring(4);
            else if (s.startsWith("type=")) o.dstType = s.substring(5).replace('_', ' ');
            else if (s.startsWith("variant=")) o.variant = s.substring(8);
            else if (s.equals("prefab")) o.dropPrefab = true;
        }
        File work = new File(out.getAbsoluteFile().getParentFile(), "work-" + out.getName());
        try (Porter.Mod m = Porter.open(mod, work)) {
            m.port(o, out, work, (k, x) -> {}, (d, t) -> {});
        } finally {
            Porter.deleteTree(work);
        }
    }

    /** every file's path and bytes, in path order */
    static byte[] tree(File dir) throws IOException {
        TreeMap<String, File> files = new TreeMap<>();
        collect(dir, "", files);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (Map.Entry<String, File> e : files.entrySet()) {
            b.write(e.getKey().getBytes(StandardCharsets.UTF_8));
            b.write(0);
            b.write(Files.readAllBytes(e.getValue().toPath()));
        }
        return b.toByteArray();
    }

    private static void collect(File f, String rel, Map<String, File> out) {
        File[] l = f.listFiles();
        if (l == null) return;
        for (File c : l) {
            String r = rel.isEmpty() ? c.getName() : rel + "/" + c.getName();
            if (c.isDirectory()) collect(c, r, out);
            else out.put(r, c);
        }
    }

    static String sha256(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }

    /** Small synthetic mods: textures of several formats and sizes, materials with UTF-16 paths, prefabs, options */
    static final class Fixtures {
        final Random rnd = new Random(7);
        final File root;

        Fixtures(File root) { this.root = root; }

        static void write(File root) throws IOException {
            Fixtures f = new Fixtures(root);
            f.mods();
            for (String m : new String[] {"modA", "modB", "modC"}) zip(new File(root, m), new File(root, m + ".zip"));
        }

        byte[] noise(int n) {
            byte[] b = new byte[n];
            rnd.nextBytes(b);
            return b;
        }

        byte[] tex(int w, int h, int fmt, int mips, int images, int pitchPad, boolean cube) {
            int[] l = Tex.layout(fmt);
            ByteBuffer hdr = ByteBuffer.allocate(0x28).order(ByteOrder.LITTLE_ENDIAN);
            hdr.put("TEX\0".getBytes(StandardCharsets.ISO_8859_1)).putInt(28).putShort((short) w).putShort((short) h)
                .putShort((short) 1).putShort((short) ((mips << 12) | (images << 8))).putInt(fmt).putInt(0).putInt(cube ? 4 : 0);
            ByteArrayOutputStream entries = new ByteArrayOutputStream(), blobs = new ByteArrayOutputStream();
            long off = 0x28 + 16L * images * mips;
            for (int i = 0; i < images; i++) {
                for (int mi = 0; mi < mips; mi++) {
                    int mw = Math.max(1, w >> mi), mh = Math.max(1, h >> mi);
                    int pitch = Tex.ruDiv(mw, l[0]) * l[2] + (mi == 0 ? pitchPad : 0), rows = Tex.ruDiv(mh, l[1]);
                    byte[] data = new byte[pitch * rows];
                    for (int k = 0; k < data.length; k++) data[k] = rnd.nextInt(10) < 7 ? (byte) rnd.nextInt(256) : 0;
                    ByteBuffer e = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
                    e.putLong(off).putInt(pitch).putInt(data.length);
                    entries.write(e.array(), 0, 16);
                    blobs.write(data, 0, data.length);
                    off += data.length;
                }
            }
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            all.write(hdr.array(), 0, 0x28);
            all.write(entries.toByteArray(), 0, entries.size());
            all.write(blobs.toByteArray(), 0, blobs.size());
            return all.toByteArray();
        }

        static byte[] u16(String s) { return s.getBytes(StandardCharsets.UTF_16LE); }

        static byte[] cat(byte[]... parts) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            for (byte[] p : parts) b.write(p, 0, p.length);
            return b.toByteArray();
        }

        void put(String rel, byte[] data) throws IOException {
            File f = new File(root, rel);
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), data);
        }

        void mods() throws IOException {
            byte[] z = {0, 0};
            // A: a lance with textures (one over 2K), a material, a prefab, a cube map and a custom folder
            String a = "modA/natives/STM/";
            put(a + "weapon/Lance/Lan117/Lan117.mesh.2109148288", noise(3000));
            put(a + "weapon/Lance/Lan117/Lan117.mdf2.19", cat(new byte[] {1, 2}, u16("weapon/Lance/Lan117/tex/Lan117_ALBD.tex"), z,
                u16("Lan_117"), z, u16("weapon/Lance/my folder/Lan117_NRM.tex"), z, u16("weapon\\Lance\\Lan117\\x.tex")));
            put(a + "weapon/Lance/Lan117/tex/Lan117_ALBD.tex.28", tex(256, 128, 71, 5, 1, 0, false));
            put(a + "weapon/Lance/Lan117/tex/Lan117_NRM.tex.28", tex(4096, 2048, 98, 4, 1, 0, false));
            put(a + "weapon/Lance/my folder/Lan117_NRM.tex.28", tex(37, 19, 28, 3, 1, 12, false));
            put(a + "weapon/Lance/Lan117/tex/odd.tex.28", tex(5, 3, 61, 2, 1, 0, false));
            put(a + "prefab/weapon/Lance/Lan117.pfb.17", noise(100));
            put(a + "weapon/Lance/Lan117/cube.tex.28", tex(64, 64, 28, 3, 6, 0, true));
            // B: an option folder and a prefab pointing at a custom model folder
            String b = "modB/";
            put(b + "natives/STM/weapon/InsectGlaive/I_Glajgb/I_Gla078.mesh.2109148288", noise(500));
            put(b + "natives/STM/weapon/InsectGlaive/I_Glajgb/I_Gla078.mdf2.19", u16("weapon/InsectGlaive/I_Glajgb/a b.tex"));
            put(b + "natives/STM/prefab/weapon/InsectGlaive/I_Gla078.pfb.17", cat("xx".getBytes(StandardCharsets.ISO_8859_1),
                u16("weapon/InsectGlaive/I_Glajgb/I_Gla078.mesh"), z));
            put(b + "natives/STM/weapon/InsectGlaive/I_Glajgb/I_Gla078.tex.28", tex(128, 128, 72, 4, 1, 0, false));
            put(b + "Option Red/natives/STM/weapon/InsectGlaive/I_Glajgb/I_Gla078.tex.28", tex(64, 64, 72, 3, 1, 0, false));
            // C: a great sword, for moves to other types
            String c = "modC/natives/STM/";
            put(c + "weapon/GreatSword/G_Swd051/G_Swd051.mesh.2109148288", noise(5000));
            put(c + "weapon/GreatSword/G_Swd051/G_Swd051_sub.mesh.2109148288", noise(100));
            put(c + "weapon/GreatSword/G_Swd051/G_Swd051.mdf2.19", u16("weapon/GreatSword/G_Swd051/G_Swd051_ALBD.tex"));
            put(c + "weapon/GreatSword/G_Swd051/G_Swd051_ALBD.tex.28", tex(128, 64, 71, 3, 1, 0, false));
            put(c + "weapon/GreatSword/G_Swd051/chain.chain.35", noise(50));
        }

        static void zip(File dir, File out) throws IOException {
            TreeMap<String, File> files = new TreeMap<>();
            collect(dir, "", files);
            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
                for (Map.Entry<String, File> e : files.entrySet()) {
                    ZipEntry ze = new ZipEntry(e.getKey());
                    ze.setTime(315532800000L);
                    z.putNextEntry(ze);
                    z.write(Files.readAllBytes(e.getValue().toPath()));
                    z.closeEntry();
                }
            }
        }
    }

    private Tests() {}
}
