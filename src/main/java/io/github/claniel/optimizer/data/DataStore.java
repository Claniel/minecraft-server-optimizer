package io.github.claniel.optimizer.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Loads the guide data: the snapshot bundled in the jar, or a newer copy that
 * /advisor update-data saved. Any problem with the downloaded copy falls back
 * to the bundled one.
 */
public final class DataStore {
    public static final String RECS = "recommendations.json";
    public static final String PROFILES = "plugin-profiles.json";
    public static final String SUMMARY = "summary.json";
    public static final String FETCHED = "fetched.json";

    private DataStore() {
    }

    /** Reads a bundled file by name, for example "recommendations.json". */
    @FunctionalInterface
    public interface Bundled {
        String read(String name) throws IOException;
    }

    public static Bundled classpath(ClassLoader loader) {
        return name -> {
            try (InputStream in = loader.getResourceAsStream("data/" + name)) {
                if (in == null) {
                    return null;
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        };
    }

    public static GuideData build(String recsJson, String profilesJson, String summaryJson, String source,
                                  String fetchedAt) throws DataParser.DataException {
        DataParser.Recommendations recs = DataParser.recommendations(recsJson);
        DataParser.Profiles profiles = DataParser.profiles(profilesJson);
        DataParser.JvmOverhead jvm = summaryJson == null ? DataParser.JvmOverhead.NONE
                : DataParser.jvmOverhead(summaryJson);
        return new GuideData(recs.settings(), profiles.plugins(), recs.homepage(), profiles.updated(),
                recs.benchmarksGeneratedAt(), jvm.mb(), jvm.effect(), jvm.measured(), source, fetchedAt, recs.warnings());
    }

    public static GuideData bundled(Bundled bundled) throws IOException, DataParser.DataException {
        String recs = bundled.read(RECS);
        String profiles = bundled.read(PROFILES);
        if (recs == null || profiles == null) {
            throw new IOException("the jar has no bundled guide data");
        }
        return build(recs, profiles, bundled.read(SUMMARY), "bundled", null);
    }

    /**
     * The data to use: the downloaded copy when {@code useDownloaded} is set and
     * it is valid and not older than the bundled snapshot, else the bundled one.
     */
    public static GuideData load(Bundled bundled, Path downloadedDir, boolean useDownloaded, Consumer<String> log)
            throws IOException, DataParser.DataException {
        GuideData base = bundled(bundled);
        if (!useDownloaded || downloadedDir == null || !Files.isRegularFile(downloadedDir.resolve(RECS))) {
            return base;
        }
        try {
            GuideData d = readDownloaded(downloadedDir);
            if (DataParser.compareVersions(d.profilesUpdated(), base.profilesUpdated()) < 0) {
                log.accept("The downloaded guide data is older than the snapshot in this jar; using the snapshot.");
                return base;
            }
            return d;
        } catch (IOException | DataParser.DataException e) {
            log.accept("The downloaded guide data could not be used (" + e.getMessage() + "); using the bundled snapshot.");
            return base;
        }
    }

    static GuideData readDownloaded(Path dir) throws IOException, DataParser.DataException {
        String recs = Files.readString(dir.resolve(RECS), StandardCharsets.UTF_8);
        String profiles = Files.readString(dir.resolve(PROFILES), StandardCharsets.UTF_8);
        Path summary = dir.resolve(SUMMARY);
        String sum = Files.isRegularFile(summary) ? Files.readString(summary, StandardCharsets.UTF_8) : null;
        String fetchedAt = null;
        Path fetched = dir.resolve(FETCHED);
        if (Files.isRegularFile(fetched)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(fetched, StandardCharsets.UTF_8)).getAsJsonObject();
                fetchedAt = o.get("fetched_at").getAsString();
            } catch (RuntimeException ignored) {
                fetchedAt = null;
            }
        }
        return build(recs, profiles, sum, "downloaded", fetchedAt == null ? "at an unknown time" : fetchedAt);
    }

    /** Messages worth logging once after loading. */
    public static List<String> notes(GuideData d) {
        List<String> out = new ArrayList<>(d.warnings());
        out.add(0, "Guide data: " + d.settings().size() + " settings, " + d.plugins().size() + " plugin profiles ("
                + d.describe() + ").");
        return out;
    }
}
