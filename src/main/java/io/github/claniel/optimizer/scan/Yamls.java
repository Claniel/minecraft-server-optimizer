package io.github.claniel.optimizer.scan;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Safe YAML reading (no custom tags) and dotted path lookups. */
public final class Yamls {
    private Yamls() {
    }

    private static Yaml yaml() {
        LoaderOptions o = new LoaderOptions();
        o.setCodePointLimit(32 * 1024 * 1024);
        o.setAllowDuplicateKeys(true);
        return new Yaml(new SafeConstructor(o));
    }

    /** Parses a YAML document into plain maps with text keys. An empty file gives an empty map. */
    public static Map<String, Object> load(String text) {
        Object o = yaml().load(text.startsWith("\uFEFF") ? text.substring(1) : text);
        if (o == null) {
            return new LinkedHashMap<>();
        }
        if (!(o instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("the top level is not a map");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) normalize(o);
        return m;
    }

    private static Object normalize(Object o) {
        if (o instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(String.valueOf(e.getKey()), normalize(e.getValue()));
            }
            return out;
        }
        if (o instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object x : l) {
                out.add(normalize(x));
            }
            return out;
        }
        if (o instanceof Integer i) {
            return i.longValue();
        }
        if (o instanceof java.math.BigInteger b) {
            return b.doubleValue();
        }
        if (o instanceof Float f) {
            return f.doubleValue();
        }
        return o;
    }

    /** The value at a dotted path, or null when any part is missing. */
    public static Object get(Map<String, Object> tree, String dotted) {
        return get(tree, List.of(dotted.split("\\.")));
    }

    public static Object get(Map<String, Object> tree, List<String> path) {
        Object cur = tree;
        for (String key : path) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(key)) {
                return null;
            }
            cur = m.get(key);
        }
        return cur;
    }

    public static boolean has(Map<String, Object> tree, List<String> path) {
        Object cur = tree;
        for (String key : path) {
            if (!(cur instanceof Map<?, ?> m) || !m.containsKey(key)) {
                return false;
            }
            cur = m.get(key);
        }
        return true;
    }

    /** Every leaf (non map value) by its path, joined with a separator that cannot appear in keys. */
    public static Map<String, Object> flatten(Map<String, Object> tree) {
        Map<String, Object> out = new TreeMap<>();
        flatten("", tree, out);
        return out;
    }

    private static void flatten(String prefix, Object node, Map<String, Object> out) {
        if (node instanceof Map<?, ?> m && !m.isEmpty()) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                flatten(prefix.isEmpty() ? String.valueOf(e.getKey()) : prefix + "\u0000" + e.getKey(), e.getValue(), out);
            }
        } else {
            out.put(prefix, node instanceof Map<?, ?> ? Map.of() : node);
        }
    }

    public static String joinKey(List<String> path) {
        return String.join("\u0000", path);
    }
}
