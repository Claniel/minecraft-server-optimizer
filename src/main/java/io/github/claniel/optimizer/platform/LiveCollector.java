package io.github.claniel.optimizer.platform;

import io.github.claniel.optimizer.scan.ServerSnapshot;
import io.github.claniel.optimizer.scan.ServerSnapshot.ChunkStat;
import io.github.claniel.optimizer.scan.ServerSnapshot.InstalledPlugin;
import io.github.claniel.optimizer.scan.ServerSnapshot.WorldStats;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reads what only the running server knows: plugins, worlds, entities,
 * block entities, tick times. Must run on the main thread (or Folia's global
 * region, where the world part is skipped). Changes nothing.
 */
public final class LiveCollector {
    private LiveCollector() {
    }

    /** The part of a snapshot that needs the server thread. */
    public record Live(List<InstalledPlugin> plugins, List<WorldStats> worlds, ServerSnapshot.Perf perf,
                       Set<String> commands, List<String> hopperMoveListeners, int maxPlayers) {
    }

    public static Live collect(Plugin self, Platform platform, int worstChunks) {
        List<InstalledPlugin> plugins = new ArrayList<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            if (p == self) {
                continue;
            }
            plugins.add(new InstalledPlugin(p.getName(), version(p), p.isEnabled(), p.getDataFolder().toPath()));
        }
        List<WorldStats> worlds = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            worlds.add(platform.worldsSupported() ? world(w, platform, worstChunks) : skipped(w));
        }
        Set<String> commands = new TreeSet<>();
        for (String c : List.of("spark", "tps", "mspt")) {
            if (hasCommand(c, platform)) {
                commands.add(c);
            }
        }
        List<String> listeners = new ArrayList<>();
        try {
            for (RegisteredListener l : InventoryMoveItemEvent.getHandlerList().getRegisteredListeners()) {
                String name = l.getPlugin().getName();
                if (!name.equals(self.getName()) && !listeners.contains(name)) {
                    listeners.add(name);
                }
            }
            listeners.sort(String.CASE_INSENSITIVE_ORDER);
        } catch (RuntimeException e) {
            listeners = null;
        }
        return new Live(plugins, worlds, perf(platform), commands, listeners, Bukkit.getMaxPlayers());
    }

    @SuppressWarnings("deprecation")
    private static String version(Plugin p) {
        return p.getDescription().getVersion();
    }

    private static boolean hasCommand(String name, Platform platform) {
        if (name.equals("spark")) {
            Plugin spark = Bukkit.getPluginManager().getPlugin("spark");
            if (spark != null && spark.isEnabled()) {
                return true;
            }
        }
        if (platform.paperApi()) {
            try {
                return Bukkit.getCommandMap().getCommand(name) != null;
            } catch (RuntimeException | LinkageError e) {
                return false;
            }
        }
        // Spigot has /tps of its own and no /mspt.
        return name.equals("tps");
    }

    /** The spark plugin, or the copy of spark that Paper 1.21 and newer bundle. */
    static boolean sparkPresent() {
        Plugin spark = Bukkit.getPluginManager().getPlugin("spark");
        if (spark != null && spark.isEnabled()) {
            return true;
        }
        try {
            Class.forName("me.lucko.spark.api.SparkProvider", false, LiveCollector.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    static ServerSnapshot.Perf perf(Platform platform) {
        if (sparkPresent()) {
            try {
                ServerSnapshot.Perf p = SparkPerf.read();
                if (p.known()) {
                    return p;
                }
            } catch (RuntimeException | LinkageError ignored) {
                // spark is turned off or its API is not reachable: fall back below.
            }
        }
        if (platform.folia()) {
            return ServerSnapshot.Perf.none("Folia has no server wide TPS. Install spark, or use /tps per region.");
        }
        if (!platform.paperApi()) {
            return ServerSnapshot.Perf.none("Spigot has no API for tick times. Install spark to see them here.");
        }
        try {
            double[] tps = Bukkit.getTPS();
            double avg = Bukkit.getAverageTickTime();
            long[] times = Bukkit.getTickTimes();
            Double p95 = null;
            if (times != null && times.length > 0) {
                long[] sorted = Arrays.copyOf(times, times.length);
                Arrays.sort(sorted);
                p95 = sorted[(int) Math.min(sorted.length - 1, Math.ceil(sorted.length * 0.95) - 1)] / 1_000_000.0;
            }
            return new ServerSnapshot.Perf("paper", tps.length > 0 ? Math.min(20.0, tps[0]) : null,
                    tps.length > 1 ? Math.min(20.0, tps[1]) : null, tps.length > 2 ? Math.min(20.0, tps[2]) : null,
                    avg, p95, null);
        } catch (RuntimeException | LinkageError e) {
            return ServerSnapshot.Perf.none("The server did not report tick times (" + e.getClass().getSimpleName() + ").");
        }
    }

    private static WorldStats skipped(World w) {
        return new WorldStats(w.getName(), env(w), w.getWorldFolder().toPath(), false,
                "skipped on Folia: each region ticks on its own thread", 0, 0, 0, Map.of(), 0, Map.of(), 0, 0, null,
                List.of());
    }

    private static String env(World w) {
        return w.getEnvironment().name().toLowerCase(Locale.ROOT);
    }

    static String entityKey(EntityType t) {
        try {
            return t.getKey().getKey();
        } catch (RuntimeException e) {
            return t.name().toLowerCase(Locale.ROOT);
        }
    }

    private static WorldStats world(World w, Platform platform, int worstChunks) {
        Map<String, Integer> byType = new TreeMap<>();
        Map<Long, int[]> perChunk = new HashMap<>();
        Map<Long, Map<String, Integer>> chunkTypes = new HashMap<>();
        int entities = 0;
        Location loc = new Location(w, 0, 0, 0);
        for (Entity e : w.getEntities()) {
            entities++;
            String type = entityKey(e.getType());
            byType.merge(type, 1, Integer::sum);
            e.getLocation(loc);
            long key = key(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
            perChunk.computeIfAbsent(key, k -> new int[3])[0]++;
            chunkTypes.computeIfAbsent(key, k -> new HashMap<>()).merge(type, 1, Integer::sum);
        }
        Map<String, Integer> tileTypes = new TreeMap<>();
        int tiles = 0;
        Chunk[] chunks = w.getLoadedChunks();
        for (Chunk c : chunks) {
            BlockState[] states = platform.paperApi() ? c.getTileEntities(false) : c.getTileEntities();
            if (states.length == 0) {
                continue;
            }
            int[] counts = perChunk.computeIfAbsent(key(c.getX(), c.getZ()), k -> new int[3]);
            for (BlockState s : states) {
                Material m = s.getType();
                tileTypes.merge(m.name().toLowerCase(Locale.ROOT), 1, Integer::sum);
                counts[1]++;
                if (m == Material.HOPPER) {
                    counts[2]++;
                }
                tiles++;
            }
        }
        List<Map.Entry<Long, int[]>> list = new ArrayList<>(perChunk.entrySet());
        list.sort(Comparator.comparingInt((Map.Entry<Long, int[]> e) -> -(e.getValue()[0] * 4 + e.getValue()[1])));
        List<ChunkStat> worst = new ArrayList<>();
        for (Map.Entry<Long, int[]> e : list) {
            if (worst.size() >= worstChunks) {
                break;
            }
            int[] v = e.getValue();
            String top = "none";
            int topCount = 0;
            Map<String, Integer> types = chunkTypes.get(e.getKey());
            if (types != null) {
                for (Map.Entry<String, Integer> t : types.entrySet()) {
                    if (t.getValue() > topCount || t.getValue() == topCount && t.getKey().compareTo(top) < 0) {
                        top = t.getKey();
                        topCount = t.getValue();
                    }
                }
            }
            worst.add(new ChunkStat((int) (e.getKey() >> 32), (int) (long) e.getKey(), v[0], v[1], v[2], top, topCount));
        }
        // Also keep the chunks with the most hoppers and block entities, which may not sort first above.
        list.sort(Comparator.comparingInt((Map.Entry<Long, int[]> e) -> -e.getValue()[1]));
        for (int i = 0; i < Math.min(2, list.size()); i++) {
            Map.Entry<Long, int[]> e = list.get(i);
            int x = (int) (e.getKey() >> 32);
            int z = (int) (long) e.getKey();
            if (e.getValue()[1] > 0 && worst.stream().noneMatch(c -> c.x() == x && c.z() == z)) {
                worst.add(new ChunkStat(x, z, e.getValue()[0], e.getValue()[1], e.getValue()[2], "none", 0));
            }
        }
        return new WorldStats(w.getName(), env(w), w.getWorldFolder().toPath(), true, null, w.getPlayers().size(),
                chunks.length, entities, sortDesc(byType), tiles, sortDesc(tileTypes), w.getViewDistance(),
                w.getSimulationDistance(), null, List.copyOf(worst));
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static Map<String, Integer> sortDesc(Map<String, Integer> m) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : l) {
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /**
     * Adds up the files of a world folder. Reads sizes only, not contents, and
     * stops after many files so a huge folder does not keep the scan waiting.
     */
    public static Long folderSize(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return null;
        }
        long[] total = {0, 0};
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    total[0] += attrs.size();
                    return ++total[1] > 500_000 ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            return null;
        }
        return total[0];
    }

    public static WorldStats withSize(WorldStats w, Long size) {
        return new WorldStats(w.name(), w.environment(), w.folder(), w.collected(), w.note(), w.players(),
                w.loadedChunks(), w.entities(), w.entitiesByType(), w.tileEntities(), w.tileEntitiesByType(),
                w.viewDistance(), w.simulationDistance(), size, w.worstChunks());
    }
}
