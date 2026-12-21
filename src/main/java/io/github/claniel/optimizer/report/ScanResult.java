package io.github.claniel.optimizer.report;

import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.analyze.Severity;
import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.scan.ServerSnapshot;

import java.util.List;

/** One finished scan: what was read, what was found, and where the report files are. */
public record ScanResult(ServerSnapshot snapshot, Analyzer.Result analysis, GuideData data, String pluginVersion,
                         String markdownFile, String jsonFile) {

    public List<Finding> autoApply() {
        return analysis.findings().stream().filter(Finding::autoApply).toList();
    }

    public String counts() {
        return analysis.count(Severity.CRITICAL) + " critical, " + analysis.count(Severity.RECOMMENDED)
                + " recommended, " + analysis.count(Severity.OPTIONAL) + " optional";
    }
}
