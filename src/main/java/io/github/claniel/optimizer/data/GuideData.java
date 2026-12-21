package io.github.claniel.optimizer.data;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The measured guide data the plugin works from: settings, plugin profiles
 * and, once the weekly benchmark has run, the JVM memory overhead.
 *
 * @param source        "bundled" (the snapshot in the jar) or "downloaded" (/advisor update-data)
 * @param fetchedAt     when it was downloaded, or null for the bundled copy
 * @param jvmOverheadMb memory above the heap per JVM style (aikar, defaults, zgc), empty until measured
 * @param jvmEffect     the measured MSPT effect per JVM style, empty until measured
 * @param jvmMeasured   "2026-12-28 on Paper 26.3" or null
 */
public record GuideData(
        List<Setting> settings,
        List<PluginProfile> plugins,
        String homepage,
        String profilesUpdated,
        String benchmarksGeneratedAt,
        Map<String, Integer> jvmOverheadMb,
        Map<String, String> jvmEffect,
        String jvmMeasured,
        String source,
        String fetchedAt,
        List<String> warnings) {

    public Optional<Setting> setting(String id) {
        return settings.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public Optional<PluginProfile> profileFor(String pluginName) {
        return plugins.stream().filter(p -> p.matches(pluginName)).findFirst();
    }

    public String describe() {
        StringBuilder sb = new StringBuilder(source.equals("bundled") ? "bundled snapshot" : "downloaded " + fetchedAt);
        if (profilesUpdated != null) {
            sb.append(", plugin profiles ").append(profilesUpdated);
        }
        sb.append(", benchmarks ").append(benchmarksGeneratedAt == null ? "not run yet" : benchmarksGeneratedAt.substring(0, Math.min(10, benchmarksGeneratedAt.length())));
        return sb.toString();
    }
}
