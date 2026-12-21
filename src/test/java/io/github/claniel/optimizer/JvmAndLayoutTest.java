package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.JvmAdvice;
import io.github.claniel.optimizer.scan.JvmInfo;
import io.github.claniel.optimizer.scan.ServerLayout;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JvmAndLayoutTest {
    @Test
    void heapPlanMatchesTheGuideCalculator() {
        // 8 GB dedicated machine: 8192 - 800 - 1024 = 6368, rounded down to 6144.
        assertEquals(6144, JvmAdvice.heapPlan(8192, false, null).heapMb());
        // 8 GB container: reserve 5 percent (410), 8192 - 800 - 410 = 6982, rounded to 6912.
        assertEquals(6912, JvmAdvice.heapPlan(8192, true, null).heapMb());
        // Measured overhead replaces the estimate.
        assertEquals(7168, JvmAdvice.heapPlan(8192, true, 600).heapMb());
        assertTrue(JvmAdvice.heapPlan(8192, true, 600).overheadMeasured());
        // Tiny: half of it.
        JvmAdvice.Plan tiny = JvmAdvice.heapPlan(1536, true, null);
        assertEquals(768, tiny.heapMb());
        assertEquals(List.of("tiny"), tiny.notes());
        assertEquals("6G", JvmAdvice.heapArg(6144));
        assertEquals("6912M", JvmAdvice.heapArg(6912));
    }

    @Test
    void scriptsFollowTheJavaVersion() {
        JvmAdvice.Script a25 = JvmAdvice.script("aikar", 8192, false, 25, 4, null, false, "paper.jar");
        assertTrue(a25.args().contains("-XX:+UseCompactObjectHeaders"));
        assertFalse(a25.args().contains("-XX:+ParallelRefProcEnabled"));
        assertEquals("-Xms6G", a25.args().get(0));
        JvmAdvice.Script a21 = JvmAdvice.script("aikar", 8192, false, 21, 4, null, false, "paper.jar");
        assertTrue(a21.args().contains("-XX:+ParallelRefProcEnabled"));
        assertTrue(a21.sh().startsWith("#!/bin/sh\n"));
        assertTrue(a21.bat().contains("\r\n"));
        JvmAdvice.Script big = JvmAdvice.script("aikar", 24576, false, 25, 8, null, false, "paper.jar");
        assertTrue(big.args().contains("-XX:G1HeapRegionSize=16M"));
        assertTrue(big.notes().contains("large-heap"));
        JvmAdvice.Script z = JvmAdvice.script("zgc", 8192, false, 21, 2, null, false, "paper.jar");
        assertTrue(z.args().contains("-XX:+ZGenerational"));
        assertTrue(z.notes().contains("zgc-few-cores"));
        JvmAdvice.Script shared = JvmAdvice.script("defaults", 8192, false, 25, 4, null, true, "x y.jar");
        assertEquals("java -Xms3G -Xmx6G -jar xy.jar --nogui", shared.line());
    }

    @Test
    void readsHeapSizesAndMasksArguments() {
        assertEquals(4096L, JvmInfo.sizeMb("4G"));
        assertEquals(4096L, JvmInfo.sizeMb("4096m"));
        assertEquals(4096L, JvmInfo.sizeMb("4194304k"));
        assertEquals(4096L, JvmInfo.sizeMb("4294967296"));
        assertNull(JvmInfo.sizeMb("lots"));
        JvmInfo j = JvmInfo.of(21, "21.0.1", "v", "vm", "Linux amd64",
                List.of("-Xms2G", "-Xmx6G", "-Dapi.token=abc123", "-javaagent:/srv/agents/agent.jar",
                        "-Dlog4j.configurationFile=C:\\servers\\one\\log4j2.xml", "-XX:G1NewSizePercent=30",
                        "-XX:MaxTenuringThreshold=1", "-XX:InitiatingHeapOccupancyPercent=15", "-Xlog:gc*:logs/gc.log"),
                6144, List.of("G1 Young Generation", "G1 Old Generation"), 4, 8192L, "machine");
        assertEquals(6144L, j.xmxMb());
        assertEquals(2048L, j.xmsMb());
        assertEquals("G1", j.gc());
        assertEquals("aikar", j.tuning());
        assertTrue(j.args().contains("-Dapi.token=***"), j.args().toString());
        assertTrue(j.args().contains("-javaagent:.../agent.jar"), j.args().toString());
        assertTrue(j.args().contains("-Dlog4j.configurationFile=.../log4j2.xml"), j.args().toString());
        assertTrue(j.args().contains("-Xlog:gc*:logs/gc.log"), j.args().toString());
        String joined = String.join(" ", j.args());
        assertFalse(joined.contains("/srv/agents") || joined.contains("servers"), joined);
    }

    @SuppressWarnings("unchecked")
    private static long[] memory(Map<String, String> files, Long javaTotal) throws Exception {
        Method m = JvmInfo.class.getDeclaredMethod("memory", Function.class, Long.class);
        m.setAccessible(true);
        Function<String, String> read = files::get;
        return (long[]) m.invoke(null, read, javaTotal);
    }

    @Test
    void findsContainerLimits() throws Exception {
        Map<String, String> v2 = new HashMap<>();
        v2.put("/proc/meminfo", "MemTotal:       65536000 kB\nMemFree: 1 kB\n");
        v2.put("/proc/self/cgroup", "0::/\n");
        v2.put("/sys/fs/cgroup/memory.max", "4294967296\n");
        assertEquals(4096, memory(v2, null)[0]);
        assertEquals(1, memory(v2, null)[1]);

        Map<String, String> unlimited = new HashMap<>(v2);
        unlimited.put("/sys/fs/cgroup/memory.max", "max\n");
        assertEquals(64000, memory(unlimited, null)[0]);
        assertEquals(0, memory(unlimited, null)[1]);

        Map<String, String> v1 = new HashMap<>();
        v1.put("/proc/meminfo", "MemTotal:       16384000 kB\n");
        v1.put("/proc/self/cgroup", "12:memory:/docker/abc\n11:cpu:/docker/abc\n");
        v1.put("/sys/fs/cgroup/memory/docker/abc/memory.limit_in_bytes", "2147483648");
        v1.put("/sys/fs/cgroup/memory/memory.limit_in_bytes", "9223372036854771712");
        assertEquals(2048, memory(v1, null)[0]);

        Map<String, String> service = new HashMap<>();
        service.put("/proc/meminfo", "MemTotal:       32768000 kB\n");
        service.put("/proc/self/cgroup", "0::/system.slice/minecraft.service\n");
        service.put("/sys/fs/cgroup/system.slice/minecraft.service/memory.max", "12884901888");
        service.put("/sys/fs/cgroup/system.slice/memory.max", "max");
        assertEquals(12288, memory(service, null)[0]);

        // No Linux files at all: what Java reports.
        assertEquals(16384, memory(Map.of(), 16384L)[0]);
    }

    @Test
    void layoutFollowsTheStartCommand() {
        Path root = Path.of("/srv/mc").toAbsolutePath();
        ServerLayout plain = ServerLayout.of(root, "paper-26.3.jar --nogui");
        assertEquals(root.resolve("config/paper-global.yml"), plain.file("config/paper-global.yml").orElseThrow());
        assertEquals("paper-26.3.jar", plain.jarName());
        ServerLayout moved = ServerLayout.of(root, "/srv/jars/server.jar --nogui --bukkit-settings conf/bukkit.yml "
                + "-S conf/spigot.yml --paper-settings-directory=conf/paper -c conf/server.properties");
        assertEquals(root.resolve("conf/bukkit.yml"), moved.file("bukkit.yml").orElseThrow());
        assertEquals(root.resolve("conf/spigot.yml"), moved.file("spigot.yml").orElseThrow());
        assertEquals(root.resolve("conf/paper/paper-world-defaults.yml"),
                moved.file("config/paper-world-defaults.yml").orElseThrow());
        assertEquals(root.resolve("conf/server.properties"), moved.file("server.properties").orElseThrow());
        assertEquals("server.jar", moved.jarName());
        assertEquals("conf/bukkit.yml", moved.display(root.resolve("conf/bukkit.yml")));
        assertFalse(moved.inside(root.resolve("../elsewhere/x.yml")));
        assertEquals("server.jar", ServerLayout.of(root, null).jarName());
    }
}
