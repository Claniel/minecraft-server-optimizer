package io.github.claniel.optimizer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.github.claniel.optimizer.data.DataParser;
import io.github.claniel.optimizer.data.DataStore;
import io.github.claniel.optimizer.data.DataUpdater;
import io.github.claniel.optimizer.data.GuideData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bundled guide data, its schema, and the optional download. */
class DataTest {
    @TempDir
    Path tmp;

    private static Set<ValidationMessage> validate(String schemaFile, String dataFile) throws IOException {
        ObjectMapper om = new ObjectMapper();
        SchemaValidatorsConfig cfg = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(om.readTree(Fixtures.dataDir().resolve(schemaFile).toFile()), cfg);
        JsonNode data = om.readTree(Fixtures.dataDir().resolve(dataFile).toFile());
        return schema.validate(data);
    }

    @Test
    void bundledDataMatchesThePublishedSchemas() throws Exception {
        assertEquals(Set.of(), validate("schema/recommendations.schema.json", "recommendations.json"));
        assertEquals(Set.of(), validate("schema/plugin-profiles.schema.json", "plugin-profiles.json"));
    }

    @Test
    void bundledDataLoads() {
        GuideData d = Fixtures.data();
        assertEquals(49, d.settings().size());
        assertEquals(21, d.plugins().size());
        assertTrue(d.warnings().isEmpty(), d.warnings().toString());
        assertEquals("bundled", d.source());
        assertTrue(d.profileFor("worldguard").isPresent(), "plugin names match without case");
        assertTrue(d.profileFor("Geyser-Spigot").isPresent());
    }

    private static String recs() {
        return Fixtures.read(Fixtures.dataDir().resolve("recommendations.json"));
    }

    private static String profiles() {
        return Fixtures.read(Fixtures.dataDir().resolve("plugin-profiles.json"));
    }

    @Test
    void parserRejectsWrongVersionsAndBrokenDocuments() {
        assertThrows(DataParser.DataException.class,
                () -> DataParser.recommendations(recs().replaceFirst("\"schema_version\": 1", "\"schema_version\": 2")));
        assertThrows(DataParser.DataException.class, () -> DataParser.recommendations("{\"schema_version\": 1}"));
        assertThrows(DataParser.DataException.class, () -> DataParser.recommendations("not json"));
        assertThrows(DataParser.DataException.class,
                () -> DataParser.recommendations(recs().replaceFirst("\"id\": \"view-distance\"", "\"id\": \"View Distance\"")));
        assertThrows(DataParser.DataException.class,
                () -> DataParser.profiles(profiles().replaceFirst("\"status\": \"maintained\"", "\"status\": \"sometimes\"")));
    }

    @Test
    void newOptionalFieldsAndUnknownFilesAreTolerated() throws Exception {
        String extra = recs().replaceFirst("\"id\": \"view-distance\",", "\"id\": \"view-distance\", \"new_field\": 3,")
                .replaceFirst("\"file\": \"config/leaf-global.yml\"", "\"file\": \"config/leaf-new.yml\"");
        DataParser.Recommendations r = DataParser.recommendations(extra);
        assertEquals(48, r.settings().size());
        assertEquals(1, r.warnings().size());
    }

    /** Fake downloads, so the update path is tested without a network. */
    static final class FakeFetcher implements DataUpdater.Fetcher {
        final Map<String, Response> answers = new HashMap<>();
        IOException fail;

        @Override
        public Response get(URI uri) throws IOException {
            if (fail != null) {
                throw fail;
            }
            return answers.getOrDefault(uri.getPath(), new Response(404, null));
        }
    }

    static final String BASE = "https://example.org/guide/main/";

    @Test
    void updateKeepsTheDataOnEveryKindOfFailure() throws Exception {
        Path dir = tmp.resolve("data");
        FakeFetcher f = new FakeFetcher();

        assertFalse(DataUpdater.update("http://example.org/", f, dir, Clock.systemUTC()).ok(), "plain http");
        assertFalse(DataUpdater.update("https://user:pw@example.org/", f, dir, Clock.systemUTC()).ok());

        f.fail = new IOException("no route to host");
        assertFalse(DataUpdater.update(BASE, f, dir, Clock.systemUTC()).ok());
        f.fail = null;

        f.answers.put("/guide/main/data/recommendations.json", new DataUpdater.Fetcher.Response(200,
                recs().replaceFirst("\"schema_version\": 1", "\"schema_version\": 2")));
        f.answers.put("/guide/main/data/plugin-profiles.json", new DataUpdater.Fetcher.Response(200, profiles()));
        DataUpdater.Result r = DataUpdater.update(BASE, f, dir, Clock.systemUTC());
        assertFalse(r.ok());
        assertTrue(r.message().contains("schema_version"), r.message());

        f.answers.put("/guide/main/data/recommendations.json", new DataUpdater.Fetcher.Response(200, "{ broken"));
        assertFalse(DataUpdater.update(BASE, f, dir, Clock.systemUTC()).ok());
        assertFalse(Files.exists(dir.resolve("recommendations.json")), "nothing is saved after a failure");

        // The bundled data is what loads.
        GuideData d = DataStore.load(Fixtures.bundled(), dir, true, m -> { });
        assertEquals("bundled", d.source());
    }

    @Test
    void aGoodUpdateIsSavedAndUsed() throws Exception {
        Path dir = tmp.resolve("data");
        FakeFetcher f = new FakeFetcher();
        f.answers.put("/guide/main/data/recommendations.json", new DataUpdater.Fetcher.Response(200, recs()));
        f.answers.put("/guide/main/data/plugin-profiles.json", new DataUpdater.Fetcher.Response(200, profiles()));
        f.answers.put("/guide/main/results/latest/summary.json", new DataUpdater.Fetcher.Response(200, """
                {"generated_at": "2026-02-01T10:00:00Z", "groups": [
                  {"id": "jvm-flags", "minecraft": "26.3", "software": "paper", "last_run": "2026-02-01T09:00:00Z",
                   "variants": [
                     {"id": "defaults", "label": "Java defaults", "baseline": true, "stats": {"rss_over_heap_mb": {"mean": 700.0}}, "vs_baseline": {}},
                     {"id": "recommended", "label": "Aikar's flags", "baseline": false, "stats": {"rss_over_heap_mb": {"mean": 650.5}},
                      "vs_baseline": {"mspt_mean": {"pct": -4.2, "p": 0.01, "verdict": "lower", "n": 5}}}]}]}
                """));
        DataUpdater.Result r = DataUpdater.update(BASE, f, dir, Clock.systemUTC());
        assertTrue(r.ok(), r.message());
        assertEquals(672, r.data().jvmOverheadMb().get("aikar"));
        assertEquals(704, r.data().jvmOverheadMb().get("defaults"));
        assertTrue(r.data().jvmEffect().get("aikar").contains("4.2% lower than Java defaults"));
        GuideData d = DataStore.load(Fixtures.bundled(), dir, true, m -> { });
        assertEquals("downloaded", d.source());
        // With updates turned off again, the bundled data is used.
        assertEquals("bundled", DataStore.load(Fixtures.bundled(), dir, false,
                m -> { }).source());
        assertTrue(Files.readString(dir.resolve("fetched.json"), StandardCharsets.UTF_8).contains("fetched_at"));
        assertEquals(List.of(), d.warnings());
    }
}
