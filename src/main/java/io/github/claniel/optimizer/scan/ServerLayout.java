package io.github.claniel.optimizer.scan;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Where the server keeps its config files. The defaults sit in the server
 * folder, but the start command can move them (--bukkit-settings,
 * --spigot-settings, --paper-settings-directory, --purpur-settings,
 * --config), so the command line in sun.java.command is read too.
 */
public final class ServerLayout {
    private final Path root;
    private final Map<String, Path> files = new LinkedHashMap<>();
    private final String jarName;

    private ServerLayout(Path root, Map<String, String> options, String jarName) {
        this.root = root.toAbsolutePath().normalize();
        this.jarName = jarName;
        Path paperDir = resolve(options.getOrDefault("paper-dir", "config"));
        files.put("server.properties", resolve(options.getOrDefault("config", "server.properties")));
        files.put("bukkit.yml", resolve(options.getOrDefault("bukkit", "bukkit.yml")));
        files.put("spigot.yml", resolve(options.getOrDefault("spigot", "spigot.yml")));
        files.put("config/paper-global.yml", paperDir.resolve("paper-global.yml"));
        files.put("config/paper-world-defaults.yml", paperDir.resolve("paper-world-defaults.yml"));
        files.put("purpur.yml", resolve(options.getOrDefault("purpur", "purpur.yml")));
        files.put("config/leaf-global.yml", paperDir.resolve("leaf-global.yml"));
        files.put("config/gale-global.yml", paperDir.resolve("gale-global.yml"));
        files.put("config/gale-world-defaults.yml", paperDir.resolve("gale-world-defaults.yml"));
    }

    private Path resolve(String p) {
        return root.resolve(p).normalize();
    }

    /** The layout of a server started in {@code root} with the given command line (may be null). */
    public static ServerLayout of(Path root, String javaCommand) {
        Map<String, String> options = new LinkedHashMap<>();
        String jar = "server.jar";
        if (javaCommand != null && !javaCommand.isBlank()) {
            List<String> parts = new ArrayList<>(Arrays.asList(javaCommand.trim().split("\\s+")));
            if (!parts.isEmpty() && parts.get(0).endsWith(".jar")) {
                String first = parts.get(0).replace('\\', '/');
                jar = first.substring(first.lastIndexOf('/') + 1);
            }
            for (int i = 1; i < parts.size(); i++) {
                String a = parts.get(i);
                String value = null;
                String name = a;
                int eq = a.indexOf('=');
                if (a.startsWith("--") && eq > 0) {
                    name = a.substring(0, eq);
                    value = a.substring(eq + 1);
                } else if (i + 1 < parts.size()) {
                    value = parts.get(i + 1);
                }
                String key = switch (name) {
                    case "-c", "--config" -> "config";
                    case "-b", "--bukkit-settings" -> "bukkit";
                    case "-S", "--spigot-settings" -> "spigot";
                    case "--paper-settings-directory", "--paper-dir" -> "paper-dir";
                    case "--purpur-settings", "--purpur" -> "purpur";
                    default -> null;
                };
                if (key != null && value != null && !value.startsWith("-")) {
                    options.put(key, stripQuotes(value));
                    if (eq < 0 || !a.startsWith("--")) {
                        i++;
                    }
                }
            }
        }
        return new ServerLayout(root, options, jar);
    }

    private static String stripQuotes(String s) {
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    public Path root() {
        return root;
    }

    /** The jar name only, for the start script lines (never a full path). */
    public String jarName() {
        return jarName;
    }

    /** The real path of a file by the name the guide data uses, e.g. "config/paper-global.yml". */
    public Optional<Path> file(String logical) {
        return Optional.ofNullable(files.get(logical));
    }

    public Map<String, Path> files() {
        return files;
    }

    /** The path shown to people: relative to the server folder when it is inside it. */
    public String display(Path p) {
        Path abs = p.toAbsolutePath().normalize();
        if (abs.startsWith(root)) {
            return root.relativize(abs).toString().replace('\\', '/');
        }
        return abs.getFileName().toString();
    }

    /** True when the path is inside the server folder. */
    public boolean inside(Path p) {
        return p.toAbsolutePath().normalize().startsWith(root);
    }
}
