package io.github.claniel.optimizer.scan;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything one scan read from the server. Built by {@code LiveCollector}
 * on a running server and by hand in tests.
 *
 * @param commands            the performance commands this server has (spark, tps, mspt)
 * @param hopperMoveListeners plugins that listen to InventoryMoveItemEvent, or null when unknown
 */
public record ServerSnapshot(
        Software software,
        JvmInfo jvm,
        ConfigSet configs,
        List<InstalledPlugin> plugins,
        List<WorldStats> worlds,
        Perf perf,
        Profile profile,
        Set<String> commands,
        List<String> hopperMoveListeners,
        String takenAt) {

    /**
     * The server software.
     *
     * @param key       the guide data's name: paper, purpur, folia, leaf, spigot, craftbukkit, unknown
     * @param name      what the server calls itself (Paper, Purpur, ...)
     * @param minecraft the Minecraft version, e.g. 1.21.11 or 26.3
     */
    public record Software(String key, String name, String version, String minecraft, boolean folia) {
        public boolean paperLike() {
            return key.equals("paper") || key.equals("purpur") || key.equals("leaf") || key.equals("folia");
        }
    }

    /** A plugin on the server. {@code dataFolder} is where its config lives. */
    public record InstalledPlugin(String name, String version, boolean enabled, Path dataFolder) {
    }

    /** The playstyle and expected players the advice is picked for. */
    public record Profile(String playstyle, int players, boolean playersFromConfig) {
    }

    /**
     * Tick times right now.
     *
     * @param source "spark", "paper", or "none" with {@code note} saying why
     */
    public record Perf(String source, Double tps1m, Double tps5m, Double tps15m, Double msptMean, Double msptP95,
                       String note) {
        public static Perf none(String note) {
            return new Perf("none", null, null, null, null, null, note);
        }

        public boolean known() {
            return msptMean != null || tps1m != null;
        }
    }

    /** One chunk with many entities or block entities. */
    public record ChunkStat(int x, int z, int entities, int tileEntities, int hoppers, String topEntity,
                            int topEntityCount) {
    }

    /**
     * One world. When {@code collected} is false only the name, environment
     * and folder size are known, and {@code note} says why.
     */
    public record WorldStats(String name, String environment, Path folder, boolean collected, String note,
                             int players, int loadedChunks, int entities, Map<String, Integer> entitiesByType,
                             int tileEntities, Map<String, Integer> tileEntitiesByType, int viewDistance,
                             int simulationDistance, Long sizeBytes, List<ChunkStat> worstChunks) {
    }
}
