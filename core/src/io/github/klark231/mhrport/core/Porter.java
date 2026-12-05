package io.github.klark231.mhrport.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MH Rise PC (STM) mods to a Switch (NSW) patch .pak, as Silver KA's MHR Port Tool does it: every file under the mod's
 * natives folder goes into the pak under natives/NSW/, textures converted to the Switch layout, with optional weapon
 * model retargeting (layered weapons), PC prefabs dropped (custom model folders moved to the standard ones), and mods
 * with several option folders handled. Open the mod once ({@link #open}), look at it ({@link Mod#analysis}), port it
 * as many times as wanted with different options ({@link Mod#port}), then close it.
 */
public final class Porter {
    private Porter() {}

    /** Progress lines: a message key (i18n "log_*") and its arguments */
    public interface Log {
        void line(String key, Object... args);
    }

    public interface Progress {
        void at(int done, int total);
    }

    public static final class Options {
        public String dstId;       // target model number (3 digits), null: no retargeting
        public String srcId;       // source model number, null: found in the mod
        public String dstType;     // the target weapon's type name ("Great Sword"), for cross-type moves
        public boolean dropPrefab; // drop PC prefabs, moving custom model folders to the standard ones
        public String variant;     // an option folder to add over the main files ("" or null: main only)
        public int maxDim = Tex.MAX_DIM;
    }

    public static final class Variant {
        public final String label;  // folder of its natives, from the archive's root ("": the root itself)
        public final int files;

        Variant(String label, int files) {
            this.label = label;
            this.files = files;
        }
    }

    public static final class WeaponDir {
        public final String type, prefix, id;  // weapon/<type>/<prefix><id>

        WeaponDir(String type, String prefix, String id) {
            this.type = type;
            this.prefix = prefix;
            this.id = id;
        }

        @Override public boolean equals(Object o) {
            return o instanceof WeaponDir && ((WeaponDir) o).type.equals(type) && ((WeaponDir) o).prefix.equals(prefix)
                    && ((WeaponDir) o).id.equals(id);
        }

        @Override public int hashCode() { return (type + "/" + prefix + id).hashCode(); }

        @Override public String toString() { return type + "/" + prefix + id; }
    }

    /** What's in a mod, for the app to explain it and suggest options */
    public static final class Analysis {
        public final List<Variant> variants = new ArrayList<>();  // the main one first; one entry: no options
        public final List<WeaponDir> weapons = new ArrayList<>();
        public int files, textures, materials, meshes, prefabs, customModels;
        public boolean switchAlready;  // natives/NSW: already a Switch mod
        public boolean armor;          // player/ (armor) files
        public long bytes;
    }

    // ---- opening ----

    public enum Kind { DIR, ZIP, RAR }

    public static Kind detect(File f) throws IOException {
        if (f.isDirectory()) return Kind.DIR;
        byte[] head = new byte[8];
        int n;
        try (InputStream in = new FileInputStream(f)) {
            n = in.read(head);
        }
        if (n >= 4 && head[0] == 'P' && head[1] == 'K' && ((head[2] == 3 && head[3] == 4) || (head[2] == 5 && head[3] == 6)))
            return Kind.ZIP;
        if (n >= 7 && head[0] == 'R' && head[1] == 'a' && head[2] == 'r' && head[3] == '!' && head[4] == 0x1A && head[5] == 7)
            return Kind.RAR;
        return null;
    }

    /** A mod, extracted into work (its own folder, deleted by close) unless it's a folder already. */
    public static Mod open(File input, File work) throws IOException {
        Kind kind = detect(input);
        if (kind == null) throw new PortException("err_input_kind");
        if (kind == Kind.DIR) return new Mod(input, null);
        Files.createDirectories(work.toPath());
        File dir = Files.createTempDirectory(work.toPath(), "mod_").toFile();
        try {
            if (kind == Kind.ZIP) Zip.extract(input, dir);
            else Rar5.extract(input, dir);
        } catch (IOException | RuntimeException e) {
            deleteTree(dir);
            throw e;
        }
        return new Mod(dir, dir);
    }

    public static final class Mod implements AutoCloseable {
        final File root;
        private final File owned;
        private Analysis analysis;
        public volatile boolean cancelled;

        Mod(File root, File owned) {
            this.root = root;
            this.owned = owned;
        }

        @Override public void close() {
            if (owned != null) deleteTree(owned);
        }

        /** natives folders, the biggest (the main files) first */
        List<File> natives() {
            List<File> out = new ArrayList<>();
            findNatives(root, out, 0);
            out.sort((a, b) -> a.getPath().toLowerCase(Locale.ROOT).compareTo(b.getPath().toLowerCase(Locale.ROOT)));
            return out;
        }

        String label(File natives) {
            String rel = relative(root, natives.getParentFile());
            return rel.equals(".") ? "" : rel;
        }

        List<Variant> variants() {
            List<Variant> v = new ArrayList<>();
            for (File n : natives()) v.add(new Variant(label(n), countFiles(n)));
            v.sort((a, b) -> Integer.compare(b.files, a.files));  // (stable: equal sizes keep the path order)
            return v;
        }

        public synchronized Analysis analysis() {
            if (analysis != null) return analysis;
            Analysis a = new Analysis();
            a.variants.addAll(variants());
            Map<String, File> files = merged(chosen(null));
            List<String> rels = new ArrayList<>(files.keySet());
            Map<String, byte[]> prefabs = new HashMap<>();
            for (String r : rels) {
                String low = r.toLowerCase(Locale.ROOT);
                String[] parts = low.split("/");
                File f = files.get(r);
                a.files++;
                a.bytes += f.length();
                if (parts.length > 1 && parts[1].equals("nsw")) a.switchAlready = true;
                if (parts.length > 2 && parts[2].equals("player")) a.armor = true;
                if (low.endsWith(".tex.28")) a.textures++;
                else if (MDF2.matcher(low).find()) a.materials++;
                else if (low.contains(".mesh.")) a.meshes++;
                if (isPrefab(r)) {
                    a.prefabs++;
                    try {
                        prefabs.put(r, Files.readAllBytes(f.toPath()));
                    } catch (IOException ignored) {
                    }
                }
            }
            a.weapons.addAll(new TreeMap<>(asMap(findWeaponIds(rels))).values());
            a.customModels = prefabRedirects(prefabs, rels).size();
            analysis = a;
            return a;
        }

        private static Map<String, WeaponDir> asMap(Set<WeaponDir> s) {
            Map<String, WeaponDir> m = new HashMap<>();
            for (WeaponDir w : s) m.put(w.toString(), w);
            return m;
        }

        /** the natives folders a port uses: the main one, and the chosen option over it */
        List<File> chosen(String variant) {
            List<File> navs = natives();
            if (navs.isEmpty()) throw new PortException("err_no_natives");
            if (navs.size() == 1) return navs;
            List<File> sorted = new ArrayList<>(navs);
            Map<File, Integer> count = new HashMap<>();
            for (File n : sorted) count.put(n, countFiles(n));
            sorted.sort((a, b) -> Integer.compare(count.get(b), count.get(a)));
            List<File> out = new ArrayList<>();
            out.add(sorted.get(0));
            if (variant != null && !variant.isEmpty() && !variant.equals(label(sorted.get(0)))) {
                boolean found = false;
                for (File n : sorted.subList(1, sorted.size()))
                    if (label(n).equals(variant)) {
                        out.add(n);
                        found = true;
                    }
                if (!found) throw new PortException("err_variant_missing", variant);
            }
            return out;
        }

        /** rel path ("natives/STM/...") -> its file; later folders (an option) replace the earlier ones' files */
        Map<String, File> merged(List<File> chosen) {
            Map<String, String[]> byLower = new LinkedHashMap<>();
            Map<String, File> fileOf = new HashMap<>();
            for (File nat : chosen) {
                File parent = nat.getParentFile();
                List<File> all = new ArrayList<>();
                walkFiles(nat, all);
                for (File f : all) {
                    String rel = relative(parent, f);
                    byLower.put(rel.toLowerCase(Locale.ROOT), new String[] {f.getPath(), rel});
                    fileOf.put(f.getPath(), f);
                }
            }
            List<String[]> list = new ArrayList<>(byLower.values());
            list.sort((a, b) -> a[0].toLowerCase(Locale.ROOT).compareTo(b[0].toLowerCase(Locale.ROOT)));
            Map<String, File> out = new LinkedHashMap<>();
            for (String[] e : list) out.put(e[1], fileOf.get(e[0]));
            return out;
        }

        /** Builds the .pak at out. Returns the number of files in it. */
        public int port(Options o, File out, File work, Log log, Progress progress) throws IOException {
            List<File> navs = natives();
            if (navs.isEmpty()) throw new PortException("err_no_natives");
            List<File> chosen = chosen(o.variant);
            if (navs.size() > 1) {
                List<String> used = new ArrayList<>(), ignored = new ArrayList<>();
                for (File n : chosen) used.add(label(n));
                for (Variant v : variants()) if (!used.contains(v.label)) ignored.add(v.label);
                log.line("log_variants", navs.size(), labels(used), labels(ignored));
            }
            Map<String, File> files = merged(chosen);
            List<String> rels = new ArrayList<>(files.keySet());
            Map<String, String> remap = null;
            Cross cross = null;
            String sid = null;
            final String did = o.dstId == null || o.dstId.trim().isEmpty() ? null : zfill3(o.dstId);
            if (did != null) {
                Set<String> srcTypes = new LinkedHashSet<>();
                for (WeaponDir w : findWeaponIds(rels)) srcTypes.add(w.type);
                String st = srcTypes.size() == 1 ? srcTypes.iterator().next() : null;
                if (o.dstType != null && !o.dstType.isEmpty() && st != null && CROSS_BY_DIR.containsKey(st)
                        && !CROSS_BY_DIR.get(st).equals(o.dstType)) {
                    Map<String, Long> sizes = new HashMap<>();
                    for (Map.Entry<String, File> e : files.entrySet()) sizes.put(e.getKey(), e.getValue().length());
                    List<Object[]> notes = new ArrayList<>();
                    cross = planCrossRetarget(rels, o.dstType, did, sizes, o.srcId, notes);
                    remap = cross.mapping;
                    sid = cross.sid;
                    log.line("log_cross", CROSS_BY_DIR.get(st), sid, o.dstType, did);
                    for (Object[] n : notes) log.line((String) n[0], java.util.Arrays.copyOfRange(n, 1, n.length));
                } else {
                    String[] found = new String[1];
                    remap = planRetarget(rels, did, o.srcId, true, found);
                    sid = found[0];
                    log.line("log_retarget", sid, did);
                }
            }
            Map<String, String> redirect = new HashMap<>();
            if (o.dropPrefab && remap == null) {
                Map<String, byte[]> pf = new HashMap<>();
                for (String r : rels) if (isPrefab(r)) pf.put(r, Files.readAllBytes(files.get(r).toPath()));
                redirect = prefabRedirects(pf, rels);
                if (new java.util.HashSet<>(redirect.values()).size() != redirect.size())
                    throw new PortException("err_redirect_clash");
            }

            File staging = Files.createTempDirectory(work.toPath(), "pak_").toFile();
            try {
                List<Pak.Entry> entries = new ArrayList<>();
                int i = 0, total = rels.size();
                for (String original : rels) {
                    if (cancelled) throw new PortException("err_cancelled");
                    i++;
                    progress.at(i - 1, total);
                    String rel = original;
                    File f = files.get(original);
                    if (o.dropPrefab && remap == null) {
                        if (isPrefab(rel)) {
                            log.line("log_dropped_prefab", i, total, rel);
                            continue;
                        }
                        if (redirect.containsKey(rel)) {
                            String to = redirect.get(rel);
                            int k = to.indexOf("natives/");
                            log.line("log_moved", k >= 0 ? to.substring(k + 8) : to);
                            rel = to;
                        }
                    }
                    if (remap != null) {
                        String to = remap.get(rel);
                        if (to == null) {
                            log.line(cross != null ? "log_dropped_part" : "log_dropped_old_prefab", i, total, rel);
                            continue;
                        }
                        if (!to.equals(rel)) log.line("log_renamed", to.substring(to.lastIndexOf('/') + 1));
                        rel = to;
                    }
                    String[] parts = rel.split("/", -1);
                    if (parts.length > 1 && parts[1].equalsIgnoreCase("STM")) parts[1] = "NSW";
                    rel = String.join("/", parts);
                    if (rel.contains(" ")) {
                        rel = rel.replace(' ', '_');
                        log.line("log_space");
                    }
                    String low = rel.toLowerCase(Locale.ROOT);
                    File staged = new File(staging, entries.size() + ".bin");
                    boolean mdf2 = MDF2.matcher(low).find();
                    if (low.endsWith(".tex.28")) {
                        log.line("log_texture", i, total, rel);
                        write(staged, Tex.pcToSwitch(Files.readAllBytes(f.toPath()), o.maxDim));
                        entries.add(new Pak.Entry(rel, staged));
                    } else if (mdf2) {
                        byte[] data = sanitizeMdf2Spaces(Files.readAllBytes(f.toPath()));
                        if (remap != null) data = cross != null ? patchMdf2Cross(data, cross) : patchMdf2Paths(data, sid, did);
                        log.line("log_copy", i, total, rel);
                        write(staged, data);
                        entries.add(new Pak.Entry(rel, staged));
                    } else {
                        log.line("log_copy", i, total, rel);
                        entries.add(new Pak.Entry(rel, f));  // (as it is: no copy)
                    }
                }
                progress.at(total, total);
                Pak.write(entries, out);
                log.line("log_done", out.getName(), entries.size());
                return entries.size();
            } finally {
                deleteTree(staging);
            }
        }
    }

    // ---- weapons ----

    static final Pattern WEAPON_DIR = Pattern.compile("^([A-Za-z_]+)(\\d{3})$");
    static final Pattern MESH_OR_MDF2 = Pattern.compile("\\.(mesh|mdf2)\\.");
    static final Pattern MDF2 = Pattern.compile("\\.mdf2\\.\\d+$");

    /** Types whose folder naming is checked for cross-type moves: name -> {type folder, model prefix, main mesh prefix} */
    public static final Map<String, String[]> CROSS_TYPES = new LinkedHashMap<>();
    static final Map<String, String> CROSS_BY_DIR = new HashMap<>();

    static {
        CROSS_TYPES.put("Great Sword", new String[] {"GreatSword", "G_Swd", "G_Swd"});
        CROSS_TYPES.put("Long Sword", new String[] {"LongSword", "L_Swd", "LS_Swd"});
        CROSS_TYPES.put("Charge Blade", new String[] {"ChargeAxe", "C_Axe", "CA_Swd"});
        for (Map.Entry<String, String[]> e : CROSS_TYPES.entrySet()) CROSS_BY_DIR.put(e.getValue()[0], e.getKey());
    }

    /** Can a mod of this weapon folder type become a weapon of that type name (other than its own)? */
    public static boolean crossSupported(String srcFolderType, String dstTypeName) {
        return CROSS_BY_DIR.containsKey(srcFolderType) && CROSS_TYPES.containsKey(dstTypeName);
    }

    static Set<WeaponDir> findWeaponIds(List<String> rels) {
        Set<WeaponDir> found = new LinkedHashSet<>();
        for (String r : rels) {
            String[] parts = split(r);
            if (parts.length >= 6 && parts[2].equalsIgnoreCase("weapon")) {
                Matcher m = WEAPON_DIR.matcher(parts[4]);
                if (m.matches() && MESH_OR_MDF2.matcher(parts[parts.length - 1].toLowerCase(Locale.ROOT)).find())
                    found.add(new WeaponDir(parts[3], m.group(1), m.group(2)));
            }
        }
        return found;
    }

    static String zfill3(String s) {
        String t = s.trim();
        while (t.length() < 3) t = "0" + t;
        return t;
    }

    static Map<String, String> planRetarget(List<String> rels, String dstId, String srcId, boolean dropPrefab, String[] srcOut) {
        dstId = zfill3(dstId);
        if (!dstId.matches("\\d{3}")) throw new PortException("err_dst_id");
        Set<WeaponDir> ids = findWeaponIds(rels);
        if (srcId != null && !srcId.trim().isEmpty()) {
            String s = zfill3(srcId);
            ids.removeIf(w -> !w.id.equals(s));
        }
        if (ids.isEmpty()) throw new PortException("err_no_weapon_dir");
        Set<String> idSet = new LinkedHashSet<>();
        for (WeaponDir w : ids) idSet.add(w.id);
        if (idSet.size() > 1) {
            List<String> names = new ArrayList<>();
            for (WeaponDir w : ids) names.add(w.prefix + w.id);
            Collections.sort(names);
            throw new PortException("err_many_src_ids", String.join(", ", names));
        }
        String src = ids.iterator().next().id;
        Set<String> typeSet = new LinkedHashSet<>();
        for (WeaponDir w : ids) typeSet.add(w.type + "/" + w.prefix);
        if (typeSet.size() > 1) throw new PortException("err_many_types");
        srcOut[0] = src;
        Map<String, String> mapping = new LinkedHashMap<>();
        Map<String, String> seen = new HashMap<>();
        Pattern idPat = Pattern.compile("(?<!\\d)" + src + "(?!\\d)");
        for (String r : rels) {
            String[] parts = split(r);
            String nw = r;
            String[] low = lower(parts);
            if (dropPrefab && containsFirst(low, "prefab", 4) && low[low.length - 1].contains(".pfb.")) {
                mapping.put(r, null);
                continue;
            }
            if (parts.length >= 6 && low[2].equals("weapon") && WEAPON_DIR.matcher(parts[4]).matches() && parts[4].endsWith(src)) {
                parts[4] = parts[4].substring(0, parts[4].length() - 3) + dstId;
                parts[parts.length - 1] = idPat.matcher(parts[parts.length - 1]).replaceAll(dstId);
                nw = String.join("/", parts);
            }
            if (seen.containsKey(nw)) throw new PortException("err_name_clash", nw);
            seen.put(nw, r);
            mapping.put(r, nw);
        }
        return mapping;
    }

    static final class Cross {
        Map<String, String> mapping;
        String srcDir, dstDir, sid, did, stype, primary;
        boolean moveTex;
    }

    static Cross planCrossRetarget(List<String> rels, String dstDisplay, String dstId, Map<String, Long> sizes, String srcId,
                                   List<Object[]> notes) {
        dstId = zfill3(dstId);
        if (!dstId.matches("\\d{3}")) throw new PortException("err_dst_id");
        String[] t = CROSS_TYPES.get(dstDisplay);
        if (t == null) throw new PortException("err_cross_unsupported", dstDisplay, String.join(", ", CROSS_TYPES.keySet()));
        String dstDirType = t[0], dstPre = t[1], dstFile = t[2];
        Set<WeaponDir> ids = findWeaponIds(rels);
        if (srcId != null && !srcId.trim().isEmpty()) {
            String s = zfill3(srcId);
            ids.removeIf(w -> !w.id.equals(s));
        }
        if (ids.isEmpty()) throw new PortException("err_cross_no_std");
        if (ids.size() > 1) throw new PortException("err_cross_many");
        WeaponDir w = ids.iterator().next();
        String stype = w.type, sid = w.id, sdir = w.prefix + w.id;
        long bestSize = -1;
        String best = null;
        for (String r : rels) {
            String[] p = split(r);
            if (p.length == 6 && p[2].equalsIgnoreCase("weapon") && p[4].equals(sdir) && p[5].toLowerCase(Locale.ROOT).contains(".mesh.")) {
                long s = sizes.getOrDefault(r, 0L);
                // (Python's max over (size, path) tuples: the biggest, then the greatest path)
                if (s > bestSize || (s == bestSize && r.compareTo(best) > 0)) {
                    bestSize = s;
                    best = r;
                }
            }
        }
        if (best == null) throw new PortException("err_no_mesh");
        String[] bp = split(best);
        String primary = bp[bp.length - 1].split("\\.")[0];
        Map<String, String> mapping = new LinkedHashMap<>();
        Map<String, String> seen = new HashMap<>();
        String newDir = dstPre + dstId;
        boolean moveTex = ("weapon/" + dstDirType + "/" + newDir + "/").length() <= ("weapon/" + stype + "/" + sdir + "/").length();
        if (!moveTex) notes.add(new Object[] {"log_note_tex_kept"});
        Pattern idPat = Pattern.compile("(?<!\\d)" + Pattern.quote(sid) + "(?!\\d)");
        for (String r : rels) {
            String[] parts = split(r);
            String[] low = lower(parts);
            String nw = r;
            if (containsFirst(low, "prefab", 4) && low[low.length - 1].contains(".pfb.")) {
                mapping.put(r, null);
                continue;
            }
            if (parts.length >= 6 && low[2].equals("weapon") && parts[3].equals(stype) && parts[4].equals(sdir)) {
                String fname = parts[parts.length - 1];
                String stem = fname.split("\\.", -1)[0];
                String ext = fname.substring(stem.length());
                String nn;
                if (parts.length == 6 && stem.equals(primary) && MESH_OR_MDF2.matcher(fname.toLowerCase(Locale.ROOT)).find()) {
                    nn = dstFile + dstId + ext;
                } else if (ext.toLowerCase(Locale.ROOT).startsWith(".tex.")) {
                    if (!moveTex) {
                        seen.put(r, r);
                        mapping.put(r, r);
                        continue;
                    }
                    nn = idPat.matcher(fname).replaceAll(dstId);
                } else {
                    notes.add(new Object[] {"log_note_dropped", String.join("/", java.util.Arrays.copyOfRange(parts, 4, parts.length))});
                    mapping.put(r, null);
                    continue;
                }
                List<String> np = new ArrayList<>(java.util.Arrays.asList(parts).subList(0, 3));
                np.add(dstDirType);
                np.add(newDir);
                np.addAll(java.util.Arrays.asList(parts).subList(5, parts.length - 1));
                np.add(nn);
                nw = String.join("/", np);
            }
            if (seen.containsKey(nw)) throw new PortException("err_name_clash", nw);
            seen.put(nw, r);
            mapping.put(r, nw);
        }
        Cross c = new Cross();
        c.mapping = mapping;
        c.srcDir = "weapon/" + stype + "/" + sdir + "/";
        c.dstDir = "weapon/" + dstDirType + "/" + newDir + "/";
        c.sid = sid;
        c.did = dstId;
        c.stype = stype;
        c.primary = primary;
        c.moveTex = moveTex;
        return c;
    }

    // ---- UTF-16 strings in binary files ----

    /** Runs of at least minChars printable ASCII characters as UTF-16LE in data, each replaced with fix(text) */
    static byte[] subUtf16(byte[] data, int minChars, Function<String, byte[]> fix) {
        String s = new String(data, StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("(?:[\\x20-\\x7e]\\x00){" + minChars + ",}").matcher(s);
        java.io.ByteArrayOutputStream out = null;
        int last = 0;
        while (m.find()) {
            byte[] old = java.util.Arrays.copyOfRange(data, m.start(), m.end());
            byte[] nw = fix.apply(new String(old, StandardCharsets.UTF_16LE));
            if (nw == null) continue;
            if (out == null) out = new java.io.ByteArrayOutputStream(data.length);
            out.write(data, last, m.start() - last);
            out.write(nw, 0, nw.length);
            last = m.end();
        }
        if (out == null) return data;
        out.write(data, last, data.length - last);
        return out.toByteArray();
    }

    static byte[] utf16(String s) { return s.getBytes(StandardCharsets.UTF_16LE); }

    static final Pattern TEXTURE_PATH = Pattern.compile("\\.(tex|mesh|mdf2|mmtr)$", Pattern.CASE_INSENSITIVE);

    /** Spaces in material paths to "_", PC backslashes to "/" (same length): the game doesn't find folders with spaces */
    static byte[] sanitizeMdf2Spaces(byte[] data) {
        return subUtf16(data, 4, t -> {
            if ((t.contains("/") || t.contains("\\")) && TEXTURE_PATH.matcher(t).find() && (t.contains(" ") || t.contains("\\")))
                return utf16(t.replace(' ', '_').replace('\\', '/'));
            return null;
        });
    }

    /** The model number in texture paths inside the model's own folder (same length: 3 digits for 3) */
    static byte[] patchMdf2Paths(byte[] data, String srcId, String dstId) {
        Pattern pat = Pattern.compile("(?<!\\d)" + Pattern.quote(srcId) + "(?!\\d)");
        return subUtf16(data, 4, txt -> {
            if (!txt.toLowerCase(Locale.ROOT).contains("weapon/")) return null;
            String[] parts = txt.split("/", -1);
            boolean inModel = false;
            for (int i = 0; i < parts.length - 1; i++)
                if (WEAPON_DIR.matcher(parts[i]).matches() && parts[i].endsWith(srcId)) inModel = true;
            if (!inModel) return null;  // (a mod's own texture folder stays where it is)
            List<String> out = new ArrayList<>();
            for (int i = 0; i < parts.length - 1; i++)
                out.add(WEAPON_DIR.matcher(parts[i]).matches() && parts[i].endsWith(srcId) ? pat.matcher(parts[i]).replaceAll(dstId)
                                                                                         : parts[i]);
            out.add(pat.matcher(parts[parts.length - 1]).replaceAll(dstId));
            return utf16(String.join("/", out));
        });
    }

    static byte[] patchMdf2Cross(byte[] data, Cross info) {
        if (!info.moveTex) return data;
        Pattern pat = Pattern.compile("(?<!\\d)" + Pattern.quote(info.sid) + "(?!\\d)");
        String sd = info.srcDir, dd = info.dstDir;
        return subUtf16(data, 4, txt -> {
            if (!txt.toLowerCase(Locale.ROOT).startsWith(sd.toLowerCase(Locale.ROOT))) return null;
            String[] parts = txt.substring(sd.length()).split("/", -1);
            parts[parts.length - 1] = pat.matcher(parts[parts.length - 1]).replaceAll(info.did);
            byte[] nw = utf16(dd + String.join("/", parts));
            int oldLen = txt.length() * 2;
            if (nw.length > oldLen) throw new PortException("err_mdf2_tex_too_long", txt);
            return java.util.Arrays.copyOf(nw, oldLen);  // (padded with zeros)
        });
    }

    // ---- prefabs ----

    static boolean isPrefab(String rel) {
        String[] low = lower(split(rel));
        return containsFirst(low, "prefab", 4) && low[low.length - 1].contains(".pfb.");
    }

    /**
     * Mods that put a model in a folder of their own (weapon/InsectGlaive/I_Glajgb/I_Gla078.mesh) point the game there
     * with a PC prefab, which doesn't work on the Switch: the model moves to the standard folder its prefab is named
     * for (I_Gla078.pfb -> weapon/InsectGlaive/I_Gla078/I_Gla078.*, f_body302.pfb -> player/mod/f/pl302/f_body302.*).
     */
    static Map<String, String> prefabRedirects(Map<String, byte[]> prefabs, List<String> modRels) {
        Map<String, String> lowmap = new LinkedHashMap<>();
        for (String r : modRels) lowmap.put(r.toLowerCase(Locale.ROOT), r);
        Map<String, String> mapping = new LinkedHashMap<>();
        Pattern strings = Pattern.compile("(?:[\\x20-\\x7e]\\x00){5,}");
        List<String> keys = new ArrayList<>(prefabs.keySet());
        Collections.sort(keys);
        for (String rel : keys) {
            byte[] data = prefabs.get(rel);
            String[] parts = rel.split("/", -1);
            String[] low = lower(parts);
            int k = -1;
            for (int i = 0; i < Math.min(4, low.length); i++) if (low[i].equals("prefab")) { k = i; break; }
            if (k < 0) continue;
            String[] after = java.util.Arrays.copyOfRange(parts, k + 1, parts.length);
            if (after.length < 2) continue;
            String stem = after[after.length - 1].split("\\.", -1)[0];
            String std;
            if (after[0].equalsIgnoreCase("weapon") && after.length >= 3) {
                std = parts[0] + "/" + parts[1] + "/weapon/" + after[1] + "/" + stem;
            } else {
                List<String> s = new ArrayList<>(java.util.Arrays.asList(parts).subList(0, k));
                s.addAll(java.util.Arrays.asList(after).subList(0, after.length - 1));
                std = String.join("/", s);
            }
            String customDir = null, customName = null;
            Matcher m = strings.matcher(new String(data, StandardCharsets.ISO_8859_1));
            while (m.find()) {
                String t = new String(data, m.start(), m.end() - m.start(), StandardCharsets.UTF_16LE);
                if (!t.toLowerCase(Locale.ROOT).endsWith(".mesh") || !t.contains("/")) continue;
                int slash = t.lastIndexOf('/');
                String d = t.substring(0, slash), name = t.substring(slash + 1);
                String lastDir = d.substring(d.lastIndexOf('/') + 1);
                String base = name.substring(0, name.length() - 5);
                boolean standard = WEAPON_DIR.matcher(lastDir).matches() && lastDir.length() >= 3
                        && base.endsWith(lastDir.substring(lastDir.length() - 3));
                if (standard) continue;
                customDir = parts[0] + "/" + parts[1] + "/" + d + "/";
                customName = base;
                break;
            }
            if (customDir == null) continue;
            String prefix = (customDir + customName + ".").toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : lowmap.entrySet()) {
                if (e.getKey().startsWith(prefix)) {
                    String orig = e.getValue();
                    String ext = orig.substring(customDir.length() + customName.length());
                    mapping.put(orig, std + "/" + stem + ext);
                }
            }
        }
        return mapping;
    }

    // ---- files ----

    static String[] split(String rel) { return rel.replace('\\', '/').split("/", -1); }

    static String[] lower(String[] parts) {
        String[] out = new String[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = parts[i].toLowerCase(Locale.ROOT);
        return out;
    }

    static boolean containsFirst(String[] parts, String what, int n) {
        for (int i = 0; i < Math.min(n, parts.length); i++) if (parts[i].equals(what)) return true;
        return false;
    }

    static String labels(List<String> l) {
        List<String> out = new ArrayList<>();
        for (String s : l) out.add(s.isEmpty() ? "." : s);
        return out.isEmpty() ? "-" : String.join(", ", out);
    }

    static void findNatives(File dir, List<File> out, int depth) {
        if (depth > 32) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (!k.isDirectory()) continue;
            if (k.getName().equals("natives")) out.add(k);  // (not into it: options inside aren't looked for there)
            else findNatives(k, out, depth + 1);
        }
    }

    static void walkFiles(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) walkFiles(k, out);
            else out.add(k);
        }
    }

    static int countFiles(File dir) {
        List<File> l = new ArrayList<>();
        walkFiles(dir, l);
        return l.size();
    }

    static String relative(File base, File f) {
        String b = base.getAbsolutePath(), p = f.getAbsolutePath();
        if (p.equals(b)) return ".";
        if (!b.endsWith(File.separator)) b += File.separator;
        return (p.startsWith(b) ? p.substring(b.length()) : p).replace(File.separatorChar, '/');
    }

    static void write(File f, byte[] data) throws IOException {
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
    }

    public static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
