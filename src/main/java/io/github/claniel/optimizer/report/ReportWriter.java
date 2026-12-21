package io.github.claniel.optimizer.report;

import com.google.gson.GsonBuilder;
import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.analyze.JvmAdvice;
import io.github.claniel.optimizer.analyze.Severity;
import io.github.claniel.optimizer.data.PluginProfile;
import io.github.claniel.optimizer.data.Values;
import io.github.claniel.optimizer.scan.ConfigSet;
import io.github.claniel.optimizer.scan.JvmInfo;
import io.github.claniel.optimizer.scan.ServerSnapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The full report as Markdown (to read) and JSON (for tools). Paths are
 * relative to the server folder; no host names, IP addresses or secrets.
 */
public final class ReportWriter {
    private ReportWriter() {
    }

    // ------------------------------------------------------------------ JSON

    public static String json(ScanResult r) {
        ServerSnapshot s = r.snapshot();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("generator", "ServerOptimizer " + r.pluginVersion());
        root.put("generated_at", s.takenAt());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("source", r.data().source());
        data.put("description", r.data().describe());
        data.put("settings", r.data().settings().size());
        data.put("plugin_profiles", r.data().plugins().size());
        data.put("benchmarks_generated_at", r.data().benchmarksGeneratedAt());
        root.put("data", data);
        root.put("profile", map("playstyle", s.profile().playstyle(), "players", s.profile().players(),
                "players_from", s.profile().playersFromConfig() ? "config.yml" : "max-players"));
        ServerSnapshot.Software sw = s.software();
        root.put("server", map("software", sw.name(), "key", sw.key(), "version", sw.version(),
                "minecraft", sw.minecraft(), "folia", sw.folia()));
        JvmInfo j = s.jvm();
        root.put("java", map("version", j.javaVersion(), "feature", j.javaFeature(), "vendor", j.vendor(),
                "vm", j.vmName(), "os", j.os()));
        root.put("jvm", map("args", j.args(), "xmx_mb", j.xmxMb(), "xms_mb", j.xmsMb(), "max_heap_mb", j.maxHeapMb(),
                "max_ram_percentage", j.maxRamPercentage(), "gc", j.gc(), "tuning", j.tuning(), "cpus", j.cpus(),
                "memory_limit_mb", j.memoryLimitMb(), "memory_source", j.memorySource()));
        ServerSnapshot.Perf p = s.perf();
        root.put("performance", map("source", p.source(), "tps_1m", p.tps1m(), "tps_5m", p.tps5m(),
                "tps_15m", p.tps15m(), "mspt_mean", p.msptMean(), "mspt_p95", p.msptP95(), "note", p.note()));
        List<String> auto = new ArrayList<>();
        for (Finding f : r.autoApply()) {
            auto.add(f.id());
        }
        root.put("summary", map("critical", r.analysis().count(Severity.CRITICAL),
                "recommended", r.analysis().count(Severity.RECOMMENDED),
                "optional", r.analysis().count(Severity.OPTIONAL), "all_recommended", auto));
        List<Object> findings = new ArrayList<>();
        for (Finding f : r.analysis().findings()) {
            List<Object> changes = new ArrayList<>();
            for (Finding.Change c : f.changes()) {
                changes.add(map("file", c.file(), "path", c.path(), "from", c.from(), "to", c.to()));
            }
            findings.add(map("id", f.id(), "severity", f.severity().label(), "category", f.category(),
                    "title", f.title(), "what", f.what(), "why", f.why(), "measured", f.measured(),
                    "gameplay_impact", f.gameplay(), "gameplay_note", f.gameplayNote(), "change", f.change(),
                    "changes", changes, "restart", f.restart(), "all_recommended", f.autoApply(),
                    "apply", f.applicable() ? "/advisor apply " + f.id() : null, "manual_reason", f.blocked(),
                    "links", f.links()));
        }
        root.put("findings", findings);
        List<Object> settings = new ArrayList<>();
        for (Analyzer.SettingState st : r.analysis().settings()) {
            List<Object> ov = new ArrayList<>();
            for (ConfigSet.Override o : st.overrides()) {
                ov.add(map("world", o.world(), "where", o.where(), "value", o.value()));
            }
            settings.add(map("id", st.setting().id(), "file", st.setting().file(), "path", st.setting().path(),
                    "status", st.status(), "current", st.current(), "suggested", st.target(),
                    "gameplay_impact", st.setting().gameplayImpact(), "world_overrides", ov));
        }
        root.put("settings", settings);
        List<Object> matched = new ArrayList<>();
        for (Analyzer.PluginReport pr : r.analysis().plugins()) {
            List<Object> ps = new ArrayList<>();
            for (Analyzer.PluginSettingState st : pr.settings()) {
                ps.add(map("file", st.setting().file(), "path", st.setting().path(), "state", st.state(),
                        "current", st.current(), "suggested", st.setting().suggest(),
                        "gameplay_impact", st.setting().gameplayImpact()));
            }
            PluginProfile pf = pr.profile();
            matched.add(map("name", pr.plugin().name(), "version", pr.plugin().version(), "profile", pf.id(),
                    "status", pf.status(), "folia_support", pf.foliaSupport(), "settings", ps,
                    "lag_sources", texts(pf.lagSources()), "tips", texts(pf.tips()), "docs", pf.docs()));
        }
        root.put("plugins", map("matched", matched, "unmatched", r.analysis().unmatchedPlugins()));
        List<Object> worlds = new ArrayList<>();
        for (ServerSnapshot.WorldStats w : s.worlds()) {
            List<Object> chunks = new ArrayList<>();
            for (ServerSnapshot.ChunkStat c : w.worstChunks()) {
                chunks.add(map("x", c.x(), "z", c.z(), "entities", c.entities(), "block_entities", c.tileEntities(),
                        "hoppers", c.hoppers(), "top_entity", c.topEntity(), "top_entity_count", c.topEntityCount()));
            }
            worlds.add(map("name", w.name(), "environment", w.environment(), "collected", w.collected(),
                    "note", w.note(), "players", w.players(), "loaded_chunks", w.loadedChunks(),
                    "entities", w.entities(), "entities_by_type", w.entitiesByType(),
                    "block_entities", w.tileEntities(), "block_entities_by_type", w.tileEntitiesByType(),
                    "view_distance", w.viewDistance(), "simulation_distance", w.simulationDistance(),
                    "size_bytes", w.sizeBytes(), "worst_chunks", chunks));
        }
        root.put("worlds", worlds);
        List<Object> scripts = new ArrayList<>();
        for (JvmAdvice.Script sc : r.analysis().scripts()) {
            scripts.add(map("style", sc.style(), "title", sc.title(), "heap_mb", sc.plan().heapMb(),
                    "overhead_mb", sc.plan().overheadMb(), "overhead_measured", sc.plan().overheadMeasured(),
                    "reserve_mb", sc.plan().reserveMb(), "memory_mb", sc.plan().totalMb(), "line", sc.line(),
                    "sh", sc.sh(), "bat", sc.bat(), "notes", sc.noteTexts()));
        }
        root.put("start_scripts", scripts);
        root.put("notes", r.analysis().notes());
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(root) + "\n";
    }

    private static List<String> texts(List<PluginProfile.Note> notes) {
        List<String> out = new ArrayList<>();
        for (PluginProfile.Note n : notes) {
            out.add(n.text());
        }
        return out;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    // ------------------------------------------------------------------ Markdown

    public static String markdown(ScanResult r) {
        ServerSnapshot s = r.snapshot();
        Analyzer.Result a = r.analysis();
        StringBuilder md = new StringBuilder();
        md.append("# Server scan report\n\n");
        md.append("Made by ServerOptimizer ").append(r.pluginVersion()).append(" on ").append(s.takenAt())
                .append(" with the guide data (").append(r.data().describe()).append(").\n\n");
        md.append("**").append(r.counts()).append(".**");
        List<Finding> auto = r.autoApply();
        if (auto.isEmpty()) {
            md.append(" Nothing for `/advisor apply all-recommended` to change.\n\n");
        } else {
            List<String> ids = new ArrayList<>();
            for (Finding f : auto) {
                ids.add("`" + f.id() + "`");
            }
            md.append(" `/advisor apply all-recommended` would change ").append(auto.size()).append(": ")
                    .append(String.join(", ", ids)).append(".\n\n");
        }

        md.append("## Server\n\n| | |\n|---|---|\n");
        ServerSnapshot.Software sw = s.software();
        row(md, "Software", sw.name() + " " + sw.minecraft() + " (" + sw.version() + ")");
        JvmInfo j = s.jvm();
        row(md, "Java", j.javaVersion() + " (" + j.vendor() + "), " + j.vmName() + ", " + j.os());
        row(md, "Heap", "max " + mb(j.maxHeapMb()) + (j.xmxMb() != null ? " (-Xmx " + mb(j.xmxMb()) + ")" : " (no -Xmx)")
                + (j.xmsMb() != null ? ", -Xms " + mb(j.xmsMb()) : ""));
        row(md, "Memory", j.memoryLimitMb() == null ? "unknown"
                : mb(j.memoryLimitMb()) + (j.memorySource().equals("container") ? " (container limit)" : " (machine)"));
        row(md, "Garbage collector", j.gc() + ", " + switch (j.tuning()) {
            case "aikar" -> "Aikar's flags";
            case "custom" -> "custom flags";
            default -> "Java defaults";
        });
        row(md, "CPUs available", String.valueOf(j.cpus()));
        row(md, "JVM flags", j.args().isEmpty() ? "none" : "`" + String.join(" ", j.args()) + "`");
        ServerSnapshot.Perf p = s.perf();
        row(md, "Tick times", p.known() ? perf(p) : "not available: " + p.note());
        row(md, "Profile", s.profile().playstyle() + ", " + s.profile().players() + " players ("
                + (s.profile().playersFromConfig() ? "config.yml" : "max-players in server.properties") + ")");
        md.append('\n');

        md.append("## Findings\n\n");
        if (a.findings().isEmpty()) {
            md.append("Nothing to change. Every checked setting matches the guide.\n\n");
        }
        for (Severity sev : Severity.values()) {
            List<Finding> list = a.findings().stream().filter(f -> f.severity() == sev).toList();
            if (list.isEmpty()) {
                continue;
            }
            md.append("### ").append(capital(sev.label())).append(" (").append(list.size()).append(")\n\n");
            for (Finding f : list) {
                md.append("#### `").append(f.id()).append("` ").append(esc(f.title())).append("\n\n");
                md.append("- **What:** ").append(esc(f.what())).append('\n');
                md.append("- **Why:** ").append(esc(f.why())).append('\n');
                md.append("- **Measured effect:** ").append(esc(f.measured())).append('\n');
                md.append("- **Gameplay impact:** ").append(f.gameplay()).append(". ").append(esc(f.gameplayNote())).append('\n');
                md.append("- **Change:** ").append(esc(f.change())).append('\n');
                if (f.applicable()) {
                    md.append("- **Apply:** `/advisor apply ").append(f.id()).append('`')
                            .append(f.autoApply() ? " (part of all-recommended)" : " (only when listed by id)")
                            .append(f.restart() ? ", then restart the server." : ".").append('\n');
                } else if (f.blocked() != null) {
                    md.append("- **Apply:** by hand. ").append(esc(f.blocked())).append('\n');
                }
                if (!f.changes().isEmpty()) {
                    md.append("\n```yaml\n");
                    String file = null;
                    for (Finding.Change c : f.changes()) {
                        if (!c.file().equals(file)) {
                            file = c.file();
                            md.append("# ").append(file).append('\n');
                        }
                        md.append(c.path()).append(": ").append(Values.show(c.from())).append("  ->  ")
                                .append(Values.show(c.to())).append('\n');
                    }
                    md.append("```\n");
                }
                if (!f.links().isEmpty()) {
                    md.append("\nSources: ");
                    List<String> l = new ArrayList<>();
                    for (String link : f.links()) {
                        l.add("<" + link + ">");
                    }
                    md.append(String.join(", ", l)).append('\n');
                }
                md.append('\n');
            }
        }

        if (!a.scripts().isEmpty()) {
            md.append("## Start script lines\n\n");
            md.append("The plugin never edits your start script. Copy the lines you want. ");
            JvmAdvice.Plan plan = a.scripts().get(0).plan();
            md.append("Heap ").append(JvmAdvice.heapArg(plan.heapMb())).append(" out of ").append(mb(plan.totalMb()))
                    .append(": ").append(mb(plan.overheadMb())).append(" for the JVM outside the heap ")
                    .append(plan.overheadMeasured() ? "(measured by the guide's benchmark)" : "(an estimate, not measured yet)")
                    .append(" and ").append(mb(plan.reserveMb())).append(" reserve.\n\n");
            for (JvmAdvice.Script sc : a.scripts()) {
                md.append("### ").append(sc.title()).append("\n\n```sh\n").append(sc.sh()).append("```\n\n");
                md.append("<details><summary>Windows (.bat)</summary>\n\n```bat\n")
                        .append(sc.bat().replace("\r\n", "\n")).append("```\n\n</details>\n\n");
                for (String n : sc.noteTexts()) {
                    md.append("> ").append(n).append("\n\n");
                }
            }
        }

        md.append("## Plugins\n\n");
        if (a.plugins().isEmpty()) {
            md.append("None of the installed plugins is in the guide's plugin profiles.\n\n");
        }
        for (Analyzer.PluginReport pr : a.plugins()) {
            PluginProfile pf = pr.profile();
            md.append("### ").append(pf.name()).append(' ').append(esc(pr.plugin().version())).append("\n\n");
            md.append("Status: ").append(pf.status()).append(". Folia: ").append(folia(pf.foliaSupport()))
                    .append(". Docs: <").append(pf.docs()).append(">\n\n");
            if (!pf.lagSources().isEmpty()) {
                md.append("What can make it lag:\n\n");
                for (PluginProfile.Note n : pf.lagSources()) {
                    md.append("- ").append(esc(n.text())).append('\n');
                }
                md.append('\n');
            }
            if (!pr.settings().isEmpty()) {
                md.append("| Setting | File | Now | Suggested | State |\n|---|---|---|---|---|\n");
                for (Analyzer.PluginSettingState st : pr.settings()) {
                    md.append("| `").append(st.setting().path()).append("` | ").append(esc(st.setting().file())).append(" | ")
                            .append(cell(st.current() == null ? "" : Values.show(st.current()))).append(" | ")
                            .append(cell(st.setting().suggest() == null ? "depends" : Values.show(st.setting().suggest())))
                            .append(" | ").append(st.state()).append(" |\n");
                }
                md.append('\n');
            }
            if (!pf.tips().isEmpty()) {
                md.append("Tips:\n\n");
                for (PluginProfile.Note n : pf.tips()) {
                    md.append("- ").append(esc(n.text())).append('\n');
                }
                md.append('\n');
            }
        }
        if (!a.unmatchedPlugins().isEmpty()) {
            md.append("Not in the plugin profiles: ").append(esc(String.join(", ", a.unmatchedPlugins()))).append(".\n\n");
        }

        md.append("## Worlds\n\n| World | Type | Players | Loaded chunks | Entities | Block entities | View / simulation distance | Size on disk |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        for (ServerSnapshot.WorldStats w : s.worlds()) {
            md.append("| ").append(esc(w.name())).append(" | ").append(w.environment()).append(" | ");
            if (w.collected()) {
                md.append(w.players()).append(" | ").append(w.loadedChunks()).append(" | ").append(w.entities())
                        .append(" | ").append(w.tileEntities()).append(" | ").append(w.viewDistance()).append(" / ")
                        .append(w.simulationDistance());
            } else {
                md.append("n/a | n/a | n/a | n/a | n/a");
            }
            md.append(" | ").append(w.sizeBytes() == null ? "" : size(w.sizeBytes())).append(" |\n");
        }
        md.append('\n');
        for (ServerSnapshot.WorldStats w : s.worlds()) {
            if (!w.collected()) {
                md.append("- ").append(esc(w.name())).append(": ").append(esc(w.note())).append('\n');
                continue;
            }
            md.append("**").append(esc(w.name())).append("** top entities: ").append(top(w.entitiesByType(), 8))
                    .append(". Top block entities: ").append(top(w.tileEntitiesByType(), 6)).append(".\n\n");
            if (!w.worstChunks().isEmpty()) {
                md.append("| Chunk | Blocks | Entities | Block entities | Hoppers | Most common |\n|---|---|---|---|---|---|\n");
                for (ServerSnapshot.ChunkStat c : w.worstChunks()) {
                    md.append("| ").append(c.x()).append(", ").append(c.z()).append(" | ").append(c.x() * 16).append(", ")
                            .append(c.z() * 16).append(" | ").append(c.entities()).append(" | ").append(c.tileEntities())
                            .append(" | ").append(c.hoppers()).append(" | ").append(c.topEntityCount() == 0 ? ""
                                    : c.topEntity() + " (" + c.topEntityCount() + ")").append(" |\n");
                }
                md.append('\n');
            }
        }

        md.append("## Settings checked\n\n| Setting | File | Now | Suggested | Status |\n|---|---|---|---|---|\n");
        for (Analyzer.SettingState st : a.settings()) {
            md.append("| `").append(st.setting().id()).append("` | ").append(st.setting().file()).append(" | ")
                    .append(cell(st.current() == null ? "" : Values.show(st.current()))).append(" | ")
                    .append(cell(st.target() == null ? "" : Values.show(st.target()))).append(" | ").append(st.status());
            if (!st.overrides().isEmpty()) {
                List<String> o = new ArrayList<>();
                for (ConfigSet.Override ov : st.overrides()) {
                    o.add(ov.world() + " " + Values.show(ov.value()));
                }
                md.append(", worlds: ").append(cell(String.join("; ", o)));
            }
            md.append(" |\n");
        }
        md.append('\n');
        if (!a.notes().isEmpty()) {
            md.append("## Notes\n\n");
            for (String n : a.notes()) {
                md.append("- ").append(esc(n)).append('\n');
            }
            md.append('\n');
        }
        md.append("Guide: <").append(r.data().homepage()).append(">. To measure a change under load, run the same ")
                .append("stress test before and after it, for example with ")
                .append("[ServerStressTest](https://github.com/Claniel/minecraft-server-stress-test).\n");
        return md.toString();
    }

    static String perf(ServerSnapshot.Perf p) {
        List<String> parts = new ArrayList<>();
        if (p.tps1m() != null) {
            parts.add(String.format(Locale.ROOT, "%.1f TPS (1 min)", p.tps1m()));
        }
        if (p.msptMean() != null) {
            parts.add(String.format(Locale.ROOT, "%.1f ms per tick", p.msptMean()));
        }
        if (p.msptP95() != null) {
            parts.add(String.format(Locale.ROOT, "%.1f ms at the 95th percentile", p.msptP95()));
        }
        return String.join(", ", parts) + " (from " + p.source() + ")";
    }

    private static String folia(Object v) {
        if (Boolean.TRUE.equals(v)) {
            return "supported";
        }
        if (Boolean.FALSE.equals(v)) {
            return "not supported";
        }
        return "unknown";
    }

    private static String top(Map<String, Integer> m, int n) {
        if (m == null || m.isEmpty()) {
            return "none";
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : m.entrySet()) {
            if (parts.size() >= n) {
                break;
            }
            parts.add(e.getKey() + " " + e.getValue());
        }
        return String.join(", ", parts);
    }

    private static void row(StringBuilder md, String k, String v) {
        md.append("| ").append(k).append(" | ").append(cell(v)).append(" |\n");
    }

    private static String cell(String s) {
        return esc(s).replace("|", "\\|").replace("\n", " ");
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String capital(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public static String mb(long mb) {
        if (mb >= 1024) {
            double gb = mb / 1024.0;
            return (gb == Math.rint(gb) ? String.valueOf((long) gb) : String.format(Locale.ROOT, "%.1f", gb)) + " GB";
        }
        return mb + " MB";
    }

    public static String size(long bytes) {
        if (bytes >= 1L << 30) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30));
        }
        if (bytes >= 1L << 20) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
        }
        return Math.max(1, bytes / 1024) + " KB";
    }
}
