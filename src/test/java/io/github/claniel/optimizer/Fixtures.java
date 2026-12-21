package io.github.claniel.optimizer;

import io.github.claniel.optimizer.data.DataStore;
import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.scan.ConfigSet;
import io.github.claniel.optimizer.scan.JvmInfo;
import io.github.claniel.optimizer.scan.ServerLayout;
import io.github.claniel.optimizer.scan.ServerSnapshot;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Shared test helpers: the bundled data, fixture folders and made-up snapshots. */
public final class Fixtures {
    private Fixtures() {
    }

    public static Path dataDir() {
        return Path.of(System.getProperty("optimizer.dataDir", "data"));
    }

    public static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads the bundled data files the way the jar does; a missing file gives null. */
    public static DataStore.Bundled bundled() {
        return name -> {
            Path p = dataDir().resolve(name);
            return Files.isRegularFile(p) ? Files.readString(p, StandardCharsets.UTF_8) : null;
        };
    }

    public static GuideData data() {
        try {
            return DataStore.bundled(bundled());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static Path resource(String name) {
        try {
            return Path.of(Fixtures.class.getClassLoader().getResource(name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Copies fixture folders (later ones on top) into a fresh server folder. */
    public static Path server(Path tmp, String... fixtures) throws IOException {
        Path root = tmp.resolve("server");
        Files.createDirectories(root);
        for (String f : fixtures) {
            Path src = resource("fixtures/" + f);
            try (Stream<Path> walk = Files.walk(src)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    Path target = root.resolve(src.relativize(p).toString());
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(target);
                    } else {
                        Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
        return root;
    }

    public static JvmInfo jvm(List<String> args, long maxHeapMb, String gc, int cpus, Long limitMb, String source,
                              int java) {
        return JvmInfo.of(java, java + ".0.1", "Example Vendor", "Example VM", "Linux amd64", args, maxHeapMb,
                List.of(gc + " Young Generation"), cpus, limitMb, source);
    }

    public static ServerSnapshot.WorldStats world(String name, Path root, int entities, List<ServerSnapshot.ChunkStat> worst,
                                                  Map<String, Integer> byType) {
        return new ServerSnapshot.WorldStats(name, "normal", root.resolve(name), true, null, 3, 400, entities, byType,
                120, Map.of("chest", 80, "hopper", 40), 10, 10, 1234567L, worst);
    }

    /** A snapshot of a made-up Paper server in {@code root}. */
    public static ServerSnapshot snapshot(Path root, String softwareKey, JvmInfo jvm, List<String> hopperListeners,
                                         ServerSnapshot.Perf perf, List<ServerSnapshot.WorldStats> worlds) {
        ServerLayout layout = ServerLayout.of(root, "paper-1.21.11.jar --nogui");
        List<ConfigSet.WorldRef> refs = new ArrayList<>();
        refs.add(new ConfigSet.WorldRef("world", root.resolve("world")));
        refs.add(new ConfigSet.WorldRef("world_nether", root.resolve("world_nether")));
        ConfigSet configs = ConfigSet.read(layout, refs);
        String name = Character.toUpperCase(softwareKey.charAt(0)) + softwareKey.substring(1);
        List<ServerSnapshot.InstalledPlugin> plugins = List.of(
                new ServerSnapshot.InstalledPlugin("CoreProtect", "23.0", true, root.resolve("plugins/CoreProtect")),
                new ServerSnapshot.InstalledPlugin("WorldGuard", "7.0.14", true, root.resolve("plugins/WorldGuard")),
                new ServerSnapshot.InstalledPlugin("LuckPerms", "5.5.0", true, root.resolve("plugins/LuckPerms")),
                new ServerSnapshot.InstalledPlugin("SomeLocalPlugin", "1.0", true, root.resolve("plugins/SomeLocalPlugin")));
        return new ServerSnapshot(new ServerSnapshot.Software(softwareKey, name, "git-" + name + "-100 (MC: 1.21.11)",
                "1.21.11", softwareKey.equals("folia")), jvm, configs, plugins, worlds, perf,
                new ServerSnapshot.Profile("survival", 40, false), Set.of("spark", "tps", "mspt"), hopperListeners,
                "2026-01-05T12:00:00Z");
    }
}
