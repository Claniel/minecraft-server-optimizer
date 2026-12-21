package io.github.claniel.optimizer.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Plain Java values (null, Boolean, Long, Double, String, List, Map) shared by
 * the JSON data, the YAML configs and server.properties, and the rules to
 * compare and print them.
 */
public final class Values {
    private Values() {
    }

    /** Turns a Gson tree into plain Java values. Whole numbers become Long, others Double. */
    public static Object fromJson(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isBoolean()) {
                return p.getAsBoolean();
            }
            if (p.isNumber()) {
                BigDecimal d = p.getAsBigDecimal();
                String raw = p.getAsString();
                if (!raw.contains(".") && !raw.contains("e") && !raw.contains("E")) {
                    try {
                        return d.longValueExact();
                    } catch (ArithmeticException ignored) {
                        return d.doubleValue();
                    }
                }
                return d.doubleValue();
            }
            return p.getAsString();
        }
        if (e.isJsonArray()) {
            List<Object> out = new ArrayList<>();
            for (JsonElement x : (JsonArray) e) {
                out.add(fromJson(x));
            }
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> en : ((JsonObject) e).entrySet()) {
            out.put(en.getKey(), fromJson(en.getValue()));
        }
        return out;
    }

    /** Reads a server.properties string as the type the guide data uses. */
    public static Object fromProperty(String raw, String type) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        try {
            switch (type) {
                case "int":
                    return Long.parseLong(s);
                case "float":
                    return Double.parseDouble(s);
                case "bool":
                    if (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false")) {
                        return Boolean.parseBoolean(s);
                    }
                    return s;
                default:
                    return s;
            }
        } catch (NumberFormatException e) {
            return s;
        }
    }

    /**
     * True when two values mean the same setting value: numbers by value,
     * strings without case (enum names), maps when every key of {@code want}
     * has the same value in {@code have}.
     */
    public static boolean same(Object have, Object want) {
        if (have == null || want == null) {
            return have == want;
        }
        if (have instanceof Number a && want instanceof Number b) {
            return Math.abs(a.doubleValue() - b.doubleValue()) < 1e-9;
        }
        if (have instanceof Number a && want instanceof String s) {
            return numberString(s) != null && Math.abs(a.doubleValue() - numberString(s)) < 1e-9;
        }
        if (have instanceof String s && want instanceof Number b) {
            return numberString(s) != null && Math.abs(numberString(s) - b.doubleValue()) < 1e-9;
        }
        if (have instanceof Boolean || want instanceof Boolean) {
            return String.valueOf(have).equalsIgnoreCase(String.valueOf(want));
        }
        if (have instanceof String a && want instanceof String b) {
            return a.trim().equalsIgnoreCase(b.trim());
        }
        if (have instanceof Map<?, ?> a && want instanceof Map<?, ?> b) {
            for (Map.Entry<?, ?> en : b.entrySet()) {
                if (!a.containsKey(en.getKey()) || !same(a.get(en.getKey()), en.getValue())) {
                    return false;
                }
            }
            return true;
        }
        if (have instanceof List<?> a && want instanceof List<?> b) {
            if (a.size() != b.size()) {
                return false;
            }
            for (int i = 0; i < a.size(); i++) {
                if (!same(a.get(i), b.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return Objects.equals(have, want);
    }

    private static Double numberString(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Double number(Object v) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s) {
            return numberString(s);
        }
        return null;
    }

    /** Short human form: 2.5, true, VANILLA, soft 28, hard 96. */
    public static String show(Object v) {
        if (v == null) {
            return "not set";
        }
        if (v instanceof Double d) {
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                return String.valueOf(d.longValue()) + ".0";
            }
            return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
        }
        if (v instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<?, ?> en : m.entrySet()) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(en.getKey()).append(' ').append(show(en.getValue()));
            }
            return sb.toString();
        }
        if (v instanceof List<?> l) {
            List<String> parts = new ArrayList<>();
            for (Object o : l) {
                parts.add(show(o));
            }
            return "[" + String.join(", ", parts) + "]";
        }
        return String.valueOf(v);
    }

    /** The scalar as it is written into a YAML or properties file for a setting of {@code type}. */
    public static String scalarText(Object v, String type) {
        if (v instanceof Boolean b) {
            return b ? "true" : "false";
        }
        if (v instanceof Number n) {
            if ("float".equals(type)) {
                double d = n.doubleValue();
                if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                    return (long) d + ".0";
                }
                return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
            }
            if (n instanceof Double d && d != Math.rint(d)) {
                return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
            }
            return String.valueOf(n.longValue());
        }
        return String.valueOf(v);
    }

    public static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
