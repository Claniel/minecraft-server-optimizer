package io.github.claniel.optimizer.scan;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java, the JVM flags, the heap and how much memory the process may use.
 *
 * @param memoryLimitMb the memory the server can use: the container or service limit, else the machine's
 * @param memorySource  "container" (a cgroup limit), "machine" or "unknown"
 * @param tuning        "aikar" (Aikar's G1 flags), "custom" (some -XX tuning) or "none"
 */
public record JvmInfo(
        int javaFeature,
        String javaVersion,
        String vendor,
        String vmName,
        String os,
        List<String> args,
        Long xmxMb,
        Long xmsMb,
        long maxHeapMb,
        Double maxRamPercentage,
        String gc,
        String tuning,
        int cpus,
        Long memoryLimitMb,
        String memorySource) {

    private static final Pattern SIZE = Pattern.compile("^(\\d+)([kKmMgGtT]?)$");

    /** The running JVM. */
    public static JvmInfo current() {
        List<String> raw = ManagementFactory.getRuntimeMXBean().getInputArguments();
        List<String> gcNames = new ArrayList<>();
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcNames.add(b.getName());
        }
        Long physical = null;
        try {
            java.lang.management.OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                physical = sun.getTotalMemorySize() / (1024 * 1024);
            }
        } catch (RuntimeException | LinkageError ignored) {
            physical = null;
        }
        long[] mem = memory(JvmInfo::readQuietly, physical);
        return of(Runtime.version().feature(), System.getProperty("java.version"), System.getProperty("java.vendor"),
                System.getProperty("java.vm.name"), System.getProperty("os.name") + " " + System.getProperty("os.arch"),
                raw, Runtime.getRuntime().maxMemory() / (1024 * 1024), gcNames, Runtime.getRuntime().availableProcessors(),
                mem[0] > 0 ? mem[0] : null, mem[1] == 1 ? "container" : mem[0] > 0 ? "machine" : "unknown");
    }

    /** Builds the record from raw facts; used by {@link #current()} and by tests. */
    public static JvmInfo of(int feature, String version, String vendor, String vm, String os, List<String> rawArgs,
                             long maxHeapMb, List<String> gcBeanNames, int cpus, Long memoryLimitMb, String source) {
        Long xmx = null;
        Long xms = null;
        Double ramPct = null;
        for (String a : rawArgs) {
            if (a.startsWith("-Xmx")) {
                xmx = sizeMb(a.substring(4));
            } else if (a.startsWith("-Xms")) {
                xms = sizeMb(a.substring(4));
            } else if (a.startsWith("-XX:MaxHeapSize=")) {
                xmx = sizeMb(a.substring(16));
            } else if (a.startsWith("-XX:InitialHeapSize=")) {
                xms = sizeMb(a.substring(20));
            } else if (a.startsWith("-XX:MaxRAMPercentage=")) {
                try {
                    ramPct = Double.parseDouble(a.substring(21));
                } catch (NumberFormatException ignored) {
                    ramPct = null;
                }
            }
        }
        List<String> masked = new ArrayList<>();
        for (String a : rawArgs) {
            masked.add(mask(a));
        }
        return new JvmInfo(feature, version, vendor, vm, os, List.copyOf(masked), xmx, xms, maxHeapMb, ramPct,
                gcName(gcBeanNames, rawArgs), tuning(rawArgs), cpus, memoryLimitMb, source);
    }

    /** "4G", "4096M", "4194304k", "4294967296" to megabytes. Null when not a size. */
    public static Long sizeMb(String s) {
        Matcher m = SIZE.matcher(s.trim());
        if (!m.matches()) {
            return null;
        }
        long n = Long.parseLong(m.group(1));
        return switch (m.group(2).toLowerCase(Locale.ROOT)) {
            case "k" -> n / 1024;
            case "m" -> n;
            case "g" -> n * 1024;
            case "t" -> n * 1024 * 1024;
            default -> n / (1024 * 1024);
        };
    }

    static String gcName(List<String> beans, List<String> args) {
        String joined = String.join(" ", beans);
        if (joined.contains("G1")) {
            return "G1";
        }
        if (joined.contains("ZGC")) {
            return "ZGC";
        }
        if (joined.contains("Shenandoah")) {
            return "Shenandoah";
        }
        if (joined.contains("PS ") || joined.contains("Parallel")) {
            return "Parallel";
        }
        if (joined.contains("Copy") || joined.contains("MarkSweepCompact")) {
            return "Serial";
        }
        if (joined.contains("Epsilon") || args.contains("-XX:+UseEpsilonGC")) {
            return "Epsilon";
        }
        for (String a : args) {
            switch (a) {
                case "-XX:+UseG1GC":
                    return "G1";
                case "-XX:+UseZGC":
                    return "ZGC";
                case "-XX:+UseShenandoahGC":
                    return "Shenandoah";
                case "-XX:+UseParallelGC":
                    return "Parallel";
                case "-XX:+UseSerialGC":
                    return "Serial";
                default:
                    break;
            }
        }
        return "unknown";
    }

    static String tuning(List<String> args) {
        boolean aikar = args.contains("-XX:G1NewSizePercent=30") || args.contains("-XX:G1NewSizePercent=40");
        aikar &= args.contains("-XX:MaxTenuringThreshold=1");
        aikar &= args.stream().anyMatch(a -> a.startsWith("-XX:InitiatingHeapOccupancyPercent="));
        if (aikar) {
            return "aikar";
        }
        for (String a : args) {
            if (a.startsWith("-XX:") && !a.startsWith("-XX:MaxRAMPercentage") && !a.startsWith("-XX:+UseG1GC")
                    && !a.startsWith("-XX:MaxHeapSize") && !a.startsWith("-XX:InitialHeapSize")
                    && !a.startsWith("-XX:+UseCompactObjectHeaders") && !a.startsWith("-XX:+AlwaysPreTouch")) {
                return "custom";
            }
        }
        return "none";
    }

    /**
     * Hides what a JVM argument may carry that does not belong in a report:
     * values of -D properties that look like secrets, and folders of paths
     * (only the file name stays).
     */
    public static String mask(String a) {
        if (a.startsWith("-D")) {
            int eq = a.indexOf('=');
            if (eq > 0) {
                String key = a.substring(2, eq).toLowerCase(Locale.ROOT);
                if (key.matches(".*(pass|secret|token|key|auth|credential|cookie|webhook).*")) {
                    return a.substring(0, eq + 1) + "***";
                }
                return a.substring(0, eq + 1) + stripPaths(a.substring(eq + 1));
            }
        }
        return stripPaths(a);
    }

    /** An absolute path (Unix or Windows) at the start or after = : ; , or a space. */
    private static final Pattern PATH = Pattern.compile("(?:^|(?<=[=:;,\\s]))((?:[A-Za-z]:)?[\\\\/][^\\s:;,=]*)");

    static String stripPaths(String s) {
        Matcher m = PATH.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String p = m.group(1).replace('\\', '/');
            String name = p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
            name = name.substring(name.lastIndexOf('/') + 1);
            m.appendReplacement(sb, Matcher.quoteReplacement(".../" + name));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String readQuietly(String path) {
        try {
            return Files.readString(Path.of(path), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * {limitMb, 1 if it is a cgroup limit else 0}. Looks at the cgroup of this
     * process (Docker, Pterodactyl, systemd MemoryMax) and compares it with
     * the machine's memory.
     */
    static long[] memory(Function<String, String> read, Long javaTotalMb) {
        Long machine = null;
        String meminfo = read.apply("/proc/meminfo");
        if (meminfo != null) {
            Matcher m = Pattern.compile("MemTotal:\\s+(\\d+) kB").matcher(meminfo);
            if (m.find()) {
                machine = Long.parseLong(m.group(1)) / 1024;
            }
        }
        Long limit = cgroupLimitMb(read);
        Long base = machine != null ? machine : javaTotalMb;
        if (limit != null && (base == null || limit < base)) {
            return new long[]{limit, 1};
        }
        return new long[]{base == null ? -1 : base, 0};
    }

    static Long cgroupLimitMb(Function<String, String> read) {
        String self = read.apply("/proc/self/cgroup");
        List<String> candidates = new ArrayList<>();
        if (self != null) {
            for (String line : self.split("\n")) {
                String[] parts = line.trim().split(":", 3);
                if (parts.length < 3) {
                    continue;
                }
                if (parts[0].equals("0") && parts[1].isEmpty()) {
                    for (String dir = parts[2]; ; dir = parent(dir)) {
                        candidates.add("/sys/fs/cgroup" + (dir.equals("/") ? "" : dir) + "/memory.max");
                        if (dir.equals("/") || dir.isEmpty()) {
                            break;
                        }
                    }
                } else if (List.of(parts[1].split(",")).contains("memory")) {
                    for (String dir = parts[2]; ; dir = parent(dir)) {
                        candidates.add("/sys/fs/cgroup/memory" + (dir.equals("/") ? "" : dir) + "/memory.limit_in_bytes");
                        if (dir.equals("/") || dir.isEmpty()) {
                            break;
                        }
                    }
                }
            }
        }
        candidates.add("/sys/fs/cgroup/memory.max");
        candidates.add("/sys/fs/cgroup/memory/memory.limit_in_bytes");
        Long best = null;
        for (String c : candidates) {
            String v = read.apply(c);
            if (v == null) {
                continue;
            }
            v = v.trim();
            if (v.isEmpty() || v.equals("max")) {
                continue;
            }
            try {
                long bytes = Long.parseLong(v);
                if (bytes <= 0 || bytes >= (1L << 60)) {
                    continue;
                }
                long mb = bytes / (1024 * 1024);
                if (best == null || mb < best) {
                    best = mb;
                }
            } catch (NumberFormatException ignored) {
                // not a number, skip
            }
        }
        return best;
    }

    private static String parent(String dir) {
        if (dir == null || dir.isEmpty() || dir.equals("/")) {
            return "/";
        }
        int i = dir.lastIndexOf('/');
        return i <= 0 ? "/" : dir.substring(0, i);
    }

    public boolean has(String flag) {
        return args.contains(flag);
    }
}
