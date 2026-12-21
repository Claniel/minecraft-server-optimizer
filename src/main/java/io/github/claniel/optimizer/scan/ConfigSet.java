package io.github.claniel.optimizer.scan;

import io.github.claniel.optimizer.data.Setting;
import io.github.claniel.optimizer.data.Values;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/** The server's config files as they are on disk right now, read only. */
public final class ConfigSet {
    /** One file: absent, broken (error), or parsed. */
    public record FileState(String logical, Path path, boolean present, String error,
                            Map<String, Object> yaml, Map<String, String> properties) {
        public boolean ok() {
            return present && error == null;
        }
    }

    /** A world and the folder it lives in. */
    public record WorldRef(String name, Path folder) {
    }

    private final ServerLayout layout;
    private final Map<String, FileState> files = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> paperWorlds = new LinkedHashMap<>();

    private ConfigSet(ServerLayout layout) {
        this.layout = layout;
    }

    public static ConfigSet read(ServerLayout layout, List<WorldRef> worlds) {
        ConfigSet set = new ConfigSet(layout);
        for (Map.Entry<String, Path> e : layout.files().entrySet()) {
            set.files.put(e.getKey(), readFile(e.getKey(), e.getValue()));
        }
        for (WorldRef w : worlds) {
            Path f = w.folder().resolve("paper-world.yml");
            if (Files.isRegularFile(f)) {
                FileState st = readFile(w.name() + "/paper-world.yml", f);
                if (st.ok()) {
                    set.paperWorlds.put(w.name(), st.yaml());
                }
            }
        }
        return set;
    }

    static FileState readFile(String logical, Path path) {
        if (!Files.isRegularFile(path)) {
            return new FileState(logical, path, false, null, null, null);
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            if (logical.endsWith(".properties")) {
                Properties p = new Properties();
                p.load(new ByteArrayInputStream(bytes));
                Map<String, String> m = new LinkedHashMap<>();
                for (String k : p.stringPropertyNames()) {
                    m.put(k, p.getProperty(k));
                }
                return new FileState(logical, path, true, null, null, m);
            }
            return new FileState(logical, path, true, null, Yamls.load(utf8(bytes)), null);
        } catch (IOException | RuntimeException e) {
            return new FileState(logical, path, true, e.getClass().getSimpleName() + ": " + e.getMessage(), null, null);
        }
    }

    /** Strict UTF-8 decoding, so a file in another encoding is reported instead of misread. */
    public static String utf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    public ServerLayout layout() {
        return layout;
    }

    public Map<String, FileState> files() {
        return files;
    }

    public FileState file(String logical) {
        return files.get(logical);
    }

    public boolean present(String logical) {
        FileState f = files.get(logical);
        return f != null && f.ok();
    }

    /** True when the setting's key exists in its file (the server wrote it, so it reads it). */
    public boolean has(Setting s) {
        FileState f = files.get(s.file());
        if (f == null || !f.ok()) {
            return false;
        }
        if (f.properties() != null) {
            return f.properties().containsKey(s.path());
        }
        return Yamls.has(f.yaml(), List.of(s.path().split("\\.")));
    }

    /** The current value of a setting in its file, typed like the guide data. Empty when absent. */
    public Optional<Object> value(Setting s) {
        FileState f = files.get(s.file());
        if (f == null || !f.ok() || !has(s)) {
            return Optional.empty();
        }
        if (f.properties() != null) {
            return Optional.ofNullable(Values.fromProperty(f.properties().get(s.path()), s.type()));
        }
        return Optional.ofNullable(Yamls.get(f.yaml(), s.path()));
    }

    public String property(String key) {
        FileState f = files.get("server.properties");
        return f == null || f.properties() == null ? null : f.properties().get(key);
    }

    public Object yaml(String logical, String dotted) {
        FileState f = files.get(logical);
        return f == null || f.yaml() == null ? null : Yamls.get(f.yaml(), dotted);
    }

    /** One per-world value that differs from the default section. */
    public record Override(String world, String where, Object value) {
    }

    /**
     * Worlds that set this setting themselves. spigot.yml and purpur.yml keep
     * them under world-settings.&lt;world&gt;; Paper in &lt;world&gt;/paper-world.yml.
     */
    public List<Override> overrides(Setting s) {
        List<Override> out = new ArrayList<>();
        String prefix = "world-settings.default.";
        if ((s.file().equals("spigot.yml") || s.file().equals("purpur.yml")) && s.path().startsWith(prefix)) {
            FileState f = files.get(s.file());
            if (f == null || !f.ok()) {
                return out;
            }
            Object ws = f.yaml().get("world-settings");
            if (ws instanceof Map<?, ?> m) {
                List<String> rest = List.of(s.path().substring(prefix.length()).split("\\."));
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    String world = String.valueOf(e.getKey());
                    if (world.equals("default") || !(e.getValue() instanceof Map<?, ?>)) {
                        continue;
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> w = (Map<String, Object>) e.getValue();
                    if (Yamls.has(w, rest)) {
                        out.add(new Override(world, s.file() + " world-settings." + world, Yamls.get(w, rest)));
                    }
                }
            }
        } else if (s.file().equals("config/paper-world-defaults.yml")) {
            for (Map.Entry<String, Map<String, Object>> e : paperWorlds.entrySet()) {
                List<String> path = List.of(s.path().split("\\."));
                if (Yamls.has(e.getValue(), path)) {
                    Object v = Yamls.get(e.getValue(), path);
                    if (!"default".equals(v)) {
                        out.add(new Override(e.getKey(), e.getKey() + "/paper-world.yml", v));
                    }
                }
            }
        }
        return out;
    }

    /** True when the server sits behind a BungeeCord or Velocity proxy. */
    public boolean behindProxy() {
        return Boolean.TRUE.equals(yaml("spigot.yml", "settings.bungeecord"))
                || Boolean.TRUE.equals(yaml("config/paper-global.yml", "proxies.velocity.enabled"));
    }
}
