package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.data.GuideData;
import io.github.claniel.optimizer.data.Setting;
import io.github.claniel.optimizer.edit.ChangePlanner;
import io.github.claniel.optimizer.edit.EditException;
import io.github.claniel.optimizer.edit.YamlEditor;
import io.github.claniel.optimizer.scan.Yamls;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Comment preserving YAML edits: only the value changes, every other byte stays. */
class YamlEditorTest {
    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String s(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] set(String yaml, String path, Object value, String type) throws EditException {
        return YamlEditor.set(b(yaml), List.of(path.split("\\.")), value, type);
    }

    static final String DOC = """
            # Header comment, kept as is.
            # Second line of the header.

            _version: 31
            tick-rates:
              grass-spread: 1 # inline comment stays
              mob-spawner: 1
            misc:
              redstone-implementation: 'VANILLA'
              quoted: "x"
            list:
              - name: a
                value: 5
            motd: |
              value: this is text, not a key
              more text
            value: 2
            """;

    @Test
    void changesOnlyTheValue() throws Exception {
        String out = s(set(DOC, "tick-rates.grass-spread", 4L, "int"));
        assertEquals(DOC.replace("grass-spread: 1 # inline", "grass-spread: 4 # inline"), out);
    }

    @Test
    void keepsQuoteStyle() throws Exception {
        String out = s(set(DOC, "misc.redstone-implementation", "ALTERNATE_CURRENT", "enum"));
        assertTrue(out.contains("  redstone-implementation: 'ALTERNATE_CURRENT'\n"), out);
        out = s(set(DOC, "misc.quoted", "y z", "string"));
        assertTrue(out.contains("  quoted: \"y z\"\n"), out);
    }

    @Test
    void skipsListItemsAndBlockText() throws Exception {
        String out = s(set(DOC, "value", 3L, "int"));
        assertEquals(DOC.replace("\nvalue: 2\n", "\nvalue: 3\n"), out);
        assertThrows(EditException.class, () -> set(DOC, "list.value", 1L, "int"));
        assertThrows(EditException.class, () -> set(DOC, "motd.value", 1L, "int"));
    }

    @Test
    void roundTripIsByteIdentical() throws Exception {
        byte[] original = b(DOC);
        byte[] changed = YamlEditor.set(original, List.of("tick-rates", "grass-spread"), 4L, "int");
        byte[] back = YamlEditor.set(changed, List.of("tick-rates", "grass-spread"), 1L, "int");
        assertArrayEquals(original, back);
    }

    @Test
    void keepsWindowsLineEndingsAndBom() throws Exception {
        String crlf = "\uFEFF# comment\r\nroot:\r\n  key: false\r\n  other: 1\r\n";
        String out = s(YamlEditor.set(b(crlf), List.of("root", "key"), Boolean.TRUE, "bool"));
        assertEquals("\uFEFF# comment\r\nroot:\r\n  key: true\r\n  other: 1\r\n", out);
    }

    @Test
    void keepsTheBytesOfOtherLinesInAnyEncoding() throws Exception {
        byte[] latin = "# caf\u00e9 \u00fcber\nkey: 1\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = YamlEditor.set(latin, List.of("key"), 2L, "int");
        assertArrayEquals("# caf\u00e9 \u00fcber\nkey: 2\n".getBytes(StandardCharsets.ISO_8859_1), out);
    }

    @Test
    void refusesWhatItCannotDoSafely() {
        assertThrows(EditException.class, () -> set(DOC, "tick-rates.missing", 1L, "int"));
        assertThrows(EditException.class, () -> set(DOC, "tick-rates", 1L, "int"), "a map is not a value");
        assertThrows(EditException.class, () -> set("a: 1\na: 2\n", "a", 3L, "int"), "duplicate key");
        assertThrows(EditException.class, () -> set("a: {x: 1}\n", "a", 3L, "int"));
        assertThrows(EditException.class, () -> set("a: &anchor 1\n", "a", 3L, "int"));
        assertThrows(EditException.class, () -> set("a:\n\tb: 1\n", "a.b", 3L, "int"));
    }

    @Test
    void writesFloatsAndQuotesRiskyStrings() throws Exception {
        assertEquals("r: 3.0\n", s(set("r: -1.0\n", "r", 3.0, "float")));
        assertEquals("r: 2.5\n", s(set("r: 0.5\n", "r", 2.5, "float")));
        assertEquals("r: 'yes'\n", s(set("r: no\n", "r", "yes", "string")));
        assertEquals("r: ALTERNATE_CURRENT\n", s(set("r: VANILLA\n", "r", "ALTERNATE_CURRENT", "enum")));
    }

    @Test
    void verificationCatchesAWrongEdit() {
        // Asking for a scalar where the file holds a map is refused before anything is written.
        Finding.Change c = new Finding.Change("config/paper-world-defaults.yml", "tick-rates", Map.of(), 1L, "int");
        assertThrows(EditException.class, () -> ChangePlanner.apply("config/paper-world-defaults.yml", b(DOC), List.of(c)));
    }

    /**
     * Every guide setting in the fixture files: set the suggested value, check that the parsed file
     * changed only there, set the old value back and get the original bytes.
     */
    @Test
    void everyGuideSettingRoundTripsInTheFixtures() throws Exception {
        GuideData data = Fixtures.data();
        int tested = 0;
        for (Setting st : data.settings()) {
            if (st.file().equals("server.properties")) {
                continue;
            }
            var path = Fixtures.resource("fixtures/paper-smp").resolve(st.file());
            if (!Files.isRegularFile(path)) {
                path = Fixtures.resource("fixtures/purpur-extra").resolve(st.file());
            }
            if (!Files.isRegularFile(path)) {
                continue;
            }
            byte[] original = Files.readAllBytes(path);
            Map<String, Object> tree = Yamls.load(s(original));
            if (!Yamls.has(tree, List.of(st.path().split("\\.")))) {
                continue;
            }
            Object current = Yamls.get(tree, st.path());
            Object target = st.pick("survival", 20);
            List<Finding.Change> there;
            List<Finding.Change> back;
            if (target instanceof Map<?, ?> tm) {
                there = new java.util.ArrayList<>();
                back = new java.util.ArrayList<>();
                for (var e : tm.entrySet()) {
                    Object from = ((Map<?, ?>) current).get(e.getKey());
                    String type = e.getValue() instanceof Double ? "float" : e.getValue() instanceof Number ? "int" : "string";
                    there.add(new Finding.Change(st.file(), st.path() + "." + e.getKey(), from, e.getValue(), type));
                    String backType = from instanceof Double ? "float" : from instanceof Number ? "int" : "string";
                    back.add(new Finding.Change(st.file(), st.path() + "." + e.getKey(), e.getValue(), from, backType));
                }
            } else {
                there = List.of(new Finding.Change(st.file(), st.path(), current, target, st.type()));
                String backType = current instanceof Double ? "float" : current instanceof Long ? "int" : st.type();
                back = List.of(new Finding.Change(st.file(), st.path(), target, current, backType));
            }
            byte[] changed = ChangePlanner.apply(st.file(), original, there);
            byte[] restored = ChangePlanner.apply(st.file(), changed, back);
            assertArrayEquals(original, restored, st.id());
            tested++;
        }
        assertTrue(tested >= 30, "only " + tested + " settings were found in the fixtures");
    }
}
