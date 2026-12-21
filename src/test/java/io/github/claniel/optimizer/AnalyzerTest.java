package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.analyze.Severity;
import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.scan.ServerSnapshot;
import io.github.claniel.optimizer.scan.ServerSnapshot.ChunkStat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The matcher: fixture configs with made-up values against the bundled guide data. */
class AnalyzerTest {
    static final GuideData DATA = Fixtures.data();
    static final ServerSnapshot.Perf OK_PERF = new ServerSnapshot.Perf("paper", 20.0, 20.0, 20.0, 12.0, 18.0, null);

    @TempDir
    Path tmp;

    private Analyzer.Result run(String software, List<String> listeners, ServerSnapshot.Perf perf,
                                List<ServerSnapshot.WorldStats> worlds, Analyzer.Options opt, String... fixtures) throws Exception {
        Path root = Fixtures.server(tmp, fixtures);
        var jvm = Fixtures.jvm(List.of("-Xms4G", "-Xmx4G"), 4096, "G1", 4, 8192L, "container", 21);
        return Analyzer.analyze(Fixtures.snapshot(root, software, jvm, listeners, perf, worlds), DATA, opt);
    }

    private static Map<String, Finding> byId(Analyzer.Result r) {
        return r.findings().stream().collect(Collectors.toMap(Finding::id, f -> f));
    }

    @Test
    void paperFixtureGivesTheExpectedConfigFindings() throws Exception {
        Analyzer.Result r = run("paper", List.of(), OK_PERF, List.of(), Analyzer.Options.defaults(), "paper-smp");
        Map<String, Finding> f = byId(r);

        // Outside the range and the profile says 6: recommended, but medium gameplay keeps it out of all-recommended.
        Finding sim = f.get("simulation-distance");
        assertNotNull(sim);
        assertEquals(Severity.RECOMMENDED, sim.severity());
        assertFalse(sim.autoApply());
        assertTrue(sim.applicable());
        assertEquals(6L, sim.changes().get(0).to());

        // 40 players: by_players gives 8 for view-distance.
        assertEquals(8L, f.get("view-distance").changes().get(0).to());

        // No range: recommended and safe, so part of all-recommended.
        for (String id : List.of("optimize-explosions", "despawn-ranges-monster", "entity-per-chunk-save-limit",
                "treasure-maps-villager-trade", "update-pathfinding-on-block-update", "grass-spread")) {
            assertTrue(f.containsKey(id), id);
            assertEquals(Severity.RECOMMENDED, f.get(id).severity(), id);
            assertTrue(f.get(id).autoApply(), id);
        }
        assertEquals(2, f.get("despawn-ranges-monster").changes().size());
        assertEquals(6, f.get("entity-per-chunk-save-limit").changes().size());

        // Inside the range but not the playstyle value: optional.
        assertEquals(Severity.OPTIONAL, f.get("spawn-limits-monsters").severity());
        assertEquals(Severity.OPTIONAL, f.get("merge-radius-item").severity());

        // A changed keep-the-default setting that protects data.
        assertEquals(Severity.RECOMMENDED, f.get("sync-chunk-writes").severity());
        assertTrue(f.get("sync-chunk-writes").autoApply());

        // Behind a proxy (bungeecord: true), -1 compression is fine.
        assertFalse(f.containsKey("network-compression-threshold"));
        // Defaults that match the advice give nothing.
        assertFalse(f.containsKey("chunk-gc-period"));
        assertFalse(f.containsKey("tracking-range-players"));

        // High gameplay impact settings are never in all-recommended.
        for (Finding x : r.findings()) {
            if (x.gameplay().equals("high") || x.gameplay().equals("medium")) {
                assertFalse(x.autoApply(), x.id());
            }
        }
        // Purpur settings are not for Paper.
        assertFalse(f.keySet().stream().anyMatch(id -> id.startsWith("purpur-")));
    }

    @Test
    void worldOverridesAreReported() throws Exception {
        Analyzer.Result r = run("paper", List.of(), OK_PERF, List.of(), Analyzer.Options.defaults(), "paper-smp");
        Finding monsters = byId(r).get("activation-range-monsters");
        assertNotNull(monsters);
        assertTrue(monsters.what().contains("world_nether (48)"), monsters.what());
        var grass = r.settings().stream().filter(s -> s.setting().id().equals("grass-spread")).findFirst().orElseThrow();
        assertEquals("world_nether", grass.overrides().get(0).world());
    }

    @Test
    void hopperMoveEventFollowsTheListeners() throws Exception {
        Analyzer.Result none = run("paper", List.of(), OK_PERF, List.of(), Analyzer.Options.defaults(), "paper-smp");
        Finding f = byId(none).get("hopper-disable-move-event");
        assertNotNull(f);
        assertEquals(Boolean.TRUE, f.changes().get(0).to());
        assertTrue(f.autoApply());
    }

    @Test
    void hopperMoveEventStaysWhenAPluginListens() throws Exception {
        Analyzer.Result some = run("paper", List.of("CoreProtect"), OK_PERF, List.of(), Analyzer.Options.defaults(),
                "paper-smp");
        assertFalse(byId(some).containsKey("hopper-disable-move-event"));
    }

    @Test
    void purpurAddsItsOwnSettings() throws Exception {
        Analyzer.Result r = run("purpur", List.of(), OK_PERF, List.of(), Analyzer.Options.defaults(), "paper-smp",
                "purpur-extra");
        Map<String, Finding> f = byId(r);
        assertTrue(f.get("purpur-villager-lobotomize").autoApply());
        assertTrue(f.get("purpur-dolphin-treasure").autoApply());
        assertEquals(Severity.OPTIONAL, f.get("purpur-villager-search-radius").severity());
        // idle-timeout.tick-nearby-entities is high impact and already at the advice: nothing.
        assertFalse(f.containsKey("purpur-idle-tick-nearby"));
    }

    @Test
    void spigotGetsScanOnlyAndTheSoftwareAdvice() throws Exception {
        Analyzer.Options opt = new Analyzer.Options(250, 1000, 300, 100, 1500, 200, Set.of(), "low",
                "Apply works on Paper, Purpur and Folia.");
        Analyzer.Result r = run("spigot", List.of(), ServerSnapshot.Perf.none("Spigot"), List.of(), opt, "paper-smp");
        Map<String, Finding> f = byId(r);
        assertTrue(f.containsKey("software-spigot"));
        assertFalse(f.containsKey("optimize-explosions"), "Paper settings are not for Spigot");
        assertTrue(f.containsKey("spawn-limits-monsters"));
        for (Finding x : r.findings()) {
            assertFalse(x.applicable(), x.id());
            assertFalse(x.autoApply(), x.id());
        }
    }

    @Test
    void foliaOnlyUsesServerProperties() throws Exception {
        Analyzer.Result r = run("folia", List.of(), ServerSnapshot.Perf.none("Folia"), List.of(),
                Analyzer.Options.defaults(), "paper-smp");
        for (Finding x : r.findings()) {
            if (x.category().equals("config")) {
                assertEquals("server.properties", x.changes().get(0).file(), x.id());
            }
        }
        assertTrue(r.notes().stream().anyMatch(n -> n.startsWith("Folia")));
    }

    @Test
    void neverChangeBlocksApply() throws Exception {
        Analyzer.Options opt = new Analyzer.Options(250, 1000, 300, 100, 1500, 200, Set.of("grass-spread"), "low", null);
        Finding g = byId(run("paper", List.of(), OK_PERF, List.of(), opt, "paper-smp")).get("grass-spread");
        assertFalse(g.applicable());
        assertFalse(g.autoApply());
    }

    @Test
    void jvmFindings() throws Exception {
        Path root = Fixtures.server(tmp, "paper-smp");
        var noXmx = Fixtures.jvm(List.of("-XX:+UseSerialGC"), 1024, "Copy", 1, 4096L, "container", 23);
        Map<String, Finding> f = byId(Analyzer.analyze(Fixtures.snapshot(root, "paper", noXmx, List.of(), OK_PERF,
                List.of()), DATA, Analyzer.Options.defaults()));
        assertEquals(Severity.CRITICAL, f.get("jvm-no-xmx").severity());
        assertTrue(f.containsKey("jvm-gc-serial"));
        assertTrue(f.containsKey("java-not-lts"));

        var tooBig = Fixtures.jvm(List.of("-Xms8G", "-Xmx8G", "-XX:+UseG1GC"), 8192, "G1", 4, 8192L, "container", 25);
        f = byId(Analyzer.analyze(Fixtures.snapshot(root, "paper", tooBig, List.of(), OK_PERF, List.of()), DATA,
                Analyzer.Options.defaults()));
        assertEquals(Severity.CRITICAL, f.get("jvm-heap-over-limit").severity());
        assertTrue(f.containsKey("jvm-g1-untuned"));
        assertTrue(f.containsKey("jvm-compact-headers"));
        assertFalse(f.containsKey("java-not-lts"));

        var small = Fixtures.jvm(List.of("-Xms1G", "-Xmx1G"), 1024, "G1", 4, 8192L, "machine", 21);
        Analyzer.Result r = Analyzer.analyze(Fixtures.snapshot(root, "paper", small, List.of(), OK_PERF, List.of()),
                DATA, Analyzer.Options.defaults());
        assertEquals(Severity.OPTIONAL, byId(r).get("jvm-heap-low").severity());
        assertEquals(3, r.scripts().size());
        assertTrue(r.scripts().get(0).line().contains("-XX:G1NewSizePercent=30"));
        assertTrue(r.scripts().get(0).line().endsWith("-jar paper-1.21.11.jar --nogui"));
    }

    @Test
    void worldsAndPerformance() throws Exception {
        Path root = tmp;
        List<ServerSnapshot.WorldStats> worlds = List.of(
                Fixtures.world("world", root, 3000, List.of(new ChunkStat(10, -4, 1200, 20, 0, "cow", 1100),
                        new ChunkStat(2, 2, 400, 30, 150, "item", 300), new ChunkStat(0, 0, 10, 5, 0, "pig", 5)),
                        Map.of("cow", 1500, "item", 1600, "armor_stand", 250)));
        ServerSnapshot.Perf lag = new ServerSnapshot.Perf("spark", 15.0, 16.0, 17.0, 62.0, 90.0, null);
        Analyzer.Result r = run("paper", List.of(), lag, worlds, Analyzer.Options.defaults(), "paper-smp");
        Map<String, Finding> f = byId(r);
        assertEquals(Severity.CRITICAL, f.get("perf-lagging").severity());
        assertEquals(Severity.CRITICAL, f.get("world-crowded-1").severity());
        assertTrue(f.get("world-crowded-1").what().contains("cow (1100)"));
        assertEquals(Severity.RECOMMENDED, f.get("world-crowded-2").severity());
        assertTrue(f.containsKey("world-hoppers-1"));
        assertTrue(f.containsKey("world-items-world"));
        // 250 armor stands loaded: the advice turns off their ticking.
        assertEquals(Boolean.FALSE, f.get("armor-stands-tick").changes().get(0).to());
        // Critical first.
        assertEquals(Severity.CRITICAL, r.findings().get(0).severity());
        for (Finding x : r.findings()) {
            if (x.category().equals("world")) {
                assertFalse(x.applicable(), "world findings are never applied: " + x.id());
            }
        }
    }

    @Test
    void pluginProfilesMatchAndReadPluginConfigs() throws Exception {
        Analyzer.Result r = run("paper", List.of(), OK_PERF, List.of(), Analyzer.Options.defaults(), "paper-smp");
        Map<String, Finding> f = byId(r);
        assertEquals(Severity.RECOMMENDED, f.get("plugin-coreprotect-hopper-transactions").severity());
        assertTrue(f.containsKey("plugin-worldguard-event-handling-ignore-hopper-item-move-events"));
        assertEquals(Severity.OPTIONAL, f.get("plugin-worldguard-use-player-move-event").severity());
        assertFalse(f.containsKey("plugin-worldguard-regions-high-frequency-flags"));
        // Plugin configs are advice only.
        assertFalse(f.get("plugin-coreprotect-hopper-transactions").applicable());
        assertEquals(List.of("SomeLocalPlugin"), r.unmatchedPlugins());
        assertEquals(Set.of("coreprotect", "worldguard", "luckperms"),
                r.plugins().stream().map(p -> p.profile().id()).collect(Collectors.toSet()));
    }

    @Test
    void measuredTextFallsBackHonestly() {
        var s = DATA.setting("view-distance").orElseThrow();
        String t = Analyzer.measuredText(s, "1.21.11");
        assertTrue(t.startsWith("not measured yet") || t.contains("MSPT") || t.contains("no measurable"), t);
    }
}
