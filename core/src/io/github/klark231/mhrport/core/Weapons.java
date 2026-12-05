package io.github.klark231.mhrport.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * MH Rise / Sunbreak weapons by model number (weapons.txt: "@Type|enum prefix|Weapon ID base", then
 * "enum|model|name" rows). A model number is what a layered weapon's files are named for (Lan105).
 * Names in other languages come from weapon_names.txt ({@link #loadNames}); English is the fallback.
 */
public final class Weapons {
    public static final class Type {
        public final String name;    // "Great Sword"
        public final String prefix;  // "W_GreatSword"
        public final int base;       // Weapon ID base
        public final List<Model> models = new ArrayList<>();

        Type(String name, String prefix, int base) {
            this.name = name;
            this.prefix = prefix;
            this.base = base;
        }

        /** The folder its models are in: weapon/<folder>/ */
        public String folder() { return prefix.startsWith("W_") ? prefix.substring(2) : prefix; }
    }

    public static final class Model {
        public final String type;
        public final String number;  // "105"
        public final List<String> names = new ArrayList<>();
        public final List<String> ids = new ArrayList<>();  // Weapon IDs, hex
        /** names in the app's language, same order as names (English where there's no translation) */
        public final List<String> labels = new ArrayList<>();
        final List<Integer> enums = new ArrayList<>();
        String search = "";

        Model(String type, String number) {
            this.type = type;
            this.number = number;
        }

        /**
         * Defender / Champion / Guardian models looked impossible to replace in tests (Great Sword 088, Dual Blades
         * 085); 060 is the exception.
         */
        public boolean doubtful() {
            if (number.equals("060")) return false;
            for (String n : names)
                if (n.startsWith("Defender ") || n.startsWith("Champion ") || n.startsWith("Guardian ")) return true;
            return false;
        }

        /** Name, model number or weapon ID, in English or the app's language, accents ignored */
        public boolean matches(String query) {
            String raw = query.toLowerCase(Locale.ROOT).trim();
            if (raw.isEmpty()) return true;
            String a = ascii(raw).trim();
            return search.contains(raw) || (!a.isEmpty() && search.contains(a));
        }
    }

    public final List<Type> types = new ArrayList<>();

    public static Weapons load(InputStream in) throws IOException {
        Weapons w = new Weapons();
        Map<String, Model> byNumber = null;
        Type type = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] f = line.split("\\|", 3);
                if (line.startsWith("@")) {
                    if (type != null) type.models.addAll(byNumber.values());
                    type = new Type(f[0].substring(1), f[1], Integer.parseUnsignedInt(f[2], 16));
                    w.types.add(type);
                    byNumber = new TreeMap<>();
                    continue;
                }
                if (type == null || f.length < 3) continue;
                int e = Integer.parseInt(f[0]);
                final Type t = type;
                Model m = byNumber.computeIfAbsent(f[1], k -> new Model(t.name, k));
                m.names.add(f[2]);
                m.labels.add(f[2]);
                m.enums.add(e);
                m.ids.add(String.format(Locale.ROOT, "%08X", t.base + e));
            }
        }
        if (type != null) type.models.addAll(byNumber.values());
        w.index();
        return w;
    }

    private void index() {
        for (Type t : types)
            for (Model m : t.models) {
                StringBuilder s = new StringBuilder(m.number).append(' ').append(t.folder());
                for (String n : m.names) s.append(' ').append(ascii(n));
                for (String n : m.labels) s.append(' ').append(n).append(' ').append(ascii(n));
                for (String id : m.ids) s.append(' ').append(id);
                m.search = s.toString().toLowerCase(Locale.ROOT);
            }
    }

    /** Back to the English names */
    public void clearNames() {
        for (Type t : types)
            for (Model m : t.models)
                for (int i = 0; i < m.names.size(); i++) m.labels.set(i, m.names.get(i));
        index();
    }

    /**
     * Translated names (weapon_names.txt: "@Folder", then "enum TAB name TAB name..." rows, one column per language).
     * column: which language column to use; empty cells keep the English name.
     */
    public void loadNames(InputStream in, int column) throws IOException {
        Map<String, Map<Integer, String>> byFolder = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<Integer, String> cur = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.startsWith("@")) {
                    cur = byFolder.computeIfAbsent(line.substring(1).trim(), k -> new TreeMap<>());
                    continue;
                }
                String[] f = line.split("\t", -1);
                if (cur == null || f.length <= column + 1) continue;
                String name = f[column + 1].trim();
                try {
                    if (!name.isEmpty()) cur.put(Integer.parseInt(f[0].trim()), name);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (Type t : types) {
            Map<Integer, String> names = byFolder.get(t.folder());
            for (Model m : t.models)
                for (int i = 0; i < m.enums.size(); i++) {
                    String n = names == null ? null : names.get(m.enums.get(i));
                    m.labels.set(i, n != null ? n : m.names.get(i));
                }
        }
        index();
    }

    public Type type(String name) {
        for (Type t : types) if (t.name.equals(name)) return t;
        return null;
    }

    /** The type a mod's weapon/<folder>/ is ("GreatSword" -> Great Sword), null if unknown */
    public Type byFolder(String folder) {
        for (Type t : types) if (t.folder().equalsIgnoreCase(folder)) return t;
        return null;
    }

    public Model model(String typeName, String number) {
        Type t = type(typeName);
        if (t == null) return null;
        for (Model m : t.models) if (m.number.equals(number)) return m;
        return null;
    }

    public List<Model> search(String typeName, String query) {
        Type t = type(typeName);
        if (t == null) return Collections.emptyList();
        List<Model> out = new ArrayList<>();
        for (Model m : t.models) if (m.matches(query)) out.add(m);
        return out;
    }

    /** Accents off, for searching ("Kjárr" -> "Kjarr") */
    public static String ascii(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("[^\\x00-\\x7F]", "");
    }

}
