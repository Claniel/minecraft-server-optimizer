package io.github.claniel.optimizer.analyze;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Start script lines for the JVM, sized from the memory the server may use.
 * The same math as the guide's JVM flags calculator: heap = limit minus the
 * memory the JVM needs outside the heap (measured by the benchmark when it
 * has run, else an estimate) minus a reserve. The plugin only prints these
 * lines; it never edits a start script.
 */
public final class JvmAdvice {
    /** Used until the benchmark has measured it: resident memory above the heap, in MB. */
    public static final int DEFAULT_OVERHEAD_MB = 800;

    static final List<String> AIKAR_26 = List.of("-XX:+UseG1GC", "-XX:+UnlockExperimentalVMOptions",
            "-XX:+DisableExplicitGC", "-XX:+AlwaysPreTouch", "-XX:G1NewSizePercent=30", "-XX:G1MaxNewSizePercent=40",
            "-XX:G1HeapRegionSize=8M", "-XX:G1ReservePercent=20", "-XX:G1MixedGCCountTarget=4",
            "-XX:InitiatingHeapOccupancyPercent=15", "-XX:G1MixedGCLiveThresholdPercent=90",
            "-XX:G1RSetUpdatingPauseTimePercent=5", "-XX:SurvivorRatio=32", "-XX:+PerfDisableSharedMem",
            "-XX:MaxTenuringThreshold=1", "-XX:+UseCompactObjectHeaders");
    static final List<String> AIKAR_21 = List.of("-XX:+UseG1GC", "-XX:+ParallelRefProcEnabled",
            "-XX:MaxGCPauseMillis=200", "-XX:+UnlockExperimentalVMOptions", "-XX:+DisableExplicitGC",
            "-XX:+AlwaysPreTouch", "-XX:G1NewSizePercent=30", "-XX:G1MaxNewSizePercent=40", "-XX:G1HeapRegionSize=8M",
            "-XX:G1ReservePercent=20", "-XX:G1HeapWastePercent=5", "-XX:G1MixedGCCountTarget=4",
            "-XX:InitiatingHeapOccupancyPercent=15", "-XX:G1MixedGCLiveThresholdPercent=90",
            "-XX:G1RSetUpdatingPauseTimePercent=5", "-XX:SurvivorRatio=32", "-XX:+PerfDisableSharedMem",
            "-XX:MaxTenuringThreshold=1");
    static final Map<String, String> LARGE_HEAP = Map.of("G1NewSizePercent", "40", "G1MaxNewSizePercent", "50",
            "G1HeapRegionSize", "16M", "G1ReservePercent", "15", "InitiatingHeapOccupancyPercent", "20");

    static final Map<String, String> NOTES = Map.of(
            "tiny", "This is very little memory for a Minecraft server. The heap was set to half of it; expect lag with more than a few players.",
            "large-heap", "Heap above 12 GB: using the G1 values Aikar published for large heaps. The guide's benchmark does not test heaps this large.",
            "zgc-few-cores", "ZGC uses extra threads. With fewer than 4 cores it competes with the server for CPU; G1 is usually the better choice here.",
            "serial", "With 1 CPU Java would pick the Serial collector, so -XX:+UseG1GC is added.",
            "shared", "AlwaysPreTouch is left out, so the JVM only takes memory from the host as the heap grows.");

    private JvmAdvice() {
    }

    /** How the memory is split. */
    public record Plan(long heapMb, long overheadMb, boolean overheadMeasured, long reserveMb, long totalMb,
                       List<String> notes, long paperRuleMb) {
    }

    /** One way to start the server. */
    public record Script(String style, String title, List<String> args, String line, String sh, String bat,
                         List<String> notes, Plan plan) {
        public List<String> noteTexts() {
            List<String> out = new ArrayList<>();
            for (String n : notes) {
                out.add(NOTES.getOrDefault(n, n));
            }
            return out;
        }
    }

    public static Plan heapPlan(long totalMb, boolean container, Integer measuredOverheadMb) {
        long overhead = measuredOverheadMb != null && measuredOverheadMb > 0 ? measuredOverheadMb : DEFAULT_OVERHEAD_MB;
        long reserve = container ? Math.max(256, Math.round(totalMb * 0.05)) : Math.max(1024, Math.round(totalMb * 0.1));
        long heap = Math.floorDiv(totalMb - overhead - reserve, 256) * 256;
        List<String> notes = new ArrayList<>();
        if (heap < 1024) {
            heap = Math.max(512, Math.floorDiv(Math.round(totalMb * 0.5), 256) * 256);
            notes.add("tiny");
        }
        return new Plan(heap, overhead, measuredOverheadMb != null && measuredOverheadMb > 0, reserve, totalMb, notes,
                totalMb - (totalMb <= 4096 ? 1000 : 1500));
    }

    public static String heapArg(long mb) {
        return mb % 1024 == 0 ? (mb / 1024) + "G" : mb + "M";
    }

    /**
     * @param style aikar, defaults or zgc
     * @param shared true on a host that overcommits memory (leaves AlwaysPreTouch out)
     */
    public static Script script(String style, long totalMb, boolean container, int java, int cpus,
                                Integer measuredOverheadMb, boolean shared, String jar) {
        Plan plan = heapPlan(totalMb, container, measuredOverheadMb);
        List<String> notes = new ArrayList<>(plan.notes());
        List<String> flags = new ArrayList<>();
        String h = heapArg(plan.heapMb());
        String title;
        switch (style) {
            case "aikar" -> {
                title = "Aikar's flags (what Paper recommends)";
                flags.addAll(java >= 25 ? AIKAR_26 : AIKAR_21);
                if (plan.heapMb() > 12 * 1024) {
                    flags.replaceAll(f -> {
                        if (f.startsWith("-XX:") && f.contains("=")) {
                            String name = f.substring(4, f.indexOf('='));
                            if (LARGE_HEAP.containsKey(name)) {
                                return "-XX:" + name + "=" + LARGE_HEAP.get(name);
                            }
                        }
                        return f;
                    });
                    notes.add("large-heap");
                }
            }
            case "zgc" -> {
                title = "Generational ZGC (low pauses, needs spare cores)";
                flags.add("-XX:+UseZGC");
                flags.add("-XX:+AlwaysPreTouch");
                if (java < 23) {
                    flags.add(1, "-XX:+ZGenerational");
                }
                if (java >= 25) {
                    flags.add("-XX:+UseCompactObjectHeaders");
                }
                if (cpus < 4) {
                    notes.add("zgc-few-cores");
                }
            }
            default -> {
                title = "Java defaults (what PaperMC says to try first on a modern JVM)";
                if (cpus < 2) {
                    flags.add("-XX:+UseG1GC");
                    notes.add("serial");
                }
            }
        }
        if (shared) {
            flags.remove("-XX:+AlwaysPreTouch");
            notes.add("shared");
        }
        String xms = shared && !style.equals("aikar")
                ? heapArg(Math.max(512, Math.floorDiv(plan.heapMb() / 2, 256) * 256)) : h;
        List<String> args = new ArrayList<>();
        args.add("-Xms" + xms);
        args.add("-Xmx" + h);
        args.addAll(flags);
        String jarName = jar == null || jar.isBlank() ? "server.jar" : jar.replaceAll("[^\\w.\\-]", "");
        String line = "java " + String.join(" ", args) + " -jar " + jarName + " --nogui";
        String sh = "#!/bin/sh\n# Start script for a Minecraft server. Heap " + h + ".\ncd \"$(dirname \"$0\")\"\nexec "
                + wrapped(args, jarName, "\\", "\n") + "\n";
        String bat = "@echo off\r\nrem Start script for a Minecraft server. Heap " + h + ".\r\n"
                + wrapped(args, jarName, "^", "\r\n") + "\r\npause\r\n";
        return new Script(style, title, List.copyOf(args), line, sh, bat, List.copyOf(notes), plan);
    }

    private static String wrapped(List<String> args, String jar, String cont, String nl) {
        StringBuilder sb = new StringBuilder("java ").append(cont).append(nl);
        for (int i = 0; i < args.size(); i += 3) {
            sb.append("  ").append(String.join(" ", args.subList(i, Math.min(args.size(), i + 3)))).append(' ')
                    .append(cont).append(nl);
        }
        sb.append("  -jar ").append(jar).append(" --nogui");
        return sb.toString();
    }
}
