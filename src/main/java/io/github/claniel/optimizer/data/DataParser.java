package io.github.claniel.optimizer.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads and checks recommendations.json, plugin-profiles.json and the
 * optional benchmark summary.json.
 *
 * <p>The checks follow the published JSON schemas. schema_version must be 1.
 * Per the schema, new optional fields may appear without a version change,
 * so unknown fields are ignored. A setting for a file this plugin does not
 * know is skipped with a warning. Anything structurally wrong rejects the
 * whole document, so a broken download never replaces good data.
 */
public final class DataParser {
    public static final int SCHEMA_VERSION = 1;

    static final Set<String> FILES = Set.of("server.properties", "bukkit.yml", "spigot.yml",
            "config/paper-global.yml", "config/paper-world-defaults.yml", "purpur.yml",
            "config/leaf-global.yml", "config/gale-global.yml", "config/gale-world-defaults.yml");
    static final Set<String> TYPES = Set.of("int", "float", "bool", "string", "enum", "map");
    static final Set<String> IMPACTS = Set.of("none", "low", "medium", "high");
    static final Set<String> PLAYSTYLES = Set.of("survival", "smp", "minigames", "farms");
    static final Set<String> VERDICTS = Set.of("lower", "higher", "within noise", "not enough runs");
    static final Set<String> STATUS = Set.of("maintained", "unmaintained", "unknown");
    private static final Pattern ID = Pattern.compile("^[a-z0-9-]+$");

    private DataParser() {
    }

    /** Thrown when a document does not match the schema. */
    public static final class DataException extends Exception {
        public DataException(String message) {
            super(message);
        }
    }

    /** Parsed settings plus the document's top level facts. */
    public record Recommendations(List<Setting> settings, String homepage, String benchmarksGeneratedAt,
                                  List<String> warnings) {
    }

    /** Parsed plugin profiles. */
    public record Profiles(List<PluginProfile> plugins, String updated) {
    }

    /** The JVM overhead the benchmark measured, or empty. */
    public record JvmOverhead(Map<String, Integer> mb, String measured, Map<String, String> effect) {
        public static final JvmOverhead NONE = new JvmOverhead(Map.of(), null, Map.of());
    }

    private static JsonObject root(String json, String what) throws DataException {
        JsonElement e;
        try {
            e = JsonParser.parseString(json);
        } catch (RuntimeException ex) {
            throw new DataException(what + " is not valid JSON: " + ex.getMessage());
        }
        if (!e.isJsonObject()) {
            throw new DataException(what + " is not a JSON object");
        }
        JsonObject o = e.getAsJsonObject();
        JsonElement v = o.get("schema_version");
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) {
            throw new DataException(what + " has no schema_version");
        }
        if (v.getAsDouble() != SCHEMA_VERSION) {
            throw new DataException(what + " has schema_version " + v.getAsString() + ", this plugin reads version "
                    + SCHEMA_VERSION + ". Update the plugin to use newer data.");
        }
        return o;
    }

    public static Recommendations recommendations(String json) throws DataException {
        JsonObject o = root(json, "recommendations.json");
        JsonArray arr = array(o, "settings", "recommendations.json");
        if (arr.isEmpty()) {
            throw new DataException("recommendations.json has no settings");
        }
        List<Setting> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> ids = new java.util.HashSet<>();
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) {
                throw new DataException("a setting is not an object");
            }
            JsonObject s = el.getAsJsonObject();
            String id = str(s, "id", "setting");
            String where = "setting " + id;
            if (!ID.matcher(id).matches()) {
                throw new DataException(where + ": bad id");
            }
            if (!ids.add(id)) {
                throw new DataException(where + ": duplicate id");
            }
            String file = str(s, "file", where);
            String path = str(s, "path", where);
            List<String> software = strings(array(s, "software", where), where + " software");
            if (software.isEmpty()) {
                throw new DataException(where + ": software is empty");
            }
            String type = str(s, "type", where);
            if (!s.has("default")) {
                throw new DataException(where + ": no default");
            }
            JsonObject rec = obj(s, "recommended", where);
            String impact = str(s, "gameplay_impact", where);
            String summary = str(s, "summary", where);
            if (summary.length() < 20) {
                throw new DataException(where + ": summary is too short");
            }
            List<String> sources = strings(array(s, "sources", where), where + " sources");
            if (sources.isEmpty()) {
                throw new DataException(where + ": no sources");
            }
            for (String src : sources) {
                if (!src.startsWith("https://") && !src.startsWith("http://")) {
                    throw new DataException(where + ": source is not a URL");
                }
            }
            boolean benchmarked = !array(s, "measured_by", where).isEmpty();
            if (!FILES.contains(file)) {
                warnings.add(where + " is for " + file + ", which this version does not read; skipped");
                continue;
            }
            if (!TYPES.contains(type) || !IMPACTS.contains(impact)) {
                warnings.add(where + " has an unknown type or gameplay impact; skipped");
                continue;
            }
            Object value = rec.has("value") ? Values.fromJson(rec.get("value")) : null;
            Double min = rec.has("min") ? num(rec.get("min"), where + " min") : null;
            Double max = rec.has("max") ? num(rec.get("max"), where + " max") : null;
            String text = rec.has("text") ? rec.get("text").getAsString() : null;

            Map<String, Object> byPlaystyle = null;
            if (s.has("by_playstyle") && !s.get("by_playstyle").isJsonNull()) {
                JsonObject bp = obj(s, "by_playstyle", where);
                byPlaystyle = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> en : bp.entrySet()) {
                    if (!PLAYSTYLES.contains(en.getKey())) {
                        throw new DataException(where + ": unknown playstyle " + en.getKey());
                    }
                    byPlaystyle.put(en.getKey(), Values.fromJson(en.getValue()));
                }
            }
            List<Setting.PlayerStep> byPlayers = null;
            if (s.has("by_players") && !s.get("by_players").isJsonNull()) {
                byPlayers = new ArrayList<>();
                for (JsonElement st : array(s, "by_players", where)) {
                    JsonObject so = asObj(st, where + " by_players");
                    if (!so.has("max") || !so.has("value")) {
                        throw new DataException(where + ": by_players needs max and value");
                    }
                    byPlayers.add(new Setting.PlayerStep(so.get("max").getAsLong(), Values.fromJson(so.get("value"))));
                }
            }
            List<Setting.Measurement> measured = new ArrayList<>();
            if (s.has("measured") && !s.get("measured").isJsonNull()) {
                for (JsonElement me : array(s, "measured", where)) {
                    JsonObject m = asObj(me, where + " measured");
                    String verdict = str(m, "verdict", where + " measured");
                    if (!VERDICTS.contains(verdict)) {
                        throw new DataException(where + ": unknown verdict " + verdict);
                    }
                    measured.add(new Setting.Measurement(str(m, "minecraft", where), optStr(m, "software"),
                            str(m, "group", where), str(m, "variant", where), optStr(m, "label"),
                            str(m, "metric", where), optNum(m, "baseline_mean"), optNum(m, "mean"),
                            optNum(m, "change_pct"), optNum(m, "p"),
                            m.has("runs") && !m.get("runs").isJsonNull() ? m.get("runs").getAsInt() : null,
                            verdict, optStr(m, "measured")));
                }
            }
            out.add(new Setting(id, file, path, software, type, Values.fromJson(s.get("default")), value, min, max,
                    text, byPlaystyle, byPlayers, impact, summary, optStr(s, "page"),
                    Collections.unmodifiableList(measured), benchmarked, sources));
        }
        String homepage = optStr(o, "homepage");
        if (homepage == null || !homepage.startsWith("https://")) {
            homepage = "https://claniel.github.io/minecraft-server-optimization/";
        }
        return new Recommendations(Collections.unmodifiableList(out), homepage, optStr(o, "benchmarks_generated_at"),
                warnings);
    }

    public static Profiles profiles(String json) throws DataException {
        JsonObject o = root(json, "plugin-profiles.json");
        JsonArray arr = array(o, "plugins", "plugin-profiles.json");
        List<PluginProfile> out = new ArrayList<>();
        for (JsonElement el : arr) {
            JsonObject p = asObj(el, "plugin");
            String id = str(p, "id", "plugin");
            String where = "plugin " + id;
            if (!ID.matcher(id).matches()) {
                throw new DataException(where + ": bad id");
            }
            List<String> jars = strings(array(p, "jar_names", where), where + " jar_names");
            if (jars.isEmpty()) {
                throw new DataException(where + ": jar_names is empty");
            }
            String status = str(p, "status", where);
            if (!STATUS.contains(status)) {
                throw new DataException(where + ": unknown status " + status);
            }
            List<PluginProfile.PluginSetting> settings = new ArrayList<>();
            for (JsonElement se : array(p, "settings", where)) {
                JsonObject s = asObj(se, where + " setting");
                String impact = str(s, "gameplay_impact", where);
                if (!IMPACTS.contains(impact)) {
                    throw new DataException(where + ": unknown gameplay impact " + impact);
                }
                settings.add(new PluginProfile.PluginSetting(str(s, "file", where), str(s, "path", where),
                        s.has("default") ? Values.fromJson(s.get("default")) : null,
                        s.has("suggest") ? Values.fromJson(s.get("suggest")) : null,
                        str(s, "why", where), impact, str(s, "source", where)));
            }
            Object folia = p.has("folia_support") ? Values.fromJson(p.get("folia_support")) : "unknown";
            out.add(new PluginProfile(id, str(p, "name", where), jars, str(p, "category", where),
                    str(p, "homepage", where), str(p, "docs", where), status, optStr(p, "last_release"),
                    optStr(p, "latest_mc"), folia, optStr(p, "replaced_by"),
                    notes(array(p, "lag_sources", where), "what", where), Collections.unmodifiableList(settings),
                    notes(array(p, "tips", where), "text", where)));
        }
        return new Profiles(Collections.unmodifiableList(out), optStr(o, "updated"));
    }

    /**
     * Reads the memory the JVM used above the heap from the benchmark summary,
     * for the newest Minecraft version the jvm-flags test ran on. Lenient: an
     * unexpected shape gives {@link JvmOverhead#NONE}.
     */
    public static JvmOverhead jvmOverhead(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            JsonObject best = null;
            for (JsonElement g : o.getAsJsonArray("groups")) {
                JsonObject go = g.getAsJsonObject();
                if (!"jvm-flags".equals(optStr(go, "id"))) {
                    continue;
                }
                if (best == null || compareVersions(optStr(go, "minecraft"), optStr(best, "minecraft")) > 0) {
                    best = go;
                }
            }
            if (best == null) {
                return JvmOverhead.NONE;
            }
            Map<String, String> styles = Map.of("recommended", "aikar", "defaults", "defaults", "zgc", "zgc");
            Map<String, Integer> mb = new LinkedHashMap<>();
            Map<String, String> effect = new LinkedHashMap<>();
            String baseline = null;
            for (JsonElement v : best.getAsJsonArray("variants")) {
                JsonObject vo = v.getAsJsonObject();
                if (vo.has("baseline") && vo.get("baseline").getAsBoolean()) {
                    baseline = optStr(vo, "label");
                }
            }
            for (JsonElement v : best.getAsJsonArray("variants")) {
                JsonObject vo = v.getAsJsonObject();
                String style = styles.get(optStr(vo, "id"));
                if (style == null || !vo.has("stats")) {
                    continue;
                }
                if (vo.has("vs_baseline") && vo.get("vs_baseline").isJsonObject()
                        && vo.getAsJsonObject("vs_baseline").has("mspt_mean")) {
                    JsonObject c = vo.getAsJsonObject("vs_baseline").getAsJsonObject("mspt_mean");
                    String verdict = optStr(c, "verdict");
                    Double pct = optNum(c, "pct");
                    String vs = baseline == null ? "the baseline" : baseline;
                    if ("within noise".equals(verdict)) {
                        effect.put(style, "MSPT within noise vs " + vs);
                    } else if (pct != null && verdict != null && !"not enough runs".equals(verdict)) {
                        effect.put(style, String.format(java.util.Locale.ROOT, "MSPT %.1f%% %s than %s",
                                Math.abs(pct), verdict, vs));
                    }
                }
                JsonObject stats = vo.getAsJsonObject("stats");
                if (stats.has("rss_over_heap_mb")) {
                    double mean = stats.getAsJsonObject("rss_over_heap_mb").get("mean").getAsDouble();
                    if (mean > 0) {
                        mb.put(style, (int) (Math.ceil(mean / 32.0) * 32));
                    }
                }
            }
            String last = optStr(best, "last_run");
            String measured = (last == null ? "" : last.substring(0, Math.min(10, last.length())) + " ")
                    + "on Paper " + optStr(best, "minecraft");
            return mb.isEmpty() && effect.isEmpty() ? JvmOverhead.NONE : new JvmOverhead(mb, measured.trim(), effect);
        } catch (RuntimeException e) {
            return JvmOverhead.NONE;
        }
    }

    /** Compares "26.3", "1.21.11" and similar numerically, part by part. */
    public static int compareVersions(String a, String b) {
        if (a == null || b == null) {
            return a == null ? (b == null ? 0 : -1) : 1;
        }
        String[] x = a.split("[.-]");
        String[] y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? leadingInt(x[i]) : 0;
            int q = i < y.length ? leadingInt(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    private static int leadingInt(String s) {
        int n = 0;
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i)) && i < 9) {
            n = n * 10 + (s.charAt(i) - '0');
            i++;
        }
        return n;
    }

    private static List<PluginProfile.Note> notes(JsonArray arr, String textKey, String where) throws DataException {
        List<PluginProfile.Note> out = new ArrayList<>();
        for (JsonElement e : arr) {
            JsonObject n = asObj(e, where + " note");
            out.add(new PluginProfile.Note(str(n, textKey, where), str(n, "source", where)));
        }
        return Collections.unmodifiableList(out);
    }

    private static JsonObject asObj(JsonElement e, String where) throws DataException {
        if (e == null || !e.isJsonObject()) {
            throw new DataException(where + " is not an object");
        }
        return e.getAsJsonObject();
    }

    private static JsonObject obj(JsonObject o, String key, String where) throws DataException {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonObject()) {
            throw new DataException(where + ": " + key + " is missing or not an object");
        }
        return e.getAsJsonObject();
    }

    private static JsonArray array(JsonObject o, String key, String where) throws DataException {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonArray()) {
            throw new DataException(where + ": " + key + " is missing or not a list");
        }
        return e.getAsJsonArray();
    }

    private static String str(JsonObject o, String key, String where) throws DataException {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString() || e.getAsString().isEmpty()) {
            throw new DataException(where + ": " + key + " is missing or not text");
        }
        return e.getAsString();
    }

    private static String optStr(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e.getAsString();
    }

    private static Double optNum(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()
                ? null : e.getAsDouble();
    }

    private static Double num(JsonElement e, String where) throws DataException {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            throw new DataException(where + " is not a number");
        }
        return e.getAsDouble();
    }

    private static List<String> strings(JsonArray arr, String where) throws DataException {
        List<String> out = new ArrayList<>();
        for (JsonElement e : arr) {
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
                throw new DataException(where + " has a value that is not text");
            }
            out.add(e.getAsString());
        }
        return Collections.unmodifiableList(out);
    }
}
