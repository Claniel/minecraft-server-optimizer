package io.github.claniel.optimizer.edit;

import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.data.Values;
import io.github.claniel.optimizer.scan.ConfigSet;
import io.github.claniel.optimizer.scan.ServerLayout;
import io.github.claniel.optimizer.scan.Yamls;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Works out the new content of every file a set of findings touches, checks
 * it, and makes the diff that /advisor apply shows before anything is written.
 */
public final class ChangePlanner {
    static final long MAX_FILE = 4L * 1024 * 1024;

    private ChangePlanner() {
    }

    /** The new content of one file. */
    public record FileEdit(String file, Path path, String display, byte[] before, byte[] after,
                           List<Finding.Change> changes, List<String> diff) {
    }

    /** Everything one apply would do. {@code skipped} holds "id: reason" for findings left out. */
    public record Plan(List<FileEdit> files, List<Finding> findings, List<String> skipped) {
        public boolean empty() {
            return files.isEmpty();
        }

        public int changeCount() {
            return files.stream().mapToInt(f -> f.changes().size()).sum();
        }
    }

    public static Plan plan(ServerLayout layout, List<Finding> chosen) {
        Map<String, List<Finding.Change>> byFile = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        for (Finding f : chosen) {
            if (!f.applicable()) {
                skipped.add(f.id() + ": " + (f.blocked() != null ? f.blocked() : "nothing to change"));
                continue;
            }
            for (Finding.Change c : f.changes()) {
                byFile.computeIfAbsent(c.file(), k -> new ArrayList<>()).add(c);
            }
        }
        List<FileEdit> edits = new ArrayList<>();
        List<Finding> applied = new ArrayList<>();
        for (Map.Entry<String, List<Finding.Change>> e : byFile.entrySet()) {
            String logical = e.getKey();
            try {
                edits.add(editFile(layout, logical, e.getValue()));
                for (Finding f : chosen) {
                    if (f.applicable() && f.changes().get(0).file().equals(logical)) {
                        applied.add(f);
                    }
                }
            } catch (EditException | IOException ex) {
                for (Finding f : chosen) {
                    if (f.applicable() && f.changes().get(0).file().equals(logical)) {
                        skipped.add(f.id() + ": " + ex.getMessage());
                    }
                }
            }
        }
        return new Plan(List.copyOf(edits), List.copyOf(applied), List.copyOf(skipped));
    }

    static FileEdit editFile(ServerLayout layout, String logical, List<Finding.Change> changes)
            throws EditException, IOException {
        Path path = layout.file(logical).orElseThrow(() -> new EditException(logical + " is not a file this plugin edits"));
        if (!layout.inside(path)) {
            throw new EditException(logical + " is outside the server folder");
        }
        if (!Files.isRegularFile(path) || Files.isSymbolicLink(path)) {
            throw new EditException(logical + " is not a regular file");
        }
        if (Files.size(path) > MAX_FILE) {
            throw new EditException(logical + " is larger than 4 MB");
        }
        byte[] before = Files.readAllBytes(path);
        byte[] after = apply(logical, before, changes);
        return new FileEdit(logical, path, layout.display(path), before, after, List.copyOf(changes), diff(logical, before, after));
    }

    /** Applies the changes to the bytes of one file and checks the result. */
    public static byte[] apply(String logical, byte[] before, List<Finding.Change> changes) throws EditException {
        byte[] cur = before;
        boolean props = logical.endsWith(".properties");
        for (Finding.Change c : changes) {
            if (props) {
                cur = PropertiesEditor.set(cur, c.path(), Values.scalarText(c.to(), c.type()));
            } else {
                cur = YamlEditor.set(cur, List.of(c.path().split("\\.")), c.to(), c.type());
            }
        }
        if (props) {
            verifyProperties(before, cur, changes);
        } else {
            verifyYaml(before, cur, changes);
        }
        return cur;
    }

    /** Parses old and new: the changed keys must hold the new values and every other key must be unchanged. */
    static void verifyYaml(byte[] before, byte[] after, List<Finding.Change> changes) throws EditException {
        Map<String, Object> a;
        Map<String, Object> b;
        try {
            a = Yamls.flatten(Yamls.load(ConfigSet.utf8(before)));
            b = Yamls.flatten(Yamls.load(ConfigSet.utf8(after)));
        } catch (Exception e) {
            throw new EditException("the edited file does not parse as YAML (" + e.getMessage() + ")");
        }
        Map<String, Object> expected = new LinkedHashMap<>(a);
        for (Finding.Change c : changes) {
            String key = Yamls.joinKey(List.of(c.path().split("\\.")));
            if (!a.containsKey(key)) {
                throw new EditException(c.path() + " is not a single value in the file");
            }
            expected.put(key, c.to());
        }
        if (!expected.keySet().equals(b.keySet())) {
            throw new EditException("the edit changed the structure of the file");
        }
        for (Map.Entry<String, Object> e : expected.entrySet()) {
            if (!strictSame(b.get(e.getKey()), e.getValue())) {
                throw new EditException("the edit did not give the expected value at "
                        + e.getKey().replace('\u0000', '.'));
            }
        }
    }

    static void verifyProperties(byte[] before, byte[] after, List<Finding.Change> changes) throws EditException {
        Properties a = new Properties();
        Properties b = new Properties();
        try {
            a.load(new ByteArrayInputStream(before));
            b.load(new ByteArrayInputStream(after));
        } catch (IOException | IllegalArgumentException e) {
            throw new EditException("the edited file does not parse (" + e.getMessage() + ")");
        }
        Properties expected = new Properties();
        expected.putAll(a);
        for (Finding.Change c : changes) {
            expected.setProperty(c.path(), Values.scalarText(c.to(), c.type()));
        }
        if (!expected.equals(b)) {
            throw new EditException("the edit changed more than the intended keys");
        }
    }

    /** Same value and same kind (number, boolean, text), so a number never turns into text. */
    static boolean strictSame(Object have, Object want) {
        if (have == null || want == null) {
            return have == want;
        }
        if (have instanceof Number && want instanceof Number || have instanceof Boolean && want instanceof Boolean) {
            return Values.same(have, want);
        }
        if (have instanceof String a && want instanceof String b) {
            return a.equals(b);
        }
        if (have instanceof List<?> || have instanceof Map<?, ?>) {
            return have.equals(want);
        }
        return false;
    }

    /** Line diff. Edits never add or remove lines, so it pairs lines by number. */
    static List<String> diff(String logical, byte[] before, byte[] after) {
        Lines a = Lines.of(before);
        Lines b = Lines.of(after);
        List<String> out = new ArrayList<>();
        out.add("--- a/" + logical);
        out.add("+++ b/" + logical);
        int n = Math.max(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            String x = i < a.size() ? a.get(i) : null;
            String y = i < b.size() ? b.get(i) : null;
            if (x != null && x.equals(y)) {
                continue;
            }
            out.add("@@ -" + (i + 1) + ",1 +" + (i + 1) + ",1 @@");
            if (x != null) {
                out.add("-" + latin1ToUtf8(x));
            }
            if (y != null) {
                out.add("+" + latin1ToUtf8(y));
            }
        }
        return out;
    }

    private static String latin1ToUtf8(String s) {
        return new String(s.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }
}
