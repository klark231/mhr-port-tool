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

        public boolean matches(String query) {
            String q = ascii(query).toLowerCase(Locale.ROOT).trim();
            return q.isEmpty() || search.contains(q);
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
                m.ids.add(String.format(Locale.ROOT, "%08X", t.base + e));
            }
        }
        if (type != null) type.models.addAll(byNumber.values());
        for (Type t : w.types)
            for (Model m : t.models) {
                StringBuilder s = new StringBuilder(m.number).append(' ').append(t.folder());
                for (String n : m.names) s.append(' ').append(ascii(n));
                for (String id : m.ids) s.append(' ').append(id);
                m.search = s.toString().toLowerCase(Locale.ROOT);
            }
        return w;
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
