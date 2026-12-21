package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.edit.Applier;
import io.github.claniel.optimizer.edit.BackupStore;
import io.github.claniel.optimizer.edit.ChangePlanner;
import io.github.claniel.optimizer.edit.PendingStore;
import io.github.claniel.optimizer.scan.ServerLayout;
import io.github.claniel.optimizer.scan.ServerSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** apply writes a backup first; rollback puts back the exact bytes. */
class BackupRollbackTest {
    @TempDir
    Path tmp;

    /** A clock the test moves by hand. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-05T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private Map<String, byte[]> snapshotFiles(Path root) throws Exception {
        Map<String, byte[]> m = new HashMap<>();
        for (String f : List.of("server.properties", "bukkit.yml", "spigot.yml", "config/paper-global.yml",
                "config/paper-world-defaults.yml")) {
            m.put(f, Files.readAllBytes(root.resolve(f)));
        }
        return m;
    }

    @Test
    void applyThenRollbackIsByteIdentical() throws Exception {
        Path root = Fixtures.server(tmp, "paper-smp");
        Map<String, byte[]> before = snapshotFiles(root);
        var jvm = Fixtures.jvm(List.of("-Xmx4G"), 4096, "G1", 4, 8192L, "container", 21);
        ServerSnapshot snap = Fixtures.snapshot(root, "paper", jvm, List.of(), ServerSnapshot.Perf.none("test"), List.of());
        Analyzer.Result r = Analyzer.analyze(snap, Fixtures.data(), Analyzer.Options.defaults());
        List<Finding> chosen = new java.util.ArrayList<>(r.findings().stream().filter(Finding::autoApply).toList());
        chosen.add(r.find("simulation-distance").orElseThrow());
        ServerLayout layout = snap.configs().layout();
        ChangePlanner.Plan plan = ChangePlanner.plan(layout, chosen);
        assertTrue(plan.skipped().isEmpty(), plan.skipped().toString());
        assertTrue(plan.changeCount() >= 15, "changes: " + plan.changeCount());

        TestClock clock = new TestClock();
        BackupStore store = new BackupStore(tmp.resolve("backups"), layout, clock);
        Applier.Outcome applied = Applier.apply(plan, store);
        assertTrue(applied.ok(), applied.message());
        String props = Files.readString(root.resolve("server.properties"), StandardCharsets.ISO_8859_1);
        assertTrue(props.contains("simulation-distance=6"));
        String paper = Files.readString(root.resolve("config/paper-world-defaults.yml"));
        assertTrue(paper.contains("  optimize-explosions: true # explosions are cheap enough"), paper);
        assertTrue(paper.contains("        hard: 96"), paper);
        assertTrue(paper.contains("# This is the world defaults configuration file for Paper."));

        // A new scan of the changed files: what was applied is gone.
        Analyzer.Result again = Analyzer.analyze(Fixtures.snapshot(root, "paper", jvm, List.of(),
                ServerSnapshot.Perf.none("test"), List.of()), Fixtures.data(), Analyzer.Options.defaults());
        for (Finding f : chosen) {
            assertTrue(again.find(f.id()).isEmpty(), f.id() + " is still reported after apply");
        }

        BackupStore.Manifest m = store.list().get(0);
        assertEquals(applied.backup().id(), m.id());
        assertEquals("apply", m.kind());
        for (BackupStore.Entry e : m.files()) {
            assertArrayEquals(before.get(e.file()), store.bytes(m, e), e.file());
            assertNotEquals(e.sha256(), e.sha256After());
        }

        clock.now = clock.now.plusSeconds(5);
        var preview = Applier.previewRestore(store, m);
        assertTrue(preview.stream().allMatch(Applier.RestoreItem::differs));
        assertFalse(preview.stream().anyMatch(Applier.RestoreItem::editedSince));
        Applier.Outcome restored = Applier.restore(store, m);
        assertTrue(restored.ok(), restored.message());
        for (Map.Entry<String, byte[]> e : before.entrySet()) {
            assertArrayEquals(e.getValue(), Files.readAllBytes(root.resolve(e.getKey())), e.getKey());
        }
        // The rollback kept the applied version in its own backup, so it can be undone too.
        assertEquals("before-rollback", store.list().get(0).kind());
        assertEquals(2, store.list().size());
        // No temporary files are left next to the configs.
        try (var s = Files.list(root)) {
            assertTrue(s.noneMatch(p -> p.getFileName().toString().endsWith(".optimizer.tmp")));
        }
    }

    @Test
    void applyStopsWhenAFileChangedAfterThePreview() throws Exception {
        Path root = Fixtures.server(tmp, "paper-smp");
        var jvm = Fixtures.jvm(List.of("-Xmx4G"), 4096, "G1", 4, 8192L, "container", 21);
        ServerSnapshot snap = Fixtures.snapshot(root, "paper", jvm, List.of(), ServerSnapshot.Perf.none("test"), List.of());
        Analyzer.Result r = Analyzer.analyze(snap, Fixtures.data(), Analyzer.Options.defaults());
        ChangePlanner.Plan plan = ChangePlanner.plan(snap.configs().layout(), List.of(r.find("grass-spread").orElseThrow()));
        Path f = root.resolve("config/paper-world-defaults.yml");
        Files.writeString(f, Files.readString(f) + "# someone edited this\n");
        byte[] edited = Files.readAllBytes(f);
        Applier.Outcome o = Applier.apply(plan, new BackupStore(tmp.resolve("b"), snap.configs().layout(), new TestClock()));
        assertFalse(o.ok());
        assertArrayEquals(edited, Files.readAllBytes(f));
        assertTrue(new BackupStore(tmp.resolve("b"), snap.configs().layout(), new TestClock()).list().isEmpty());
    }

    @Test
    void aDamagedBackupIsNotRestored() throws Exception {
        Path root = Fixtures.server(tmp, "paper-smp");
        ServerLayout layout = ServerLayout.of(root, null);
        BackupStore store = new BackupStore(tmp.resolve("b"), layout, new TestClock());
        Path f = root.resolve("bukkit.yml");
        BackupStore.Manifest m = store.create("apply", "test", List.of("x"),
                List.of(new BackupStore.Source("bukkit.yml", f, Files.readAllBytes(f))));
        Files.writeString(tmp.resolve("b").resolve(m.id()).resolve("files/bukkit.yml"), "tampered: true\n");
        Files.writeString(f, "changed: true\n");
        Applier.Outcome o = Applier.restore(store, m);
        assertFalse(o.ok());
        assertEquals("changed: true\n", Files.readString(f));
    }

    @Test
    void confirmationsExpireAfterSixtySeconds() {
        TestClock clock = new TestClock();
        PendingStore p = new PendingStore(clock);
        ChangePlanner.Plan plan = new ChangePlanner.Plan(List.of(), List.of(), List.of());
        p.put("console", PendingStore.Kind.APPLY, plan, null, List.of());
        clock.now = clock.now.plus(Duration.ofSeconds(59));
        assertTrue(p.take("console").present());

        p.put("console", PendingStore.Kind.APPLY, plan, null, List.of());
        clock.now = clock.now.plus(Duration.ofSeconds(61));
        PendingStore.Taken t = p.take("console");
        assertTrue(t.expired());
        assertFalse(t.present());
        assertFalse(p.take("console").present(), "taken once only");

        p.put("a", PendingStore.Kind.APPLY, plan, null, List.of());
        assertFalse(p.take("b").present(), "one person cannot confirm another's change");
    }
}
