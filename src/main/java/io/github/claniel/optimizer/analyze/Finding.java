package io.github.claniel.optimizer.analyze;

import java.util.List;

/**
 * One thing the scan found.
 *
 * @param category   config, jvm, java, software, plugin, world or performance
 * @param what       what is wrong right now
 * @param why        why it matters
 * @param measured   the measured effect from the guide's benchmarks, or "not measured yet"
 * @param gameplay   none, low, medium or high: how much players would notice the change
 * @param change     the exact change, in words
 * @param changes    the edits /advisor apply would make (config findings only)
 * @param autoApply  part of /advisor apply all-recommended
 * @param blocked    why /advisor apply cannot make this change, or null when it can
 */
public record Finding(
        String id,
        Severity severity,
        String category,
        String title,
        String what,
        String why,
        String measured,
        String gameplay,
        String gameplayNote,
        String change,
        List<Change> changes,
        boolean restart,
        boolean autoApply,
        String blocked,
        List<String> links) {

    /** One edit in one config file. */
    public record Change(String file, String path, Object from, Object to, String type) {
    }

    public boolean applicable() {
        return !changes.isEmpty() && blocked == null;
    }
}
