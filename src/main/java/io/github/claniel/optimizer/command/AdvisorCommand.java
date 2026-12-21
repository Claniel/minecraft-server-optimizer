package io.github.claniel.optimizer.command;

import io.github.claniel.optimizer.OptimizerPlugin;
import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.data.DataUpdater;
import io.github.claniel.optimizer.edit.Applier;
import io.github.claniel.optimizer.edit.BackupStore;
import io.github.claniel.optimizer.edit.ChangePlanner;
import io.github.claniel.optimizer.edit.PendingStore;
import io.github.claniel.optimizer.platform.LiveCollector;
import io.github.claniel.optimizer.report.Chat;
import io.github.claniel.optimizer.report.Chat.Seg;
import io.github.claniel.optimizer.report.ScanResult;
import io.github.claniel.optimizer.scan.JvmInfo;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

/** /advisor and its subcommands. Every subcommand checks its own permission. */
public final class AdvisorCommand implements TabExecutor {
    static final String P_SCAN = "serveroptimizer.scan";
    static final String P_APPLY = "serveroptimizer.apply";
    static final String P_ROLLBACK = "serveroptimizer.rollback";
    static final String P_UPDATE = "serveroptimizer.update";
    static final String P_RELOAD = "serveroptimizer.reload";

    private final OptimizerPlugin plugin;
    private final AtomicBoolean busy = new AtomicBoolean();

    public AdvisorCommand(OptimizerPlugin plugin) {
        this.plugin = plugin;
    }

    private Chat.Out out() {
        return plugin.chat().out();
    }

    private static String who(CommandSender s) {
        return s instanceof Player p ? p.getUniqueId().toString() : "console";
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label,
                             @NotNull String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        String[] rest = args.length == 0 ? new String[0] : java.util.Arrays.copyOfRange(args, 1, args.length);
        switch (sub) {
            case "scan" -> {
                if (allowed(sender, P_SCAN)) {
                    scan(sender);
                }
            }
            case "page" -> {
                if (allowed(sender, P_SCAN) && haveScan(sender)) {
                    plugin.chat().page(sender, plugin.last(), rest.length > 0 ? parse(rest[0], 1) : 1);
                }
            }
            case "show" -> {
                if (allowed(sender, P_SCAN) && haveScan(sender)) {
                    show(sender, rest);
                }
            }
            case "jvm" -> {
                if (allowed(sender, P_SCAN)) {
                    jvm(sender);
                }
            }
            case "gui" -> {
                if (allowed(sender, P_SCAN)) {
                    gui(sender, rest.length > 0 ? parse(rest[0], 1) : 1);
                }
            }
            case "apply" -> {
                if (allowed(sender, P_APPLY)) {
                    apply(sender, rest);
                }
            }
            case "confirm" -> {
                if (sender.hasPermission(P_APPLY) || sender.hasPermission(P_ROLLBACK)) {
                    confirm(sender);
                } else {
                    allowed(sender, P_APPLY);
                }
            }
            case "cancel" -> {
                boolean had = plugin.pending().cancel(who(sender));
                out().plain(sender, had ? "Cancelled. Nothing was changed." : "Nothing was waiting for confirmation.");
            }
            case "rollback" -> {
                if (allowed(sender, P_ROLLBACK)) {
                    rollback(sender, rest.length > 0 ? rest[0] : null);
                }
            }
            case "backups" -> {
                if (allowed(sender, P_ROLLBACK)) {
                    backups(sender);
                }
            }
            case "update-data" -> {
                if (allowed(sender, P_UPDATE)) {
                    updateData(sender);
                }
            }
            case "reload" -> {
                if (allowed(sender, P_RELOAD)) {
                    plugin.reloadAll();
                    out().plain(sender, "Reloaded config.yml and the guide data (" + plugin.data().describe() + ").");
                }
            }
            default -> help(sender);
        }
        return true;
    }

    private boolean allowed(CommandSender s, String perm) {
        if (s.hasPermission(perm)) {
            return true;
        }
        out().send(s, Seg.c("You need the permission " + perm + ".", "red"));
        return false;
    }

    private boolean haveScan(CommandSender s) {
        if (plugin.last() == null) {
            out().send(s, Seg.t("No scan yet. Run "), Seg.c("/advisor scan", "green").run("/advisor scan", "Scan now"),
                    Seg.t(" first."));
            return false;
        }
        return true;
    }

    private static int parse(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void help(CommandSender s) {
        Chat.Out o = out();
        o.send(s, Seg.b("ServerOptimizer " + plugin.version(), "white"), Seg.t(" on " + plugin.platform().describe()));
        o.send(s, Seg.c("/advisor scan", "green").run("/advisor scan", "Scan now"), Seg.t(" read the server and list findings (changes nothing)"));
        o.send(s, Seg.c("/advisor page <n>", "green"), Seg.t(", "), Seg.c("/advisor show <id>", "green"),
                Seg.t(", "), Seg.c("/advisor gui", "green"), Seg.t(" browse the last scan"));
        o.send(s, Seg.c("/advisor jvm", "green"), Seg.t(" start script lines for this server's memory (printed only)"));
        o.send(s, Seg.c("/advisor apply <id ...|all-recommended>", "green"), Seg.t(" preview changes, then "),
                Seg.c("/advisor confirm", "green"), Seg.t(" within 60 seconds"));
        o.send(s, Seg.c("/advisor rollback [backup]", "green"), Seg.t(", "), Seg.c("/advisor backups", "green"),
                Seg.t(" put files back from a backup"));
        o.send(s, Seg.c("/advisor update-data", "green"), Seg.t(" download newer guide data (off by default), "),
                Seg.c("/advisor reload", "green"));
    }

    // ------------------------------------------------------------------ scan

    /** Collects on the server thread, then reads files and analyses off it, then calls back on the sender's thread. */
    private void runScan(CommandSender sender, boolean writeReports, Consumer<ScanResult> then) {
        if (!busy.compareAndSet(false, true)) {
            out().plain(sender, "A scan or a change is running already. Try again in a moment.");
            return;
        }
        plugin.tasks().global(() -> {
            LiveCollector.Live live;
            try {
                live = plugin.collectLive();
            } catch (RuntimeException | LinkageError e) {
                busy.set(false);
                plugin.getLogger().log(Level.WARNING, "Reading the server failed", e);
                plugin.tasks().forSender(sender, () -> out().send(sender,
                        Seg.c("The scan failed: " + e + ". See the server log.", "red")));
                return;
            }
            plugin.tasks().async(() -> {
                try {
                    ScanResult r = plugin.finishScan(live, writeReports);
                    plugin.tasks().forSender(sender, () -> then.accept(r));
                } catch (IOException | RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "The scan failed", e);
                    plugin.tasks().forSender(sender, () -> out().send(sender,
                            Seg.c("The scan failed: " + e + ". See the server log.", "red")));
                } finally {
                    busy.set(false);
                }
            });
        });
    }

    private void scan(CommandSender sender) {
        out().plain(sender, "Scanning the server. This changes nothing.");
        runScan(sender, true, r -> {
            plugin.getLogger().info("Scan finished: " + r.counts() + ". all-recommended: " + r.autoApply().size()
                    + " settings. Report: " + r.markdownFile());
            plugin.chat().summary(sender, r);
        });
    }

    private void show(CommandSender sender, String[] rest) {
        if (rest.length == 0) {
            out().plain(sender, "Usage: /advisor show <id>. The ids are in /advisor scan.");
            return;
        }
        plugin.last().analysis().find(rest[0]).ifPresentOrElse(f -> plugin.chat().show(sender, f),
                () -> out().plain(sender, "No finding " + rest[0] + " in the last scan."));
    }

    private void jvm(CommandSender sender) {
        ScanResult r = plugin.last();
        if (r != null) {
            plugin.chat().scripts(sender, r.analysis().scripts(), r.markdownFile());
            return;
        }
        plugin.tasks().async(() -> {
            var scripts = Analyzer.scripts(JvmInfo.current(), plugin.data(), plugin.layout().jarName());
            plugin.tasks().forSender(sender, () -> plugin.chat().scripts(sender, scripts,
                    "the report of /advisor scan"));
        });
    }

    private void gui(CommandSender sender, int page) {
        if (!(sender instanceof Player p)) {
            out().plain(sender, "The GUI is for players. Use /advisor page in the console.");
            return;
        }
        if (plugin.gui() == null) {
            out().plain(sender, "The GUI needs Paper. Use /advisor page and /advisor show.");
            return;
        }
        if (!haveScan(sender)) {
            return;
        }
        plugin.tasks().forSender(p, () -> plugin.gui().open(p, plugin.last(), page));
    }

    // ------------------------------------------------------------------ apply and confirm

    private void apply(CommandSender sender, String[] ids) {
        String blocked = plugin.platform().applyBlocked();
        if (blocked != null) {
            out().send(sender, Seg.c(blocked, "gold"));
            return;
        }
        if (ids.length == 0) {
            out().plain(sender, "Usage: /advisor apply <id ...> or /advisor apply all-recommended. Nothing is written "
                    + "until /advisor confirm.");
            return;
        }
        out().plain(sender, "Checking the current files...");
        runScan(sender, false, r -> {
            Set<Finding> chosen = new LinkedHashSet<>();
            List<String> problems = new ArrayList<>();
            for (String raw : ids) {
                String id = raw.toLowerCase(Locale.ROOT);
                if (id.equals("all-recommended")) {
                    chosen.addAll(r.autoApply());
                    continue;
                }
                var f = r.analysis().find(id);
                if (f.isEmpty()) {
                    problems.add(id + ": no such finding now (it may already match the guide)");
                } else if (!f.get().applicable()) {
                    problems.add(id + ": " + (f.get().blocked() == null ? "nothing to change" : f.get().blocked()));
                } else {
                    chosen.add(f.get());
                }
            }
            for (String p : problems) {
                out().send(sender, Seg.c("Skipped ", "gold"), Seg.t(p));
            }
            if (chosen.isEmpty()) {
                out().plain(sender, "Nothing to apply.");
                return;
            }
            plugin.tasks().async(() -> {
                ChangePlanner.Plan plan = ChangePlanner.plan(plugin.layout(), List.copyOf(chosen));
                plugin.tasks().forSender(sender, () -> {
                    if (plan.empty()) {
                        for (String s : plan.skipped()) {
                            out().send(sender, Seg.c("Skipped ", "gold"), Seg.t(s));
                        }
                        out().plain(sender, "Nothing could be applied safely, so nothing was changed.");
                        return;
                    }
                    List<String> ids2 = plan.findings().stream().map(Finding::id).toList();
                    plugin.pending().put(who(sender), PendingStore.Kind.APPLY, plan, null, ids2);
                    writePendingDiff(sender, plan);
                    plugin.chat().preview(sender, plan, "within " + PendingStore.TTL.toSeconds() + " seconds");
                    plugin.getLogger().info("Apply preview for " + sender.getName() + ": " + plan.changeCount()
                            + " changes in " + plan.files().size() + " files (" + String.join(", ", ids2)
                            + "). Waiting for /advisor confirm.");
                });
            });
        });
    }

    private void writePendingDiff(CommandSender sender, ChangePlanner.Plan plan) {
        List<String> lines = new ArrayList<>();
        for (ChangePlanner.FileEdit e : plan.files()) {
            lines.addAll(e.diff());
        }
        plugin.tasks().async(() -> {
            try {
                Path dir = plugin.getDataFolder().toPath().resolve("pending");
                Files.createDirectories(dir);
                String name = sender instanceof Player p ? p.getName() : "console";
                Files.writeString(dir.resolve(name.replaceAll("[^A-Za-z0-9_]", "_") + ".diff"),
                        String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // the diff file is only a convenience
            }
        });
    }

    private void confirm(CommandSender sender) {
        PendingStore.Taken t = plugin.pending().take(who(sender));
        if (!t.present()) {
            out().plain(sender, t.expired() ? "That preview expired after " + PendingStore.TTL.toSeconds()
                    + " seconds. Run the command again." : "Nothing is waiting for confirmation.");
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            out().plain(sender, "A scan or a change is running already. Run the command again in a moment.");
            return;
        }
        PendingStore.Action a = t.action();
        plugin.tasks().async(() -> {
            try {
                BackupStore store = plugin.backups();
                if (a.kind() == PendingStore.Kind.APPLY) {
                    Applier.Outcome o = Applier.apply(a.plan(), store);
                    if (o.ok()) {
                        plugin.getLogger().info("Applied " + a.plan().changeCount() + " changes to "
                                + o.files().size() + " files (" + String.join(", ", a.summary()) + "). Backup "
                                + o.backup().id() + ". Restart to use them.");
                    } else {
                        plugin.getLogger().warning("Apply failed: " + o.message());
                    }
                    plugin.tasks().forSender(sender, () -> {
                        out().send(sender, Seg.c(o.message(), o.ok() ? "green" : "red"));
                        if (o.ok()) {
                            out().send(sender, Seg.t("Backup "), Seg.c(o.backup().id(), "white"),
                                    Seg.t(". Restart the server to use the new values. Undo with "),
                                    Seg.c("/advisor rollback " + o.backup().id(), "aqua")
                                            .suggest("/advisor rollback " + o.backup().id(), "Put the files back"));
                            if (Bukkit.getPluginManager().getPlugin("ServerStressTest") != null) {
                                out().send(sender, Seg.t("To check the effect under load, run the same "),
                                        Seg.c("/stresstest start 20 mixed 5m", "aqua")
                                                .suggest("/stresstest start 20 mixed 5m", "Fake players, then a lag report"),
                                        Seg.t(" before and after the restart and compare the reports."));
                            }
                        }
                    });
                } else {
                    Applier.Outcome o = Applier.restore(store, a.rollback());
                    if (o.ok()) {
                        plugin.getLogger().info("Rollback of " + a.rollback().id() + " done: " + o.files().size()
                                + " files restored byte for byte. The files before the rollback are in backup "
                                + o.backup().id() + ".");
                    } else {
                        plugin.getLogger().warning("Rollback failed: " + o.message());
                    }
                    plugin.tasks().forSender(sender, () -> {
                        out().send(sender, Seg.c(o.message(), o.ok() ? "green" : "red"));
                        if (o.ok()) {
                            out().plain(sender, "Restart the server to use them. The files as they were just now are in backup "
                                    + o.backup().id() + ".");
                        }
                    });
                }
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Confirm failed", e);
                plugin.tasks().forSender(sender, () -> out().send(sender, Seg.c("Failed: " + e, "red")));
            } finally {
                busy.set(false);
            }
        });
    }

    // ------------------------------------------------------------------ rollback

    private void rollback(CommandSender sender, String id) {
        plugin.tasks().async(() -> {
            BackupStore store = plugin.backups();
            try {
                List<BackupStore.Manifest> all = store.list();
                BackupStore.Manifest m;
                if (id == null) {
                    m = all.stream().filter(x -> x.kind().equals("apply")).findFirst().orElse(null);
                } else {
                    m = store.get(id).orElse(null);
                }
                if (m == null) {
                    plugin.tasks().forSender(sender, () -> out().plain(sender, id == null
                            ? "There is no backup from /advisor apply yet." : "No backup " + id + ". See /advisor backups."));
                    return;
                }
                List<Applier.RestoreItem> items = Applier.previewRestore(store, m);
                BackupStore.Manifest chosen = m;
                plugin.tasks().forSender(sender, () -> {
                    boolean any = items.stream().anyMatch(Applier.RestoreItem::differs);
                    out().send(sender, Seg.b("Rollback preview: ", "white"), Seg.t("backup " + chosen.id() + " from "
                            + chosen.created() + " (" + chosen.note() + ")"));
                    for (Applier.RestoreItem it : items) {
                        out().send(sender, Seg.c("  " + it.entry().path(), "aqua"), Seg.t(it.differs()
                                ? (it.editedSince() ? " will be restored. It was edited after the plugin changed it; "
                                + "that version goes into a new backup first." : " will be restored")
                                : " already matches the backup"));
                    }
                    if (!any) {
                        out().plain(sender, "Nothing to restore.");
                        return;
                    }
                    plugin.pending().put(who(sender), PendingStore.Kind.ROLLBACK, null, chosen, List.of(chosen.id()));
                    out().send(sender, Seg.t("Type "), Seg.c("/advisor confirm", "green").run("/advisor confirm", "Restore"),
                            Seg.t(" within " + PendingStore.TTL.toSeconds() + " seconds, or "),
                            Seg.c("/advisor cancel", "red").run("/advisor cancel", "Keep the files as they are"));
                    plugin.getLogger().info("Rollback preview for " + sender.getName() + ": backup " + chosen.id()
                            + ". Waiting for /advisor confirm.");
                });
            } catch (IOException e) {
                plugin.tasks().forSender(sender, () -> out().send(sender, Seg.c("Cannot roll back: " + e.getMessage(), "red")));
            }
        });
    }

    private void backups(CommandSender sender) {
        plugin.tasks().async(() -> {
            List<BackupStore.Manifest> all;
            try {
                all = plugin.backups().list();
            } catch (IOException e) {
                all = List.of();
            }
            List<BackupStore.Manifest> list = all;
            plugin.tasks().forSender(sender, () -> {
                if (list.isEmpty()) {
                    out().plain(sender, "No backups yet. /advisor apply makes one before every change.");
                    return;
                }
                out().send(sender, Seg.b("Backups ", "white"), Seg.t("(newest first, in plugins/"
                        + plugin.getName() + "/backups)"));
                for (BackupStore.Manifest m : list.subList(0, Math.min(10, list.size()))) {
                    List<String> files = m.files().stream().map(BackupStore.Entry::path).toList();
                    out().send(sender, Seg.c(m.id(), "aqua").suggest("/advisor rollback " + m.id(), "Roll back to this"),
                            Seg.t(" " + m.kind() + ", " + String.join(", ", files)));
                }
            });
        });
    }

    // ------------------------------------------------------------------ data

    private void updateData(CommandSender sender) {
        OptimizerPlugin.Settings st = plugin.settings();
        if (!st.dataUpdates()) {
            out().plain(sender, "Downloading guide data is off. To turn it on, set data-updates.enabled: true in "
                    + "plugins/" + plugin.getName() + "/config.yml and run /advisor reload. It downloads over HTTPS from "
                    + st.dataBaseUrl());
            return;
        }
        out().plain(sender, "Downloading the guide data...");
        plugin.tasks().async(() -> {
            DataUpdater.Result res = DataUpdater.update(st.dataBaseUrl(),
                    DataUpdater.http(Duration.ofSeconds(st.dataTimeout()), "ServerOptimizer/" + plugin.version()
                            + " (+https://github.com/Claniel/minecraft-server-optimizer)"),
                    plugin.dataDir(), Clock.systemUTC());
            if (res.ok()) {
                plugin.setData(res.data());
                plugin.getLogger().info("Guide data " + res.message());
            } else {
                plugin.getLogger().warning("Guide data update: " + res.message());
            }
            plugin.tasks().forSender(sender, () -> out().send(sender, Seg.c(res.message(), res.ok() ? "green" : "gold")));
        });
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias,
                                      @NotNull String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String[] s : new String[][]{{"scan", P_SCAN}, {"page", P_SCAN}, {"show", P_SCAN}, {"jvm", P_SCAN},
                    {"gui", P_SCAN}, {"apply", P_APPLY}, {"confirm", P_APPLY}, {"cancel", P_APPLY},
                    {"rollback", P_ROLLBACK}, {"backups", P_ROLLBACK}, {"update-data", P_UPDATE},
                    {"reload", P_RELOAD}}) {
                if (sender.hasPermission(s[1])) {
                    out.add(s[0]);
                }
            }
        } else {
            ScanResult r = plugin.last();
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("apply") && sender.hasPermission(P_APPLY)) {
                out.add("all-recommended");
                if (r != null) {
                    r.analysis().findings().stream().filter(Finding::applicable).forEach(f -> out.add(f.id()));
                }
            } else if (sub.equals("show") && r != null && args.length == 2) {
                r.analysis().findings().forEach(f -> out.add(f.id()));
            } else if ((sub.equals("page") || sub.equals("gui")) && r != null && args.length == 2) {
                for (int i = 1; i <= plugin.chat().pages(r); i++) {
                    out.add(String.valueOf(i));
                }
            }
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return out.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(last)).toList();
    }
}
