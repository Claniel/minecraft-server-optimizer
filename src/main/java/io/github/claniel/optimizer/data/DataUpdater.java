package io.github.claniel.optimizer.data;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * /advisor update-data: downloads the newest guide data over HTTPS, checks
 * it, and only then saves it next to the plugin. On any failure nothing is
 * saved and the data in use stays as it is.
 */
public final class DataUpdater {
    static final int MAX_BYTES = 8 * 1024 * 1024;

    /** Downloads one URL. Separate so tests can run without a network. */
    public interface Fetcher {
        Response get(URI uri) throws IOException;

        record Response(int status, String body) {
        }
    }

    /** The outcome of an update. {@code data} is null when nothing changed. */
    public record Result(boolean ok, GuideData data, String message) {
    }

    private DataUpdater() {
    }

    /** The base URL must be HTTPS, without a user name or password, ending with a slash. */
    public static URI checkBase(String base) throws DataParser.DataException {
        if (base == null || base.isBlank()) {
            throw new DataParser.DataException("data-updates.base-url is empty");
        }
        String b = base.trim();
        if (!b.endsWith("/")) {
            b = b + "/";
        }
        URI uri;
        try {
            uri = new URI(b);
        } catch (URISyntaxException e) {
            throw new DataParser.DataException("data-updates.base-url is not a valid URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new DataParser.DataException("data-updates.base-url must start with https://");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new DataParser.DataException("data-updates.base-url must be a plain https:// folder URL");
        }
        return uri;
    }

    public static Result update(String base, Fetcher fetcher, Path dir, Clock clock) {
        URI root;
        try {
            root = checkBase(base);
        } catch (DataParser.DataException e) {
            return new Result(false, null, e.getMessage());
        }
        String recs;
        String profiles;
        String summary = null;
        try {
            recs = required(fetcher, root.resolve("data/" + DataStore.RECS));
            profiles = required(fetcher, root.resolve("data/" + DataStore.PROFILES));
            Fetcher.Response s = fetcher.get(root.resolve("results/latest/" + DataStore.SUMMARY));
            if (s.status() == 200 && s.body() != null) {
                summary = s.body();
            }
        } catch (IOException e) {
            return new Result(false, null, "Download failed: " + e.getMessage() + ". Kept the data in use.");
        }
        String fetchedAt = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString();
        GuideData data;
        try {
            data = DataStore.build(recs, profiles, summary, "downloaded", fetchedAt);
        } catch (DataParser.DataException e) {
            return new Result(false, null, "The downloaded data failed the checks: " + e.getMessage()
                    + ". Kept the data in use.");
        }
        try {
            Files.createDirectories(dir);
            write(dir.resolve(DataStore.RECS), recs);
            write(dir.resolve(DataStore.PROFILES), profiles);
            if (summary != null) {
                write(dir.resolve(DataStore.SUMMARY), summary);
            } else {
                Files.deleteIfExists(dir.resolve(DataStore.SUMMARY));
            }
            write(dir.resolve(DataStore.FETCHED), "{\"fetched_at\": \"" + fetchedAt + "\"}\n");
        } catch (IOException e) {
            return new Result(false, null, "Could not save the data: " + e.getMessage() + ". Kept the data in use.");
        }
        return new Result(true, data, "Updated: " + data.settings().size() + " settings, " + data.plugins().size()
                + " plugin profiles, benchmarks " + (data.benchmarksGeneratedAt() == null ? "not run yet"
                : data.benchmarksGeneratedAt().substring(0, Math.min(10, data.benchmarksGeneratedAt().length()))) + ".");
    }

    private static String required(Fetcher f, URI uri) throws IOException {
        Fetcher.Response r = f.get(uri);
        if (r.status() != 200 || r.body() == null) {
            throw new IOException(uri.getPath() + " answered HTTP " + r.status());
        }
        return r.body();
    }

    private static void write(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The real fetcher: HTTPS only, never follows a redirect to plain HTTP, size and time limits. */
    public static Fetcher http(Duration timeout, String userAgent) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        return uri -> {
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                throw new IOException("only https:// is allowed");
            }
            HttpRequest req = HttpRequest.newBuilder(uri).timeout(timeout).header("User-Agent", userAgent)
                    .header("Accept", "application/json").GET().build();
            try {
                HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
                if (!"https".equalsIgnoreCase(resp.uri().getScheme())) {
                    throw new IOException("the server redirected away from https");
                }
                try (InputStream in = resp.body()) {
                    if (resp.statusCode() != 200) {
                        return new Fetcher.Response(resp.statusCode(), null);
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        if (out.size() > MAX_BYTES) {
                            throw new IOException(uri.getPath() + " is larger than " + MAX_BYTES / 1024 / 1024 + " MB");
                        }
                    }
                    return new Fetcher.Response(200, out.toString(StandardCharsets.UTF_8));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        };
    }
}
