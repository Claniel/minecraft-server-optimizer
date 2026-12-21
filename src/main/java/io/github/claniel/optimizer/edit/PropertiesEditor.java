package io.github.claniel.optimizer.edit;

/**
 * Changes one key in server.properties and keeps every other line, comment
 * and line ending exactly as it was. Only keys that are already in the file
 * are changed; the server writes all of its keys on start.
 */
public final class PropertiesEditor {
    private PropertiesEditor() {
    }

    public static byte[] set(byte[] file, String key, String value) throws EditException {
        if (!value.matches("[A-Za-z0-9_.+\\-]*")) {
            throw new EditException("only simple values can be written to server.properties");
        }
        Lines doc = Lines.of(file);
        int changed = 0;
        for (int i = 0; i < doc.size(); i++) {
            String line = doc.get(i);
            int start = 0;
            while (start < line.length() && (line.charAt(start) == ' ' || line.charAt(start) == '\t'
                    || line.charAt(start) == '\f')) {
                start++;
            }
            if (start >= line.length() || line.charAt(start) == '#' || line.charAt(start) == '!') {
                continue;
            }
            if (i > 0 && doc.get(i - 1).endsWith("\\") && !doc.get(i - 1).endsWith("\\\\")) {
                continue; // a continuation of the previous line
            }
            int end = start;
            while (end < line.length()) {
                char c = line.charAt(end);
                if (c == '\\') {
                    end += 2;
                    continue;
                }
                if (c == '=' || c == ':' || c == ' ' || c == '\t' || c == '\f') {
                    break;
                }
                end++;
            }
            end = Math.min(end, line.length());
            if (!line.substring(start, end).equals(key)) {
                continue;
            }
            int v = end;
            while (v < line.length() && (line.charAt(v) == ' ' || line.charAt(v) == '\t')) {
                v++;
            }
            if (v < line.length() && (line.charAt(v) == '=' || line.charAt(v) == ':')) {
                v++;
                while (v < line.length() && (line.charAt(v) == ' ' || line.charAt(v) == '\t')) {
                    v++;
                }
            }
            if (line.endsWith("\\")) {
                throw new EditException(key + " continues on the next line");
            }
            doc.set(i, line.substring(0, v) + value);
            changed++;
        }
        if (changed == 0) {
            throw new EditException(key + " is not in the file");
        }
        return doc.bytes();
    }
}
