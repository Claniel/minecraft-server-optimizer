package io.github.claniel.optimizer.report;

import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.analyze.JvmAdvice;
import io.github.claniel.optimizer.analyze.Severity;
import io.github.claniel.optimizer.data.Values;
import io.github.claniel.optimizer.edit.ChangePlanner;
import io.github.claniel.optimizer.report.Chat.Seg;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/** The report in chat: a summary, pages of findings and one finding in detail. */
public final class ChatReport {
    private final Chat.Out out;
    private final int pageSize;

    public ChatReport(Chat.Out out, int pageSize) {
        this.out = out;
        this.pageSize = Math.max(3, pageSize);
    }

    public Chat.Out out() {
        return out;
    }

    static String color(Severity s) {
        return switch (s) {
            case CRITICAL -> "red";
            case RECOMMENDED -> "gold";
            case OPTIONAL -> "aqua";
        };
    }

    static String tag(Severity s) {
        return switch (s) {
            case CRITICAL -> "[!] ";
            case RECOMMENDED -> "[+] ";
            case OPTIONAL -> "[?] ";
        };
    }

    public int pages(ScanResult r) {
        return Math.max(1, (r.analysis().findings().size() + pageSize - 1) / pageSize);
    }

    public void summary(CommandSender to, ScanResult r) {
        var sw = r.snapshot().software();
        out.send(to, Seg.b("Server scan ", "white"), Seg.c(sw.name() + " " + sw.minecraft(), "aqua"),
                Seg.t(", Java " + r.snapshot().jvm().javaFeature() + ", " + r.snapshot().plugins().size() + " plugins"));
        var perf = r.snapshot().perf();
        if (perf.known()) {
            out.send(to, Seg.t("Tick times: " + ReportWriter.perf(perf)));
        }
        out.send(to, Seg.c(r.analysis().count(Severity.CRITICAL) + " critical", "red"), Seg.t(", "),
                Seg.c(r.analysis().count(Severity.RECOMMENDED) + " recommended", "gold"), Seg.t(", "),
                Seg.c(r.analysis().count(Severity.OPTIONAL) + " optional", "aqua"));
        page(to, r, 1);
        int auto = r.autoApply().size();
        if (auto > 0) {
            out.send(to, Seg.t("Safe set: "), Seg.c("/advisor apply all-recommended", "green")
                    .suggest("/advisor apply all-recommended", "Shows a preview first. Nothing changes until /advisor confirm."),
                    Seg.t(" (" + auto + " settings, preview first)"));
        }
        out.send(to, Seg.t("Full report: "), Seg.c(r.markdownFile(), "white"), Seg.t(" and .json. "),
                Seg.c("[start script]", "aqua").run("/advisor jvm", "JVM flags for this server's memory"));
    }

    public void page(CommandSender to, ScanResult r, int page) {
        List<Finding> all = r.analysis().findings();
        int pages = pages(r);
        int p = Math.min(Math.max(1, page), pages);
        if (all.isEmpty()) {
            out.send(to, Seg.c("Nothing to change. Every checked setting matches the guide.", "green"));
            return;
        }
        for (int i = (p - 1) * pageSize; i < Math.min(all.size(), p * pageSize); i++) {
            Finding f = all.get(i);
            List<Seg> line = new ArrayList<>();
            line.add(Seg.b(tag(f.severity()), color(f.severity())));
            line.add(Seg.c(f.title(), "white").run("/advisor show " + f.id(), "Click for details\n" + f.what()));
            if (f.applicable()) {
                line.add(Seg.t(" "));
                line.add(Seg.c("[apply]", "green").run("/advisor apply " + f.id(),
                        "Preview this change. Nothing is written until /advisor confirm."));
            }
            out.send(to, line);
        }
        if (pages > 1) {
            List<Seg> nav = new ArrayList<>();
            if (p > 1) {
                nav.add(Seg.c("[< prev] ", "aqua").run("/advisor page " + (p - 1), "Page " + (p - 1)));
            }
            nav.add(Seg.t("page " + p + "/" + pages));
            if (p < pages) {
                nav.add(Seg.c(" [next >]", "aqua").run("/advisor page " + (p + 1), "Page " + (p + 1)));
            }
            out.send(to, nav);
        }
    }

    public void show(CommandSender to, Finding f) {
        out.send(to, Seg.b(tag(f.severity()) + f.severity().label() + ": ", color(f.severity())),
                Seg.c(f.title(), "white"), Seg.c(" (" + f.id() + ")", "dark_gray"));
        line(to, "What", f.what());
        line(to, "Why", f.why());
        line(to, "Measured", f.measured());
        line(to, "Gameplay", f.gameplay() + ". " + f.gameplayNote());
        line(to, "Change", f.change());
        if (f.applicable()) {
            out.send(to, Seg.c("[preview this change]", "green").run("/advisor apply " + f.id(),
                    "Nothing is written until /advisor confirm"),
                    Seg.t(f.restart() ? " Needs a restart afterwards." : ""));
        } else if (f.blocked() != null) {
            line(to, "Apply", "by hand. " + f.blocked());
        }
        if (!f.links().isEmpty()) {
            out.send(to, Seg.t("More: "), Seg.c(f.links().get(0), "aqua"));
        }
    }

    private void line(CommandSender to, String label, String text) {
        out.send(to, Seg.c(label + ": ", "yellow"), Seg.t(text));
    }

    public void preview(CommandSender to, ChangePlanner.Plan plan, String confirmHint) {
        out.send(to, Seg.b("Preview: ", "white"), Seg.t(plan.changeCount() + " changes in " + plan.files().size()
                + " files. Nothing is written yet."));
        for (ChangePlanner.FileEdit e : plan.files()) {
            out.send(to, Seg.c(e.display(), "aqua"));
            for (Finding.Change c : e.changes()) {
                out.send(to, Seg.t("  " + c.path() + ": "), Seg.c(Values.show(c.from()), "red"), Seg.t(" -> "),
                        Seg.c(Values.show(c.to()), "green"));
            }
        }
        for (String s : plan.skipped()) {
            out.send(to, Seg.c("Skipped ", "gold"), Seg.t(s));
        }
        for (Finding f : plan.findings()) {
            if (f.gameplay().equals("medium") || f.gameplay().equals("high")) {
                out.send(to, Seg.c("Gameplay: ", "gold"), Seg.t(f.id() + " has " + f.gameplay()
                        + " gameplay impact. " + f.gameplayNote()));
            }
        }
        out.send(to, Seg.t("All of these files are read at startup, so the changes need a restart."));
        out.send(to, Seg.t("Type "), Seg.c("/advisor confirm", "green").run("/advisor confirm", "Write the changes"),
                Seg.t(" " + confirmHint + ", or "), Seg.c("/advisor cancel", "red").run("/advisor cancel", "Drop them"));
    }

    public void scripts(CommandSender to, List<JvmAdvice.Script> scripts, String reportFile) {
        if (scripts.isEmpty()) {
            out.plain(to, "The memory size could not be read, so there are no start script lines.");
            return;
        }
        JvmAdvice.Plan plan = scripts.get(0).plan();
        out.send(to, Seg.b("Start script lines ", "white"), Seg.t("(printed only, your start script is not touched)"));
        out.send(to, Seg.t("Heap "), Seg.c(JvmAdvice.heapArg(plan.heapMb()), "green"), Seg.t(" of "
                + ReportWriter.mb(plan.totalMb()) + ": " + ReportWriter.mb(plan.overheadMb()) + " for the JVM outside the heap"
                + (plan.overheadMeasured() ? " (measured)" : " (estimate)") + ", " + ReportWriter.mb(plan.reserveMb())
                + " reserve."));
        for (JvmAdvice.Script s : scripts) {
            out.send(to, Seg.c(s.title() + ":", "yellow"));
            out.send(to, Seg.c(s.line(), "white").suggest(s.line(), "Click to put it in the chat box to copy"));
            for (String n : s.noteTexts()) {
                out.send(to, Seg.c("  " + n, "dark_gray"));
            }
        }
        out.send(to, Seg.t(".sh and .bat versions: "), Seg.c(reportFile, "white"));
    }
}
