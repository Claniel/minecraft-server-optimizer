package io.github.claniel.optimizer;

import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.edit.ChangePlanner;
import io.github.claniel.optimizer.edit.EditException;
import io.github.claniel.optimizer.edit.PropertiesEditor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PropertiesEditorTest {
    static final String PROPS = "#Minecraft server properties\r\n#Mon Jan 05 12:00:00 UTC 2026\r\n"
            + "motd=Hello \\u00e9 world\r\nsimulation-distance=10\r\nview-distance = 10\r\nmax-players=20\r\n";

    private static String set(String text, String key, String value) throws EditException {
        return new String(PropertiesEditor.set(text.getBytes(StandardCharsets.ISO_8859_1), key, value),
                StandardCharsets.ISO_8859_1);
    }

    @Test
    void changesOneKeyAndKeepsTheRest() throws Exception {
        assertEquals(PROPS.replace("simulation-distance=10", "simulation-distance=6"),
                set(PROPS, "simulation-distance", "6"));
        assertEquals(PROPS.replace("view-distance = 10", "view-distance = 8"), set(PROPS, "view-distance", "8"));
    }

    @Test
    void roundTrip() throws Exception {
        byte[] original = PROPS.getBytes(StandardCharsets.ISO_8859_1);
        Finding.Change there = new Finding.Change("server.properties", "simulation-distance", 10L, 6L, "int");
        Finding.Change back = new Finding.Change("server.properties", "simulation-distance", 6L, 10L, "int");
        byte[] changed = ChangePlanner.apply("server.properties", original, List.of(there));
        assertArrayEquals(original, ChangePlanner.apply("server.properties", changed, List.of(back)));
    }

    @Test
    void refusesMissingKeysAndOddValues() {
        assertThrows(EditException.class, () -> set(PROPS, "not-there", "1"));
        assertThrows(EditException.class, () -> set(PROPS, "motd", "two words"));
        assertThrows(EditException.class, () -> set(PROPS, "#Minecraft", "1"));
    }
}
