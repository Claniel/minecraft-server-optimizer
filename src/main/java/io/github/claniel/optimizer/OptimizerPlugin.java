package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.Analyzer;
import io.github.claniel.optimizer.command.AdvisorCommand;
import io.github.claniel.optimizer.data.DataParser;
import io.github.claniel.optimizer.data.DataStore;
import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.edit.BackupStore;
import io.github.claniel.optimizer.edit.PendingStore;
import io.github.claniel.optimizer.gui.FindingsGui;
import io.github.claniel.optimizer.platform.LiveCollector;
import io.github.claniel.optimizer.platform.Platform;
import io.github.claniel.optimizer.platform.Tasks;
import io.github.claniel.optimizer.report.Chat;
import io.github.claniel.optimizer.report.ChatReport;
import io.github.claniel.optimizer.report.ReportWriter;
import io.github.claniel.optimizer.report.ScanResult;
import io.github.claniel.optimizer.scan.ConfigSet;
import io.github.claniel.optimizer.scan.JvmInfo;
import io.github.claniel.optimizer.scan.ServerLayout;
import io.github.claniel.optimizer.scan.ServerSnapshot;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;

/**
 * ServerOptimizer: scans the server and recommends measured settings from the
 * Minecraft server optimization guide. It only changes config files after
 * /advisor apply and /advisor confirm, with a backup first.
 */
public final class OptimizerPlugin extends JavaPlugin {
    private static final int KEEP_REPORTS = 20;

    private Platform platform;
    private Tasks tasks;
    private volatile GuideData data;
    private volatile Settings settings;
    private volatile ScanResult last;
    private ChatReport chat;
    private PendingStore pending;
    private FindingsGui gui;

    /** What config.yml says. */
    public record Settings(String playstyle, Integer players, int worstChunks, boolean worldSizes, int pageSize,
                           Analyzer.Options options, boolean dataUpdates, String dataBaseUrl, int dataTimeout) {
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        platform = Platform.detect();
        tasks = Tasks.create(this, platform.folia());
        settings = readSettings(getConfig());
        if (!reloadData()) {
            getLogger().severe("The bundled guide data could not be read; the plugin turns itself off.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        pending = new PendingStore(Clock.systemUTC());
        chat = new ChatReport(Chat.create(platform.paperApi()), settings.pageSize());
        if (platform.paperApi()) {
            gui = new FindingsGui((p, cmd) -> tasks.nextTick(p, () -> {
                p.closeInventory();
                p.performCommand(cmd);
            }));
            getServer().getPluginManager().registerEvents(gui, this);
        }
        PluginCommand cmd = getCommand("advisor");
        if (cmd != null) {
            AdvisorCommand handler = new AdvisorCommand(this);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }
        getLogger().info("Ready on " + platform.describe() + ". Run /advisor scan. "
                + (platform.applyBlocked() == null ? "" : "Apply is off here: " + platform.applyBlocked()));
    }

    /** Reloads config.yml and the guide data. */
    public void reloadAll() {
        reloadConfig();
        settings = readSettings(getConfig());
        chat = new ChatReport(Chat.create(platform.paperApi()), settings.pageSize());
        reloadData();
    }

    private boolean reloadData() {
        try {
            GuideData d = DataStore.load(DataStore.classpath(getClass().getClassLoader()), dataDir(),
                    settings.dataUpdates(), msg -> getLogger().warning(msg));
            data = d;
            for (String n : DataStore.notes(d)) {
                getLogger().info(n);
            }
            return true;
        } catch (IOException | DataParser.DataException e) {
            getLogger().log(Level.SEVERE, "Could not load the guide data", e);
            return data != null;
        }
    }

    Settings readSettings(FileConfiguration c) {
        String playstyle = c.getString("profile.playstyle", "survival").toLowerCase(Locale.ROOT);
        if (!Set.of("survival", "smp", "minigames", "farms").contains(playstyle)) {
            getLogger().warning("profile.playstyle '" + playstyle + "' is not survival, smp, minigames or farms; using survival.");
            playstyle = "survival";
        }
        Integer players = null;
        Object pv = c.get("profile.players", "auto");
        if (pv instanceof Number n && n.intValue() > 0) {
            players = n.intValue();
        }
        String impact = c.getString("apply.max-gameplay-impact", "low").toLowerCase(Locale.ROOT);
        if (!Set.of("none", "low", "medium").contains(impact)) {
            getLogger().warning("apply.max-gameplay-impact must be none, low or medium; using low.");
            impact = "low";
        }
        Set<String> never = new HashSet<>();
        for (String s : c.getStringList("apply.never-change")) {
            never.add(s.trim().toLowerCase(Locale.ROOT));
        }
        Analyzer.Options opt = new Analyzer.Options(c.getInt("scan.chunk-entities-warn", 250),
                c.getInt("scan.chunk-entities-critical", 1000), c.getInt("scan.chunk-block-entities-warn", 300),
                c.getInt("scan.chunk-hoppers-warn", 100), c.getInt("scan.world-items-warn", 1500),
                c.getInt("scan.armor-stands-many", 200), Set.copyOf(never), impact,
                platform == null ? null : platform.applyBlocked());
        return new Settings(playstyle, players, Math.max(1, c.getInt("scan.worst-chunks", 5)),
                c.getBoolean("scan.world-sizes", true), c.getInt("chat.page-size", 8), opt,
                c.getBoolean("data-updates.enabled", false),
                c.getString("data-updates.base-url", "https://raw.githubusercontent.com/Claniel/minecraft-server-optimization/main/"),
                Math.max(3, c.getInt("data-updates.timeout-seconds", 15)));
    }

    // ------------------------------------------------------------------ scanning

    /** The live part on the server thread; call from the main thread or Folia's global region. */
    public LiveCollector.Live collectLive() {
        return LiveCollector.collect(this, platform, settings.worstChunks());
    }

    /** The file part and the analysis. Call off the server thread. */
    public ScanResult finishScan(LiveCollector.Live live, boolean writeReports) throws IOException {
        Settings st = settings;
        ServerLayout layout = layout();
        List<ConfigSet.WorldRef> refs = new ArrayList<>();
        for (ServerSnapshot.WorldStats w : live.worlds()) {
            refs.add(new ConfigSet.WorldRef(w.name(), w.folder()));
        }
        ConfigSet configs = ConfigSet.read(layout, refs);
        List<ServerSnapshot.WorldStats> worlds = new ArrayList<>();
        for (ServerSnapshot.WorldStats w : live.worlds()) {
            worlds.add(st.worldSizes() ? LiveCollector.withSize(w, LiveCollector.folderSize(w.folder())) : w);
        }
        ServerSnapshot.Profile profile;
        if (st.players() != null) {
            profile = new ServerSnapshot.Profile(st.playstyle(), st.players(), true);
        } else {
            int max = live.maxPlayers();
            try {
                String prop = configs.property("max-players");
                if (prop != null) {
                    max = Integer.parseInt(prop.trim());
                }
            } catch (NumberFormatException ignored) {
                // keep the server's own number
            }
            profile = new ServerSnapshot.Profile(st.playstyle(), Math.max(1, max), false);
        }
        ServerSnapshot snap = new ServerSnapshot(platform.software(), JvmInfo.current(), configs, live.plugins(),
                List.copyOf(worlds), live.perf(), profile, live.commands(), live.hopperMoveListeners(),
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        Analyzer.Result result = Analyzer.analyze(snap, data, st.options());
        String md = "";
        String js = "";
        if (writeReports) {
            Path dir = getDataFolder().toPath().resolve("reports");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            ScanResult draft = new ScanResult(snap, result, data, version(),
                    layout.display(dir.resolve("latest.md")), layout.display(dir.resolve("latest.json")));
            String mdText = ReportWriter.markdown(draft);
            String jsonText = ReportWriter.json(draft);
            Files.writeString(dir.resolve("scan-" + stamp + ".md"), mdText, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("scan-" + stamp + ".json"), jsonText, StandardCharsets.UTF_8);
            BackupStore.writeAtomically(dir.resolve("latest.md"), mdText.getBytes(StandardCharsets.UTF_8));
            BackupStore.writeAtomically(dir.resolve("latest.json"), jsonText.getBytes(StandardCharsets.UTF_8));
            pruneReports(dir);
            md = draft.markdownFile();
            js = draft.jsonFile();
        }
        ScanResult r = new ScanResult(snap, result, data, version(), md, js);
        last = r;
        return r;
    }

    private static void pruneReports(Path dir) {
        List<Path> scans = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "scan-*.{md,json}")) {
            for (Path p : ds) {
                scans.add(p);
            }
        } catch (IOException e) {
            return;
        }
        scans.sort(null);
        int remove = scans.size() - KEEP_REPORTS * 2;
        for (int i = 0; i < remove; i++) {
            try {
                Files.deleteIfExists(scans.get(i));
            } catch (IOException ignored) {
                // an old report that cannot be removed does no harm
            }
        }
    }

    // ------------------------------------------------------------------ accessors

    public ServerLayout layout() {
        return ServerLayout.of(Path.of("").toAbsolutePath(), System.getProperty("sun.java.command"));
    }

    public BackupStore backups() {
        return new BackupStore(getDataFolder().toPath().resolve("backups"), layout(), Clock.systemDefaultZone());
    }

    public Path dataDir() {
        return getDataFolder().toPath().resolve("data");
    }

    public void setData(GuideData d) {
        data = d;
    }

    public GuideData data() {
        return data;
    }

    public Settings settings() {
        return settings;
    }

    public ScanResult last() {
        return last;
    }

    public Platform platform() {
        return platform;
    }

    public Tasks tasks() {
        return tasks;
    }

    public ChatReport chat() {
        return chat;
    }

    public PendingStore pending() {
        return pending;
    }

    public FindingsGui gui() {
        return gui;
    }

    @SuppressWarnings("deprecation")
    public String version() {
        return getDescription().getVersion();
    }
}
