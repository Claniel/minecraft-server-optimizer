package io.github.claniel.optimizer.analyze;

import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.data.PluginProfile;
import io.github.claniel.optimizer.data.Setting;
import io.github.claniel.optimizer.data.Values;
import io.github.claniel.optimizer.scan.ConfigSet;
import io.github.claniel.optimizer.scan.JvmInfo;
import io.github.claniel.optimizer.scan.ServerSnapshot;
import io.github.claniel.optimizer.scan.ServerSnapshot.ChunkStat;
import io.github.claniel.optimizer.scan.ServerSnapshot.InstalledPlugin;
import io.github.claniel.optimizer.scan.ServerSnapshot.WorldStats;
import io.github.claniel.optimizer.scan.Yamls;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Turns a {@link ServerSnapshot} and the guide data into findings. Pure
 * logic: no server API, so the tests run it on fixture folders.
 */
public final class Analyzer {
    static final List<String> IMPACT_ORDER = List.of("none", "low", "medium", "high");

    private Analyzer() {
    }

    /**
     * Limits and switches from config.yml.
     *
     * @param maxAutoImpact the highest gameplay impact all-recommended may change: none or low (medium at most)
     * @param applyBlocked  why apply cannot run on this server, or null when it can
     */
    public record Options(int chunkEntitiesWarn, int chunkEntitiesCritical, int chunkTilesWarn, int chunkHoppersWarn,
                          int worldItemsWarn, int armorStandsMany, Set<String> neverChange, String maxAutoImpact,
                          String applyBlocked) {
        public static Options defaults() {
            return new Options(250, 1000, 300, 100, 1500, 200, Set.of(), "low", null);
        }
    }

    /** The state of one guide setting on this server, for the report's table. */
    public record SettingState(Setting setting, String status, Object current, Object target,
                               List<ConfigSet.Override> overrides) {
    }

    /** A plugin setting and what the plugin's config has now. state: ok, differs, info, not found, unknown. */
    public record PluginSettingState(PluginProfile.PluginSetting setting, String state, Object current) {
    }

    /** A matched plugin and its profile. */
    public record PluginReport(InstalledPlugin plugin, PluginProfile profile, List<PluginSettingState> settings) {
    }

    /** Everything a report needs. */
    public record Result(List<Finding> findings, List<SettingState> settings, List<PluginReport> plugins,
                         List<String> unmatchedPlugins, List<JvmAdvice.Script> scripts, List<String> notes) {
        public long count(Severity s) {
            return findings.stream().filter(f -> f.severity() == s).count();
        }

        public Optional<Finding> find(String id) {
            return findings.stream().filter(f -> f.id().equalsIgnoreCase(id)).findFirst();
        }
    }

    public static Result analyze(ServerSnapshot snap, GuideData data, Options opt) {
        List<Finding> findings = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<SettingState> states = configFindings(snap, data, opt, findings, notes);
        softwareFindings(snap, data, findings, notes);
        List<JvmAdvice.Script> scripts = jvmFindings(snap, data, findings, notes);
        perfFindings(snap, findings);
        worldFindings(snap, data, opt, findings);
        List<String> unmatched = new ArrayList<>();
        List<PluginReport> plugins = pluginFindings(snap, data, findings, unmatched);
        findings.sort(Comparator.comparing(Finding::severity).thenComparing(f -> categoryOrder(f.category()))
                .thenComparing(Finding::id));
        return new Result(List.copyOf(findings), List.copyOf(states), List.copyOf(plugins), List.copyOf(unmatched),
                scripts, List.copyOf(notes));
    }

    private static int categoryOrder(String c) {
        return List.of("performance", "jvm", "java", "software", "world", "config", "plugin").indexOf(c);
    }

    // ------------------------------------------------------------------ config files

    static List<SettingState> configFindings(ServerSnapshot snap, GuideData data, Options opt, List<Finding> out,
                                             List<String> notes) {
        ConfigSet cfg = snap.configs();
        String sw = snap.software().key();
        List<SettingState> states = new ArrayList<>();
        Set<String> reportedMissing = new java.util.HashSet<>();
        for (Setting s : data.settings()) {
            if (!s.software().contains(sw)) {
                continue;
            }
            ConfigSet.FileState file = cfg.file(s.file());
            if (file == null || !file.present()) {
                if (reportedMissing.add(s.file())) {
                    notes.add(s.file() + " was not found, so its settings were skipped.");
                }
                states.add(new SettingState(s, "file not found", null, null, List.of()));
                continue;
            }
            if (file.error() != null) {
                if (reportedMissing.add(s.file())) {
                    notes.add(s.file() + " could not be read (" + file.error() + "), so its settings were skipped.");
                }
                states.add(new SettingState(s, "file unreadable", null, null, List.of()));
                continue;
            }
            Optional<Object> cur = cfg.value(s);
            if (cur.isEmpty()) {
                states.add(new SettingState(s, "not in this version", null, null, List.of()));
                continue;
            }
            Object current = cur.get();
            Context ctx = context(s, snap, current);
            Object target = ctx.target != null ? ctx.target : s.pick(snap.profile().playstyle(), snap.profile().players());
            List<ConfigSet.Override> overrides = cfg.overrides(s);
            Double num = Values.number(current);
            boolean keptInRange = ctx.target == null && s.keepDefault() && s.hasRange() && num != null
                    && num >= s.min() - 1e-9 && num <= s.max() + 1e-9;
            if (target == null || ctx.accept || keptInRange || Values.same(current, target)) {
                states.add(new SettingState(s, "ok", current, target, overrides));
                continue;
            }
            states.add(new SettingState(s, "differs", current, target, overrides));
            out.add(configFinding(s, snap, data, opt, current, target, overrides, ctx));
        }
        return states;
    }

    /** A rule that uses what the scan saw to refine the guide's advice for one setting. */
    record Context(Object target, boolean accept, String reason, String impactOverride) {
        static final Context NONE = new Context(null, false, null, null);
    }

    static Context context(Setting s, ServerSnapshot snap, Object current) {
        switch (s.id()) {
            case "network-compression-threshold", "connection-throttle" -> {
                if (snap.configs().behindProxy() && Values.same(current, -1L)) {
                    return new Context(null, true, "the server is behind a proxy", null);
                }
            }
            case "hopper-disable-move-event" -> {
                List<String> l = snap.hopperMoveListeners();
                if (l != null && l.isEmpty()) {
                    return new Context(Boolean.TRUE, false, "No plugin on this server listens to hopper move "
                            + "events (InventoryMoveItemEvent), so Paper can skip firing them.", "none");
                }
                if (l != null && Values.same(current, Boolean.TRUE)) {
                    return new Context(Boolean.FALSE, false, "These plugins listen to hopper move events and stop "
                            + "seeing them while this is on: " + String.join(", ", l) + ".", null);
                }
            }
            case "armor-stands-tick" -> {
                int stands = 0;
                for (WorldStats w : snap.worlds()) {
                    stands += w.entitiesByType() == null ? 0 : w.entitiesByType().getOrDefault("armor_stand", 0);
                }
                if (stands >= 200) {
                    return new Context(Boolean.FALSE, false, stands + " armor stands are loaded right now.", null);
                }
            }
            default -> {
                return Context.NONE;
            }
        }
        return Context.NONE;
    }

    static Finding configFinding(Setting s, ServerSnapshot snap, GuideData data, Options opt, Object current,
                                 Object target, List<ConfigSet.Override> overrides, Context ctx) {
        String impact = ctx.impactOverride != null ? ctx.impactOverride : s.gameplayImpact();
        Double cur = Values.number(current);
        boolean inRange = s.hasRange() && cur != null && cur >= s.min() - 1e-9 && cur <= s.max() + 1e-9;
        Severity sev;
        if (impact.equals("high")) {
            sev = Severity.OPTIONAL;
        } else if (ctx.target != null) {
            sev = Severity.RECOMMENDED;
        } else if (s.keepDefault()) {
            // Someone changed a setting the guide says to keep. Only the data safety one is pressed.
            sev = s.id().equals("sync-chunk-writes") ? Severity.RECOMMENDED : Severity.OPTIONAL;
        } else if (inRange) {
            sev = Severity.OPTIONAL;
        } else {
            sev = Severity.RECOMMENDED;
        }
        if ((s.id().equals("view-distance") || s.id().equals("simulation-distance")) && cur != null && s.max() != null
                && cur > s.max() * 1.5) {
            sev = Severity.CRITICAL;
        }

        List<Finding.Change> changes = new ArrayList<>();
        String blocked = opt.applyBlocked();
        if (target instanceof Map<?, ?> tm) {
            if (!(current instanceof Map<?, ?> cm)) {
                blocked = blocked != null ? blocked : "The file has a different layout for this setting; change it by hand.";
            } else {
                for (Map.Entry<?, ?> e : tm.entrySet()) {
                    Object from = cm.get(e.getKey());
                    if (!cm.containsKey(e.getKey()) || from instanceof Map<?, ?>) {
                        blocked = blocked != null ? blocked : "The file has a different layout for this setting; change it by hand.";
                        break;
                    }
                    if (!Values.same(from, e.getValue())) {
                        changes.add(new Finding.Change(s.file(), s.path() + "." + e.getKey(), from, e.getValue(),
                                e.getValue() instanceof Double ? "float" : e.getValue() instanceof Boolean ? "bool"
                                        : e.getValue() instanceof Number ? "int" : "string"));
                    }
                }
            }
        } else if (current instanceof Map<?, ?> || current instanceof List<?>) {
            blocked = blocked != null ? blocked : "The file has a different layout for this setting; change it by hand.";
        } else {
            changes.add(new Finding.Change(s.file(), s.path(), current, target, s.type()));
        }
        if (blocked == null && opt.neverChange().contains(s.id())) {
            blocked = "Listed in apply.never-change in config.yml.";
        }
        boolean auto = blocked == null && sev != Severity.OPTIONAL
                && IMPACT_ORDER.indexOf(impact) <= Math.min(IMPACT_ORDER.indexOf(opt.maxAutoImpact()), 2)
                && !impact.equals("high");

        StringBuilder what = new StringBuilder();
        what.append(s.path()).append(" is ").append(Values.show(current)).append(" in ").append(s.file()).append('.');
        if (s.hasRange()) {
            what.append(" The guide's range is ").append(Values.show(s.min())).append(" to ").append(Values.show(s.max()))
                    .append(inRange ? ", so this is inside it." : ", so this is outside it.");
        }
        if (ctx.reason != null) {
            what.append(' ').append(ctx.reason);
        } else if (s.profileSpecific(snap.profile().playstyle(), snap.profile().players())) {
            what.append(" For a ").append(snap.profile().playstyle()).append(" server with up to ")
                    .append(snap.profile().players()).append(" players the guide suggests ").append(Values.show(target))
                    .append('.');
        }
        if (!overrides.isEmpty()) {
            List<String> o = new ArrayList<>();
            for (ConfigSet.Override ov : overrides) {
                o.add(ov.world() + " (" + Values.show(ov.value()) + ")");
            }
            what.append(" These worlds set their own value and keep it: ").append(String.join(", ", o)).append('.');
        }
        String why = s.summary() + (s.recommendedText() != null ? " Guide advice: " + s.recommendedText() + "." : "");
        String change;
        if (changes.isEmpty() && target instanceof Map<?, ?>) {
            change = "Set " + s.path() + " to " + Values.show(target) + " in " + s.file() + ".";
        } else if (target instanceof Map<?, ?>) {
            List<String> parts = new ArrayList<>();
            for (Finding.Change c : changes) {
                parts.add(c.path() + " to " + Values.show(c.to()));
            }
            change = "In " + s.file() + " set " + String.join(", ", parts) + ".";
        } else {
            change = "In " + s.file() + " set " + s.path() + " to " + Values.show(target) + ".";
        }
        List<String> links = new ArrayList<>();
        links.add(s.pageUrl(data.homepage()));
        links.addAll(s.sources());
        String title = target instanceof Map<?, ?> ? s.id() + ": set to " + Values.show(target)
                : s.id() + ": " + Values.show(current) + " to " + Values.show(target);
        return new Finding(s.id(), sev, "config", title, what.toString(), why,
                measuredText(s, snap.software().minecraft()), impact, gameplayNote(impact), change,
                List.copyOf(changes), true, auto, blocked, List.copyOf(links));
    }

    static String gameplayNote(String impact) {
        return switch (impact) {
            case "none" -> "Players will not notice.";
            case "low" -> "Players are unlikely to notice.";
            case "medium" -> "Players may notice. Test it on your server first.";
            default -> "Changes how the game plays. Only change it on purpose.";
        };
    }

    /** The guide's measured effect for a setting, picked like the guide's own config helper does. */
    public static String measuredText(Setting s, String minecraft) {
        Setting.Measurement best = null;
        for (Setting.Measurement m : s.measured()) {
            if (!m.metric().equals("mspt_mean") && !m.metric().equals("main_cpu_ms_per_tick")) {
                continue;
            }
            boolean sameVersion = minecraft != null && m.minecraft().equals(minecraft);
            boolean bestSame = best != null && minecraft != null && best.minecraft().equals(minecraft);
            if (best == null || sameVersion && !bestSame
                    || sameVersion == bestSame && !m.verdict().equals("within noise") && best.verdict().equals("within noise")) {
                best = m;
            }
        }
        if (best == null) {
            return s.benchmarked() ? "not measured yet (the guide's weekly benchmark will fill this in)"
                    : "not measured yet (no benchmark covers this setting)";
        }
        String metric = best.metric().equals("mspt_mean") ? "MSPT" : "main thread CPU per tick";
        String where = (best.software() == null ? "Paper" : capitalize(best.software())) + " " + best.minecraft();
        String detail = (best.runs() == null ? "" : best.runs() + " runs")
                + (best.p() == null ? "" : String.format(Locale.ROOT, ", p %.3f", best.p()))
                + (best.date() == null ? "" : ", measured " + best.date());
        String label = best.label() == null ? best.variant() : best.label();
        return switch (best.verdict()) {
            case "lower", "higher" -> String.format(Locale.ROOT, "%s %.1f%% %s with %s on %s (%s)", metric,
                    Math.abs(best.changePct() == null ? 0 : best.changePct()), best.verdict(), label, where, detail);
            case "within noise" -> "no measurable change with " + label + " on " + where + " (" + detail + ")";
            default -> "not enough runs yet on " + where;
        };
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ software

    static void softwareFindings(ServerSnapshot snap, GuideData data, List<Finding> out, List<String> notes) {
        ServerSnapshot.Software sw = snap.software();
        String page = data.homepage() + "server-software/";
        if (sw.key().equals("spigot") || sw.key().equals("craftbukkit")) {
            out.add(new Finding("software-spigot", Severity.RECOMMENDED, "software",
                    "Running " + sw.name() + ", Paper is faster",
                    "This server runs " + sw.name() + " " + sw.minecraft() + ".",
                    "Paper keeps Spigot's plugin API and adds a faster chunk system, lighting and entity code, "
                            + "plus the config files most of this advice is about. Spigot plugins run on Paper unchanged.",
                    "not measured yet (the guide's software comparison will fill this in)", "low",
                    "Paper fixes some vanilla bugs that a few farms rely on; check the farms your players use.",
                    "Back up the server, then replace the server jar with Paper (or Purpur) for Minecraft "
                            + sw.minecraft() + ". Worlds and plugins carry over.",
                    List.of(), true, false, "Switching the server software is a manual step.", List.of(page)));
        }
        if (sw.folia()) {
            notes.add("Folia: world, chunk and entity counts are skipped, because Folia ticks each region on its own "
                    + "thread. The guide data covers only server.properties for Folia.");
        }
        String mc = sw.minecraft() == null ? "" : sw.minecraft();
        if (!mc.startsWith("1.21") && !mc.startsWith("26.")) {
            notes.add("Minecraft " + mc + " is not one of the versions this plugin is tested on (1.21.x and 26.x).");
        }
        if (sw.key().equals("paper") && !List.of("paper").contains(Values.lower(sw.name()))) {
            notes.add(sw.name() + " is treated as Paper. Settings of its own config files are not covered.");
        }
    }

    // ------------------------------------------------------------------ JVM and Java

    static List<JvmAdvice.Script> jvmFindings(ServerSnapshot snap, GuideData data, List<Finding> out,
                                              List<String> notes) {
        JvmInfo j = snap.jvm();
        String javaPage = data.homepage() + "java/";
        String calc = data.homepage() + "jvm-flags/";
        Long total = j.memoryLimitMb();
        boolean container = "container".equals(j.memorySource());
        String style = j.tuning().equals("aikar") ? "aikar" : j.gc().equals("ZGC") ? "zgc" : "defaults";
        Integer overhead = data.jvmOverheadMb().get(style);
        JvmAdvice.Plan plan = total == null ? null : JvmAdvice.heapPlan(total, container, overhead);
        String where = container ? "container" : "machine";
        String planText = plan == null ? "" : " For " + mb(total) + " of memory the suggested heap is "
                + JvmAdvice.heapArg(plan.heapMb()) + ".";
        String overheadText = plan == null ? "" : mb(plan.overheadMb()) + (plan.overheadMeasured()
                ? " (measured " + data.jvmMeasured() + ")" : " (an estimate until the benchmark measures it)");

        if (j.xmxMb() == null && j.maxRamPercentage() == null) {
            out.add(new Finding("jvm-no-xmx", Severity.CRITICAL, "jvm", "No -Xmx in the start command",
                    "The start command does not set -Xmx, so Java picked a maximum heap of " + mb(j.maxHeapMb())
                            + ", about a quarter of the memory it sees.",
                    "A Minecraft server with too little heap spends its time in garbage collection and lags, "
                            + "or stops with OutOfMemoryError.",
                    "not measured (it depends on the memory you have)", "none", gameplayNote("none"),
                    "Add -Xms and -Xmx to the start command." + planText + " See the start script lines below.",
                    List.of(), true, false, "The start script is printed, never edited.", List.of(calc)));
        } else if (j.xmxMb() == null && j.maxRamPercentage() != null && j.maxRamPercentage() < 50) {
            out.add(new Finding("jvm-ram-percentage-low", Severity.RECOMMENDED, "jvm",
                    "MaxRAMPercentage " + Values.show(j.maxRamPercentage()) + " gives a small heap",
                    "The heap is sized with -XX:MaxRAMPercentage=" + Values.show(j.maxRamPercentage()) + ", which gives "
                            + mb(j.maxHeapMb()) + ".",
                    "The JVM default of 25 percent is far too low for a game server; the guide suggests setting the heap explicitly.",
                    "not measured", "none", gameplayNote("none"),
                    "Set -Xms and -Xmx instead." + planText, List.of(), true, false,
                    "The start script is printed, never edited.", List.of(javaPage)));
        }
        if (plan != null && j.maxHeapMb() + plan.overheadMb() > total) {
            out.add(new Finding("jvm-heap-over-limit", Severity.CRITICAL, "jvm", "The heap does not fit in the memory limit",
                    "The heap may grow to " + mb(j.maxHeapMb()) + " and the JVM needs about " + overheadText
                            + " outside the heap, but the " + where + " has " + mb(total) + ".",
                    container ? "When the container runs out of memory it is killed without an error in the server log."
                            : "When the machine runs out of memory it swaps or the system kills the server.",
                    "not measured", "none", gameplayNote("none"),
                    "Lower -Xmx to " + JvmAdvice.heapArg(plan.heapMb()) + "." + (container
                            ? " Keep the container or panel limit at " + mb(total) + " or more." : ""),
                    List.of(), true, false, "The start script is printed, never edited.",
                    List.of(javaPage.replace("java/", "java/#heap-vs-container"))));
        } else if (plan != null && j.maxHeapMb() > plan.heapMb() + 1024) {
            out.add(new Finding("jvm-heap-high", Severity.RECOMMENDED, "jvm", "Little room left outside the heap",
                    "The heap may grow to " + mb(j.maxHeapMb()) + " of the " + where + "'s " + mb(total)
                            + ", leaving less than the guide's reserve.",
                    "The JVM needs about " + overheadText + " outside the heap, plus room for the system.",
                    "not measured", "none", gameplayNote("none"),
                    "Lower -Xmx to " + JvmAdvice.heapArg(plan.heapMb()) + ".", List.of(), true, false,
                    "The start script is printed, never edited.", List.of(calc)));
        } else if (plan != null && j.xmxMb() != null && j.maxHeapMb() < plan.heapMb() * 0.6
                && plan.heapMb() - j.maxHeapMb() >= 1024) {
            out.add(new Finding("jvm-heap-low", Severity.OPTIONAL, "jvm", "The heap could be larger",
                    "The heap is " + mb(j.maxHeapMb()) + ", and the " + where + " has " + mb(total) + ".",
                    "A larger heap means fewer garbage collections. Only raise it if nothing else on this "
                            + where + " needs that memory.",
                    "not measured", "none", gameplayNote("none"),
                    "Raise -Xmx (and -Xms) to " + JvmAdvice.heapArg(plan.heapMb()) + " if the memory is free.",
                    List.of(), true, false, "The start script is printed, never edited.", List.of(calc)));
        }
        switch (j.gc()) {
            case "Serial" -> out.add(new Finding("jvm-gc-serial", Severity.RECOMMENDED, "jvm", "Serial garbage collector",
                    "Java runs the Serial collector. It picks it by itself with 1 CPU or less than 1792 MB.",
                    "Serial stops the whole server for every collection, which shows as lag spikes.",
                    "not measured", "none", gameplayNote("none"), "Add -XX:+UseG1GC (or use Aikar's flags below).",
                    List.of(), true, false, "The start script is printed, never edited.", List.of(javaPage)));
            case "Parallel" -> out.add(new Finding("jvm-gc-parallel", Severity.RECOMMENDED, "jvm",
                    "Parallel garbage collector", "The start command selects the Parallel collector.",
                    "Parallel aims at throughput and makes long pauses, which show as lag spikes on a game server.",
                    "not measured", "none", gameplayNote("none"), "Use G1 with Aikar's flags (see below) instead.",
                    List.of(), true, false, "The start script is printed, never edited.", List.of(javaPage)));
            case "ZGC" -> {
                if (j.cpus() < 4) {
                    out.add(new Finding("jvm-zgc-few-cores", Severity.RECOMMENDED, "jvm", "ZGC with fewer than 4 CPUs",
                            "The server uses ZGC with " + j.cpus() + " CPUs available.",
                            JvmAdvice.NOTES.get("zgc-few-cores"), measuredJvm(data, "zgc"), "none",
                            gameplayNote("none"), "Use G1 with Aikar's flags (see below) instead.", List.of(), true,
                            false, "The start script is printed, never edited.", List.of(javaPage)));
                }
                if (j.javaFeature() < 23 && !j.has("-XX:+ZGenerational")) {
                    out.add(new Finding("jvm-zgc-not-generational", Severity.RECOMMENDED, "jvm",
                            "ZGC runs in the old mode",
                            "On Java " + j.javaFeature() + " ZGC is not generational unless -XX:+ZGenerational is set.",
                            "Generational ZGC collects the many short lived objects of Minecraft much more cheaply.",
                            "not measured", "none", gameplayNote("none"), "Add -XX:+ZGenerational.", List.of(), true,
                            false, "The start script is printed, never edited.", List.of(javaPage)));
                }
            }
            case "G1" -> {
                if (j.tuning().equals("none")) {
                    out.add(new Finding("jvm-g1-untuned", Severity.OPTIONAL, "jvm", "G1 with Java's default settings",
                            "The server runs G1 without the G1 tuning Paper recommends (Aikar's flags).",
                            "Aikar's flags give G1 a larger young generation for Minecraft's many short lived objects. "
                                    + "PaperMC also says plain defaults are fine on a modern JVM; the guide benchmarks both.",
                            measuredJvm(data, "aikar"), "none", gameplayNote("none"),
                            "If you want to try them, use the Aikar's flags line below.", List.of(), true, false,
                            "The start script is printed, never edited.", List.of(javaPage)));
                }
            }
            default -> {
                // Shenandoah, Epsilon or unknown: no advice in the guide.
            }
        }
        if (j.tuning().equals("aikar") && j.has("-XX:+AlwaysPreTouch") && j.xmsMb() != null && j.xmxMb() != null
                && !j.xmsMb().equals(j.xmxMb())) {
            out.add(new Finding("jvm-xms-differs", Severity.OPTIONAL, "jvm", "-Xms differs from -Xmx",
                    "-Xms is " + mb(j.xmsMb()) + " and -Xmx is " + mb(j.xmxMb()) + ".",
                    "Aikar's flags include AlwaysPreTouch and expect -Xms equal to -Xmx, so the whole heap is reserved at start.",
                    "not measured", "none", gameplayNote("none"), "Set -Xms to the same value as -Xmx.", List.of(), true,
                    false, "The start script is printed, never edited.", List.of(javaPage)));
        }
        if (j.javaFeature() >= 25 && (j.gc().equals("G1") || j.gc().equals("ZGC")) && !j.has("-XX:+UseCompactObjectHeaders")) {
            out.add(new Finding("jvm-compact-headers", Severity.OPTIONAL, "jvm", "Compact object headers are off",
                    "Java " + j.javaFeature() + " can shrink every object header to 8 bytes with -XX:+UseCompactObjectHeaders.",
                    "Minecraft makes many small objects, so the heap holds the same data in less space. Paper's flags for 26.x include it.",
                    "not measured yet (the guide's JVM benchmark will fill this in)", "none", gameplayNote("none"),
                    "Add -XX:+UseCompactObjectHeaders.", List.of(), true, false,
                    "The start script is printed, never edited.", List.of(javaPage)));
        }
        if (j.tuning().equals("aikar") && j.maxHeapMb() > 12 * 1024 && j.has("-XX:G1NewSizePercent=30")) {
            out.add(new Finding("jvm-large-heap-values", Severity.OPTIONAL, "jvm", "Large heap with the normal Aikar values",
                    "The heap is " + mb(j.maxHeapMb()) + ".", JvmAdvice.NOTES.get("large-heap"),
                    "not measured (heaps this large are not benchmarked)", "none", gameplayNote("none"),
                    "Use the Aikar's flags line below, which has the large heap values.", List.of(), true, false,
                    "The start script is printed, never edited.", List.of(javaPage)));
        }
        if (!List.of(17, 21, 25).contains(j.javaFeature())) {
            out.add(new Finding("java-not-lts", Severity.RECOMMENDED, "java", "Java " + j.javaFeature() + " is not a long term release",
                    "The server runs Java " + j.javaVersion() + ".",
                    "Short term Java releases stop getting security and bug fixes after six months.",
                    "not measured", "none", gameplayNote("none"),
                    "Use Java " + (j.javaFeature() > 21 ? "25" : "21") + " from any OpenJDK build such as Eclipse Temurin.",
                    List.of(), true, false, "Installing Java is a manual step.", List.of(javaPage)));
        }

        if (total == null) {
            notes.add("The memory size could not be read, so no start script lines were made.");
        }
        return scripts(j, data, snap.configs().layout().jarName());
    }

    /** Start script lines in the three styles the guide compares, for the memory this server may use. */
    public static List<JvmAdvice.Script> scripts(JvmInfo j, GuideData data, String jar) {
        List<JvmAdvice.Script> scripts = new ArrayList<>();
        if (j.memoryLimitMb() == null) {
            return scripts;
        }
        boolean container = "container".equals(j.memorySource());
        for (String st : List.of("aikar", "defaults", "zgc")) {
            scripts.add(JvmAdvice.script(st, j.memoryLimitMb(), container, j.javaFeature(), j.cpus(),
                    data.jvmOverheadMb().get(st), false, jar));
        }
        return List.copyOf(scripts);
    }

    private static String measuredJvm(GuideData data, String style) {
        String e = data.jvmEffect().get(style);
        return e == null ? "not measured yet (the guide's JVM benchmark will fill this in)"
                : e + " (measured " + data.jvmMeasured() + ")";
    }

    static String mb(long mb) {
        if (mb >= 1024) {
            double gb = mb / 1024.0;
            return (gb == Math.rint(gb) ? String.valueOf((long) gb) : String.format(Locale.ROOT, "%.1f", gb)) + " GB";
        }
        return mb + " MB";
    }

    // ------------------------------------------------------------------ live performance

    static void perfFindings(ServerSnapshot snap, List<Finding> out) {
        ServerSnapshot.Perf p = snap.perf();
        if (p == null || !p.known()) {
            return;
        }
        String profile = snap.commands().contains("spark")
                ? " Then run /spark profiler start, wait a few minutes, and /spark profiler stop for the exact cause."
                : " Then install spark and run /spark profiler for the exact cause.";
        String state = p.msptMean() != null ? String.format(Locale.ROOT, "%.1f ms per tick on average", p.msptMean())
                : String.format(Locale.ROOT, "%.1f TPS", p.tps1m());
        boolean lagging = p.msptMean() != null ? p.msptMean() > 50 : p.tps1m() != null && p.tps1m() < 18;
        boolean close = p.msptMean() != null && p.msptMean() > 40 && p.msptMean() <= 50;
        if (lagging || close) {
            out.add(new Finding(lagging ? "perf-lagging" : "perf-close-to-limit",
                    lagging ? Severity.CRITICAL : Severity.RECOMMENDED, "performance",
                    lagging ? "The server is lagging now" : "Close to the 50 ms tick limit",
                    "The server needs " + state + " (from " + p.source() + ").",
                    "A tick has 50 ms. Above that the server falls below 20 TPS and players see lag.", "measured now",
                    "none", "Lag is what players notice.",
                    "Look at the worst chunks and the critical and recommended findings first." + profile, List.of(),
                    false, false, "This is a diagnosis, not a setting.", List.of()));
        }
    }

    // ------------------------------------------------------------------ worlds

    static void worldFindings(ServerSnapshot snap, GuideData data, Options opt, List<Finding> out) {
        record Hit(WorldStats w, ChunkStat c) {
        }
        List<Hit> crowded = new ArrayList<>();
        List<Hit> hoppers = new ArrayList<>();
        List<Hit> tiles = new ArrayList<>();
        for (WorldStats w : snap.worlds()) {
            if (!w.collected()) {
                continue;
            }
            for (ChunkStat c : w.worstChunks()) {
                if (c.entities() >= opt.chunkEntitiesWarn()) {
                    crowded.add(new Hit(w, c));
                }
                if (c.hoppers() >= opt.chunkHoppersWarn()) {
                    hoppers.add(new Hit(w, c));
                } else if (c.tileEntities() >= opt.chunkTilesWarn()) {
                    tiles.add(new Hit(w, c));
                }
            }
            int items = w.entitiesByType().getOrDefault("item", 0);
            if (items >= opt.worldItemsWarn()) {
                out.add(new Finding("world-items-" + slug(w.name()), Severity.RECOMMENDED, "world",
                        items + " dropped items in " + w.name(),
                        "There are " + items + " item entities lying in " + w.name() + " right now.",
                        "Every dropped item ticks and is sent to nearby players. Large numbers usually come from farms nobody collects from.",
                        "not measured", "none", gameplayNote("none"),
                        "Find the farm (the worst chunks list shows where) and add collection, and check the merge-radius-item setting.",
                        List.of(), false, false, "The plugin never removes entities.", List.of(data.homepage() + "config/spigot-yml/")));
            }
        }
        crowded.sort(Comparator.comparingInt((Hit h) -> -h.c.entities()));
        int n = 1;
        for (Hit h : crowded) {
            ChunkStat c = h.c;
            boolean critical = c.entities() >= opt.chunkEntitiesCritical();
            out.add(new Finding("world-crowded-" + n++, critical ? Severity.CRITICAL : Severity.RECOMMENDED, "world",
                    c.entities() + " entities in one chunk of " + h.w.name(),
                    "Chunk " + c.x() + ", " + c.z() + " in " + h.w.name() + " has " + c.entities() + " entities, most of them "
                            + c.topEntity() + " (" + c.topEntityCount() + "). " + where(c),
                    "Entities are the most common cause of lag: each one ticks, looks for paths, collides and is sent to players.",
                    "not measured", "medium", "Removing animals or mobs changes what players built; talk to them first.",
                    "Look at what is there (" + tp(c) + ") and shrink the farm or pen, or cap it with the spawn limits "
                            + "and collision settings in this report.",
                    List.of(), false, false, "The plugin never removes entities.", List.of(data.homepage() + "checklists/")));
        }
        n = 1;
        for (Hit h : hoppers) {
            ChunkStat c = h.c;
            out.add(new Finding("world-hoppers-" + n++, Severity.RECOMMENDED, "world",
                    c.hoppers() + " hoppers in one chunk of " + h.w.name(),
                    "Chunk " + c.x() + ", " + c.z() + " in " + h.w.name() + " has " + c.hoppers() + " hoppers. " + where(c),
                    "Hoppers check for items every tick. Hundreds in one place add up, more so with protection or logging plugins that watch them.",
                    "not measured", "medium", "Rebuilding a sorting system is the players' call.",
                    "Look at the build (" + tp(c) + "), and see the hopper settings and plugin advice in this report.",
                    List.of(), false, false, "The plugin never changes blocks.", List.of(data.homepage() + "config/paper-world-defaults-yml/")));
        }
        n = 1;
        for (Hit h : tiles) {
            ChunkStat c = h.c;
            out.add(new Finding("world-block-entities-" + n++, Severity.RECOMMENDED, "world",
                    c.tileEntities() + " block entities in one chunk of " + h.w.name(),
                    "Chunk " + c.x() + ", " + c.z() + " in " + h.w.name() + " has " + c.tileEntities()
                            + " block entities (chests, furnaces, hoppers, signs and similar). " + where(c),
                    "Many block entities make the chunk slow to load, save and send, and some of them tick.",
                    "not measured", "medium", "Rebuilding is the players' call.", "Look at the build (" + tp(c) + ").",
                    List.of(), false, false, "The plugin never changes blocks.", List.of(data.homepage() + "checklists/")));
        }
    }

    private static String where(ChunkStat c) {
        return "Block coordinates " + (c.x() * 16) + " to " + (c.x() * 16 + 15) + ", " + (c.z() * 16) + " to "
                + (c.z() * 16 + 15) + ".";
    }

    private static String tp(ChunkStat c) {
        return "/tp @s " + (c.x() * 16 + 8) + " ~ " + (c.z() * 16 + 8);
    }

    static String slug(String s) {
        String out = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return out.isEmpty() ? "x" : out;
    }

    // ------------------------------------------------------------------ plugins

    static List<PluginReport> pluginFindings(ServerSnapshot snap, GuideData data, List<Finding> out,
                                             List<String> unmatched) {
        List<PluginReport> reports = new ArrayList<>();
        Map<String, PluginReport> byProfile = new LinkedHashMap<>();
        List<InstalledPlugin> sorted = new ArrayList<>(snap.plugins());
        sorted.sort(Comparator.comparing(p -> p.name().toLowerCase(Locale.ROOT)));
        for (InstalledPlugin p : sorted) {
            Optional<PluginProfile> prof = data.profileFor(p.name());
            if (prof.isEmpty()) {
                unmatched.add(p.name());
                continue;
            }
            PluginProfile profile = prof.get();
            if (byProfile.containsKey(profile.id())) {
                continue;
            }
            Map<String, Map<String, Object>> parsed = new HashMap<>();
            List<PluginSettingState> states = new ArrayList<>();
            for (PluginProfile.PluginSetting s : profile.settings()) {
                PluginSettingState st = pluginSetting(p, s, parsed);
                states.add(st);
                if (!st.state().equals("differs")) {
                    continue;
                }
                boolean minor = s.gameplayImpact().equals("none") || s.gameplayImpact().equals("low");
                String file = "plugins/" + (p.dataFolder() == null ? p.name() : p.dataFolder().getFileName()) + "/" + s.file();
                out.add(new Finding("plugin-" + profile.id() + "-" + slug(s.path()),
                        minor ? Severity.RECOMMENDED : Severity.OPTIONAL, "plugin",
                        profile.name() + ": " + s.path() + " " + Values.show(st.current()) + " to " + Values.show(s.suggest()),
                        s.path() + " is " + Values.show(st.current()) + " in " + file + ".", s.why(),
                        "not measured (plugin settings are not benchmarked)", s.gameplayImpact(),
                        gameplayNote(s.gameplayImpact()),
                        "Stop the server, set " + s.path() + " to " + Values.show(s.suggest()) + " in " + file
                                + ", and start it again.",
                        List.of(), true, false,
                        "Plugin configs are not edited automatically: many plugins save their config on shutdown and would undo it.",
                        List.of(s.source())));
            }
            if (profile.status().equals("unmaintained")) {
                out.add(new Finding("plugin-" + profile.id() + "-unmaintained", Severity.RECOMMENDED, "plugin",
                        profile.name() + " is no longer maintained",
                        profile.name() + " " + p.version() + " is installed. Its last release was "
                                + (profile.lastRelease() == null ? "long ago" : profile.lastRelease()) + ".",
                        "Unmaintained plugins do not get fixes for new Minecraft versions or for their own lag problems.",
                        "not measured", "medium", "Players may lose what the plugin gave them; plan the move.",
                        profile.replacedBy() == null ? "Look for a maintained replacement."
                                : "Move to " + profile.replacedBy() + ".",
                        List.of(), true, false, "Replacing a plugin is a manual step.", List.of(profile.homepage())));
            }
            PluginReport r = new PluginReport(p, profile, List.copyOf(states));
            byProfile.put(profile.id(), r);
            reports.add(r);
        }
        return reports;
    }

    static PluginSettingState pluginSetting(InstalledPlugin p, PluginProfile.PluginSetting s,
                                            Map<String, Map<String, Object>> parsed) {
        if (p.dataFolder() == null || s.file().contains("<")) {
            return new PluginSettingState(s, "unknown", null);
        }
        String lower = s.file().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".yml") && !lower.endsWith(".yaml") && !lower.endsWith(".txt")) {
            return new PluginSettingState(s, "unknown", null);
        }
        Path f = p.dataFolder().resolve(s.file()).normalize();
        if (!f.startsWith(p.dataFolder().normalize())) {
            return new PluginSettingState(s, "unknown", null);
        }
        Map<String, Object> tree = parsed.computeIfAbsent(s.file(), k -> {
            try {
                if (!Files.isRegularFile(f) || Files.size(f) > 8 * 1024 * 1024) {
                    return null;
                }
                return Yamls.load(ConfigSet.utf8(Files.readAllBytes(f)));
            } catch (Exception e) {
                return null;
            }
        });
        if (tree == null) {
            return new PluginSettingState(s, "unknown", null);
        }
        List<String> path = List.of(s.path().split("\\."));
        if (!Yamls.has(tree, path)) {
            return new PluginSettingState(s, "not found", null);
        }
        Object cur = Yamls.get(tree, path);
        if (s.suggest() == null) {
            return new PluginSettingState(s, "info", cur);
        }
        return new PluginSettingState(s, Values.same(cur, s.suggest()) ? "ok" : "differs", cur);
    }
}
