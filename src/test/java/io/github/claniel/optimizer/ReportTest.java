package io.github.claniel.optimizer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.report.ReportWriter;
import io.github.claniel.optimizer.report.ScanResult;
import io.github.claniel.optimizer.scan.ServerSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportTest {
    @TempDir
    Path tmp;

    @Test
    void reportsHoldEveryPartAndNoLocalPaths() throws Exception {
        Path root = Fixtures.server(tmp, "paper-smp");
        var jvm = Fixtures.jvm(List.of("-Xms2G", "-Xmx2G", "-javaagent:" + root.resolve("agent.jar")), 2048, "G1", 4,
                8192L, "container", 21);
        var worlds = List.of(Fixtures.world("world", root, 900,
                List.of(new ServerSnapshot.ChunkStat(3, 4, 300, 10, 2, "zombie", 200)), Map.of("zombie", 600, "item", 300)));
        ServerSnapshot snap = Fixtures.snapshot(root, "paper", jvm, List.of(),
                new ServerSnapshot.Perf("paper", 19.9, 20.0, 20.0, 21.5, 30.2, null), worlds);
        Analyzer.Result a = Analyzer.analyze(snap, Fixtures.data(), Analyzer.Options.defaults());
        ScanResult r = new ScanResult(snap, a, Fixtures.data(), "1.0.0", "plugins/ServerOptimizer/reports/latest.md",
                "plugins/ServerOptimizer/reports/latest.json");

        String json = ReportWriter.json(r);
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        for (String key : List.of("server", "java", "jvm", "performance", "summary", "findings", "settings", "plugins",
                "worlds", "start_scripts", "data")) {
            assertTrue(o.has(key), key);
        }
        assertEquals(a.findings().size(), o.getAsJsonArray("findings").size());
        JsonObject first = o.getAsJsonArray("findings").get(0).getAsJsonObject();
        for (String key : List.of("id", "severity", "what", "why", "measured", "gameplay_impact", "change")) {
            assertTrue(first.has(key), key);
        }

        String md = ReportWriter.markdown(r);
        for (String h : List.of("# Server scan report", "## Server", "## Findings", "## Start script lines",
                "## Plugins", "## Worlds", "## Settings checked", "### CoreProtect")) {
            assertTrue(md.contains(h), h);
        }
        String rootText = root.toString();
        assertFalse(json.contains(rootText), "the JSON report has a local path");
        assertFalse(md.contains(rootText), "the Markdown report has a local path");
        assertFalse(md.contains("\u2014") || md.contains("\u2013"), "long dashes");
    }
}
