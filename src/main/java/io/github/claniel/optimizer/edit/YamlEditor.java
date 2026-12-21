package io.github.claniel.optimizer.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Changes one value in a block style YAML file and leaves every other byte
 * alone: comments, blank lines, key order, indentation, quoting and line
 * endings stay as they were.
 *
 * <p>It finds the key by walking the lines and tracking indentation, the way
 * the configs of Bukkit, Spigot, Paper and Purpur are written. It only
 * replaces the scalar after an existing key. Anything it cannot handle with
 * certainty (a missing key, a key that appears twice, a value that is a map,
 * list, anchor, tag or multi line text) is refused instead of guessed. The
 * caller then parses old and new text and checks that only the intended
 * values changed.
 */
public final class YamlEditor {
    private static final Pattern NEEDS_QUOTES = Pattern.compile(
            "^$|^[\\s\\-?:,\\[\\]{}#&*!|>'\"%@`].*|.*(: | #|:$).*|.*\\s$");
    private static final Pattern SPECIAL = Pattern.compile(
            "(?i)^(true|false|yes|no|on|off|y|n|null|~|[-+]?(\\d[\\d_]*)?(\\.\\d*)?([eE][-+]?\\d+)?|[-+]?\\.(inf|nan)|0x[0-9a-f]+|0o?[0-7]+)$");

    private YamlEditor() {
    }

    /** A key line: indentation, the key, and where its value text starts. */
    record KeyLine(int index, int indent, String key, int valueStart) {
    }

    /**
     * Sets the value at {@code path} to {@code value}.
     *
     * @param value Boolean, Number or String
     * @param type  the guide data type (int, float, bool, string, enum), decides how a number is written
     */
    public static byte[] set(byte[] file, List<String> path, Object value, String type) throws EditException {
        Lines doc = Lines.of(file);
        int found = find(doc, path);
        String line = doc.get(found);
        KeyLine kl = parseKey(line, found);
        if (kl == null) {
            throw new EditException("could not read the line of " + String.join(".", path));
        }
        doc.set(found, replaceValue(doc, kl, line, value, type, String.join(".", path)));
        return doc.bytes();
    }

    /** The line index of the key at {@code path}. Refuses when it is missing or appears twice. */
    static int find(Lines doc, List<String> path) throws EditException {
        List<int[]> stackIndent = new ArrayList<>();
        List<String> stackKey = new ArrayList<>();
        int skipDeeperThan = -1;
        int blockScalarIndent = -1;
        int flowDepth = 0;
        int found = -1;
        for (int i = 0; i < doc.size(); i++) {
            String line = doc.get(i);
            int indent = indent(line);
            String rest = line.substring(indent);
            boolean blank = rest.isEmpty() || rest.startsWith("#");
            if (flowDepth > 0) {
                flowDepth += depth(rest);
                continue;
            }
            if (blockScalarIndent >= 0) {
                if (blank && !rest.startsWith("#") || indent > blockScalarIndent) {
                    continue;
                }
                blockScalarIndent = -1;
            }
            if (blank) {
                continue;
            }
            if (line.startsWith("\t") || rest.startsWith("\t")) {
                throw new EditException("the file uses tabs for indentation");
            }
            if (rest.startsWith("---") || rest.startsWith("...")) {
                if (i > 0 && rest.startsWith("---") && found >= 0) {
                    throw new EditException("the file has more than one YAML document");
                }
                continue;
            }
            if (skipDeeperThan >= 0) {
                boolean item = rest.equals("-") || rest.startsWith("- ");
                if (indent > skipDeeperThan || indent == skipDeeperThan && item) {
                    continue;
                }
                skipDeeperThan = -1;
            }
            if (rest.equals("-") || rest.startsWith("- ")) {
                skipDeeperThan = indent;
                continue;
            }
            KeyLine kl = parseKey(line, i);
            if (kl == null) {
                continue;
            }
            while (!stackIndent.isEmpty() && stackIndent.get(stackIndent.size() - 1)[0] >= indent) {
                stackIndent.remove(stackIndent.size() - 1);
                stackKey.remove(stackKey.size() - 1);
            }
            stackIndent.add(new int[]{indent});
            stackKey.add(kl.key());
            String v = valueText(line, kl);
            if (v.startsWith("|") || v.startsWith(">")) {
                blockScalarIndent = indent;
            } else if (v.startsWith("[") || v.startsWith("{")) {
                flowDepth = depth(v);
            }
            if (stackKey.equals(path)) {
                if (found >= 0) {
                    throw new EditException(String.join(".", path) + " appears more than once");
                }
                found = i;
            }
        }
        if (found < 0) {
            throw new EditException(String.join(".", path) + " is not in the file");
        }
        return found;
    }

    private static int indent(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
    }

    /** Bracket depth change of a flow collection line, ignoring quoted text. */
    private static int depth(String s) {
        int d = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#' && (i == 0 || s.charAt(i - 1) == ' ')) {
                break;
            } else if (c == '[' || c == '{') {
                d++;
            } else if (c == ']' || c == '}') {
                d--;
            }
        }
        return d;
    }

    /** Parses "key: value" (plain, single or double quoted key). Null when the line is not a key line. */
    static KeyLine parseKey(String line, int index) {
        int indent = indent(line);
        String rest = line.substring(indent);
        if (rest.isEmpty() || rest.startsWith("#") || rest.startsWith("- ") || rest.equals("-")) {
            return null;
        }
        String key;
        int after;
        char c = rest.charAt(0);
        if (c == '"' || c == '\'') {
            int end = closingQuote(rest, 0);
            if (end < 0) {
                return null;
            }
            String inner = rest.substring(1, end);
            key = c == '\'' ? inner.replace("''", "'") : unescapeDouble(inner);
            after = end + 1;
            while (after < rest.length() && rest.charAt(after) == ' ') {
                after++;
            }
            if (after >= rest.length() || rest.charAt(after) != ':') {
                return null;
            }
        } else {
            int colon = -1;
            for (int i = 0; i < rest.length(); i++) {
                char ch = rest.charAt(i);
                if (ch == '#' && i > 0 && rest.charAt(i - 1) == ' ') {
                    return null;
                }
                if (ch == ':' && (i + 1 == rest.length() || rest.charAt(i + 1) == ' ')) {
                    colon = i;
                    break;
                }
            }
            if (colon <= 0) {
                return null;
            }
            key = rest.substring(0, colon).trim();
            after = colon;
            if (key.startsWith("?") || key.startsWith("&") || key.startsWith("*") || key.startsWith("!")) {
                return null;
            }
        }
        return new KeyLine(index, indent, key, indent + after + 1);
    }

    /** Index of the quote that closes the quoted text starting at {@code start}, or -1. */
    static int closingQuote(String s, int start) {
        char q = s.charAt(start);
        for (int i = start + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q == '"' && c == '\\') {
                i++;
                continue;
            }
            if (c == q) {
                if (q == '\'' && i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                    i++;
                    continue;
                }
                return i;
            }
        }
        return -1;
    }

    private static String unescapeDouble(String s) {
        return s.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    /** The value text after the colon, without leading spaces. */
    private static String valueText(String line, KeyLine kl) {
        return line.substring(Math.min(kl.valueStart(), line.length())).stripLeading();
    }

    static String replaceValue(Lines doc, KeyLine kl, String line, Object value, String type, String where)
            throws EditException {
        if (value instanceof java.util.Map<?, ?> || value instanceof List<?>) {
            throw new EditException(where + ": only single values can be set");
        }
        String head = line.substring(0, kl.valueStart());
        String tail = line.substring(kl.valueStart());
        String ws = tail.substring(0, tail.length() - tail.stripLeading().length());
        String v = tail.stripLeading();
        String text = io.github.claniel.optimizer.data.Values.scalarText(value, type);
        boolean isString = value instanceof String;
        if (v.isEmpty() || v.startsWith("#")) {
            // "key:" with nothing (null) is only a scalar if no block follows.
            for (int j = kl.index() + 1; j < doc.size(); j++) {
                String next = doc.get(j);
                String r = next.substring(indent(next));
                if (r.isEmpty() || r.startsWith("#")) {
                    continue;
                }
                if (indent(next) > kl.indent() || r.startsWith("- ") || r.equals("-")) {
                    throw new EditException(where + " holds a map or list in this file, not a single value");
                }
                break;
            }
            String written = isString && needsQuotes(text) ? quoteSingle(text) : text;
            return head + " " + written + (v.isEmpty() ? "" : " " + v);
        }
        char c = v.charAt(0);
        if (c == '{' || c == '[') {
            throw new EditException(where + " holds a map or list in this file, not a single value");
        }
        if (c == '|' || c == '>' || c == '&' || c == '*' || c == '!' || c == '%' || c == '@' || c == '`') {
            throw new EditException(where + " uses YAML syntax this editor does not change (" + c + ")");
        }
        int end;
        char style;
        if (c == '"' || c == '\'') {
            end = closingQuote(v, 0);
            if (end < 0) {
                throw new EditException(where + " has a quoted value that spans lines");
            }
            end++;
            style = c;
        } else {
            end = v.length();
            for (int i = 1; i < v.length(); i++) {
                if (v.charAt(i) == '#' && (v.charAt(i - 1) == ' ' || v.charAt(i - 1) == '\t')) {
                    end = i;
                    break;
                }
            }
            while (end > 0 && (v.charAt(end - 1) == ' ' || v.charAt(end - 1) == '\t')) {
                end--;
            }
            style = 0;
        }
        String trailing = v.substring(end);
        // A plain value that continues on the next, deeper line is multi line text.
        if (style == 0 && kl.index() + 1 < doc.size()) {
            String next = doc.get(kl.index() + 1);
            String r = next.substring(indent(next));
            if (!r.isEmpty() && !r.startsWith("#") && indent(next) > kl.indent() && parseKey(next, 0) == null
                    && !r.startsWith("- ")) {
                throw new EditException(where + " is multi line text");
            }
        }
        String written;
        if (style == '"') {
            written = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        } else if (style == '\'') {
            written = quoteSingle(text);
        } else if (isString && needsQuotes(text)) {
            written = quoteSingle(text);
        } else {
            written = text;
        }
        return head + ws + written + trailing;
    }

    static boolean needsQuotes(String s) {
        return NEEDS_QUOTES.matcher(s).matches() || SPECIAL.matcher(s.toLowerCase(Locale.ROOT)).matches();
    }

    private static String quoteSingle(String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}
